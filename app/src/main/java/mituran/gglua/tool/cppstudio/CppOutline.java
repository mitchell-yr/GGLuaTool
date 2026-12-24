package mituran.gglua.tool.cppstudio;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight, read-only navigation model for a C++ source file. Comments and
 * literals are blanked first so examples inside them never become outline rows.
 * This is intentionally a navigation aid, not a replacement for Clang parsing.
 */
final class CppOutline {
    static final String FUNCTION = "函数";
    static final String TYPE = "类型";

    static final class Entry {
        final String kind;
        final String name;
        final int line; // one based

        Entry(String kind, String name, int line) {
            this.kind = kind;
            this.name = name;
            this.line = line;
        }

        String label() {
            return kind + "   " + name + "   ·   第 " + line + " 行";
        }
    }

    private static final Pattern TYPE_DECLARATION = Pattern.compile(
            "(?m)^[ \\t]*(?:template[ \\t\\r\\n]*<[^;{}]*>[ \\t\\r\\n]*)?"
                    + "(class|struct)[ \\t]+([A-Za-z_]\\w*)[^;{}]*\\{");

    private static final Pattern FUNCTION_DECLARATION = Pattern.compile(
            "(?m)^[ \\t]*(?:template[ \\t\\r\\n]*<[^;{}]*>[ \\t\\r\\n]*)?"
                    + "(?:(?:[A-Za-z_~][\\w:<>,\\[\\]*&]*|[\\w:<>~*&\\[\\]]+)[ \\t\\r\\n]+)+"
                    + "((?:[A-Za-z_]\\w*::)*~?[A-Za-z_]\\w*)[ \\t\\r\\n]*"
                    + "\\([^;{}]*\\)[ \\t\\r\\n]*(?:(?:const|noexcept|override|final|mutable)\\b"
                    + "[ \\t\\r\\n]*|->[^;{}]+)*\\{");

    private static final Set<String> CONTROL = new HashSet<>();
    static {
        Collections.addAll(CONTROL, "if", "for", "while", "switch", "catch", "else", "do",
                "try", "return", "sizeof", "alignof", "decltype", "static_assert", "requires",
                "operator", "new", "delete", "throw", "case", "default", "co_await", "co_return",
                "co_yield");
    }

    private CppOutline() {}

    static List<Entry> parse(String source) {
        List<Entry> result = new ArrayList<>();
        if (source == null || source.isEmpty()) return result;
        // The editor's own source limit is 4 MiB. Avoid spending seconds building
        // an outline for a machine-generated file; ordinary sources are far smaller.
        if (source.length() > 1024 * 1024) return result;
        String code = blankCommentsAndLiterals(source);
        Matcher types = TYPE_DECLARATION.matcher(code);
        while (types.find()) {
            result.add(new Entry(TYPE, types.group(2), lineOf(code, types.start(2))));
        }
        Matcher functions = FUNCTION_DECLARATION.matcher(code);
        while (functions.find()) {
            String name = functions.group(1);
            String simple = name.substring(name.lastIndexOf("::") + 2);
            if (CONTROL.contains(simple)) continue;
            result.add(new Entry(FUNCTION, name, lineOf(code, functions.start(1))));
        }
        Collections.sort(result, (a, b) -> a.line != b.line ? Integer.compare(a.line, b.line)
                : a.kind.compareTo(b.kind));
        return result;
    }

    private static int lineOf(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < text.length(); i++) if (text.charAt(i) == '\n') line++;
        return line;
    }

    /**
     * Replaces comments, string/char literals and escaped newlines with spaces,
     * keeping every newline so offsets still map to the original line numbers.
     */
    private static String blankCommentsAndLiterals(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int n = source.length();
        int i = 0;
        while (i < n) {
            char c = source.charAt(i), next = i + 1 < n ? source.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                while (i < n && source.charAt(i) != '\n') { out.append(' '); i++; }
            } else if (c == '/' && next == '*') {
                out.append("  "); i += 2;
                while (i < n) {
                    if (source.charAt(i) == '*' && i + 1 < n && source.charAt(i + 1) == '/') {
                        out.append("  "); i += 2; break;
                    }
                    out.append(source.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
            } else if (c == '"' || c == '\'') {
                char quote = c;
                char before = i == 0 ? ' ' : source.charAt(i - 1);
                // C++14 digit separators (1'000) are not character literals.
                if (quote == '\'' && (Character.isLetterOrDigit(before) || before == '_')) {
                    out.append(c); i++; continue;
                }
                out.append(' '); i++;
                while (i < n) {
                    char value = source.charAt(i);
                    if (value == '\\' && i + 1 < n) {
                        out.append(source.charAt(i + 1) == '\n' ? '\n' : ' ');
                        out.append(' ');
                        i += 2;
                    } else if (value == quote) {
                        out.append(' '); i++; break;
                    } else {
                        out.append(value == '\n' ? '\n' : ' ');
                        i++;
                    }
                }
            } else {
                out.append(c); i++;
            }
        }
        return out.toString();
    }
}
