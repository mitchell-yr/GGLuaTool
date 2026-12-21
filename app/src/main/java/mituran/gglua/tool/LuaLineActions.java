package mituran.gglua.tool;

import io.github.rosemoe.sora.text.Content;
import io.github.rosemoe.sora.text.Cursor;
import io.github.rosemoe.sora.widget.CodeEditor;

final class LuaLineActions {
    enum Action { COMMENT, DUPLICATE, DELETE, UP, DOWN }

    static void apply(CodeEditor editor, Action action) {
        Content text = editor.getText();
        Cursor cursor = editor.getCursor();
        int first = cursor.getLeftLine(), last = cursor.getRightLine();
        if (first != last && cursor.getRightColumn() == 0) last--;
        int from = text.getCharIndex(first, 0);
        int to = text.getCharIndex(last, text.getColumnCount(last));
        String selection = text.subSequence(from, to).toString();
        String newline = "\n";
        if (text.getLineCount() > 1) {
            int l = Math.min(first, text.getLineCount() - 2);
            newline = text.subSequence(text.getCharIndex(l, text.getColumnCount(l)), text.getCharIndex(l + 1, 0)).toString();
        }
        switch (action) {
            case COMMENT:
                String[] lines = selection.split("\\r?\\n|\\r", -1);
                boolean remove = true;
                for (String line : lines) if (!line.trim().isEmpty() && !line.trim().startsWith("--")) remove = false;
                for (int i = 0; i < lines.length; i++) {
                    String line = lines[i];
                    int pos = 0;
                    while (pos < line.length() && Character.isWhitespace(line.charAt(pos))) pos++;
                    if (pos == line.length()) continue;
                    String tail = line.substring(pos);
                    lines[i] = line.substring(0, pos) + (remove ? tail.replaceFirst("^-- ?", "") : "-- " + tail);
                }
                text.replace(from, to, String.join(newline, lines));
                break;
            case DUPLICATE:
                text.replace(to, to, newline + selection);
                int count = last - first + 1;
                first += count;
                last += count;
                break;
            case DELETE:
                if (last + 1 < text.getLineCount()) to = text.getCharIndex(last + 1, 0);
                else if (first > 0) from = text.getCharIndex(first - 1, text.getColumnCount(first - 1));
                text.replace(from, to, "");
                editor.setSelection(Math.min(first, text.getLineCount() - 1), 0);
                return;
            case UP:
                if (first == 0) return;
                text.replace(text.getCharIndex(first - 1, 0), to, selection + newline + text.getLineString(first - 1));
                first--;
                last--;
                break;
            case DOWN:
                if (last == text.getLineCount() - 1) return;
                text.replace(from, text.getCharIndex(last + 1, text.getColumnCount(last + 1)),
                        text.getLineString(last + 1) + newline + selection);
                first++;
                last++;
                break;
        }
        editor.setSelectionRegion(first, 0, last, text.getColumnCount(last));
        editor.hideAutoCompleteWindow();
    }
}
