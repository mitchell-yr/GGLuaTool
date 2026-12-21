package mituran.gglua.tool.editor;

import java.util.ArrayList;
import java.util.List;

/** Parameter notation used by the GG catalog and the Lua manual, not arbitrary Lua source. */
final class LuaParameter {
    final String name;
    final String defaultValue;
    final boolean optional;

    private LuaParameter(String argument, boolean optional) {
        int equals = argument.indexOf('=');
        name = equals < 0 ? argument : argument.substring(0, equals).trim();
        defaultValue = equals < 0 ? null : argument.substring(equals + 1).trim();
        this.optional = optional || defaultValue != null || name.equals("...");
    }

    static List<LuaParameter> parse(String signature) {
        List<LuaParameter> result = new ArrayList<>();
        int start = signature.indexOf('(') + 1;
        int end = signature.lastIndexOf(')');
        int optionalDepth = 0;
        int nested = 0;
        char quote = 0;
        for (int i = start; i <= end; i++) {
            char c = signature.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '{' || c == '(') {
                nested++;
            } else if (nested > 0) {
                if (c == '}' || c == ')') nested--;
            } else if (c == ',' || c == '[' || c == ']' || i == end) {
                // Both "a [, b]" and "[a,] b" occur in the standard libraries.
                String argument = signature.substring(start, i).trim();
                if (!argument.isEmpty()) result.add(new LuaParameter(argument, optionalDepth > 0));
                if (c == '[') optionalDepth++;
                if (c == ']') optionalDepth--;
                start = i + 1;
            }
        }
        return result;
    }
}
