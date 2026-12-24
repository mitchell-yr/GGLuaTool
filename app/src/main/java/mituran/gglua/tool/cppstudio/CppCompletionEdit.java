package mituran.gglua.tool.cppstudio;

/** Replaces only the identifier prefix immediately before the caret. */
final class CppCompletionEdit {
    static final class Token {
        final int start, end;
        final String prefix;
        Token(int start, int end, String prefix) { this.start = start; this.end = end; this.prefix = prefix; }
    }

    private CppCompletionEdit() {}

    static Token at(String line, int column) {
        int end = Math.max(0, Math.min(line == null ? 0 : line.length(), column));
        int start = end;
        while (start > 0 && (Character.isLetterOrDigit(line.charAt(start - 1)) || line.charAt(start - 1) == '_')) start--;
        return new Token(start, end, line == null ? "" : line.substring(start, end));
    }

    static String apply(String line, Token token, String insertion) {
        return line.substring(0, token.start) + insertion + line.substring(token.end);
    }
}
