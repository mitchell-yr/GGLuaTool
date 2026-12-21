package mituran.gglua.tool.editor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import mituran.gglua.tool.VisualLuaScriptEditor.luaksh.CodeBlockStructure;
import mituran.gglua.tool.VisualLuaScriptEditor.luaksh.CodeBlockType;

/** Built-in Lua and GameGuardian completion data for the text editor. */
public final class LuaCompletionCatalog {

    private static final String[] LUA_WORDS = {
            "and", "break", "do", "else", "elseif", "end", "false", "for",
            "function", "goto", "if", "in", "local", "nil", "not", "or",
            "repeat", "return", "then", "true", "until", "while",
            "assert", "collectgarbage", "dofile", "error", "getmetatable",
            "ipairs", "load", "loadfile", "next", "pairs", "pcall", "print",
            "rawequal", "rawget", "rawlen", "rawset", "require", "select",
            "setmetatable", "tonumber", "tostring", "type", "xpcall",
            "coroutine", "io", "math", "os", "package", "string", "table",
            "utf8", "_ENV", "_G", "_VERSION", "gg"
    };

    private static final String[] GG_CONSTANTS = {
            "TYPE_AUTO", "TYPE_BYTE", "TYPE_WORD", "TYPE_DWORD", "TYPE_XOR",
            "TYPE_FLOAT", "TYPE_QWORD", "TYPE_DOUBLE",
            "SIGN_EQUAL", "SIGN_NOT_EQUAL", "SIGN_LESS_THAN", "SIGN_GREATER_THAN",
            "SIGN_LESS_OR_EQUAL", "SIGN_GREATER_OR_EQUAL", "SIGN_FUZZY_EQUAL",
            "SIGN_FUZZY_NOT_EQUAL", "SIGN_FUZZY_GREATER", "SIGN_FUZZY_LESS",
            "REGION_ANONYMOUS", "REGION_ASHMEM", "REGION_BAD", "REGION_C_ALLOC",
            "REGION_C_BSS", "REGION_C_DATA", "REGION_C_HEAP", "REGION_CODE_APP",
            "REGION_CODE_SYS", "REGION_JAVA", "REGION_JAVA_HEAP", "REGION_OTHER",
            "REGION_PPSSPP", "REGION_STACK", "REGION_VIDEO",
            "LOAD_APPEND", "LOAD_VALUES", "LOAD_VALUES_FREEZE", "SAVE_AS_TEXT",
            "TAB_SEARCH", "TAB_SAVED_LIST", "TAB_MEMORY_EDITOR", "TAB_SETTINGS",
            "FREEZE_NORMAL", "FREEZE_MAY_INCREASE", "FREEZE_MAY_DECREASE", "FREEZE_IN_RANGE",
            "PROT_NONE", "PROT_READ", "PROT_WRITE", "PROT_EXEC",
            "POINTER_NO", "POINTER_READ_ONLY", "POINTER_WRITABLE",
            "POINTER_EXECUTABLE", "POINTER_EXECUTABLE_WRITABLE", "DUMP_SKIP_SYSTEM_LIBS",
            "ASM_ARM", "ASM_THUMB", "ASM_ARM64",
            "VERSION", "VERSION_INT", "BUILD", "PACKAGE", "FILES_DIR", "CACHE_DIR",
            "EXT_FILES_DIR", "EXT_CACHE_DIR", "EXT_STORAGE"
    };

    private static final Map<String, String> SIGNATURES;
    private static final Map<String, String> SNIPPETS;
    private static final List<Entry> GG_MEMBERS;

    static {
        Map<String, String> signatures = new HashMap<>();
        signatures.put("searchNumber", "text, type = gg.TYPE_AUTO, encrypted = false, sign = gg.SIGN_EQUAL, memoryFrom = 0, memoryTo = -1, limit = 0");
        signatures.put("searchAddress", "text, mask = -1, type = gg.TYPE_AUTO, sign = gg.SIGN_EQUAL, memoryFrom = 0, memoryTo = -1, limit = 0");
        signatures.put("searchFuzzy", "difference = '0', sign = gg.SIGN_FUZZY_EQUAL, type = gg.TYPE_AUTO, memoryFrom = 0, memoryTo = -1, limit = 0");
        signatures.put("startFuzzy", "type = gg.TYPE_AUTO, memoryFrom = 0, memoryTo = -1, limit = 0");
        signatures.put("searchPointer", "maxOffset, memoryFrom = 0, memoryTo = -1, limit = 0");
        signatures.put("refineNumber", "text, type = gg.TYPE_AUTO, encrypted = false, sign = gg.SIGN_EQUAL, memoryFrom = 0, memoryTo = -1, limit = 0");
        signatures.put("refineAddress", "text, mask = -1, type = gg.TYPE_AUTO, sign = gg.SIGN_EQUAL, memoryFrom = 0, memoryTo = -1, limit = 0");
        signatures.put("getResults", "maxCount, skip = 0, addressMin = nil, addressMax = nil, valueMin = nil, valueMax = nil, type = nil, fractional = nil, pointer = nil");
        signatures.put("getResultsCount", "");
        signatures.put("editAll", "value, type");
        signatures.put("getValues", "values");
        signatures.put("setValues", "values");
        signatures.put("setRanges", "ranges");
        signatures.put("getRanges", "");
        signatures.put("getTargetInfo", "");
        signatures.put("getTargetPackage", "");
        signatures.put("alert", "text, positive = 'ok', negative = nil, neutral = nil");
        signatures.put("toast", "text, fast = false");
        signatures.put("prompt", "prompts, defaults = {}, types = {}");
        signatures.put("choice", "items, selected = nil, message = nil");
        signatures.put("multiChoice", "items, selection = {}, message = nil");
        signatures.put("sleep", "milliseconds");
        signatures.put("copyText", "text, fixLocale = true");
        signatures.put("bytes", "text, encoding = 'UTF-8'");
        signatures.put("require", "version = nil, build = 0");
        signatures.put("makeRequest", "url, headers = {}, data = nil");
        SIGNATURES = Collections.unmodifiableMap(signatures);

        Map<String, String> snippets = new HashMap<>();
        snippets.put("searchNumber", "searchNumber(\"\", gg.TYPE_AUTO)");
        snippets.put("searchAddress", "searchAddress(\"\", -1, gg.TYPE_AUTO)");
        snippets.put("searchFuzzy", "searchFuzzy(\"0\", gg.SIGN_FUZZY_EQUAL, gg.TYPE_AUTO)");
        snippets.put("startFuzzy", "startFuzzy(gg.TYPE_AUTO)");
        snippets.put("searchPointer", "searchPointer(512)");
        snippets.put("refineNumber", "refineNumber(\"\", gg.TYPE_AUTO)");
        snippets.put("editAll", "editAll(\"\", gg.TYPE_DWORD)");
        snippets.put("alert", "alert(\"\")");
        snippets.put("toast", "toast(\"\")");
        snippets.put("setRanges", "setRanges(gg.REGION_ANONYMOUS)");
        snippets.put("getResults", "getResults(100)");
        snippets.put("getValues", "getValues({})");
        snippets.put("setValues", "setValues({})");
        snippets.put("copyText", "copyText(\"\")");
        snippets.put("bytes", "bytes(\"\")");
        snippets.put("makeRequest", "makeRequest(\"\")");
        SNIPPETS = Collections.unmodifiableMap(snippets);

        List<Entry> members = new ArrayList<>();
        for (CodeBlockType type : CodeBlockType.values()) {
            String displayName = type.getDisplayName();
            if (displayName.startsWith("gg.") && displayName.length() > 3) {
                String name = displayName.substring(3);
                String signature = SIGNATURES.get(name);
                String snippet = SNIPPETS.get(name);
                if (snippet == null) snippet = name + "()";
                String summary = CodeBlockStructure.getStructure(type).getParts().get(0).text
                        .replaceFirst("(到| 从)$", "");
                if (type == CodeBlockType.GG_SEARCH_FUZZY) summary = "精炼模糊结果";
                if (type == CodeBlockType.GG_GET_SELECTED_LIST_ITEMS) summary = "已选列表项";
                String call = signature == null ? null : displayName + "(" + signature + ")";
                members.add(new Entry(name, snippet, summary, call,
                        "函数 · " + (call == null ? displayName : call), true, functionCursor(name, snippet)));
            }
        }
        for (String constant : GG_CONSTANTS) {
            members.add(new Entry(constant, constant, "常量", null, "GG Lua 常量", false, constant.length()));
        }
        GG_MEMBERS = Collections.unmodifiableList(members);
    }

    private LuaCompletionCatalog() {}

    public static String[] luaWords() {
        return LUA_WORDS.clone();
    }

    public static List<Entry> ggMembers(String prefix) {
        String query = prefix == null ? "" : prefix.trim();
        if (query.isEmpty()) return GG_MEMBERS;
        List<Entry> matches = new ArrayList<>();
        for (Entry entry : GG_MEMBERS) {
            if (matches(entry.label, query)) matches.add(entry);
        }
        return matches;
    }

    public static String ggMemberPrefix(String line, int cursorColumn) {
        if (line == null || cursorColumn < 0 || cursorColumn > line.length()) return null;
        String beforeCursor = line.substring(0, cursorColumn);
        if (!isCodeContext(beforeCursor)) return null;

        int memberStart = beforeCursor.length();
        while (memberStart > 0 && isIdentifierPart(beforeCursor.charAt(memberStart - 1))) {
            memberStart--;
        }
        int dot = memberStart - 1;
        if (dot < 2 || beforeCursor.charAt(dot) != '.') return null;
        int ggStart = dot - 2;
        if (!beforeCursor.regionMatches(ggStart, "gg", 0, 2)) return null;
        if (ggStart > 0 && isIdentifierPart(beforeCursor.charAt(ggStart - 1))) return null;
        return beforeCursor.substring(memberStart);
    }

    private static boolean matches(String name, String prefix) {
        if (name.regionMatches(true, 0, prefix, 0, prefix.length())) return true;
        StringBuilder initials = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (i == 0 || Character.isUpperCase(ch) || ch == '_') {
                if (ch != '_') initials.append(ch);
            }
        }
        return initials.length() >= prefix.length()
                && initials.toString().regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static boolean isIdentifierPart(char ch) {
        return ch == '_' || Character.isLetterOrDigit(ch);
    }

    private static int functionCursor(String name, String snippet) {
        if (snippet.equals(name + "()")) return name.length() + 1;
        int quote = snippet.indexOf("\"");
        if (quote >= 0) return quote + 1;
        int brace = snippet.indexOf("{}");
        if (brace >= 0) return brace + 1;
        return name.length() + 1;
    }

    private static boolean isCodeContext(String text) {
        char quote = 0;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quote != 0) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == quote) {
                    quote = 0;
                }
                continue;
            }
            if (ch == '-' && i + 1 < text.length() && text.charAt(i + 1) == '-') {
                int open = longBracketEquals(text, i + 2);
                if (open < 0) return false;
                int close = findLongBracketClose(text, open + 2, open);
                if (close < 0) return false;
                i = close + open + 1;
                continue;
            }
            if (ch == '\'' || ch == '"') {
                quote = ch;
                continue;
            }
            if (ch == '[') {
                int equals = longBracketEquals(text, i);
                if (equals >= 0) {
                    int close = findLongBracketClose(text, i + equals + 2, equals);
                    if (close < 0) return false;
                    i = close + equals + 1;
                }
            }
        }
        return quote == 0;
    }

    private static int longBracketEquals(String text, int start) {
        if (start >= text.length() || text.charAt(start) != '[') return -1;
        int i = start + 1;
        while (i < text.length() && text.charAt(i) == '=') i++;
        return i < text.length() && text.charAt(i) == '[' ? i - start - 1 : -1;
    }

    private static int findLongBracketClose(String text, int start, int equals) {
        for (int i = start; i < text.length(); i++) {
            if (text.charAt(i) != ']') continue;
            int close = i + 1;
            int count = 0;
            while (close < text.length() && text.charAt(close) == '=' && count < equals) {
                close++;
                count++;
            }
            if (count == equals && close < text.length() && text.charAt(close) == ']') return close;
        }
        return -1;
    }

    public static final class Entry {
        public final String label;
        public final String insertion;
        public final String summary;
        public final String signature;
        public final String detail;
        public final boolean callable;
        public final int cursorOffset;

        private Entry(String label, String insertion, String summary, String signature,
                      String detail, boolean callable, int cursorOffset) {
            this.label = label;
            this.insertion = insertion;
            this.summary = summary;
            this.signature = signature;
            this.detail = detail;
            this.callable = callable;
            this.cursorOffset = cursorOffset;
        }
    }
}
