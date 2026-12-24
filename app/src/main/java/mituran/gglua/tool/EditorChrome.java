package mituran.gglua.tool;

import android.app.Activity;
import android.graphics.Typeface;
import android.widget.TextView;
import io.github.rosemoe.sora.event.SelectionChangeEvent;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme;

public final class EditorChrome {
    private EditorChrome() {}

    public static void attach(Activity activity, CodeEditor editor) {
        float dp = activity.getResources().getDisplayMetrics().density;
        editor.setTypefaceText(Typeface.MONOSPACE);
        editor.setTypefaceLineNumber(Typeface.MONOSPACE);
        editor.setLineNumberMarginLeft(14 * dp);
        editor.setDividerMargin(10 * dp, 12 * dp);
        editor.setDividerWidth(dp);
        editor.setLineSpacingExtra(5 * dp);
        TextView position = activity.findViewById(R.id.editor_position);
        editor.subscribeEvent(SelectionChangeEvent.class, (event, unsubscribe) -> {
            io.github.rosemoe.sora.text.CharPosition pos = event.getLeft();
            position.setText("行 " + (pos.line + 1) + "   列 " + (pos.column + 1));
        });
    }

    public static void theme(CodeEditor editor, String name) {
        if ("blueprint".equals(name)) {
            EditorColorScheme scheme = editor.getColorScheme();
            scheme.setColor(EditorColorScheme.LINE_DIVIDER, 0xffced6e4);
            scheme.setColor(EditorColorScheme.LINE_NUMBER, 0xff798bad);
            scheme.setColor(EditorColorScheme.LINE_NUMBER_CURRENT, 0xff073ffd);
        }
    }
}
