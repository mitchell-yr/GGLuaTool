package mituran.gglua.tool.cppstudio;

import android.content.Context;
import android.os.Bundle;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.rosemoe.sora.lang.Language;
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager;
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException;
import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.completion.CompletionItemKind;
import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.lang.completion.SimpleSnippetCompletionItem;
import io.github.rosemoe.sora.lang.completion.SnippetDescription;
import io.github.rosemoe.sora.lang.completion.snippet.parser.CodeSnippetParser;
import io.github.rosemoe.sora.lang.format.Formatter;
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandler;
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.Content;
import io.github.rosemoe.sora.text.ContentReference;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.SymbolPairMatch;

/** C++ completion on top of TextMate highlighting. The catalog is deliberately
 * lightweight, but it understands namespace/member expressions, SDK headers,
 * local symbols, C++ keywords and common standard-library names. */
public final class CppCompletionLanguage implements Language {
    public enum Kind { KEYWORD, TYPE, FUNCTION, CONSTANT, VARIABLE, NAMESPACE }

    public static final class Candidate {
        public final String label;
        public final String insertion;
        public final String detail;
        public final String owner;
        public final Kind kind;

        public Candidate(String label, String insertion, String detail, String owner, Kind kind) {
            this.label = label == null ? "" : label;
            this.insertion = insertion == null ? "" : insertion;
            this.detail = detail == null ? "" : detail;
            this.owner = owner == null ? "" : owner;
            this.kind = kind == null ? Kind.VARIABLE : kind;
        }
    }

    private static final Pattern IDENTIFIER = Pattern.compile("\\b[A-Za-z_][A-Za-z0-9_]*\\b");
    private static final Pattern DECLARATION = Pattern.compile(
            "\\b(?:class|struct|enum(?:\\s+class)?|using|typedef)\\s+([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern FUNCTION = Pattern.compile(
            "\\b([A-Za-z_][A-Za-z0-9_]*)\\s*\\(");
    private static final Set<String> KEYWORDS = new HashSet<>();
    private static final List<Candidate> BUILT_INS = new ArrayList<>();

    static {
        addKeywords("alignas", "alignof", "and", "and_eq", "asm", "auto", "bitand", "bitor",
                "bool", "break", "case", "catch", "char", "char8_t", "char16_t", "char32_t",
                "class", "compl", "concept", "const", "consteval", "constexpr", "constinit",
                "const_cast", "continue", "co_await", "co_return", "co_yield", "decltype",
                "default", "delete", "do", "double", "dynamic_cast", "else", "enum", "explicit",
                "export", "extern", "false", "float", "for", "friend", "goto", "if", "inline",
                "int", "long", "mutable", "namespace", "new", "noexcept", "not", "not_eq", "nullptr",
                "operator", "or", "or_eq", "private", "protected", "public", "register", "reinterpret_cast",
                "requires", "return", "short", "signed", "sizeof", "static", "static_assert",
                "static_cast", "struct", "switch", "template", "this", "thread_local", "throw",
                "true", "try", "typedef", "typeid", "typename", "union", "unsigned", "using",
                "virtual", "void", "volatile", "wchar_t", "while", "xor", "xor_eq");

        addStd("string", Kind.TYPE, "字符串");
        addStd("string_view", Kind.TYPE, "只读字符串视图");
        addStd("vector", Kind.TYPE, "动态数组");
        addStd("array", Kind.TYPE, "定长数组");
        addStd("deque", Kind.TYPE, "双端队列");
        addStd("list", Kind.TYPE, "双向链表");
        addStd("map", Kind.TYPE, "有序键值表");
        addStd("unordered_map", Kind.TYPE, "哈希键值表");
        addStd("set", Kind.TYPE, "有序集合");
        addStd("unordered_set", Kind.TYPE, "哈希集合");
        addStd("pair", Kind.TYPE, "二元组");
        addStd("tuple", Kind.TYPE, "多元组");
        addStd("optional", Kind.TYPE, "可选值");
        addStd("variant", Kind.TYPE, "多类型值");
        addStd("any", Kind.TYPE, "任意类型值");
        addStd("size_t", Kind.TYPE, "容器大小类型");
        addStd("ptrdiff_t", Kind.TYPE, "指针差值类型");
        addStd("uint8_t", Kind.TYPE, "无符号 8 位整数");
        addStd("uint16_t", Kind.TYPE, "无符号 16 位整数");
        addStd("uint32_t", Kind.TYPE, "无符号 32 位整数");
        addStd("uint64_t", Kind.TYPE, "无符号 64 位整数");
        addStd("uintptr_t", Kind.TYPE, "无符号指针整数");
        addStd("move", Kind.FUNCTION, "移动对象");
        addStd("forward", Kind.FUNCTION, "完美转发");
        addStd("swap", Kind.FUNCTION, "交换对象");
        addStd("sort", Kind.FUNCTION, "排序范围");
        addStd("find", Kind.FUNCTION, "查找范围元素");
        addStd("begin", Kind.FUNCTION, "范围起点");
        addStd("end", Kind.FUNCTION, "范围终点");
        addStd("make_pair", Kind.FUNCTION, "创建二元组");
        addStd("make_unique", Kind.FUNCTION, "创建 unique_ptr");
        addStd("make_shared", Kind.FUNCTION, "创建 shared_ptr");
        addStd("to_string", Kind.FUNCTION, "转为字符串");
        addStd("from_chars", Kind.FUNCTION, "解析字符范围");
        addStd("numeric_limits", Kind.TYPE, "数值范围信息");

        addBuiltin("std", "std", "C++ 标准库命名空间", "", Kind.NAMESPACE);
        addBuiltin("ggtool", "ggtool", "GGTool SDK 命名空间", "", Kind.NAMESPACE);
        addBuiltin("ggui_bindings", "ggui_bindings", "当前工程控件绑定命名空间", "", Kind.NAMESPACE);
    }

    private final TextMateLanguage delegate;
    private final List<Candidate> catalog;

    public CppCompletionLanguage(TextMateLanguage delegate, List<Candidate> candidates) {
        if (delegate == null) throw new IllegalArgumentException("TextMate language is required");
        this.delegate = delegate;
        this.catalog = deduplicate(candidates);
        String[] words = KEYWORDS.toArray(new String[0]);
        delegate.setCompleterKeywords(words);
    }

    /** Creates a completion language using bundled SDK data and project bindings. */
    public static CppCompletionLanguage forProject(TextMateLanguage delegate, Context context, File projectDir) {
        return new CppCompletionLanguage(delegate, loadCandidates(context, projectDir));
    }

    private static List<Candidate> loadCandidates(Context context, File projectDir) {
        List<Candidate> result = new ArrayList<>(BUILT_INS);
        if (context != null) {
            try {
                CppApiManifest manifest = CppApiManifest.load(context);
                for (CppApiManifest.Item item : manifest.items) {
                    result.add(new Candidate(item.label, leaf(item.insert), item.detail,
                            ownerOf(item.label), Kind.FUNCTION));
                }
            } catch (Exception ignored) {
                // TextMate and standard C++ completion remain available without the optional SDK.
            }
            addBundledHeaderSymbols(context, result, "cpp_sdk/ggtool.h", "ggtool::script", "GGTool SDK");
            addBundledHeaderSymbols(context, result, "cpp_sdk/ggui.h", "ggtool::ui", "GGUI SDK");
            addBundledHeaderSymbols(context, result, "cpp_sdk/ggmemory.h", "ggtool::memory", "GGMemory SDK");
        }
        if (projectDir != null) {
            File include = new File(projectDir, "include");
            addProjectHeaderSymbols(result, new File(include, "ggtool.h"), "ggtool::script", "项目 SDK");
            addProjectBindings(result, new File(include, "ggui_bindings.h"));
        }
        return deduplicate(result);
    }

    private static void addBundledHeaderSymbols(Context context, List<Candidate> result,
                                                String asset, String owner, String detail) {
        try (InputStream input = context.getAssets().open(asset)) {
            byte[] bytes = readLimited(input, 512 * 1024);
            addHeaderSymbols(result, new String(bytes, StandardCharsets.UTF_8), owner, detail);
        } catch (Exception ignored) { }
    }

    private static void addProjectHeaderSymbols(List<Candidate> result, File file,
                                                String owner, String detail) {
        if (!file.isFile()) return;
        try { addHeaderSymbols(result, CppProject.readText(file), owner, detail); }
        catch (Exception ignored) { }
    }

    private static void addHeaderSymbols(List<Candidate> result, String header,
                                         String owner, String detail) {
        Matcher declarations = DECLARATION.matcher(header);
        while (declarations.find()) {
            String name = declarations.group(1);
            if (!KEYWORDS.contains(name)) result.add(new Candidate(name, name, detail, owner, Kind.TYPE));
        }
        Matcher functions = FUNCTION.matcher(header);
        while (functions.find()) {
            String name = functions.group(1);
            if (KEYWORDS.contains(name) || name.length() < 2) continue;
            result.add(new Candidate(name, name, detail, owner, Kind.FUNCTION));
        }
        Matcher constants = Pattern.compile("\\b(?:constexpr|const)\\s+[A-Za-z_][A-Za-z0-9_:<>]*\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=").matcher(header);
        while (constants.find()) {
            result.add(new Candidate(constants.group(1), constants.group(1), detail, owner, Kind.CONSTANT));
        }
    }

    private static void addProjectBindings(List<Candidate> result, File file) {
        if (!file.isFile()) return;
        try {
            for (CppApiManifest.Item item : CppApiManifest.bindings(CppProject.readText(file))) {
                result.add(new Candidate(item.label, item.insert, item.detail, "ggui_bindings", Kind.CONSTANT));
            }
        } catch (Exception ignored) { }
    }

    private static byte[] readLimited(InputStream input, int limit) throws Exception {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int n; (n = input.read(buffer)) != -1; ) {
            if (output.size() + n > limit) throw new Exception("header too large");
            output.write(buffer, 0, n);
        }
        return output.toByteArray();
    }

    private static String ownerOf(String label) {
        int generic = label.indexOf('<');
        String value = generic >= 0 ? label.substring(0, generic) : label;
        int split = Math.max(value.lastIndexOf("::"), value.lastIndexOf('.'));
        return split < 0 ? "" : value.substring(0, split);
    }

    private static String leaf(String value) {
        String text = value == null ? "" : value;
        int generic = text.indexOf('<');
        if (generic >= 0) text = text.substring(0, generic);
        int split = Math.max(text.lastIndexOf("::"), Math.max(text.lastIndexOf('.'), text.lastIndexOf("->")));
        return split < 0 ? text : text.substring(split + (text.startsWith("->", split) ? 2 : 1));
    }

    private static List<Candidate> deduplicate(List<Candidate> input) {
        Map<String, Candidate> unique = new LinkedHashMap<>();
        for (Candidate candidate : input) {
            if (candidate == null || candidate.insertion.isEmpty()) continue;
            String key = candidate.owner + "\u0000" + candidate.insertion;
            unique.putIfAbsent(key, candidate);
        }
        return new ArrayList<>(unique.values());
    }

    private static void addKeywords(String... values) {
        for (String value : values) {
            KEYWORDS.add(value);
            addBuiltin(value, value, "C++ 关键字", "", Kind.KEYWORD);
        }
    }

    private static void addStd(String name, Kind kind, String detail) {
        addBuiltin("std::" + name, name, detail, "std", kind);
    }

    private static void addBuiltin(String label, String insertion, String detail, String owner, Kind kind) {
        BUILT_INS.add(new Candidate(label, insertion, detail, owner, kind));
    }

    @Override public AnalyzeManager getAnalyzeManager() { return delegate.getAnalyzeManager(); }
    @Override public int getInterruptionLevel() { return delegate.getInterruptionLevel(); }

    @Override
    public void requireAutoComplete(ContentReference content, CharPosition position,
                                    CompletionPublisher publisher, Bundle extraArguments)
            throws CompletionCancelledException {
        String line = content.getLine(position.line).toString();
        CppCompletionEdit.Token token = CppCompletionEdit.at(line, position.column);
        if (token.prefix.isEmpty() && token.owner.isEmpty()) return;

        String source = sourceBefore(content, position, publisher);
        if (!isCode(source)) return;
        String prefix = token.prefix;
        String owner = token.owner;
        List<CompletionItem> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (Candidate candidate : catalog) {
            publisher.checkCancelled();
            if (!matchesOwner(candidate, owner)) continue;
            if (!matchesPrefix(candidate.insertion, prefix)) continue;
            String key = candidate.owner + "\u0000" + candidate.insertion;
            if (seen.add(key)) items.add(new CppCompletionItem(candidate, prefix));
        }

        if (owner.isEmpty()) {
            for (Candidate local : localSymbols(source)) {
                if (matchesPrefix(local.insertion, prefix)
                        && seen.add(local.owner + "\u0000" + local.insertion)) {
                    items.add(new CppCompletionItem(local, prefix));
                }
            }
            addSnippets(items, prefix);
        }
        items.sort(Comparator.<CompletionItem>comparingInt(item -> rank(item, prefix))
                .thenComparing(item -> item.label.toString().toLowerCase(Locale.ROOT)));
        if (items.isEmpty()) return;
        publisher.setUpdateThreshold(0);
        publisher.addItems(items);
        publisher.updateList();
    }

    private String sourceBefore(ContentReference content, CharPosition position,
                                CompletionPublisher publisher) throws CompletionCancelledException {
        StringBuilder source = new StringBuilder();
        for (int line = 0; line < position.line; line++) {
            publisher.checkCancelled();
            source.append(content.getLine(line)).append('\n');
        }
        source.append(content.getLine(position.line).subSequence(0, position.column));
        return source.toString();
    }

    private static boolean matchesPrefix(String value, String prefix) {
        return prefix.isEmpty() || value.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static boolean matchesOwner(Candidate candidate, String owner) {
        if (owner.isEmpty()) return true;
        String normalized = owner.replaceAll("\\s+", "");
        if (normalized.equals("gs")) normalized = "ggtool::search";
        else if (normalized.startsWith("gs::")) normalized = "ggtool::search::" + normalized.substring(4);
        else if (normalized.equals("gg::memory")) normalized = "ggtool::script::memory";
        else if (normalized.startsWith("gg::memory::")) normalized = "ggtool::script::memory::" + normalized.substring(12);
        else if (normalized.equals("gh")) normalized = "ggtool::host";
        else if (normalized.startsWith("gh::")) normalized = "ggtool::host::" + normalized.substring(4);
        String candidateOwner = candidate.owner.replaceAll("\\s+", "");
        if (candidateOwner.isEmpty()) return normalized.contains(".") || normalized.contains("->");
        if (normalized.equals(candidateOwner) || normalized.endsWith("::" + candidateOwner)
                || normalized.endsWith("." + candidateOwner)) return true;
        if ((candidateOwner.equals("ggtool::script") && normalized.equals("gg"))
                || (candidateOwner.equals("gg") && normalized.endsWith("ggtool::script"))) return true;
        return candidateOwner.startsWith(normalized + "::") || candidateOwner.startsWith(normalized + ".");
    }

    private static List<Candidate> localSymbols(String source) {
        String code = maskNonCode(source);
        Map<String, Candidate> result = new LinkedHashMap<>();
        Matcher declarations = DECLARATION.matcher(code);
        while (declarations.find()) {
            String name = declarations.group(1);
            if (!KEYWORDS.contains(name)) result.put(name, new Candidate(name, name, "当前文件类型", "", Kind.TYPE));
        }
        Matcher functions = FUNCTION.matcher(code);
        while (functions.find()) {
            String name = functions.group(1);
            if (!KEYWORDS.contains(name) && name.length() > 1)
                result.put(name, new Candidate(name, name, "当前文件函数", "", Kind.FUNCTION));
        }
        Matcher identifiers = IDENTIFIER.matcher(code);
        while (identifiers.find()) {
            String name = identifiers.group();
            if (KEYWORDS.contains(name) || name.length() < 2) continue;
            result.putIfAbsent(name, new Candidate(name, name, "当前文件符号", "", Kind.VARIABLE));
        }
        return new ArrayList<>(result.values());
    }

    private static String maskNonCode(String source) {
        StringBuilder result = new StringBuilder(source.length());
        int state = 0; // 0 code, 1 line comment, 2 block comment, 3 string, 4 char
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : 0;
            if (state == 0) {
                if (c == '/' && next == '/') { result.append("  "); i++; state = 1; }
                else if (c == '/' && next == '*') { result.append("  "); i++; state = 2; }
                else if (c == '"') { result.append(' '); state = 3; }
                else if (c == '\'') { result.append(' '); state = 4; }
                else result.append(c);
            } else if (state == 1) {
                if (c == '\n') { result.append('\n'); state = 0; } else result.append(' ');
            } else if (state == 2) {
                if (c == '*' && next == '/') { result.append("  "); i++; state = 0; }
                else result.append(c == '\n' ? '\n' : ' ');
            } else {
                if (c == '\\' && i + 1 < source.length()) { result.append("  "); i++; }
                else if ((state == 3 && c == '"') || (state == 4 && c == '\'')) { result.append(' '); state = 0; }
                else result.append(c == '\n' ? '\n' : ' ');
            }
        }
        return result.toString();
    }

    private static boolean isCode(String source) {
        String masked = maskNonCode(source);
        int lastNewline = masked.lastIndexOf('\n');
        String current = masked.substring(lastNewline + 1);
        return !current.trim().startsWith("//") && !isInsideUnterminatedCommentOrString(source);
    }

    private static boolean isInsideUnterminatedCommentOrString(String source) {
        int state = 0;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : 0;
            if (state == 0) {
                if (c == '/' && next == '/') { state = 1; i++; }
                else if (c == '/' && next == '*') { state = 2; i++; }
                else if (c == '"') state = 3;
                else if (c == '\'') state = 4;
            } else if (state == 1) {
                if (c == '\n') state = 0;
            } else if (state == 2) {
                if (c == '*' && next == '/') { state = 0; i++; }
            } else if (c == '\\') i++;
            else if ((state == 3 && c == '"') || (state == 4 && c == '\'')) state = 0;
        }
        return state != 0;
    }

    private static void addSnippets(List<CompletionItem> items, String prefix) {
        if (prefix.length() < 2) return;
        String[][] snippets = {
                {"if", "if 条件", "if (${1:condition}) {\n    $0\n}"},
                {"for", "for 循环", "for (${1:auto &item} : ${2:items}) {\n    $0\n}"},
                {"while", "while 循环", "while (${1:condition}) {\n    $0\n}"},
                {"switch", "switch 分支", "switch (${1:value}) {\n    case ${2:0}:\n        $0\n        break;\n}"},
                {"try", "try/catch", "try {\n    ${1:body}\n} catch (const std::exception &${2:error}) {\n    $0\n}"},
                {"func", "函数定义", "${1:void} ${2:name}(${3:args}) {\n    $0\n}"}
        };
        for (String[] snippet : snippets) {
            if (snippet[0].startsWith(prefix)) {
                items.add(new SimpleSnippetCompletionItem(snippet[1], "C++ 代码块",
                        new SnippetDescription(prefix.length(), CodeSnippetParser.parse(snippet[2]), true)));
            }
        }
    }

    private static int rank(CompletionItem item, String prefix) {
        String label = item instanceof CppCompletionItem
                ? ((CppCompletionItem) item).candidate.insertion : item.label.toString();
        if (item instanceof SimpleSnippetCompletionItem) return 5;
        if (label.equals(prefix)) return 0;
        if (label.startsWith(prefix)) {
            if (label.contains("::")) return 1;
            return 2;
        }
        if (label.regionMatches(true, 0, prefix, 0, prefix.length())) return 3;
        return 6;
    }

    public static void configureCompletion(CodeEditor editor) {
        editor.getProps().cancelCompletionNs = 0L;
    }

    @Override public int getIndentAdvance(ContentReference content, int line, int column) { return delegate.getIndentAdvance(content, line, column); }
    @Override public boolean useTab() { return delegate.useTab(); }
    @Override public Formatter getFormatter() { return delegate.getFormatter(); }
    @Override public SymbolPairMatch getSymbolPairs() { return delegate.getSymbolPairs(); }
    @Override public NewlineHandler[] getNewlineHandlers() { return delegate.getNewlineHandlers(); }
    @Override public void destroy() { delegate.destroy(); }

    private static final class CppCompletionItem extends CompletionItem {
        private final Candidate candidate;

        CppCompletionItem(Candidate candidate, String prefix) {
            super(candidate.label, candidate.detail);
            this.candidate = candidate;
            this.prefixLength = prefix.length();
            this.kind = toCompletionKind(candidate.kind);
            this.sortText = candidate.kind == Kind.FUNCTION ? "0_" + candidate.label : "1_" + candidate.label;
        }

        @Override
        public void performCompletion(CodeEditor editor, Content content, int line, int column) {
            int start = Math.max(0, column - prefixLength);
            content.replace(line, start, line, column, candidate.insertion);
            editor.setSelection(line, start + candidate.insertion.length());
        }

        private static CompletionItemKind toCompletionKind(Kind kind) {
            switch (kind) {
                case FUNCTION: return CompletionItemKind.Function;
                case TYPE: return CompletionItemKind.Class;
                case CONSTANT: return CompletionItemKind.Constant;
                case KEYWORD: return CompletionItemKind.Keyword;
                case NAMESPACE: return CompletionItemKind.Module;
                default: return CompletionItemKind.Text;
            }
        }
    }
}
