package mituran.gglua.tool;

import android.app.Dialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.editor.LuaStructure;

/** Navigation never writes markers into the editor buffer, history or exported code. */
final class LuaNavigation {
    private final CodeEditorLua activity;
    private Dialog foldDialog;

    void close() {
        if (foldDialog != null) foldDialog.dismiss();
    }
    private final CodeEditor editor;
    private final LuaDiagnostics diagnostics;

    LuaNavigation(CodeEditorLua activity, CodeEditor editor, LuaDiagnostics diagnostics) {
        this.activity = activity;
        this.editor = editor;
        this.diagnostics = diagnostics;
    }

    private int line(int offset) {
        return editor.getText().getIndexer().getCharPosition(offset).line;
    }

    void outline() {
        LuaStructure model = new LuaStructure(editor.getText().toString());
        List<Integer> targets = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        for (LuaStructure.Block block : model.blocks) {
            if (!block.name.startsWith("function ")) continue;
            int target = line(block.start) + 1;
            targets.add(target);
            String name = block.name.substring(9);
            titles.add((name.isEmpty() ? "匿名函数" : name) + "   ·   第 " + target + " 行");
        }
        if (targets.isEmpty()) {
            Toast.makeText(activity, "当前脚本没有函数", Toast.LENGTH_SHORT).show();
            return;
        }
        new SheetBuilder(activity).setTitle("函数大纲").setItems(titles.toArray(new String[0]),
                (dialog, index) -> diagnostics.jump(targets.get(index))).setNegativeButton("返回", null).show();
    }

    private static boolean namePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    void definition() {
        String text = editor.getText().toString();
        int start = editor.getCursor().getLeft(), end = start;
        while (start > 0 && namePart(text.charAt(start - 1))) start--;
        while (end < text.length() && namePart(text.charAt(end))) end++;
        while (start > 1 && (text.charAt(start - 1) == '.' || text.charAt(start - 1) == ':')
                && namePart(text.charAt(start - 2))) {
            start--;
            while (start > 0 && namePart(text.charAt(start - 1))) start--;
        }
        String name = text.substring(start, end);
        int offset = name.isEmpty() ? -1 : new LuaStructure(text.substring(0, end)).definition(name);
        if (offset < 0) {
            Toast.makeText(activity, "未找到当前作用域中的定义", Toast.LENGTH_SHORT).show();
            return;
        }
        var pos = editor.getText().getIndexer().getCharPosition(offset);
        editor.setSelection(pos.line, pos.column);
        editor.ensureSelectionVisible();
    }

    void folds() {
        LuaStructure model = new LuaStructure(editor.getText().toString());
        Map<Integer, Integer> ends = new HashMap<>();
        for (LuaStructure.Block block : model.blocks) {
            if (block.end < 0) continue;
            int start = line(block.start), end = line(block.end);
            if (end > start) ends.merge(start, end, Math::max);
        }
        if (ends.isEmpty()) {
            Toast.makeText(activity, "没有可折叠的多行代码块", Toast.LENGTH_SHORT).show();
            return;
        }
        new FoldList(ends).show();
    }

    private final class FoldList extends BaseAdapter {
        final Map<Integer, Integer> ends;
        final Set<Integer> collapsed = new HashSet<>();
        final List<Integer> visible = new ArrayList<>();
        final Dialog dialog = new Dialog(activity, R.style.BlueprintDialog);
        final ListView rows = new ListView(activity);
        final int dp = Math.round(activity.getResources().getDisplayMetrics().density);

        FoldList(Map<Integer, Integer> ends) {
            this.ends = ends;
            collapsed.addAll(ends.keySet());
        }

        void show() {
            foldDialog = dialog;
            LinearLayout panel = new LinearLayout(activity);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackgroundResource(R.drawable.bp_sheet);
            panel.setPadding(12 * dp, 10 * dp, 12 * dp, 8 * dp);
            LinearLayout header = new LinearLayout(activity);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(activity);
            title.setText("折叠浏览");
            title.setTextColor(activity.getColor(R.color.ink));
            title.setTextSize(17);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            Button all = new Button(activity, null, androidx.appcompat.R.attr.borderlessButtonStyle);
            all.setText("全部展开");
            all.setTextColor(activity.getColor(R.color.accent_blue));
            all.setOnClickListener(v -> {
                if (collapsed.isEmpty()) collapsed.addAll(ends.keySet());
                else collapsed.clear();
                all.setText(collapsed.isEmpty() ? "全部折叠" : "全部展开");
                rebuild();
            });
            header.addView(all);
            panel.addView(header);
            rows.setAdapter(this);
            rows.setDividerHeight(0);
            panel.addView(rows, -1, (int) (activity.getResources().getDisplayMetrics().heightPixels * .56f));
            TextView note = new TextView(activity);
            note.setText("点箭头展开或折叠，点代码回到对应行");
            note.setTextColor(activity.getColor(R.color.muted));
            note.setPadding(0, 8 * dp, 0, 8 * dp);
            panel.addView(note);
            rebuild();
            dialog.setContentView(panel);
            dialog.show();
            SheetBuilder.position(dialog, false);
        }

        void rebuild() {
            visible.clear();
            for (int i = 0; i < editor.getLineCount(); i++) {
                visible.add(i);
                if (collapsed.contains(i)) i = ends.get(i);
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return visible.size(); }
        @Override public Integer getItem(int i) { return visible.get(i); }
        @Override public long getItemId(int i) { return visible.get(i); }

        @Override public View getView(int pos, View recycled, ViewGroup parent) {
            int number = visible.get(pos);
            LinearLayout row = (LinearLayout) recycled;
            if (row == null) {
                row = new LinearLayout(activity);
                row.addView(new TextView(activity), 42 * dp, 38 * dp);
                row.addView(new TextView(activity), new LinearLayout.LayoutParams(0, 38 * dp, 1));
            }
            TextView toggle = (TextView) row.getChildAt(0), code = (TextView) row.getChildAt(1);
            toggle.setGravity(Gravity.CENTER);
            toggle.setTextColor(activity.getColor(R.color.accent_blue));
            toggle.setTextSize(18);
            boolean closed = collapsed.contains(number);
            toggle.setText(!ends.containsKey(number) ? "" : closed ? "▸" : "▾");
            toggle.setContentDescription(!ends.containsKey(number) ? null :
                    (closed ? "展开第 " : "折叠第 ") + (number + 1) + " 行");
            toggle.setOnClickListener(!ends.containsKey(number) ? null : v -> {
                int y = ((View) v.getParent()).getTop();
                if (!collapsed.remove(number)) collapsed.add(number);
                rebuild();
                rows.setSelectionFromTop(pos, y);
            });
            code.setTypeface(Typeface.MONOSPACE);
            code.setTextSize(13);
            code.setGravity(Gravity.CENTER_VERTICAL);
            code.setSingleLine();
            code.setEllipsize(android.text.TextUtils.TruncateAt.END);
            code.setTextColor(activity.getColor(closed ? R.color.accent_blue : R.color.ink));
            String range = closed ? "–" + (ends.get(number) + 1) : "";
            code.setText((number + 1) + range + "  " + editor.getText().getLineString(number));
            code.setOnClickListener(v -> {
                dialog.dismiss();
                diagnostics.jump(number + 1);
            });
            return row;
        }
    }
}
