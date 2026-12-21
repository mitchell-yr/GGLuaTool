package mituran.gglua.tool.editor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import mituran.gglua.tool.editor.LuaCompletionCatalog.Entry;
import mituran.gglua.tool.editor.LuaCompletionCatalog.Kind;

/** Tolerates incomplete statements while typing. Offsets are UTF-16 editor offsets. */
public final class LuaStructure {
    private static final Pattern TOKEN = Pattern.compile(
            "--(?:\\[(=*)\\[)?|\\[(=*)\\[|['\"]|[\\p{L}_][\\p{L}\\d_]*|\\.\\.\\.?|==|~=|>=|<=|\\S");
    private static final class Token {
        final String text;
        final int offset;
        Token(String text, int offset) { this.text = text; this.offset = offset; }
    }

    public static final class Block {
        public final String name;
        public final int start;
        public int end = -1;
        final Map<String, Symbol> variables = new LinkedHashMap<>();
        Block(String name, int start) { this.name = name; this.start = start; }
    }

    private static final class Symbol {
        final int start;
        String module;
        String params;
        final Map<String, Symbol> fields = new LinkedHashMap<>();
        Symbol(int start) { this.start = start; }
    }

    private static final class Call {
        final Entry function;
        int argument;
        Call(Entry function) { this.function = function; }
    }

    private final List<Token> tokens = new ArrayList<>();
    private final Deque<Block> scopes = new ArrayDeque<>();
    private final Deque<Call> calls = new ArrayDeque<>();
    public final List<Block> blocks = new ArrayList<>();
    private boolean inCode = true;

    public LuaStructure(String source) {
        scopes.push(new Block("", 0));
        lex(source);
        for (int i = 0; i < tokens.size(); i++) visit(i);
    }

    private void lex(String source) {
        Matcher matcher = TOKEN.matcher(source);
        int i = 0;
        while (matcher.find(i)) {
            String token = matcher.group();
            int start = matcher.start();
            i = matcher.end();
            String equals = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (equals != null) {
                String close = "]" + equals + "]";
                int end = source.indexOf(close, i);
                if (end < 0) { inCode = false; return; }
                i = end + close.length();
                if (token.startsWith("--")) continue;
                token = "\"\"";
            } else if (token.equals("--")) {
                i = source.indexOf('\n', i);
                if (i < 0) { inCode = false; return; }
                continue;
            } else if (token.equals("'") || token.equals("\"")) {
                boolean closed = false;
                while (i < source.length()) {
                    char c = source.charAt(i++);
                    if (c == '\\') i = Math.min(i + 1, source.length());
                    else if (c == token.charAt(0)) { closed = true; break; }
                    else if (c == '\n') break;
                }
                if (!closed && i == source.length() && source.charAt(i - 1) != '\n') {
                    inCode = false;
                    return;
                }
                token = source.substring(start, i);
            }
            tokens.add(new Token(token, start));
            if (i == source.length()) return;
        }
    }

    private String at(int i) {
        return i < 0 || i >= tokens.size() ? "" : tokens.get(i).text;
    }

    private static boolean id(String s) {
        return !s.isEmpty() && (Character.isLetter(s.charAt(0)) || s.charAt(0) == '_');
    }

    private Symbol lookup(String name) {
        for (Block block : scopes) {
            Symbol symbol = block.variables.get(name);
            if (symbol != null) return symbol;
        }
        return null;
    }

    private Symbol declare(int i, boolean local) {
        Symbol symbol = local ? null : lookup(at(i));
        if (symbol == null) {
            symbol = new Symbol(tokens.get(i).offset);
            (local ? scopes.peek() : scopes.getLast()).variables.put(at(i), symbol);
        }
        return symbol;
    }

    private void open(String name, int i) {
        Block block = new Block(name, tokens.get(i).offset);
        blocks.add(block);
        scopes.push(block);
    }

    private void visit(int i) {
        String word = at(i);
        switch (word) {
            case "local":
                for (int j = i + 1; id(at(j)) && !at(j).equals("function"); j += 2) {
                    declare(j, true);
                    if (!at(j + 1).equals(",")) break;
                }
                break;
            case "function":
                function(i);
                break;
            case "for":
                open(word, i);
                for (int j = i + 1; id(at(j)); j += 2) {
                    declare(j, true);
                    if (!at(j + 1).equals(",")) break;
                }
                break;
            case "if": case "while": case "repeat":
                open(word, i);
                break;
            case "do":
                if (!scopes.peek().name.equals("for") && !scopes.peek().name.equals("while")) open(word, i);
                break;
            case "else": case "elseif":
                if (scopes.peek().name.equals("if")) scopes.peek().variables.clear();
                break;
            case "end": case "until":
                if (scopes.size() > 1) scopes.pop().end = tokens.get(i).offset + word.length();
                break;
            case "(":
                calls.push(new Call(resolveCall(i)));
                break;
            case "{": case "[":
                calls.push(new Call(null));
                break;
            case ")": case "}": case "]":
                if (!calls.isEmpty()) calls.pop();
                break;
            case ",":
                if (!calls.isEmpty()) calls.peek().argument++;
                break;
            case "=":
                if (id(at(i - 1))) assignment(i);
                break;
        }
    }

    private void assignment(int i) {
        String name = at(i - 1);
        if (at(i - 2).equals(".")) {
            Symbol parent = lookup(at(i - 3));
            if (parent != null) parent.fields.put(name, new Symbol(tokens.get(i - 1).offset));
            return;
        }
        if (!calls.isEmpty() && calls.peek().function == null && !at(i - 2).equals("local")) return;
        Symbol target = declare(i - 1, false);
        String value = at(i + 1);
        if (value.equals("{")) {
            int depth = 1;
            for (int j = i + 2; j < tokens.size() && depth > 0; j++) {
                String key = at(j);
                if (key.equals("{")) depth++;
                else if (key.equals("}")) depth--;
                else if (depth == 1 && id(key) && at(j + 1).equals("="))
                    target.fields.put(key, new Symbol(tokens.get(j).offset));
            }
        } else if (value.equals("require")) {
            String literal = at(i + (at(i + 2).equals("(") ? 3 : 2));
            if (literal.length() >= 2 && (literal.startsWith("'") || literal.startsWith("\"")))
                target.module = literal.substring(1, literal.length() - 1);
        } else if (!at(i + 2).equals(".") && !at(i + 2).equals("(")) {
            Entry builtin = LuaBuiltins.global(value);
            Symbol other = lookup(value);
            if (builtin != null && builtin.kind == Kind.MODULE) target.module = value;
            else if (other != null) {
                target.module = other.module;
                target.fields.putAll(other.fields);
            }
        }
    }

    private void function(int i) {
        int j = i + 1;
        String name = "";
        Symbol symbol = null;
        if (id(at(j))) {
            name = at(j);
            symbol = declare(j++, at(i - 1).equals("local"));
            while ((at(j).equals(".") || at(j).equals(":")) && id(at(j + 1))) {
                name += at(j) + at(j + 1);
                Symbol method = new Symbol(tokens.get(j + 1).offset);
                symbol.fields.put(at(j + 1), method);
                symbol = method;
                j += 2;
            }
        } else if (at(i - 1).equals("=") && id(at(i - 2))) {
            name = at(i - 2);
            symbol = lookup(name);
        }
        open("function " + name, i);
        if (!at(j).equals("(")) return;
        List<String> params = new ArrayList<>();
        while (++j < tokens.size() && (id(at(j)) || at(j).equals("..."))) {
            params.add(at(j));
            if (id(at(j))) declare(j, true);
            if (!at(j + 1).equals(",")) break;
            j++;
        }
        if (symbol != null) symbol.params = String.join(", ", params);
    }

    private static Entry entry(String name, Symbol symbol) {
        if (symbol.params == null) return new Entry(name, name, "变量", null, name, Kind.FIELD, name.length());
        String signature = name + "(" + symbol.params + ")";
        return new Entry(name, name + "()", "自定义函数", signature, signature, Kind.FUNCTION,
                name.length() + (symbol.params.isEmpty() ? 2 : 1));
    }

    List<Entry> members(String owner, String prefix) {
        Symbol table = lookup(owner);
        if (table != null && table.module == null) return entries(table.fields, prefix);
        return new LuaCompletionCatalog.Query(table == null ? owner : table.module, prefix).members();
    }

    private static List<Entry> entries(Map<String, Symbol> symbols, String prefix) {
        List<Entry> result = new ArrayList<>();
        for (Map.Entry<String, Symbol> pair : symbols.entrySet()) {
            if (pair.getKey().regionMatches(true, 0, prefix, 0, prefix.length()))
                result.add(entry(pair.getKey(), pair.getValue()));
        }
        return result;
    }

    List<Entry> names(String prefix) {
        Map<String, Symbol> visible = new LinkedHashMap<>();
        for (Block scope : scopes) scope.variables.forEach(visible::putIfAbsent);
        return entries(visible, prefix);
    }

    private Entry resolveCall(int i) {
        String name = at(i - 1);
        if (!id(name) || at(i - 2).equals("function")) return null;
        if (at(i - 2).equals(".") || at(i - 2).equals(":")) {
            for (Entry e : members(at(i - 3), name)) if (e.label.equals(name)) return e;
            return null;
        }
        Symbol local = lookup(name);
        return local == null ? LuaBuiltins.global(name) : entry(name, local);
    }

    public int definition(String name) {
        String[] path = name.split("[.:]");
        Symbol symbol = lookup(path[0]);
        for (int i = 1; i < path.length && symbol != null; i++) symbol = symbol.fields.get(path[i]);
        return symbol == null ? -1 : symbol.start;
    }

    boolean inCode() { return inCode; }

    private Call active() {
        for (Call call : calls) if (call.function != null && call.function.callable) return call;
        return null;
    }

    public String hint() {
        Call call = active();
        if (call == null || call.function.signature == null) return "";
        List<LuaParameter> params = LuaParameter.parse(call.function.signature);
        if (params.isEmpty()) return call.function.label + "  ·  无需参数";
        int index = Math.min(call.argument, params.size() - 1);
        LuaParameter p = params.get(index);
        if (call.argument > index && !p.name.equals("...")) return "";
        String value = p.defaultValue == null ? (p.optional ? "可选" : "必填") : "默认 " + p.defaultValue;
        return call.function.label + "   " + (index + 1) + "/" + params.size() + "   " + p.name + " · " + value;
    }

    String priority() {
        Call call = active();
        if (call == null || call.function.signature == null || !call.function.signature.startsWith("gg.")) return "";
        List<LuaParameter> args = LuaParameter.parse(call.function.signature);
        if (call.argument >= args.size()) return "";
        String label = call.function.label;
        switch (args.get(call.argument).name) {
            case "type": return label.equals("disasm") ? "ASM_" : "TYPE_";
            case "ranges": return "REGION_";
            case "pointer": return "POINTER_";
            case "mode": return "PROT_";
            case "sign": return label.contains("Fuzzy") ? "SIGN_FUZZY_" : "SIGN_";
            case "flags": return label.equals("loadList") ? "LOAD_" : label.equals("saveList") ? "SAVE_" : "DUMP_";
            default: return "";
        }
    }
}
