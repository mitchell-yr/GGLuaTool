package mituran.gglua.tool.luaTool;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rewrites only leading spaces and tabs on Lua code lines. */
public final class LuaIndent {
    private static final Pattern TOKEN = Pattern.compile(
            "--\\[(=*)\\[|--[^\\r\\n]*|\\[(=*)\\[|['\"{}\\r\\n]|[\\p{L}\\p{N}_]+");
    private static final int MAX_INDENT = 128; // Bound output growth for unfinished blocks.
    private static final int MAX_ADDED_SPACES = 4 * 1024 * 1024;

    private LuaIndent() {}

    public static String format(String source) {
        StringBuilder out = new StringBuilder(source.length());
        Matcher token = TOKEN.matcher(source);
        int start = source.startsWith("\uFEFF") ? 1 : 0;
        if (source.startsWith("#!", start)) {
            while (start < source.length() && !newline(source.charAt(start))) start++;
        }
        out.append(source, 0, start);
        int depth = 0;
        int addedSpaces = 0;
        while (start < source.length()) {
            int text = start;
            while (text < source.length() && (source.charAt(text) == ' ' || source.charAt(text) == '\t')) text++;
            int indent = depth;
            int end = source.length();
            int cursor = text;
            // Consume multiline literals as a unit so their internal line prefixes stay untouched.
            while (token.find(cursor)) {
                char first = source.charAt(token.start());
                cursor = token.end();
                if (newline(first)) {
                    end = cursor;
                    break;
                }
                if (first == '\'' || first == '"') {
                    cursor = skipString(source, cursor, first);
                } else if (first == '[' || first == '-') {
                    String equals = first == '-' ? token.group(1) : token.group(2);
                    if (equals == null) continue; // Single-line comment
                    String close = "]" + equals + "]";
                    int pos = source.indexOf(close, cursor);
                    cursor = pos < 0 ? source.length() : pos + close.length();
                } else {
                    switch (token.group()) {
                        case "function": case "then": case "do": case "repeat": case "{":
                            depth++;
                            break;
                        case "end": case "until": case "}": case "elseif":
                            depth = Math.max(0, depth - 1);
                            if (token.start() == text) indent = depth;
                            break;
                        case "else":
                            if (token.start() == text) indent = Math.max(0, depth - 1);
                            break;
                    }
                }
            }
            if (text == source.length() || newline(source.charAt(text))) {
                out.append(source, start, end);
            } else {
                int levels = Math.min(indent, MAX_INDENT);
                addedSpaces += Math.max(0, 4 * levels - (text - start));
                if (addedSpaces > MAX_ADDED_SPACES) {
                    throw new IllegalArgumentException("Lua indentation would exceed the output limit");
                }
                for (int i = 0; i < levels; i++) out.append("    ");
                out.append(source, text, end);
            }
            start = end;
        }
        return out.toString();
    }

    private static int skipString(String source, int cursor, char quote) {
        while (cursor < source.length()) {
            char c = source.charAt(cursor++);
            if (c == quote) break;
            if (newline(c)) return cursor - 1; // Incomplete string while editing
            if (c != '\\' || cursor == source.length()) continue;
            char escape = source.charAt(cursor++);
            if (escape == 'z') {
                while (cursor < source.length() && Character.isWhitespace(source.charAt(cursor))) cursor++;
            } else if (newline(escape) && cursor < source.length()
                    && newline(source.charAt(cursor)) && escape != source.charAt(cursor)) {
                cursor++; // An escaped CRLF or LFCR is a single Lua newline.
            }
        }
        return cursor;
    }

    private static boolean newline(char c) {
        return c == '\n' || c == '\r';
    }
}
