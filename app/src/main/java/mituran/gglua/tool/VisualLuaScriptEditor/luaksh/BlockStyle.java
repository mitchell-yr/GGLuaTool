package mituran.gglua.tool.VisualLuaScriptEditor.luaksh;

import mituran.gglua.tool.SheetBuilder;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import mituran.gglua.tool.R;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.util.Arrays;

public enum BlockStyle {
    PUZZLE("A", "拼接积木", "用颜色区分语句，点白色槽编辑参数"),
    TREE("B", "缩进树", "每屏显示更多语句，点箭头折叠代码段");

    private static final String KEY = "block_style";
    final String id, title, description;
    BlockStyle(String id, String title, String description) {
        this.id = id;
        this.title = title;
        this.description = description;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("visual_lua_editor_settings", Context.MODE_PRIVATE);
    }

    static BlockStyle current(Context c) {
        String id = prefs(c).getString(KEY, "");
        for (BlockStyle s : values()) if (s.id.equals(id)) return s;
        return null;
    }

    public static LinearLayout setting(Activity a, Runnable refresh) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        float dp = a.getResources().getDisplayMetrics().density;
        row.setMinimumHeight(Math.round(54 * dp));
        TextView label = new TextView(a);
        label.setText("积木风格");
        label.setTextSize(16);
        label.setTextColor(a.getColor(R.color.ink));
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = new TextView(a);
        value.setTextSize(14);
        value.setTextColor(a.getColor(R.color.accent_blue));
        value.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.bp_chevronright, 0);
        value.setCompoundDrawablePadding(Math.round(6 * dp));
        row.addView(value);
        Runnable update = () -> {
            BlockStyle s = current(a);
            value.setText(s == null ? "首次使用时选择" : s.id + "  " + s.title);
        };
        update.run();
        row.setOnClickListener(v -> choose(a, false, () -> {
            update.run();
            if (refresh != null) refresh.run();
        }));
        return row;
    }

    static void choose(Activity a, boolean first, Runnable onPick) {
        LinearLayout options = new LinearLayout(a);
        options.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(options);
        AlertDialog dialog = new SheetBuilder(a)
                .setTitle("选择积木风格").setView(scroll)
                .setNegativeButton(first ? "返回" : "取消", (d, w) -> { if (first) a.finish(); })
                .setOnCancelListener(d -> { if (first) a.finish(); }).create();
        int pad = Math.round(20 * a.getResources().getDisplayMetrics().density);
        for (BlockStyle style : values()) {
            LinearLayout sample = new LinearLayout(a);
            sample.setOrientation(LinearLayout.VERTICAL);
            TextView title = new TextView(a);
            title.setText(style.id + "   " + style.title + (style == current(a) ? "   ✓" : ""));
            title.setTextSize(17);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setTextColor(0xff073ffd);
            title.setPadding(pad,pad,0,0);
            sample.addView(title);
            TextView note = new TextView(a);
            note.setText(style.description);
            note.setTextSize(13);
            note.setTextColor(0xff5f697c);
            note.setPadding(pad, pad/4, pad/2, pad/2);
            sample.addView(note);
            BlockRows demo = new BlockRows(Arrays.asList(
                    new CodeBlock(CodeBlockType.IF, "n > 0", 0),
                    new CodeBlock(CodeBlockType.PRINT, "n", 1),
                    new CodeBlock(CodeBlockType.END, "", 0)));
            for (int i : demo.visible) {
                BlockRowView row = new BlockRowView(a);
                row.bind(demo,i,style == TREE,null,null);
                sample.addView(row);
            }
            sample.setContentDescription(title.getText() + "，" + style.description);
            sample.setOnClickListener(v -> {
                prefs(a).edit().putString(KEY,style.id).apply();
                dialog.dismiss();
                onPick.run();
            });
            options.addView(sample);
        }
        TextView tip = new TextView(a);
        tip.setText("可随时在设置中切换，不影响项目代码。");
        tip.setPadding(pad,pad/2,pad,0);
        tip.setTextSize(13);
        options.addView(tip);
        dialog.show();
    }
}
