package mituran.gglua.tool.cppstudio;

import org.luaj.vm2.ast.Chunk;
import org.luaj.vm2.ast.Exp;
import org.luaj.vm2.ast.FuncBody;
import org.luaj.vm2.ast.NameResolver;
import org.luaj.vm2.ast.Stat;
import org.luaj.vm2.parser.LuaParser;
import org.luaj.vm2.parser.LuaParserTokenManager;
import org.luaj.vm2.parser.ParseException;
import org.luaj.vm2.parser.SimpleCharStream;
import org.luaj.vm2.parser.Token;
import org.luaj.vm2.parser.TokenMgrError;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Function;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.ParseFailure;

/** Source coordinates in the editor are UTF-16 indexes, including CRLF and tabs. */
final class LuaFunctionParser extends LuaParserTokenManager {
    private final List<Integer> lines = new ArrayList<>();
    private final String source;

    private LuaFunctionParser(SimpleCharStream stream, String source) {
        super(stream);
        this.source = source;
        lines.add(0);
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\r' && i + 1 < source.length() && source.charAt(i + 1) == '\n') i++;
            if (c == '\r' || c == '\n') lines.add(i + 1);
            // LuaJ stores AST columns in a short.
            else if (i - lines.get(lines.size() - 1) >= 65535)
                throw new ParseFailure(lines.size(), "单行过长，请先换行再转换");
        }
    }

    static List<Function> parse(String source) {
        if (source.length() > 1024 * 1024) throw new ParseFailure(1, "脚本过大，请先拆分再转换");
        // This JavaCC grammar only recognizes ASCII names. Mask letters at equal width,
        // then restore each complete identifier from the original token span below.
        char[] chars = source.toCharArray();
        if (chars[0] == '\ufeff') chars[0] = ' ';
        for (int i = 0; i < chars.length; i++)
            if (chars[i] > 127 && Character.isLetterOrDigit(chars[i])) chars[i] = '_';
        LuaParser parser = new LuaParser(new StringReader(new String(chars) + "\n"));
        SimpleCharStream stream = parser.getCharStream();
        LuaFunctionParser tokens = new LuaFunctionParser(stream, source);
        parser.token_source = tokens;
        try {
            Chunk chunk = parser.Chunk();
            chunk.accept(new NameResolver());
            return tokens.declarations(chunk);
        } catch (ParseException error) {
            Token next = error.currentToken == null ? null : error.currentToken.next;
            int line = next == null ? stream.getEndLine() : next.beginLine;
            throw new ParseFailure(Math.min(line, tokens.lines.size()),
                    next != null && next.kind == EOF ? "脚本未结束，请检查括号或 end"
                            : "无法解析 Lua 语法，请检查此处和上一条语句");
        } catch (TokenMgrError error) {
            throw new ParseFailure(Math.min(stream.getEndLine(), tokens.lines.size()),
                    "无法识别字符、字符串或注释，请检查脚本");
        } catch (StackOverflowError error) {
            throw new ParseFailure(stream.getEndLine(), "表达式嵌套过深，无法解析");
        }
    }

    @Override public Token getNextToken() {
        Token t = super.getNextToken();
        if (t.kind == NAME || t.kind == STRING || t.kind == CHARSTRING
                || (t.kind >= LONGSTRING0 && t.kind <= LONGSTRINGN)) {
            String raw = source.substring(lines.get(t.beginLine - 1) + t.beginColumn - 1,
                    lines.get(t.endLine - 1) + t.endColumn);
            if (t.kind == NAME) {
                if (Character.isDigit(raw.charAt(0))) throw new ParseFailure(t.beginLine, "名称不能以数字开头");
                t.image = raw;
            } else {
                raw = raw.replace("\r\n", "\n").replace('\r', '\n');
                if (raw.startsWith("[")) {
                    int first = raw.indexOf('[', 1) + 1;
                    if (raw.charAt(first) == '\n') raw = raw.substring(0, first) + raw.substring(first + 1);
                } else {
                    checkEscapes(raw, t.beginLine);
                }
                // LuaJ Str.unquote consumes one byte per Java character.
                t.image = new String(raw.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
            }
        }
        return t;
    }

    private static void checkEscapes(String text, int line) {
        for (int i = 1; i < text.length() - 1; i++) {
            if (text.charAt(i) != '\\') continue;
            char c = text.charAt(++i);
            if (c >= '0' && c <= '9') {
                int start = i;
                while (i - start < 2 && text.charAt(i + 1) >= '0' && text.charAt(i + 1) <= '9') i++;
                if (Integer.parseInt(text.substring(start, i + 1)) <= 255) continue;
            } else if ("abfnrtv\\'\"\n".indexOf(c) >= 0) continue;
            throw new ParseFailure(line, "字符串包含转换器不支持的转义");
        }
    }

    private List<Function> declarations(Chunk chunk) {
        List<Function> functions = new ArrayList<>();
        for (Stat s : chunk.block.stats) {
            String name;
            FuncBody body;
            if (s instanceof Stat.FuncDef def) {
                name = def.name.name.name;
                if (def.name.dots != null) name += "." + String.join(".", def.name.dots);
                if (def.name.method != null) name += ":" + def.name.method;
                body = def.body;
            } else if (s instanceof Stat.LocalFuncDef def) {
                name = def.name.name;
                body = def.body;
            } else if (s instanceof Stat.LocalAssign a && a.names.size() == 1
                    && a.values != null && a.values.size() == 1 && a.values.get(0) instanceof Exp.AnonFuncDef def) {
                name = a.names.get(0).name;
                body = def.body;
            } else if (s instanceof Stat.Assign a && a.vars.size() == 1
                    && a.vars.get(0) instanceof Exp.NameExp var && a.exps.size() == 1
                    && a.exps.get(0) instanceof Exp.AnonFuncDef def) {
                name = var.name.name;
                body = def.body;
            } else continue;
            int start = lines.get(s.beginLine - 1) + Short.toUnsignedInt(s.beginColumn) - 1;
            int end = lines.get(s.endLine - 1) + Short.toUnsignedInt(s.endColumn);
            functions.add(new Function(source, name, body, s, start, end));
        }
        return Collections.unmodifiableList(functions);
    }
}
