package mituran.gglua.tool;

import android.view.View;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.rosemoe.sora.event.SelectionChangeEvent;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.editor.LuaStructure;

final class LuaHints {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    static void attach(CodeEditor editor, TextView hint) {
        editor.subscribeAlways(SelectionChangeEvent.class, new LuaHints(editor, hint)::update);
    }

    private final CodeEditor editor;
    private final TextView hint;
    private volatile int revision;
    private final Runnable refresh = this::refresh;

    private LuaHints(CodeEditor editor, TextView hint) {
        this.editor = editor;
        this.hint = hint;
    }

    private void update(SelectionChangeEvent event) {
        revision++;
        editor.removeCallbacks(refresh);
        editor.postDelayedInLifecycle(refresh, 100);
    }

    private void refresh() {
        int expected = revision;
        int cursor = editor.getCursor().getLeft();
        var snapshot = editor.getText().copyTextShallow();
        WORKER.execute(() -> {
            String before;
            try {
                if (expected != revision) return;
                before = snapshot.toString().substring(0, cursor);
            } finally {
                snapshot.release();
            }
            String message = new LuaStructure(before).hint();
            editor.postInLifecycle(() -> {
                if (revision != expected) return;
                hint.setText(message);
                hint.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
            });
        });
    }
}
