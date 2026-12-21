package mituran.gglua.tool.debugger;

import android.content.res.Configuration;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.*;
import mituran.gglua.tool.DebugProject;
import mituran.gglua.tool.SheetBuilder;

import java.util.*;
import java.util.function.Consumer;

import static mituran.gglua.tool.debugger.DebugUi.*;
import static mituran.gglua.tool.debugger.DebugWire.*;

/** A read-only snapshot workspace. The original editor stays in its own activity. */
public final class DebugActivity extends AppCompatActivity {
    private DebugProject project;
    private DebugFolders folders;
    private DebugSourceView source;
    private DebugInspector inspector;
    private DebugUi ui;
    private LinearLayout split, panel, actions;
    private TextView filename, state;
    private DebugLink link;
    private AlertDialog interaction;
    private final Map<String,Set<Integer>> points=new LinkedHashMap<>();
    private final Map<String,BitSet> valid=new HashMap<>();
    private Map<String,String> files;
    private String shown, entry, mode;
    private int sequence;
    private float fraction=.45f;
    private boolean landscape, exception, selection;
    private DebugVm.Location execution,selected;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        project=DebugProject.take();
        if(project==null) {finish();return;}
        ui=new DebugUi(this);
        folders=new DebugFolders(this,project.id,this::status);
        entry="code.lua";
        build();
        status("正在读取项目快照");
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(); }
        });
        new Thread(()->{
            try {
                Map<String,String> snapshot=project.snapshot();
                runOnUiThread(()->{
                    if (isDestroyed() || isFinishing()) return;
                    files=snapshot;
                    showFile(project.file,0);
                    controls("idle");
                    status("准备就绪 · 点击行号设置断点");
                });
            } catch(Exception e) {
                runOnUiThread(()->{notice("无法读取项目快照 · "+e.getMessage());finish();});
            }
        },"Debug-files").start();
    }

    private void build() {
        LinearLayout root=ui.column();
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Color.WHITE);
        LinearLayout top=ui.row();
        top.setPadding(ui.dp(6),0,ui.dp(6),0);
        top.addView(ui.button("‹ 编辑",ui.blue,this::leave));
        filename=ui.button("源码",ui.ink,this::chooseFile);
        ui.weighted(top,filename);
        TextView badge=ui.label("内置调试",12,ui.blue);
        badge.setBackground(ui.rounded(ui.wash,6));
        badge.setPadding(ui.dp(7),ui.dp(4),ui.dp(7),ui.dp(4));
        top.addView(badge);
        TextView options=ui.button("⋯",ui.ink,this::settings);
        options.setContentDescription("调试设置");
        options.setTextSize(22);
        top.addView(options,ui.dp(44),MATCH);
        root.addView(top,MATCH,ui.dp(50));
        ui.rule(root);
        split=ui.column();
        ui.weighted(root,split);
        source=new DebugSourceView(this,this::toggle);
        split.addView(source);
        panel=ui.column();
        split.addView(panel);
        LinearLayout handle=ui.row();
        handle.setGravity(Gravity.CENTER);
        handle.setBackgroundColor(0xfff4f7fc);
        View grip=new View(this);
        grip.setBackground(ui.rounded(0xffbdc8da,4));
        handle.addView(grip,ui.dp(38),ui.dp(4));
        handle.setContentDescription("拖动调整面板，点按折叠或还原");
        handle.setOnClickListener(v->{fraction=fraction>.3f?.12f:.45f;layoutPanes();});
        handle.setOnTouchListener(new View.OnTouchListener() {
            float initial,percent;
            @Override public boolean onTouch(View v,MotionEvent event) {
                float pos=landscape ? event.getRawX() : event.getRawY();
                int size=landscape ? split.getWidth() : split.getHeight();
                switch(event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {initial=pos;percent=fraction;}
                    case MotionEvent.ACTION_MOVE -> {
                        if(size>0) {
                            fraction=Math.min(.94f,Math.max(.1f,percent+(initial-pos)/size));
                            layoutPanes();
                        }
                    }
                    case MotionEvent.ACTION_UP -> { if(Math.abs(pos-initial)<ui.dp(4)) v.performClick(); }
                }
                return true;
            }
        });
        panel.addView(handle,MATCH,ui.dp(18));
        state=ui.label("",13,ui.muted);
        state.setBackgroundColor(0xfff4f7fc);
        state.setPadding(ui.dp(14),0,ui.dp(12),0);
        state.setOnClickListener(v->{
            if(execution!=null) showLocation(execution,false);
            else if(state.length()>0) notice(state.getText().toString());
        });
        panel.addView(state,MATCH,ui.dp(30));
        actions=ui.row();
        actions.setPadding(ui.dp(5),0,ui.dp(5),0);
        panel.addView(actions,MATCH,ui.dp(46));
        ui.rule(panel);
        inspector=new DebugInspector(this,ui,panel);
        setContentView(root);
        split.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if (b-t!=ob-ot || r-l!=or-ol) split.post(this::layoutPanes);
        });
        layoutPanes();
    }

    private void layoutPanes() {
        landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        split.setOrientation(landscape?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        int space=landscape?split.getWidth():split.getHeight();
        int wanted=Math.round(space*fraction);
        int size=Math.min(space,Math.max(ui.dp(landscape ? 275:95),wanted));
        source.setLayoutParams(new LinearLayout.LayoutParams(landscape?0:MATCH,landscape?MATCH:0,1));
        panel.setLayoutParams(new LinearLayout.LayoutParams(landscape?size:MATCH,landscape?MATCH:size));
        panel.setPadding(landscape ? 1 : 0,0,0,0);
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (split!=null) split.post(this::layoutPanes);
    }
    private void button(String name,int color,Runnable action) {
        TextView b=ui.button(name,color,action);
        if(actions.getChildCount()==0 && color==ui.blue) {
            b.setBackground(ui.rounded(ui.blue,9));
            b.setTextColor(Color.WHITE);
        }
        ui.weighted(actions,b);
        LinearLayout.LayoutParams params=(LinearLayout.LayoutParams)b.getLayoutParams();
        params.setMargins(ui.dp(2),ui.dp(4),ui.dp(2),ui.dp(4));
        b.setMinHeight(0);
        b.setPadding(0,0,0,0);
    }
    private void controls(String mode) {
        this.mode=mode;
        actions.removeAllViews();
        switch(mode) {
            case "idle","done" -> {
                button(mode.equals("done")?"重新调试":"开始",ui.blue,()->start(false));
                button("首行暂停",ui.ink,()->start(true));
                button("调试范围",ui.ink,this::scope);
                button("文件访问",ui.ink,folders::show);
            }
            case "paused" -> {
                button("继续",ui.blue,()->resume(DebugVm.Step.RUN));
                button("单步",ui.ink,()->resume(DebugVm.Step.OVER));
                button("进入",ui.ink,()->resume(DebugVm.Step.INTO));
                button("跳出",ui.ink,()->resume(DebugVm.Step.OUT));
                button("停止",ui.danger,this::stop);
            }
            default -> {
                if(mode.equals("running")) button("暂停",ui.blue,()->{
                    controls("pausing");
                    status("正在暂停…");
                    link.send(PAUSE,new Bundle());
                });
                button("停止",ui.danger,this::stop);
            }
        }
    }

    private void scope() {
        if(files==null || link!=null) return;
        List<String> choices=new ArrayList<>(Collections.singletonList("项目入口 · code.lua"));
        if(!project.file.equals("code.lua")) choices.add("仅当前文件 · "+project.file);
        if(project.selection!=null) choices.add("仅调试选区 · 独立执行");
        new SheetBuilder(this).setTitle("选择启动范围").setItems(choices.toArray(new String[0]),(d,i)->{
            selection=choices.get(i).startsWith("仅调试选区");
            entry=i==0?"code.lua":project.file;
            valid.clear();
            selected=execution=null;
            exception=false;
            inspector.clear(false);
            showFile(entry,0);
            status("已选择 · "+choices.get(i));
        }).show();
    }
    private void settings() {
        if(files==null) return;
        String[] choices=link==null ? new String[]{"切换源码","按行号添加或移除断点","调试范围","文件访问","清除全部断点"} :
                new String[]{"切换源码","按行号添加或移除断点","停止并重新调试"};
        new SheetBuilder(this).setTitle("调试设置 · "+(selection?"选区":entry))
                .setItems(choices,(d,i)->{
                    switch(i) {
                        case 0 -> chooseFile();
                        case 1 -> askLine();
                        case 2 -> { if(link==null) scope(); else {stop();start(false);} }
                        case 3 -> folders.show();
                        case 4 -> {points.clear();markers();inspector.pointsChanged();}
                    }
                }).show();
    }
    private void chooseFile() {
        if(files==null) return;
        String[] names=files.keySet().toArray(new String[0]);
        new SheetBuilder(this).setTitle("源码快照").setItems(names,(d,i)->showFile(names[i],0)).show();
    }
    private void showFile(String file,int line) {
        if(!files.containsKey(file)) return;
        if(!file.equals(shown)) {
            shown=file;
            source.setText(files.get(file));
            filename.setText(file+(files.size()>1?"  ▾":""));
        }
        markers();
        if(line>0) source.post(()->{
            if(!isDestroyed() && file.equals(shown) && line<=source.getLineCount())
                source.ensurePositionVisible(line-1,0,false);
        });
    }
    void showLocation(DebugVm.Location location,boolean current) {
        if(current) execution=location;
        selected=location;
        showFile(location.file(),location.line());
    }
    private int at(DebugVm.Location loc) { return loc!=null && loc.file().equals(shown) ? loc.line() : 0; }
    private void markers() {
        source.markers(points.getOrDefault(shown,Collections.emptySet()),valid.get(shown),
                at(execution),at(selected),exception);
    }
    private void askLine() {
        if(shown==null) return;
        EditText input=new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("行号 1–"+source.getLineCount());
        new SheetBuilder(this).setTitle(shown).setView(input).setPositiveButton("切换断点",(d,i)->{
            try {
                int line=Integer.parseInt(input.getText().toString());
                if(line>0 && line<=source.getLineCount()) { toggle(line);showFile(shown,line);return; }
            } catch(NumberFormatException ignored) {}
            notice("行号无效");
        }).setNegativeButton("取消",null).show();
    }
    private void toggle(int line) {
        if(shown==null) return;
        Set<Integer> lines=points.computeIfAbsent(shown,key->new TreeSet<>());
        boolean enabled=lines.add(line);
        if(!enabled) lines.remove(line);
        if(link!=null) {
            Bundle update=new Bundle();
            update.putString("file",shown);
            update.putInt("line",line);
            update.putBoolean("on",enabled);
            link.send(BREAK,update);
        }
        if(enabled && valid.containsKey(shown) && !valid.get(shown).get(line)) notice("该行没有可执行指令");
        markers();
        inspector.pointsChanged();
    }
    void showPoints(LinearLayout body) {
        body.addView(ui.button("＋ 按行号设置断点",ui.blue,this::askLine));
        for(String file:points.keySet()) for(int line:points.get(file)) {
            boolean invalid=valid.containsKey(file)&&!valid.get(file).get(line);
            LinearLayout row=ui.row();
            ui.weighted(row,ui.button((invalid?"未绑定  ":"●  ")+file+" · "+line,invalid?ui.muted:ui.ink,
                    ()->showFile(file,line)));
            row.addView(ui.button("移除",ui.danger,()->{showFile(file,line);toggle(line);}));
            body.addView(row,MATCH,ui.dp(46));
        }
    }
    private void start(boolean fromFirst) {
        if(files==null || link!=null) return;
        sequence=0;
        selected=execution=null;
        exception=false;
        valid.clear();
        markers();
        inspector.clear(true);
        Map<String,String> snapshot=new LinkedHashMap<>(files);
        if(selection) snapshot.put(entry,project.selection);
        Bundle breaks=new Bundle();
        for(String path:points.keySet()) breaks.putIntArray(path,points.get(path).stream().mapToInt(Integer::intValue).toArray());
        status("正在启动 · "+entry);
        link=new DebugLink(this,snapshot,entry,breaks,fromFirst,this::event);
        controls("starting");
        inspector.log("内置 GGLua · GG 模拟 · "+entry+(selection?"（选区）":"")+"\n");
        link.bind();
    }
    void action(Bundle cmd) {
        if(link!=null && mode.equals("paused") && sequence==cmd.getInt("seq")) link.send(ACTION,cmd);
    }
    private void resume(DebugVm.Step step) {
        Bundle cmd=new Bundle();
        cmd.putString("op","resume");cmd.putString("step",step.name());cmd.putInt("seq",sequence);
        action(cmd);
        selected=execution=null;
        markers();
        inspector.clear(false);
        controls("running");
        status("运行中 · "+entry);
    }
    private void event(int type,Bundle b) {
        String text=b.getString("text","");
        switch(type) {
            case LOG -> inspector.log(text);
            case BOUND -> {
                if(b.containsKey("lines")) valid.put(text,BitSet.valueOf(b.getByteArray("lines")));
                if(text.equals(entry)) {
                    controls("running");
                    status("运行中 · "+entry);
                }
                markers();
                inspector.pointsChanged();
            }
            case HALT -> {
                sequence=b.getInt("seq");
                inspector.halt(b,false);
                controls("paused");
                status(text+" · "+execution.file()+"  第 "+execution.line()+" 行");
            }
            case ERROR -> {exception=true;inspector.halt(b,true);}
            case VALUES -> inspector.page(b);
            case REQUEST -> interact(b);
            case NOTICE -> {inspector.notice();notice(text);}
            case DONE -> {
                link=null;
                closePrompts();
                if(!exception && execution!=null) {
                    selected=execution=null;
                    markers();
                    inspector.clear(false);
                }
                controls("done");
                status(text+(exception?" · 现场只读":""));
                inspector.log("\n"+text+"\n");
            }
        }
    }
    private void interact(Bundle data) {
        DebugLink owner=link;
        Consumer<Bundle> reply=b->{
            if (link!=owner) return;
            b.putInt("request",data.getInt("request"));
            owner.send(ANSWER,b);
            if(b.containsKey("fd") && !"r".equals(data.getString("mode")))
                inspector.log("已打开真实文件写入 · "+data.getString("text")+"\n");
            status("运行中 · "+entry);
        };
        if ("file".equals(data.getString("kind"))) folders.request(data,reply,this::stop);
        else {
            status("等待脚本输入");
            interaction=DebugPrompts.open(this,ui,data,reply);
        }
    }
    private void closePrompts() {
        if(interaction!=null) interaction.dismiss();
        interaction=null;
        folders.cancel();
    }
    void status(String msg) {
        state.setText(msg);
        state.setTextColor(exception?ui.danger:"paused".equals(mode)?0xff087752:ui.ink);
    }
    void notice(String msg) {Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();}
    void stop() {
        if(link==null) return;
        closePrompts();
        link.close();
        link=null;
        selected=execution=null;
        markers();
        inspector.clear(false);
        inspector.log("\n已停止\n");
        controls("done");
        status("已停止");
    }
    private void leave() {
        if(link==null) {finish();return;}
        new SheetBuilder(this).setTitle("停止调试并返回编辑？")
                .setMessage("未保存的源码会保留。已确认的文件写入不会撤销。")
                .setNegativeButton("继续调试",null).setPositiveButton("停止并返回",(d,i)->{stop();finish();}).show();
    }
    @Override protected void onDestroy() {
        if(project!=null) {
            if (link!=null) link.close();
            closePrompts();
            folders.close();
            source.release();
            project.release();
        }
        super.onDestroy();
    }
}
