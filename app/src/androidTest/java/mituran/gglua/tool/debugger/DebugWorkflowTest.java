package mituran.gglua.tool.debugger;

import android.app.Instrumentation;
import android.content.*;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.*;
import android.view.inspector.WindowInspector;
import android.widget.*;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.CodeEditorLua;
import mituran.gglua.tool.R;
import org.junit.After;
import org.junit.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Predicate;
import static org.junit.Assert.*;

@androidx.test.filters.SdkSuppress(minSdkVersion=29)
public class DebugWorkflowTest {
    private final Instrumentation test=InstrumentationRegistry.getInstrumentation();
    private final Context app=test.getTargetContext();
    private ActivityScenario<CodeEditorLua> editor;
    private DebugActivity debug;
    private File root;

    private void launch(String code,String module) throws Exception {
        launch(code,module,e->{});
    }
    private void launch(String code,String module,java.util.function.Consumer<CodeEditor> prepare) throws Exception {
        root=Files.createTempDirectory(app.getCacheDir().toPath(),"debug").toFile();
        Files.write(new File(root,"code.lua").toPath(),code.getBytes(StandardCharsets.UTF_8));
        if (module!=null) {
            File dir=new File(root,"modules");
            assertTrue(dir.mkdir());
            Files.write(new File(dir,"calc.lua").toPath(),module.getBytes(StandardCharsets.UTF_8));
        }
        editor=ActivityScenario.launch(new Intent(app, CodeEditorLua.class).putExtra("path", root.getPath()));
        Instrumentation.ActivityMonitor monitor=test.addMonitor(DebugActivity.class.getName(),null,false);
        editor.onActivity(a->{
            prepare.accept(a.findViewById(R.id.editor));
            assertTrue(a.findViewById(R.id.editor_debug).performClick());
        });
        debug=(DebugActivity)monitor.waitForActivityWithTimeout(5000);
        test.removeMonitor(monitor);
        assertNotNull(debug);
        await("准备就绪");
    }
    @After public void close() {
        if(debug!=null && !debug.isFinishing()) test.runOnMainSync(()->debug.finish());
        test.waitForIdleSync();
        if(editor!=null) editor.close();
        if(root!=null) {
            new File(root,"modules/calc.lua").delete();
            new File(root,"modules").delete();
            new File(root,"code.lua").delete();
            root.delete();
        }
    }
    private View find(View view,Predicate<View> matches) {
        if(!view.isShown()) return null;
        if(matches.test(view)) return view;
        if(view instanceof ViewGroup g) for(int i=0;i<g.getChildCount();i++) {
            View child=find(g.getChildAt(i),matches);
            if(child!=null) return child;
        }
        return null;
    }
    private View waitView(String name,Predicate<View> match) {
        View[] found={null};
        long end=SystemClock.uptimeMillis()+9000;
        do {
            test.runOnMainSync(()->{
                List<View> views=WindowInspector.getGlobalWindowViews();
                for(int i=views.size()-1;i>=0;i--) {
                    found[0]=find(views.get(i),match);
                    if(found[0]!=null) return;
                }
            });
            if(found[0]!=null) return found[0];
            SystemClock.sleep(50);
        } while(SystemClock.uptimeMillis()<end);
        StringBuilder labels=new StringBuilder();
        test.runOnMainSync(()->{
            for (View view:WindowInspector.getGlobalWindowViews()) find(view,v->{
                if(v instanceof TextView t) labels.append(t.getText()).append(" | ");
                return false;
            });
        });
        throw new AssertionError("Missing "+name+" in "+labels);
    }
    private void await(String text) {
        waitView(text,v->v instanceof TextView t && t.getText().toString().contains(text));
    }
    private void tap(String label) {
        View view=waitView(label,v->v instanceof TextView t && label.contentEquals(t.getText()));
        test.runOnMainSync(()->{
            View target=view;
            if (view.getParent() instanceof ListView list) {
                int index=list.getPositionForView(view);
                assertTrue(list.performItemClick(view,index,list.getItemIdAtPosition(index)));
                return;
            }
            while (!target.isClickable() && target.getParent() instanceof View) target=(View)target.getParent();
            assertTrue(label,target.performClick());
        });
        test.waitForIdleSync();
    }
    private void point(int line) {
        DebugSourceView view=(DebugSourceView)waitView("source",v->v instanceof DebugSourceView);
        test.runOnMainSync(()->{
            float y=view.getRowTop(line-1)-view.getOffsetY()+view.getRowHeight()/2f;
            for(int action:new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                long t=SystemClock.uptimeMillis();
                MotionEvent e=MotionEvent.obtain(t,t,action,8,y,0);
                view.dispatchTouchEvent(e);
                e.recycle();
            }
        });
    }
    private void capture(String name) throws Exception {
        if(!"yes".equals(InstrumentationRegistry.getArguments().getString("capture"))) return;
        SystemClock.sleep(300);
        try(FileOutputStream out=new FileOutputStream(new File(app.getCacheDir(),name+".png"))) {
            test.getUiAutomation().takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,out);
        }
    }
    @Test public void pauseEnterEditExitRestartAndPreserveSource() throws Exception {
        String code="local function add(a,b)\n    local result = a + b\n    return result\nend\n\nlocal x = 10\nlocal y = 20\nlocal z = add(x,y)\nprint(z)";
        launch(code,null);
        point(8);
        tap("开始");
        await("命中断点");
        await("10");
        capture("debug-pause");
        tap("进入");
        await("第 2 行");
        tap("b");
        EditText input=(EditText)waitView("value",v->v instanceof EditText);
        test.runOnMainSync(()->input.setText("40"));
        tap("应用");
        await("20 → 40");
        capture("debug-values");
        tap("单步");
        await("result");
        await("50");
        tap("跳出");
        await("第 9 行");
        tap("继续");
        await("运行完成");
        tap("日志");
        await("50\n");
        tap("重新调试");
        await("命中断点");
        tap("单步");
        await("第 9 行");
        await("30");
        tap("停止");
        tap("‹ 编辑");
        editor.onActivity(a->assertEquals(code, a.<CodeEditor>findViewById(R.id.editor).getText().toString()));
    }
    @Test public void moduleStackAndUncaughtSnapshot() throws Exception {
        launch("local calc=require('calc')\ncalc()","return function()\n local total=75\n error('oops')\nend");
        tap("开始");
        await("现场只读");
        await("oops");
        tap("调用栈");
        await("modules/calc.lua  ·  第 3 行");
        tap("变量");
        await("75");
    }
    @Test public void fileDefaultIsolationAndDialogStop() throws Exception {
        launch("local f=assert(io.open('tmp/demo','w'))\nf:write('abc')\nf:close()\nassert(io.open('tmp/demo','r'):read('*a')=='abc')\nassert(not io.open('dir1/demo','w'))\nassert(not io.open('../demo','r'))\ngg.prompt({'输入次数'})\nwhile true do end",null);
        tap("开始");
        await("输入次数");
        tap("停止调试");
        await("已停止");
        tap("重新调试");
        await("输入次数");
        tap("取消");
        tap("暂停");
        await("第 8 行");
        tap("停止");
        await("已停止");
    }

    @Test public void tablePagingUndoAndGlobalChange() throws Exception {
        launch("local t={}\nfor i=1,110 do t[i]=i end\nt.self=t\ncount=1\nprint(t[1],count)",null);
        point(5);
        tap("开始");
        await("命中断点");
        tap("t");
        await("[1]");
        tap("下一页");
        await("[110]");
        tap("self");
        await("[1]");
        tap("下一页");
        await("[110]");
        tap("上一页");
        await("[1]");
        tap("[1]");
        EditText value=(EditText)waitView("value",v->v instanceof EditText);
        test.runOnMainSync(()->value.setText("23"));
        tap("应用");
        await("1 → 23");
        tap("撤销修改");
        await("[1]");
        tap("‹ 返回");
        await("count");
        tap("继续");
        await("运行完成");
        tap("日志");
        await("1\t1\n");
    }

    @Test public void unsavedSelectionKeepsLinesAndUndo() throws Exception {
        String disk="print('disk')";
        String changed="error('outside')\nprint('selection-ok')\nerror('outside')";
        launch(disk,null,e->{
            e.getText().replace(0,e.getText().length(),changed);
            e.setSelectionRegion(1,0,1,e.getText().getColumnCount(1));
        });
        tap("调试范围");
        tap("仅调试选区 · 独立执行");
        tap("首行暂停");
        await("第 2 行");
        tap("继续");
        await("运行完成");
        tap("日志");
        await("selection-ok");
        tap("重新调试");
        await("运行完成");
        tap("‹ 编辑");
        editor.onActivity(a->{
            CodeEditor e=a.findViewById(R.id.editor);
            assertEquals(changed,e.getText().toString());
            assertTrue(e.getCursor().isSelected());
            assertEquals(1,e.getCursor().getLeftLine());
            e.undo();
            assertEquals(disk,e.getText().toString());
        });
        assertEquals(disk,new String(Files.readAllBytes(new File(root,"code.lua").toPath()),StandardCharsets.UTF_8));
    }

    @Test public void resizingPanelAndSwitchingCallerKeepExecutionFrame() throws Exception {
        launch("local value=54\nlocal calc=require('calc')\ncalc(value)\nprint(value)",
                "return function(input)\n local inside=input+1\n print(inside)\nend");
        View grip=waitView("grip",v->"拖动调整面板，点按折叠或还原".contentEquals(
                v.getContentDescription()==null?"":v.getContentDescription()));
        View panel=(View)grip.getParent();
        int[] height={0};
        test.runOnMainSync(()->{
            height[0]=panel.getHeight();
            long down=SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
                MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,
                        10,action==MotionEvent.ACTION_DOWN ? 10 : -120,0);
                grip.dispatchTouchEvent(event);
                event.recycle();
            }
        });
        waitView("resized",v->v==panel && v.getHeight()>height[0]);
        point(3);
        tap("开始");
        await("命中断点");
        tap("进入");
        await("modules/calc.lua  第 2 行");
        tap("调用栈");
        tap("主程序  #1\ncode.lua  ·  第 3 行");
        await("value");
        await("54");
        tap("单步");
        await("modules/calc.lua  第 3 行");
        await("inside");
        await("55");
        tap("继续");
        await("运行完成");
    }

    @Test public void rotationAndStaleWriteKeepCurrentPause() throws Exception {
        launch("local n=12\nn=n+1\nprint(n)",null);
        point(2);
        tap("开始");
        await("命中断点");
        await("12");
        try {
            rotate(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
                    android.content.res.Configuration.ORIENTATION_LANDSCAPE);
            await("命中断点");
            tap("单步");
            await("第 3 行");
            await("12 → 13");
            test.runOnMainSync(()->{
                android.os.Bundle stale=new android.os.Bundle();
                stale.putInt("seq",1);
                stale.putString("op","set");
                stale.putInt("id",1);
                stale.putString("type","整数");
                stale.putString("value","55");
                debug.action(stale);
            });
            rotate(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                    android.content.res.Configuration.ORIENTATION_PORTRAIT);
            await("第 3 行");
            tap("继续");
            await("运行完成");
            tap("日志");
            await("13\n");
        } finally {
            test.runOnMainSync(()->debug.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
        }
    }

    private void rotate(int request, int expected) {
        test.runOnMainSync(()->debug.setRequestedOrientation(request));
        waitView("orientation",v->v instanceof DebugSourceView
                && v.getResources().getConfiguration().orientation==expected);
        test.waitForIdleSync();
    }

    @Test public void stopDuringSleepAndRestart() throws Exception {
        launch("print('sleeping')\ngg.sleep(60000)",null);
        tap("开始");
        await("sleeping");
        tap("停止");
        await("已停止");
        tap("首行暂停");
        await("第 1 行");
        tap("停止");
        await("已停止");
    }

    @Test public void stopDuringThreeButtonAlert() throws Exception {
        launch("gg.alert('请选择','甲','乙','丙')",null);
        tap("开始");
        await("请选择");
        tap("停止调试");
        await("已停止");
    }
}
