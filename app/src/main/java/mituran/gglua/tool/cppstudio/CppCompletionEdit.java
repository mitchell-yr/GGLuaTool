package mituran.gglua.tool.cppstudio;

/** Replaces only the identifier prefix immediately before the caret. */
final class CppCompletionEdit {
    static final class Token {
        final int start, end;
        final String prefix;
        final String owner;
        Token(int start, int end, String prefix) {
            this(start, end, prefix, "");
        }
        Token(int start, int end, String prefix, String owner) {
            this.start = start;
            this.end = end;
            this.prefix = prefix;
            this.owner = owner == null ? "" : owner;
        }
    }

    private CppCompletionEdit() {}

    static Token at(String line, int column) {
        if (line == null) line = "";
        int end = Math.max(0, Math.min(line.length(), column));
        int start = end;
        while (start > 0 && (Character.isLetterOrDigit(line.charAt(start - 1)) || line.charAt(start - 1) == '_')) start--;
        int ownerEnd = start;
        int cursor = start;
        while (cursor > 0 && Character.isWhitespace(line.charAt(cursor - 1))) cursor--;
        int delimiter = 0;
        if (cursor >= 2 && line.charAt(cursor - 2) == ':' && line.charAt(cursor - 1) == ':') delimiter = 2;
        else if (cursor >= 2 && line.charAt(cursor - 2) == '-' && line.charAt(cursor - 1) == '>') delimiter = 2;
        else if (cursor >= 1 && line.charAt(cursor - 1) == '.') delimiter = 1;
        if (delimiter == 0) {
            return new Token(start, end, line.substring(start, end));
        }
        ownerEnd = cursor - delimiter;
        int ownerStart = cursor - delimiter;
        while (ownerStart > 0 && Character.isWhitespace(line.charAt(ownerStart - 1))) ownerStart--;
        int segmentEnd = ownerStart;
        int segmentStart = segmentEnd;
        while (segmentStart > 0 && (Character.isLetterOrDigit(line.charAt(segmentStart - 1))
                || line.charAt(segmentStart - 1) == '_')) segmentStart--;
        ownerStart = segmentStart;
        while (segmentStart > 0) {
            int p = segmentStart;
            while (p > 0 && Character.isWhitespace(line.charAt(p - 1))) p--;
            int d = 0;
            if (p >= 2 && line.charAt(p - 2) == ':' && line.charAt(p - 1) == ':') d = 2;
            else if (p >= 2 && line.charAt(p - 2) == '-' && line.charAt(p - 1) == '>') d = 2;
            else if (p >= 1 && line.charAt(p - 1) == '.') d = 1;
            if (d == 0) break;
            ownerStart = p - d;
            while (ownerStart > 0 && Character.isWhitespace(line.charAt(ownerStart - 1))) ownerStart--;
            segmentStart = ownerStart;
            while (segmentStart > 0 && (Character.isLetterOrDigit(line.charAt(segmentStart - 1))
                    || line.charAt(segmentStart - 1) == '_')) segmentStart--;
            ownerStart = segmentStart;
        }
        String owner = line.substring(ownerStart, ownerEnd).replaceAll("\\s+", "");
        return new Token(start, end, line.substring(start, end), owner);
    }

    static String apply(String line, Token token, String insertion) {
        return line.substring(0, token.start) + insertion + line.substring(token.end);
    }
}
