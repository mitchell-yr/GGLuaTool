package mituran.gglua.tool.tutorial;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.commonmark.node.Document;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.noties.markwon.Markwon;
import mituran.gglua.tool.R;

/** A native Markdown document with opt-in, top-level Lua practice blocks. */
public final class MarkdownPreview extends LinearLayout {
    private final List<TextView> searchable = new ArrayList<>();
    private final List<PracticeRunner> runners = new ArrayList<>();
    private List<PracticeRunner.Draft> drafts;

    // Keep edits across chapter switches and rotation, without putting scripts in the saved-state Bundle.
    public static final class Drafts extends ViewModel {
        final Map<String, List<PracticeRunner.Draft>> documents = new HashMap<>();
    }

    public MarkdownPreview(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        setSaveFromParentEnabled(false);
    }

    private static boolean isRunner(Node node) {
        if (!(node instanceof FencedCodeBlock block)) return false;
        String info = block.getInfo();
        return "lua runner".equalsIgnoreCase(info) || "runner".equalsIgnoreCase(info)
                || "运行器".equals(info);
    }

    public static boolean hasRunner(Node document) {
        for (Node node = document.getFirstChild(); node != null; node = node.getNext()) {
            if (isRunner(node)) return true;
        }
        return false;
    }

    public void render(AppCompatActivity host, Markwon markdown, Node document, String key) {
        stop();
        removeAllViews();
        searchable.clear();
        runners.clear();
        drafts = new ViewModelProvider(host).get(Drafts.class).documents
                .computeIfAbsent(key, ignored -> new ArrayList<>());

        // Parse once so references, nested fences and literal backticks retain CommonMark semantics.
        Document section = new Document();
        while (document.getFirstChild() != null) {
            Node node = document.getFirstChild();
            if (isRunner(node)) {
                addSection(markdown, section);
                section = new Document();
                String code = ((FencedCodeBlock) node).getLiteral();
                addRunner(code.endsWith("\n") ? code.substring(0, code.length() - 1) : code);
                node.unlink();
            } else {
                section.appendChild(node);
            }
        }
        addSection(markdown, section);
        if (runners.isEmpty() && !drafts.isEmpty()) practice();
    }

    private void addSection(Markwon markdown, Document section) {
        if (section.getFirstChild() == null) return;
        TextView text = (TextView) LayoutInflater.from(getContext())
                .inflate(R.layout.markdown_text, this, false);
        if (!searchable.isEmpty()) text.setId(NO_ID);
        addView(text);
        markdown.setParsedMarkdown(text, markdown.render(section));
        searchable.add(text);
    }

    private void addRunner(String example) {
        int index = runners.size();
        if (index == drafts.size()) drafts.add(new PracticeRunner.Draft(example));
        PracticeRunner runner = new PracticeRunner(this, drafts.get(index));
        runners.add(runner);
        searchable.add(runner.editor);
    }

    View practice() {
        if (runners.isEmpty()) addRunner("local name = 'Lua'\nprint('你好，' .. name .. '！')");
        return runners.get(0).panel;
    }

    List<TextView> searchableText() {
        return searchable;
    }

    void stop() {
        for (PracticeRunner runner : runners) runner.stop();
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }
}
