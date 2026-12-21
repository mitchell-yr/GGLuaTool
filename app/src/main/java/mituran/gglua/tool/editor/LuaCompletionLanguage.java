package mituran.gglua.tool.editor;

import android.os.Bundle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.List;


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
    private static final Pattern MEMBER = Pattern.compile(
            "(?<![\\p{L}\\d_.:])([\\p{L}_][\\p{L}\\d_]*)\\s*[.:]\\s*([\\p{L}\\d_]*)$");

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
        String before = line.substring(0, position.column);
        Matcher member = MEMBER.matcher(before);
        boolean qualified = member.find();
        LuaCompletionCatalog.Query query = LuaCompletionCatalog.query(line, position.column);
        if (!qualified && query == null) return;
        String prefix = qualified ? member.group(2) : query.prefix;
        StringBuilder source = new StringBuilder();
        for (int i = 0; i < position.line; i++) {
            publisher.checkCancelled();
            source.append(content.getLine(i)).append('\n');
        }
        source.append(before);
        LuaStructure scope = new LuaStructure(source.toString());
        if (!scope.inCode()) return;
        publisher.checkCancelled();
        List<CompletionItem> items = new ArrayList<>();
        if (qualified) {
            for (LuaCompletionCatalog.Entry entry : scope.members(member.group(1), prefix)) {
                items.add(memberItem(entry, prefix));
            }
            String priority = scope.priority();
            if (!priority.isEmpty()) items.sort(Comparator.comparingInt(
                    item -> item.label.toString().startsWith(priority) ? 0 : 1));
        } else {
            for (LuaCompletionCatalog.Entry entry : scope.names(prefix)) {
                items.add(memberItem(entry, prefix));
            }
            for (String name : LuaCompletionCatalog.luaWords()) {
                if (name.regionMatches(true, 0, prefix, 0, prefix.length())
                        && items.stream().noneMatch(item -> name.contentEquals(item.label))) {
                    items.add(memberItem(LuaBuiltins.global(name), prefix));
                }
            }
            LuaSnippets.add(items, prefix);
            items.sort(Comparator.comparingInt(item -> rank(item, prefix)));
        }
        publisher.setUpdateThreshold(0);
        publisher.addItems(items);
        publisher.updateList();
    }

    private static CompletionItem memberItem(LuaCompletionCatalog.Entry entry, String prefix) {
        LuaMemberCompletionItem item = new LuaMemberCompletionItem(entry);
        item.prefixLength = prefix.length();
        return item;
    }

    private static int rank(CompletionItem item, String prefix) {
        String label = item.label.toString();
        if (label.equals(prefix)) return 0;
        if (item instanceof io.github.rosemoe.sora.lang.completion.SimpleSnippetCompletionItem) return 2;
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
            this.kind = entry.kind == LuaCompletionCatalog.Kind.KEYWORD ? CompletionItemKind.Keyword :
                    entry.callable ? CompletionItemKind.Function : CompletionItemKind.Constant;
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
