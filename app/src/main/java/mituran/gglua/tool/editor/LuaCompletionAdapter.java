package mituran.gglua.tool.editor;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;

import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.completion.CompletionItemKind;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import io.github.rosemoe.sora.widget.component.EditorCompletionAdapter;
import mituran.gglua.tool.R;

/** A compact list with a separate disclosure target so reading a signature never inserts it. */
final class LuaCompletionAdapter extends EditorCompletionAdapter {
    private final int rowHeight;
    private EditorAutoCompletion popup;
    private CompletionItem expanded;
    private int maxHeight;
    private int detailHeight;

    LuaCompletionAdapter(CodeEditor editor) {
        float density = editor.getResources().getDisplayMetrics().density;
        float scale = editor.getResources().getConfiguration().fontScale;
        rowHeight = (int) (density * Math.max(40, 28 * scale));
    }

    int fitHeight(int available) {
        // Avoid showing a fraction of the next row when space below the caret is tight.
        maxHeight = Math.max(0, available);
        return available >= rowHeight ? available / rowHeight * rowHeight : maxHeight;
    }

    @Override public int getItemHeight() {
        return rowHeight;
    }

    @Override public void attachValues(EditorAutoCompletion window, List<CompletionItem> items) {
        super.attachValues(window, items);
        popup = window;
        expanded = null;
    }

    @Override protected View getView(int position, View view, ViewGroup parent, boolean current) {
        if (view == null) {
            parent.setVerticalScrollBarEnabled(false);
            view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_lua_completion, parent, false);
            view.findViewById(R.id.completion_header).getLayoutParams().height = rowHeight;
            // Reading the expanded help must not trigger ListView's item click.
            view.findViewById(R.id.completion_signature).setClickable(true);
        }
        CompletionItem item = getItem(position);
        boolean dark = getColorScheme().isDark();
        LuaCompletionCatalog.Entry entry = item instanceof LuaCompletionLanguage.LuaMemberCompletionItem
                ? ((LuaCompletionLanguage.LuaMemberCompletionItem) item).entry
                : item.kind == CompletionItemKind.Keyword ? LuaBuiltins.global(item.label.toString()) : null;
        LuaCompletionCatalog.Kind type = entry == null ? null : entry.kind;
        boolean snippet = item instanceof io.github.rosemoe.sora.lang.completion.SimpleSnippetCompletionItem;
        boolean constant = type == LuaCompletionCatalog.Kind.CONSTANT;
        boolean keyword = type == LuaCompletionCatalog.Kind.KEYWORD;
        boolean open = expanded == item;
        int ink = dark ? 0xfff0f4ff : getContext().getColor(R.color.ink);
        int muted = dark ? 0xffbac5da : getContext().getColor(R.color.muted);
        int blue = dark ? 0xff99baff : getContext().getColor(R.color.accent_blue);
        int tint = constant ? (dark ? 0xff6be4cc : 0xff007560)
                : keyword ? (dark ? 0xffc4adff : 0xff7041c4) : blue;
        int wash = dark ? 0xff283752 : getContext().getColor(R.color.blue_wash);
        view.setBackgroundColor(current || open ? wash : Color.TRANSPARENT);

        TextView kind = view.findViewById(R.id.completion_kind);
        kind.setText(snippet ? "{}" : type == LuaCompletionCatalog.Kind.FUNCTION ? "ƒ"
                : type == LuaCompletionCatalog.Kind.MODULE ? "M" : constant ? "#" : keyword ? "K" : "a");
        kind.setTextColor(tint);
        GradientDrawable badge = new GradientDrawable();
        badge.setCornerRadius(6 * getContext().getResources().getDisplayMetrics().density);
        badge.setColor((tint & 0x00ffffff) | (dark ? 0x24000000 : 0x12000000));
        kind.setBackground(badge);

        TextView name = view.findViewById(R.id.completion_name);
        name.setText(item.label);
        name.setTextColor(current || open ? blue : ink);
        TextView summary = view.findViewById(R.id.completion_summary);
        summary.setTextColor(muted);
        LuaParameterPanel signature = view.findViewById(R.id.completion_signature);
        signature.setVisibility(open ? View.VISIBLE : View.GONE);
        ImageButton toggle = view.findViewById(R.id.completion_toggle);
        summary.setText(snippet ? "代码块" : entry != null ? entry.summary : "标识符");
        boolean hasSignature = entry != null && entry.signature != null;
        toggle.setVisibility(hasSignature ? View.VISIBLE : View.GONE);
        View header = view.findViewById(R.id.completion_header);
        header.setPaddingRelative(dp(12), 0, hasSignature ? 0 : dp(14), 0);
        header.setOnClickListener(v -> {
            if (position < getCount() && getItem(position) == item) popup.select(position);
        });
        if (hasSignature) {
            if (open) {
                signature.bind(entry.signature, dark, ink, muted, blue);
                signature.getLayoutParams().height = detailHeight;
            }
            toggle.setRotation(open ? 180 : 0);
            toggle.setColorFilter(open ? blue : muted);
            toggle.setContentDescription((open ? "收起参数 " : "查看参数 ") + item.label);
            toggle.setOnClickListener(v -> {
                if (!open) signature.bind(entry.signature, dark, ink, muted, blue);
                toggleSignature((ListView) parent, position, item, signature);
            });
        } else {
            toggle.setOnClickListener(null);
        }
        return view;
    }

    private int dp(int size) {
        return Math.round(size * getContext().getResources().getDisplayMetrics().density);
    }

    private void toggleSignature(ListView list, int position, CompletionItem item, LuaParameterPanel signature) {
        if (position >= getCount() || getItem(position) != item) return;
        expanded = expanded == item ? null : item;
        int height = rowHeight * getCount();
        if (expanded != null) {
            detailHeight = signature.fitHeight(list.getWidth(), Math.max(0, maxHeight - rowHeight));
            int wholeRows = Math.max(1, (maxHeight - detailHeight) / rowHeight);
            height = Math.min(height, wholeRows * rowHeight) + detailHeight;
        }
        popup.setSize(popup.getWidth(), Math.min(maxHeight, height));
        notifyDataSetChanged();
        if (expanded != null) {
            // ListView can restore its old first row when the popup resizes.
            list.post(() -> {
                if (expanded == item) list.setSelectionFromTop(position, 0);
            });
        }
    }
}
