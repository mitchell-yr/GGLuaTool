package mituran.gglua.tool.debugger;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme;
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage;
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry;
import java.util.*;
import java.util.function.IntConsumer;

/** Keep the marker gutter pinned to Sora's actual rows when zooming or scrolling. */
public final class DebugSourceView extends CodeEditor {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private final Path arrow = new Path();
    private final IntConsumer toggle;
    IntConsumer edit;
    private int execution, selected, pressed;
    private boolean error;
    private float downX,downY;
    private Set<Integer> points=Collections.emptySet();
    private BitSet executable;

    DebugSourceView(Context context,IntConsumer toggle) {
        super(context);
        this.toggle=toggle;
        dp=getResources().getDisplayMetrics().density;
        setEditable(false);
        setWordwrap(false);
        setPinLineNumber(true);
        setLineNumberMarginLeft(28*dp);
        setLineSpacingExtra(7*dp);
        setDividerMargin(8*dp,10*dp);
        setDividerWidth(dp);
        setTypefaceText(Typeface.MONOSPACE);
        setTextSize(14);
        try {
            setColorScheme(TextMateColorScheme.create(ThemeRegistry.getInstance()));
            setEditorLanguage(TextMateLanguage.create("source.lua",false));
        } catch (Exception unavailable) {
            android.util.Log.w("GGLuaDebug","无法加载调试配色，使用纯文本",unavailable);
        }
        setHighlightCurrentLine(false);
        setContentDescription("调试源码，点击左侧行号切换断点");
    }
    void markers(Set<Integer> points, BitSet executable,int line,int selected,boolean error) {
        this.points=points;
        this.executable=executable;
        this.execution=line;
        this.selected=selected;
        this.error=error;
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getRowHeight()<=0) return;
        int last=Math.min(getLineCount(),getLastVisibleLine()+1);
        for(int n=getFirstVisibleLine()+1;n<=last;n++) {
            float top=getRowTop(n-1)-getOffsetY();
            float y=top+getRowHeight()/2f;
            if(n==execution || n==selected) {
                ink.setColor(n!=execution ? 0x24073ffd : error ? 0x25bf331e : 0x22119c70);
                canvas.drawRect(0,top,getWidth(),top+getRowHeight(),ink);
            }
            if (n==execution) {
                ink.setColor(error?0xffbf331e:0xff07815a);
                arrow.reset();
                arrow.moveTo(dp*17,y-dp*6);
                arrow.lineTo(dp*25,y);
                arrow.lineTo(dp*17,y+dp*6);
                arrow.close();
                canvas.drawPath(arrow,ink);
            }
            if(points.contains(n)) {
                boolean invalid=executable!=null && !executable.get(n);
                ink.setStyle(invalid ? Paint.Style.STROKE : Paint.Style.FILL);
                ink.setStrokeWidth(1.5f*dp);
                ink.setColor(invalid ? 0xff8993a3 : 0xffcf3928);
                canvas.drawCircle(9*dp,y,5*dp,ink);
                ink.setStyle(Paint.Style.FILL);
            }
        }
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN && e.getX()<measureTextRegionOffset()) {
            pressed=1+(int)((getOffsetY()+e.getY())/Math.max(1,getRowHeight()));
            downX=e.getX();
            downY=e.getY();
        }
        if(pressed>0) {
            if(e.getActionMasked()==MotionEvent.ACTION_UP) {
                if(pressed<=getLineCount() && Math.hypot(e.getX()-downX,e.getY()-downY)<8*dp)
                    if(edit!=null && e.getEventTime()-e.getDownTime()>=ViewConfiguration.getLongPressTimeout())
                        edit.accept(pressed);
                    else toggle.accept(pressed);
                pressed=0;
            }
            if(e.getActionMasked()==MotionEvent.ACTION_CANCEL) pressed=0;
            return true;
        }
        return super.onTouchEvent(e);
    }
}
