package mituran.gglua.tool.editor;

import android.os.Bundle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.github.rosemoe.sora.lang.Language;
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager;
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException;
import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.completion.CompletionItemKind;
import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.lang.format.Formatter;
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandler;
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.Content;
import io.github.rosemoe.sora.text.ContentReference;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.SymbolPairMatch;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;

/** Keeps TextMate analysis while adding context-aware GG and Lua library completions. */
public final class LuaCompletionLanguage implements Language {

    private final TextMateLanguage delegate;

    public LuaCompletionLanguage(TextMateLanguage delegate) {
        if (delegate == null) throw new IllegalArgumentException("TextMate language is required");
        this.delegate = delegate;
        this.delegate.setCompleterKeywords(LuaCompletionCatalog.luaWords());
    }

    @Override
    public AnalyzeManager getAnalyzeManager() {
        return delegate.getAnalyzeManager();
    }

    @Override
    public int getInterruptionLevel() {
        return delegate.getInterruptionLevel();
    }

    @Override
    public void requireAutoComplete(ContentReference content, CharPosition position,
                                    CompletionPublisher publisher, Bundle extraArguments)
            throws CompletionCancelledException {
        String line = content.getLine(position.line);
        LuaCompletionCatalog.Query query = LuaCompletionCatalog.query(line, position.column);
        if (query == null) return;
        if (query.library.isEmpty()) {
            // TextMate does not always index local variable declarations.
            // Merge nearby Lua identifiers with its keyword list before publishing a single result.
            List<CompletionItem> items = delegate.getAutoCompleter().createCompletionItemList(
                    query.prefix, (prefix, names) -> collectNames(content, position, prefix, names, publisher));
            items.sort(Comparator.comparingInt(item -> rank(item, query.prefix)));
            publisher.addItems(items);
            publisher.updateList();
            return;
        }

        publisher.checkCancelled();
        List<LuaCompletionCatalog.Entry> matches = query.members();
        List<CompletionItem> items = new ArrayList<>(matches.size());
        for (LuaCompletionCatalog.Entry entry : matches) {
            LuaMemberCompletionItem item = new LuaMemberCompletionItem(entry);
            item.prefixLength = query.prefix.length();
            items.add(item);
        }
        publisher.setUpdateThreshold(0);
        publisher.addItems(items);
        publisher.updateList();
    }

    private static void collectNames(ContentReference content, CharPosition cursor, String prefix,
                                     List<String> output, CompletionPublisher publisher) {
        Set<String> matches = new LinkedHashSet<>();
        // Bound work on large scripts and skip very long lines of generated code.
        int remaining = 65536;
        int lines = content.getLineCount();
        int steps = Math.min(1001, lines * 2);
        for (int step = 0; step < steps && remaining > 0 && matches.size() < 64; step++) {
            int line = cursor.line + (step % 2 == 0 ? step / 2 : -(step + 1) / 2);
            if (line < 0 || line >= lines) continue;
            publisher.checkCancelled();
            int length = content.getColumnCount(line);
            if (length > 8192) {
                remaining -= 8192;
                continue;
            }
            remaining -= length + 1;
            LuaCompletionCatalog.scanLine(content.getLine(line),
                    line == cursor.line ? cursor.column : -1, prefix, matches);
        }
        output.addAll(matches);
    }

    private static int rank(CompletionItem item, String prefix) {
        String label = item.label.toString();
        if (label.equals(prefix)) return 0;
        if (!label.regionMatches(true, 0, prefix, 0, prefix.length())) return 4;
        LuaCompletionCatalog.Entry entry = LuaBuiltins.global(label);
        if (entry != null && entry.kind == LuaCompletionCatalog.Kind.KEYWORD) {
            return "if".equals(label) || "end".equals(label) ? 1 : 2;
        }
        return 3;
    }

    @Override
    public int getIndentAdvance(ContentReference content, int line, int column) {
        return delegate.getIndentAdvance(content, line, column);
    }

    @Override
    public boolean useTab() {
        return delegate.useTab();
    }

    @Override
    public Formatter getFormatter() {
        return delegate.getFormatter();
    }

    @Override
    public SymbolPairMatch getSymbolPairs() {
        return delegate.getSymbolPairs();
    }

    @Override
    public NewlineHandler[] getNewlineHandlers() {
        return delegate.getNewlineHandlers();
    }

    @Override
    public void destroy() {
        delegate.destroy();
    }

    public static void configureCompletion(CodeEditor editor) {
        // Sora already requests completion on insert, including dots. Its default 70 ms
        // cutoff hides the popup on fast input. Coalesce requests at the next frame instead.
        editor.getProps().cancelCompletionNs = 0L;
        editor.replaceComponent(EditorAutoCompletion.class, new LuaCompletionPopup(editor));
    }

    static final class LuaMemberCompletionItem extends CompletionItem {

        final LuaCompletionCatalog.Entry entry;

        private LuaMemberCompletionItem(LuaCompletionCatalog.Entry entry) {
            super(entry.label, entry.detail);
            this.entry = entry;
            this.kind = entry.callable ? CompletionItemKind.Function : CompletionItemKind.Constant;
            this.sortText = entry.callable ? "0_" + entry.label : "1_" + entry.label;
        }

        @Override
        public void performCompletion(CodeEditor editor, Content content, int line, int column) {
            int startColumn = Math.max(0, column - prefixLength);
            String insertion = entry.insertion;
            int cursorOffset = entry.cursorOffset;
            if (entry.callable && column < content.getColumnCount(line)
                    && content.getLine(line).charAt(column) == '(') {
                insertion = entry.label;
                cursorOffset = insertion.length();
            }
            content.replace(line, startColumn, line, column, insertion);
            editor.setSelection(line, startColumn + Math.min(cursorOffset, insertion.length()));
        }
    }
}
