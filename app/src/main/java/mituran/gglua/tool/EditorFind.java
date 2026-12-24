package mituran.gglua.tool;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import io.github.rosemoe.sora.event.PublishSearchResultEvent;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.EditorSearcher;

/** Inline find bar. File previews never expose replacement controls. */
public final class EditorFind {
    private final EditorSearcher searcher;
    private final EditText query, replacement;
    private final TextView count;
    private final View bar;
    private final OnBackPressedCallback back;
    private boolean pending;

    public static void show(AppCompatActivity host, CodeEditor editor, boolean editable) {
        View bar = host.findViewById(R.id.editor_find);
        EditorFind find = (EditorFind) bar.getTag();
        if (find == null) {
            find = new EditorFind(host, editor, bar, editable);
            bar.setTag(find);
        }
        bar.setVisibility(View.VISIBLE);
        find.back.setEnabled(true);
        find.query.requestFocus();
        find.query.selectAll();
        find.search();
        EditText input = find.query;
        input.post(() -> host.getSystemService(InputMethodManager.class).showSoftInput(input, 0));
    }

    private EditorFind(AppCompatActivity host, CodeEditor editor, View bar, boolean editable) {
        this.bar = bar;
        searcher = editor.getSearcher();
        query = bar.findViewById(R.id.find_value);
        replacement = bar.findViewById(R.id.replace_value);
        count = bar.findViewById(R.id.find_count);
        View toggle = bar.findViewById(R.id.toggle_replace);
        View row = bar.findViewById(R.id.replace_line);
        toggle.setVisibility(editable ? View.VISIBLE : View.GONE);
        toggle.setOnClickListener(v -> {
            boolean show = row.getVisibility() == View.GONE;
            row.setVisibility(show ? View.VISIBLE : View.GONE);
            v.setRotation(show ? 180 : 0);
            v.setContentDescription(show ? "收起替换" : "展开替换");
        });
        back = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                setEnabled(false);
                bar.setVisibility(View.GONE);
                searcher.stopSearch();
                host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(bar.getWindowToken(), 0);
                editor.requestFocus();
            }
        };
        host.getOnBackPressedDispatcher().addCallback(host, back);
        bar.findViewById(R.id.find_close).setOnClickListener(v -> back.handleOnBackPressed());
        bar.findViewById(R.id.find_up).setOnClickListener(v -> move(false));
        bar.findViewById(R.id.find_down).setOnClickListener(v -> move(true));
        query.setOnEditorActionListener((v, action, event) -> { move(true); return true; });
        query.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { search(); }
            public void afterTextChanged(Editable s) {}
        });
        editor.subscribeEvent(PublishSearchResultEvent.class, (event, receipt) -> bar.post(() -> {
            if (!bar.isShown() || !searcher.hasQuery()) return;
            pending = false;
            updateCount();
        }));
        if (!editable) return;
        bar.findViewById(R.id.replace_one).setOnClickListener(v -> {
            if (!ready()) return;
            if (!searcher.isMatchedPositionSelected()) searcher.gotoNext();
            if (searcher.isMatchedPositionSelected()) searcher.replaceCurrentMatch(replacement.getText().toString());
        });
        bar.findViewById(R.id.replace_all).setOnClickListener(v -> {
            if (!ready()) return;
            new SheetBuilder(host).setTitle("全部替换")
                    .setMessage("将替换当前文件中的 " + searcher.getMatchedPositionCount() + " 处匹配。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("全部替换", (dialog, which) -> {
                        if (ready()) searcher.replaceAll(replacement.getText().toString());
                    }).show();
        });
    }

    private void search() {
        String key = query.getText().toString();
        count.setText("");
        pending = !key.isEmpty();
        if (pending) searcher.search(key, new EditorSearcher.SearchOptions(EditorSearcher.SearchOptions.TYPE_NORMAL, false));
        else searcher.stopSearch();
    }

    private boolean ready() {
        return !pending && searcher.hasQuery() && searcher.getMatchedPositionCount() > 0;
    }

    private void move(boolean forward) {
        if (!ready()) return;
        if (forward) searcher.gotoNext();
        else searcher.gotoPrevious();
        updateCount();
    }

    private void updateCount() {
        count.setText((searcher.getCurrentMatchedPositionIndex() + 1) + "/" + searcher.getMatchedPositionCount());
    }
}
