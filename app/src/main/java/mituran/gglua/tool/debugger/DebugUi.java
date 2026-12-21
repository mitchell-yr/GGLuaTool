package mituran.gglua.tool.debugger;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import mituran.gglua.tool.R;

/** Small view factory shared by the source toolbar and the inspector. */
final class DebugUi {
    final Context context;
    final int ink, blue, muted, danger, wash, hairline;
    static final int WRAP=ViewGroup.LayoutParams.WRAP_CONTENT, MATCH=ViewGroup.LayoutParams.MATCH_PARENT;
    DebugUi(Context context) {
        this.context=context;
        ink=context.getColor(R.color.ink);
        blue=context.getColor(R.color.accent_blue);
        muted=context.getColor(R.color.muted);
        danger=context.getColor(R.color.bp_danger);
        wash=context.getColor(R.color.blue_wash);
        hairline=context.getColor(R.color.hairline);
    }
    int dp(int v) {return Math.round(v*context.getResources().getDisplayMetrics().density);}
    LinearLayout row() {
        LinearLayout box=new LinearLayout(context);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }
    LinearLayout column() {
        LinearLayout box=new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }
    TextView label(String title,int sp,int color) {
        TextView text=new TextView(context);
        text.setText(title);
        text.setTextSize(sp);
        text.setTextColor(color);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }
    TextView button(String title,int color,Runnable click) {
        TextView b=label(title,14,color);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(6),0,dp(6),0);
        b.setMinHeight(dp(42));
        b.setBackgroundResource(android.R.drawable.list_selector_background);
        b.setOnClickListener(v->click.run());
        return b;
    }
    void weighted(LinearLayout parent, View child) {
        boolean horizontal=parent.getOrientation()==LinearLayout.HORIZONTAL;
        parent.addView(child,new LinearLayout.LayoutParams(horizontal ? 0 : MATCH,horizontal ? MATCH : 0,1));
    }
    GradientDrawable rounded(int color,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    void rule(LinearLayout parent) {
        View line=new View(context);
        line.setBackgroundColor(hairline);
        parent.addView(line,MATCH,1);
    }
}
