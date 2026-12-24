package mituran.gglua.tool.cppstudio;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small programmatic UI vocabulary shared by the C++ studio screens. */
final class CppUi {
    static final int BG = Color.rgb(245, 247, 251);
    static final int CARD = Color.rgb(255, 255, 255);
    static final int INK = Color.rgb(19, 32, 51);
    static final int MUTED = Color.rgb(100, 116, 139);
    static final int ACCENT = Color.rgb(7, 63, 253);
    static final int LINE = Color.rgb(222, 228, 238);
    static final int OK = Color.rgb(15, 118, 110);
    static final int WARN = Color.rgb(180, 83, 9);
    static final int ERROR = Color.rgb(185, 28, 28);
    static final int SOFT = Color.rgb(238, 243, 255);

    private CppUi() {}

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(int fill, float radius, int stroke, float strokeWidth) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeWidth > 0) d.setStroke(Math.round(strokeWidth), stroke);
        return d;
    }

    static TextView text(Context context, String value, float size, int color, boolean bold) {
        TextView v = new TextView(context);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(0, 1.12f);
        return v;
    }

    static Button button(Context context, String label, boolean primary) {
        Button b = new Button(context);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? Color.WHITE : ACCENT);
        b.setMinHeight(dp(context, 42));
        b.setMinimumHeight(dp(context, 42));
        b.setPadding(dp(context, 10), 0, dp(context, 10), 0);
        b.setBackground(rounded(primary ? ACCENT : SOFT, dp(context, 12),
                primary ? 0 : Color.rgb(206, 218, 255), 1));
        if (!primary) b.setStateListAnimator(null);
        else b.setStateListAnimator(null);
        return b;
    }

    static LinearLayout card(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14));
        card.setBackground(rounded(CARD, dp(context, 18), LINE, 1));
        card.setElevation(dp(context, 1));
        return card;
    }

    static LinearLayout.LayoutParams marginParams(int width, int height, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, height);
        p.setMargins(left, top, right, bottom);
        return p;
    }

    static LinearLayout row(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    static View divider(Context context) {
        View v = new View(context);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1)));
        return v;
    }

    static GradientDrawable chip(Context context, int color) {
        int fill = Color.rgb(240, 244, 249);
        if (color == OK) fill = Color.rgb(222, 247, 240);
        else if (color == WARN) fill = Color.rgb(254, 243, 199);
        else if (color == ERROR) fill = Color.rgb(254, 226, 226);
        else if (color == ACCENT) fill = SOFT;
        return rounded(fill, dp(context, 20), 0, 0);
    }
}
