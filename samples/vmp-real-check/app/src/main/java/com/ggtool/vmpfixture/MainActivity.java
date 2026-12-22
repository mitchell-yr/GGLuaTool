package com.ggtool.vmpfixture;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * Tiny live memory target for a real-device ggtool Local VM check.
 * No third-party libraries: the whole UI is built with platform classes.
 */
public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(9, 14, 24);
    private static final int CARD = Color.rgb(18, 28, 43);
    private static final int BORDER = Color.rgb(39, 55, 77);
    private static final int TEXT = Color.rgb(232, 240, 250);
    private static final int MUTED = Color.rgb(148, 163, 184);
    private static final int ACCENT = Color.rgb(255, 180, 84);
    private static final int GREEN = Color.rgb(110, 231, 183);
    private static final int SLATE = Color.rgb(203, 213, 225);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView[] targetRows = new TextView[NativeFixture.COUNT];
    private final TextView[] shadowRows = new TextView[NativeFixture.COUNT];
    private TextView status;
    private TextView address;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        setContentView(buildContent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
        handler.removeCallbacks(refresh);
        handler.postDelayed(refresh, 250);
        Log.i(NativeFixture.TAG, "ACTIVITY " + NativeFixture.snapshot());
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private View buildContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(30), dp(24), dp(30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(text("GGTOOL  /  LOCAL VM HARDENING", 12, ACCENT, true));
        root.addView(spacer(10));
        root.addView(text("VMP 靶场", 34, TEXT, true));
        root.addView(spacer(6));
        root.addView(text("同一组粗桶范围，只有 target 精确符合搜索模式。", 15, MUTED, false));
        root.addView(spacer(22));

        root.addView(sectionCard("目标序列  target[0..5]", "精确匹配 · 预期仅改写 T0", ACCENT, targetRows));
        root.addView(spacer(14));
        root.addView(sectionCard("同桶对照  shadow[0..5]", "粗搜索会命中 · 精确筛选必须排除", SLATE, shadowRows));
        root.addView(spacer(18));

        status = text("", 17, MUTED, true);
        status.setPadding(dp(16), dp(14), dp(16), dp(14));
        status.setBackground(rounded(CARD, ACCENT, 0));
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(spacer(16));
        address = text("", 12, MUTED, false);
        address.setTypeface(Typeface.MONOSPACE);
        address.setTextIsSelectable(true);
        root.addView(address);
        root.addView(spacer(10));
        root.addView(text("验证脚本只应写入 RAM。RESET 广播可把两组值恢复为初始状态。", 12, MUTED, false));
        return scroll;
    }

    private View sectionCard(String title, String note, int accent, TextView[] rows) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(17), dp(18), dp(14));
        card.setBackground(rounded(CARD, BORDER, 0));

        card.addView(text(title, 17, accent, true));
        card.addView(spacer(3));
        card.addView(text(note, 12, MUTED, false));
        card.addView(spacer(13));

        for (int i = 0; i < rows.length; i++) {
            TextView row = text("", 16, TEXT, true);
            row.setTypeface(Typeface.MONOSPACE);
            row.setPadding(0, dp(6), 0, dp(6));
            rows[i] = row;
            card.addView(row);
        }
        return card;
    }

    private void render() {
        for (int i = 0; i < NativeFixture.COUNT; i++) {
            targetRows[i].setText(rowText('T', i, NativeFixture.read(i)));
            shadowRows[i].setText(rowText('S', i, NativeFixture.read(NativeFixture.COUNT + i)));
        }
        int first = NativeFixture.read(0);
        boolean changed = first == NativeFixture.AFTER_VALUE;
        status.setText(changed
                ? "●  命中成功：T0 已变为 " + NativeFixture.AFTER_VALUE + "  (0x00C0FFEE)"
                : "○  初始状态：T0 等待被脚本改写为 " + NativeFixture.AFTER_VALUE);
        status.setTextColor(changed ? GREEN : ACCENT);
        status.setBackground(rounded(CARD, changed ? GREEN : ACCENT, 0));
        address.setText(String.format(Locale.US,
                "target  @ 0x%X\nshadow  @ 0x%X\n刷新间隔 250 ms · 原生 .data 数组",
                NativeFixture.targetAddress(), NativeFixture.shadowAddress()));
    }

    private static String rowText(char prefix, int index, int value) {
        long unsigned = Integer.toUnsignedLong(value);
        return String.format(Locale.US, "%c%d   %10d   0x%08X", prefix, index, unsigned, unsigned);
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setLineSpacing(0f, 1.14f);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private View spacer(int heightDp) {
        View view = new View(this);
        view.setLayoutParams(new LinearLayout.LayoutParams(1, dp(heightDp)));
        return view;
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(Math.max(dp(16), dp(radiusDp)));
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
