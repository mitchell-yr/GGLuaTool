package mituran.gglua.tool.tutorial;

import android.os.Bundle;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import io.noties.markwon.Markwon;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import mituran.gglua.tool.DraggableScrollBar;
import mituran.gglua.tool.R;

/** Shared directory, reader and search UI for the four offline manuals. */
final class TutorialReader {
    private final AppCompatActivity host;
    private final List<TutorialChapter> chapters;
    private final Markwon markdown;
    private final View directory, body, findBar, previous, next;
    private final TextView text, counter;
    private final EditText query, find;
    private final Toolbar toolbar;
    private final ScrollView scroll;
    private final ArrayList<Integer> hits = new ArrayList<>();
    private CharSequence rendered;
    private int current, selected;

    TutorialReader(AppCompatActivity host, String title, List<TutorialChapter> chapters,
                   Markwon markdown) {
        this.host = host;
        this.chapters = chapters;
        this.markdown = markdown;
        directory = host.findViewById(R.id.nav_view);
        body = host.findViewById(R.id.reader_body);
        text = host.findViewById(R.id.content_text);
        scroll = host.findViewById(R.id.scroll_view);
        DraggableScrollBar thumb = host.findViewById(R.id.draggable_scrollbar);
        scroll.post(() -> thumb.attachToScrollView(scroll));
        toolbar = host.findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(R.drawable.bp_arrowleft);
        toolbar.setNavigationContentDescription("章节目录");
        toolbar.setNavigationOnClickListener(v -> showIndex());
        findBar = host.findViewById(R.id.search_bar);
        find = host.findViewById(R.id.search_input);
        toolbar.inflateMenu(R.menu.menu_tutorial);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_search) {
                findBar.setVisibility(View.VISIBLE);
                find.requestFocus();
                find.post(() -> host.getSystemService(InputMethodManager.class).showSoftInput(find, 0));
            } else host.finish();
            return true;
        });
        query = host.findViewById(R.id.directory_query);
        counter = host.findViewById(R.id.search_counter);
        previous = host.findViewById(R.id.chapter_prev);
        next = host.findViewById(R.id.chapter_next);
        previous.setOnClickListener(v -> open(current - 1, ""));
        next.setOnClickListener(v -> open(current + 1, ""));
        host.findViewById(R.id.index_back).setOnClickListener(v -> host.finish());
        ((TextView) host.findViewById(R.id.index_title)).setText(title);
        TextView count = host.findViewById(R.id.chapter_total);
        RecyclerView list = host.findViewById(R.id.chapter_recycler);
        list.setLayoutManager(new LinearLayoutManager(host));
        TutorialChapterAdapter adapter = new TutorialChapterAdapter(chapters,
                i -> open(i, query.getText().toString().trim()));
        list.setAdapter(adapter);
        boolean shortManual = chapters.size() <= 2 && host.getResources().getConfiguration().screenHeightDp >= 620;
        View art = host.findViewById(R.id.tutorial_art);
        art.setVisibility(shortManual ? View.VISIBLE : View.GONE);
        count.setText(chapters.size() + " 章");
        watch(query, key -> {
            art.setVisibility(shortManual && key.isEmpty() ? View.VISIBLE : View.GONE);
            adapter.filter(key);
            count.setText(adapter.getItemCount() + " 章");
            host.findViewById(R.id.no_chapter).setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
            list.scrollToPosition(0);
        });
        watch(find, key -> { selected = 0; highlight(key); });
        host.findViewById(R.id.search_prev).setOnClickListener(v -> move(-1));
        host.findViewById(R.id.search_next).setOnClickListener(v -> move(1));
        host.findViewById(R.id.search_close).setOnClickListener(v -> hideFind());
        host.getOnBackPressedDispatcher().addCallback(host, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (body.getVisibility() != View.VISIBLE) host.finish();
                else if (findBar.getVisibility() == View.VISIBLE) hideFind();
                else showIndex();
            }
        });
        host.getSavedStateRegistry().registerSavedStateProvider("reader", () -> {
            Bundle b = new Bundle();
            if (body.isShown()) b.putInt("chapter", current);
            b.putBoolean("find", findBar.isShown());
            return b;
        });
        Bundle saved = host.getSavedStateRegistry().consumeRestoredStateForKey("reader");
        if (saved != null && saved.containsKey("chapter")) {
            open(saved.getInt("chapter"), "");
            if (saved.getBoolean("find")) findBar.setVisibility(View.VISIBLE);
        }
    }


    private interface Change { void run(String value); }
    private static void watch(EditText input, Change change) {
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { change.run(s.toString()); }
            public void afterTextChanged(Editable s) {}
        });
    }

    private void hideFind() {
        host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(body.getWindowToken(), 0);
        find.setText("");
        findBar.setVisibility(View.GONE);
    }

    private void showIndex() {
        hideFind();
        body.setVisibility(View.GONE);
        directory.setVisibility(View.VISIBLE);
    }

    private void open(int i, String keyword) {
        if (i < 0 || i >= chapters.size()) return;
        hideFind();
        current = i;
        directory.setVisibility(View.GONE);
        body.setVisibility(View.VISIBLE);
        toolbar.setTitle(chapters.get(i).getTitle());
        toolbar.setSubtitle("第 " + (i + 1) + " 章  /  共 " + chapters.size() + " 章");
        markdown.setMarkdown(text, chapters.get(i).getContent());
        rendered = text.getText();
        ((View) previous.getParent()).setVisibility(chapters.size() > 1 ? View.VISIBLE : View.GONE);
        previous.setEnabled(i > 0);
        next.setEnabled(i + 1 < chapters.size());
        previous.setAlpha(previous.isEnabled() ? 1 : .4f);
        next.setAlpha(next.isEnabled() ? 1 : .4f);
        scroll.scrollTo(0, 0);
        if (!keyword.isEmpty()) {
            findBar.setVisibility(View.VISIBLE);
            find.setText(keyword);
        }
    }

    private void move(int delta) {
        if (hits.isEmpty()) return;
        selected = (selected + delta + hits.size()) % hits.size();
        highlight(find.getText().toString());
    }

    private void highlight(String key) {
        if (rendered == null) return;
        hits.clear();
        counter.setText("");
        if (key.isEmpty()) { text.setText(rendered); return; }
        SpannableString highlighted = new SpannableString(rendered);
        Matcher match = Pattern.compile(Pattern.quote(key), Pattern.CASE_INSENSITIVE).matcher(rendered);
        while (match.find()) {
            int color = hits.size() == selected ? 0xff94baff : 0xffe1ebff;
            hits.add(match.start());
            highlighted.setSpan(new BackgroundColorSpan(color), match.start(), match.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        text.setText(highlighted);
        counter.setText(hits.isEmpty() ? "0/0" : (selected + 1) + "/" + hits.size());
        text.post(() -> {
            if (hits.isEmpty() || text.getLayout() == null) return;
            int line = text.getLayout().getLineForOffset(hits.get(selected));
            scroll.smoothScrollTo(0, Math.max(0, text.getLayout().getLineTop(line) - scroll.getHeight() / 3));
        });
    }
}
