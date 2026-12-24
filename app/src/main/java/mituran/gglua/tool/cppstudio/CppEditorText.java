package mituran.gglua.tool.cppstudio;

/** Pure text operations shared by the C++ source editor and its JVM tests. */
final class CppEditorText {
    private CppEditorText() {}

    /**
     * Toggles // comments while preserving each line's indentation. When every
     * non-blank selected line is already commented, one leading "// " is removed;
     * otherwise all non-blank lines are commented.
     */
    static String toggleLineComments(String selection, String newline) {
        String[] lines = selection.split("\\r?\\n|\\r", -1);
        boolean uncomment = true;
        for (String line : lines) {
            if (!line.trim().isEmpty() && !line.trim().startsWith("//")) {
                uncomment = false;
                break;
            }
        }
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int pos = 0;
            while (pos < line.length() && Character.isWhitespace(line.charAt(pos))) pos++;
            if (pos == line.length()) continue;
            String indent = line.substring(0, pos);
            String tail = line.substring(pos);
            lines[i] = indent + (uncomment ? tail.replaceFirst("^// ?", "") : "// " + tail);
        }
        return String.join(newline, lines);
    }
}
