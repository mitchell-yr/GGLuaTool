package mituran.gglua.tool.editor;

import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

import io.github.rosemoe.sora.event.ContentChangeEvent;
import io.github.rosemoe.sora.event.SubscriptionReceipt;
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

/** Keeps TextMate analysis while adding context-aware gg.* completions. */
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
        String ggPrefix = LuaCompletionCatalog.ggMemberPrefix(line, position.column);
        if (ggPrefix == null) {
            delegate.requireAutoComplete(content, position, publisher, extraArguments);
            return;
        }

        publisher.checkCancelled();
        List<LuaCompletionCatalog.Entry> matches = LuaCompletionCatalog.ggMembers(ggPrefix);
        List<CompletionItem> items = new ArrayList<>(matches.size());
        for (LuaCompletionCatalog.Entry entry : matches) {
            LuaMemberCompletionItem item = new LuaMemberCompletionItem(entry);
            item.prefixLength = ggPrefix.length();
            items.add(item);
        }
        publisher.setUpdateThreshold(0);
        publisher.addItems(items);
        publisher.updateList();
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

    public static SubscriptionReceipt<ContentChangeEvent> attachMemberTrigger(CodeEditor editor) {
        return editor.subscribeEvent(ContentChangeEvent.class, (event, unsubscribe) -> {
            if (event.getAction() != ContentChangeEvent.ACTION_INSERT
                    || !".".contentEquals(event.getChangedText())) return;

            CharPosition end = event.getChangeEnd();
            int line = end.line;
            int column = end.column;
            editor.postInLifecycle(() -> {
                if (line >= editor.getText().getLineCount()) return;
                io.github.rosemoe.sora.text.Cursor cursor = editor.getCursor();
                if (cursor.isSelected() || cursor.getLeftLine() != line
                        || cursor.getLeftColumn() != column) return;
                String currentLine = editor.getText().getLineString(line);
                String prefix = LuaCompletionCatalog.ggMemberPrefix(currentLine, column);
                if (prefix != null && prefix.isEmpty()) {
                    editor.getComponent(EditorAutoCompletion.class).requireCompletion();
                }
            });
        });
    }

    private static final class LuaMemberCompletionItem extends CompletionItem {

        private final LuaCompletionCatalog.Entry entry;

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
