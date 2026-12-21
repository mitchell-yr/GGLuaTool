package mituran.gglua.tool.editor;

import android.graphics.Rect;

import io.github.rosemoe.sora.text.Cursor;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;

/** Keeps the active line visible even when the keyboard leaves little room below it. */
final class LuaCompletionPopup extends EditorAutoCompletion {
    private final LuaCompletionAdapter rows;
    private final Runnable complete = super::requireCompletion;
    private final Rect visibleFrame = new Rect();
    private final int[] location = new int[2];
    private boolean above;
    private int bottom;

    LuaCompletionPopup(CodeEditor editor) {
        super(editor);
        rows = new LuaCompletionAdapter(editor);
        setAdapter(rows);
    }

    @Override public void requireCompletion() {
        getEditor().removeCallbacks(complete);
        getEditor().postOnAnimation(complete);
    }

    @Override public void hide() {
        getEditor().removeCallbacks(complete);
        super.hide();
    }

    @Override public void setMaxHeight(int height) {
        super.setMaxHeight(rows.fitHeight(height));
    }

    @Override public void updateCompletionWindowPosition(boolean shift) {
        CodeEditor editor = getEditor();
        Cursor cursor = editor.getCursor();
        int lineBottom = (int) editor.getLayout().getCharLayoutOffset(
                cursor.getRightLine(), cursor.getRightColumn())[0] - editor.getOffsetY();
        int gap = editor.getRowHeight() / 2;
        int below = editor.getHeight() - lineBottom - gap;
        int row = rows.getItemHeight();
        above = false;
        if (below < 3 * row) {
            // Allow the popup to cover the toolbar, but keep it inside the visible app window.
            editor.getLocationOnScreen(location);
            editor.getWindowVisibleDisplayFrame(visibleFrame);
            bottom = lineBottom - editor.getRowHeight() - gap;
            int room = bottom + location[1] - visibleFrame.top - gap;
            if (room >= Math.max(3 * row, below + row)) {
                above = true;
                setMaxHeight(Math.min(5 * row, room));
                int width = Math.min(editor.getWidth() * 7 / 8, Math.round(360 * editor.getDpUnit()));
                setSize(width, getHeight());
                return;
            }
        }
        super.updateCompletionWindowPosition(shift);
    }

    @Override public boolean isFeatureEnabled(int feature) {
        return (above && feature == FEATURE_SHOW_OUTSIDE_VIEW_ALLOWED) || super.isFeatureEnabled(feature);
    }

    @Override public void setSize(int width, int height) {
        if (above) {
            setLocationAbsolutely((getEditor().getWidth() - width) / 2, bottom - height);
        }
        super.setSize(width, height);
    }
}
