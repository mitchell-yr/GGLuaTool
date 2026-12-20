package mituran.gglua.tool;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/** Scale-independent artwork shared by the workspace and section headers. */
public final class BlueprintView extends View {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path layer = new Path();
    private final Path wire = new Path();

    public BlueprintView(Context context, AttributeSet attrs) {
        super(context, attrs);
        layer.moveTo(0,-38);
        layer.lineTo(77,0);
        layer.lineTo(0,38);
        layer.lineTo(-77,0);
        layer.close();
        pen.setTypeface(Typeface.MONOSPACE);
        pen.setTextAlign(Paint.Align.CENTER);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float d = getResources().getDisplayMetrics().density;
        float width = getWidth()/d, height = getHeight()/d;
        c.scale(d,d);
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(0xffc5d8ff);
        for (float x=7;x<width;x+=12) for (float y=6;y<height;y+=12)
            c.drawCircle(x,y,.85f,pen);
        int blue = getContext().getColor(R.color.accent_blue);
        pen.setColor(blue);
        pen.setStrokeWidth(1);
        if (height < 86) {
            c.translate(width*.5f,height*.5f);
            c.drawLine(-28,10,-10,-8,pen);
            c.drawLine(-10,-8,26,-8,pen);
            c.drawCircle(-28,10,2.6f,pen);
            c.drawCircle(26,-8,2.6f,pen);
            return;
        }
        c.translate(width*.6f,height*.34f);
        float scale = Math.min(height/146,width/360);
        c.scale(scale,scale);
        wire.reset();
        wire.moveTo(-width/scale,24);
        wire.rLineTo(width/scale-190,0);
        wire.rLineTo(38,38);
        wire.lineTo(-30,62);
        wire.moveTo(65,40);
        wire.lineTo(104,40);
        wire.lineTo(125,19);
        wire.lineTo(width/scale,19);
        pen.setStyle(Paint.Style.STROKE);
        c.drawPath(wire,pen);
        pen.setStyle(Paint.Style.FILL);
        c.drawCircle(-190,24,3,pen);
        c.drawCircle(-110,62,3,pen);
        c.drawCircle(104,40,3,pen);
        c.drawLine(-118,-4,-106,-4,pen);
        c.drawLine(-112,-10,-112,2,pen);
        for (int i=2;i>=0;i--) {
            c.save();
            c.translate(0,i*25);
            pen.setStyle(Paint.Style.FILL);
            pen.setColor(i==1 ? 0xffdae8ff : 0xffeff5ff);
            c.drawPath(layer,pen);
            pen.setColor(blue);
            pen.setStyle(Paint.Style.STROKE);
            c.drawPath(layer,pen);
            if (i==2) {
                c.clipPath(layer);
                for (int x=-160;x<160;x+=9) c.drawLine(x,-40,x-160,40,pen);
            }
            c.restore();
        }
        pen.setStyle(Paint.Style.FILL);
        pen.setTextSize(34);
        pen.setFakeBoldText(true);
        c.drawText("</>",0,11,pen);
    }
}
