package mituran.gglua.tool.cppstudio;

import org.luaj.vm2.Lua;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.ast.Block;
import org.luaj.vm2.ast.Exp;
import org.luaj.vm2.ast.Name;
import org.luaj.vm2.ast.Stat;
import org.luaj.vm2.ast.TableConstructor;
import org.luaj.vm2.ast.TableField;
import org.luaj.vm2.ast.Visitor;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * C++17 backend for closed expressions and typed locals.
 *
 * <p>Pure calculation functions keep the original small entry point.  A
 * function containing GGLua memory calls is emitted as a real GGTool module
 * (gg::Result run + GG_MODULE) that delegates result-set semantics to
 * {@code gg::runtime::Context}.  A failed pass publishes no source.</p>
 */
final class LuaCppEmitter {
    static final class Unsupported extends RuntimeException {
        final int line;
        Unsupported(int line, String message) {
            super(message);
            this.line = line;
        }
    }

    private enum Type { NUMBER, BOOLEAN, STRING, RESULT_LIST, RESULT_ROW }
    private record Value(Type type, String code) {}

    private static final Set<String> MEMORY_API = new HashSet<>(Arrays.asList(
            "clearResults", "searchNumber", "refineNumber", "getResults",
            "getResultsCount", "editAll", "setValues", "setRanges"));

    private final Deque<Map<String, Value>> scopes = new ArrayDeque<>();
    private final StringBuilder out = new StringBuilder();
    private int indent, line, nextId;
    private boolean usesLoop;
    private boolean memoryMode;
    private Exp.FuncCall toast;

    String emit(GgLuaCppConverter.Function function, Exp.FuncCall toast) {
        this.toast = toast;
        line = function.line();
        scopes.push(new HashMap<>());
        memoryMode = usesMemoryApi(function);
        if (memoryMode) {
            write("#include \"ggsearch.h\"");
            write("#include \"gglua_runtime.h\"");
            write("");
            write("#include <string>");
            write("#include <vector>");
            write("");
            write("namespace gg = ggtool::script;");
            write("");
            write("// Lua  " + function.name() + "(" + function.parameters() + ")");
            write("gg::Result run(gg::Context& ctx) {");
            indent++;
            write("(void)ctx;");
            write("gg::runtime::Context rt;");
            if (function.body.parlist.names != null && !function.body.parlist.names.isEmpty())
                throw new Unsupported(function.line(), "含 gg 内存调用的函数暂不支持参数");
        } else {
            write("#include <cmath>");
            write("#include <iomanip>");
            write("#include <locale>");
            write("#include <sstream>");
            write("#include <string>");
            write("");
            write("// Lua  " + function.name() + "(" + function.parameters() + ")");
            write("int gg_user_entry(const std::string &input, std::string &output) {");
            indent++;
            List<Name> params = function.body.parlist.names;
            if (params.isEmpty()) {
                write("(void)input;");
            } else {
                write("std::istringstream args(input);");
                write("args.imbue(std::locale::classic());");
                for (Name param : params) {
                    String id = declare(param.name, Type.NUMBER);
                    write("double " + id + " = 0.0;  // " + param.name);
                    write("if (!(args >> " + id + ") || !std::isfinite(" + id + ")) {");
                    write("    output = \"Expected finite numeric arguments\"; return 1;");
                    write("}");
                }
                write("if (!(args >> std::ws).eof()) { output = \"Extra input\"; return 1; }");
            }
        }
        int budgetPosition = out.length();
        boolean returns = block(function.body.block);
        if (memoryMode) {
            write("return gg::ok(rt.message());");
        } else if (!returns) {
            throw new Unsupported(function.endLine(), "每条执行路径都需要返回一个值");
        }
        if (usesLoop) out.insert(budgetPosition, "    int remaining = 1000000;\n");
        indent--;
        write("}");
        if (memoryMode) {
            write("");
            write("GG_MODULE(run)");
        }
        return out.toString();
    }

    private void write(String text) {
        for (int i = 0; i < indent; i++) out.append("    ");
        out.append(text).append('\n');
        if (out.length() > 512 * 1024) throw unsupported("生成的模块过大，请拆分函数");
    }

    private Unsupported unsupported(String message) { return new Unsupported(line, message); }

    private String declare(String name, Type type) {
        String id = "v" + ++nextId;
        scopes.peek().put(name, new Value(type, id));
        return id;
    }

    private Value resolve(String name) {
        for (Map<String, Value> scope : scopes) {
            Value value = scope.get(name);
            if (value != null) return value;
        }
        throw unsupported("依赖函数外的变量 " + name);
    }

    private boolean block(Block block) {
        scopes.push(new HashMap<>());
        boolean returns = false;
        for (Stat stat : block.stats) {
            if (stat.beginLine > 0) line = stat.beginLine;
            returns |= statement(stat);
        }
        scopes.pop();
        return returns;
    }

    private boolean statement(Stat stat) {
        if (stat instanceof Stat.LocalAssign local) {
            if (local.names.size() != 1 || local.values == null || local.values.size() != 1)
                throw unsupported("局部变量需要逐个声明并赋初值");
            Exp init = local.values.get(0);
            String name = local.names.get(0).name;
            if (init instanceof Exp.FuncCall call && isGgCall(call, "getResults")) {
                String id = "v" + ++nextId;
                scopes.peek().put(name, new Value(Type.RESULT_LIST, id));
                write("GG_TRY(" + id + ", rt.getResults(" + getResultsArgs(call) + "));  // " + name);
                return false;
            }
            // The initializer still sees the old binding in 'local x = x + 1'.
            Value initValue = expression(init);
            String id = declare(name, initValue.type);
            write("[[maybe_unused]] auto " + id + " = " + initValue.code + ";  // " + name);
        } else if (stat instanceof Stat.Assign assign) {
            if (assign.vars.size() != 1 || assign.exps.size() != 1
                    || !(assign.vars.get(0) instanceof Exp.NameExp var))
                throw unsupported("只支持对单个局部变量赋值");
            Value dest = resolve(var.name.name);
            Value rhs = expression(assign.exps.get(0));
            if (rhs.type != dest.type) throw unsupported("变量 " + var.name.name + " 的类型发生变化");
            write(dest.code + " = " + rhs.code + ";");
        } else if (stat instanceof Stat.FuncCallStat callStat) {
            Exp.FuncCall call = callStat.funccall;
            if (call == toast) {
                Value text = expression(toast.args.exps.get(0));
                if (text.type != Type.STRING) throw unsupported("提示内容需要是字符串");
                write("// gg.toast 的文本改为模块输出");
                write("output = " + text.code + ";");
                write("return 0;");
                return true;
            }
            if (memoryMode && isGgCall(call)) {
                memoryStatement(call);
            } else if (!memoryMode) {
                String name = ggCallName(call);
                if ("toast".equals(name)) throw unsupported("gg.toast · 需要提示界面");
                if ("alert".equals(name)) throw unsupported("gg.alert · 需要阻塞式对话框");
                throw unsupported("不支持此控制流或语句（" + stat.getClass().getSimpleName() + "）");
            } else {
                throw unsupported("不支持此控制流或语句（" + stat.getClass().getSimpleName() + "）");
            }
        } else if (stat instanceof Stat.Return result) {
            if (memoryMode)
                throw unsupported("含 gg 内存调用的函数暂不支持显式 return");
            if (result.values == null || result.values.size() != 1)
                throw unsupported("需要恰好一个返回值");
            Value value = expression(result.values.get(0));
            switch (value.type) {
                case NUMBER -> {
                    write("const double result = " + value.code + ";");
                    write("if (!std::isfinite(result)) { output = \"Non-finite result\"; return 2; }");
                    write("std::ostringstream text;");
                    write("text.imbue(std::locale::classic());");
                    write("text << std::setprecision(17) << result;");
                    write("output = text.str();");
                }
                case BOOLEAN -> write("output = " + value.code + " ? \"true\" : \"false\";");
                case STRING -> write("output = " + value.code + ";");
                default -> throw unsupported("不支持的返回值类型");
            }
            write("return 0;");
            return true;
        } else if (stat instanceof Stat.IfThenElse branch) {
            boolean returns = branch("if", branch.ifexp, branch.ifblock);
            if (branch.elseifblocks != null)
                for (int i = 0; i < branch.elseifblocks.size(); i++)
                    returns &= branch("else if", branch.elseifexps.get(i), branch.elseifblocks.get(i));
            if (branch.elseblock == null) return false;
            write("else {");
            returns &= nested(branch.elseblock);
            return returns;
        } else if (stat instanceof Stat.NumericFor loop) {
            numericFor(loop);
        } else if (stat instanceof Block scope) {
            write("{");
            return nested(scope);
        } else {
            throw unsupported("不支持此控制流或语句（" + stat.getClass().getSimpleName() + "）");
        }
        return false;
    }

    private boolean branch(String keyword, Exp condition, Block body) {
        String code = typed(condition, Type.BOOLEAN);
        // Unary and binary expressions already have a complete outer pair.
        if (!code.startsWith("(")) code = "(" + code + ")";
        write(keyword + " " + code + " {");
        return nested(body);
    }

    private boolean nested(Block body) {
        indent++;
        boolean returns = block(body);
        indent--;
        write("}");
        return returns;
    }

    private void numericFor(Stat.NumericFor loop) {
        usesLoop = true;
        // Evaluate bounds once in the outer scope. Rebinding the visible loop variable
        // must not change the hidden control variable or another loop's budget.
        String start = typed(loop.initial, Type.NUMBER);
        String limit = typed(loop.limit, Type.NUMBER);
        String step = loop.step == null ? "1.0" : typed(loop.step, Type.NUMBER);
        write("{");
        indent++;
        write("const double first = " + start + ", limit = " + limit + ", step = " + step + ";");
        if (memoryMode) {
            write("if (!std::isfinite(first) || !std::isfinite(limit) || !std::isfinite(step) || step == 0.0) {");
            write("    return gg::fail(gg::Code::InvalidQuery, \"Invalid loop bounds\");");
            write("}");
        } else {
            write("if (!std::isfinite(first) || !std::isfinite(limit) || !std::isfinite(step) || step == 0.0) {");
            write("    output = \"Invalid loop bounds\"; return 2;");
            write("}");
        }
        write("for (double i = first; (step > 0.0 ? i <= limit : i >= limit); i += step) {");
        indent++;
        if (memoryMode) {
            write("if (--remaining < 0) { return gg::fail(gg::Code::Internal, \"Iteration limit\"); }");
        } else {
            write("if (--remaining < 0) { output = \"Iteration limit\"; return 2; }");
        }
        scopes.push(new HashMap<>());
        String id = declare(loop.name.name, Type.NUMBER);
        write("[[maybe_unused]] double " + id + " = i;  // " + loop.name.name);
        block(loop.block);
        scopes.pop();
        indent--;
        write("}");
        indent--;
        write("}");
    }

    private String typed(Exp exp, Type expected) {
        Value value = expression(exp);
        if (value.type != expected)
            throw unsupported(expected == Type.NUMBER ? "需要数值表达式" : "条件需要布尔表达式");
        return value.code;
    }

    private Value expression(Exp exp) {
        if (exp.beginLine > 0) line = exp.beginLine;
        if (exp instanceof Exp.NameExp name) return resolve(name.name.name);
        if (exp instanceof Exp.ParensExp p) return expression(p.exp);
        if (exp instanceof Exp.Constant c) {
            switch (c.value.type()) {
                case LuaValue.TBOOLEAN: return new Value(Type.BOOLEAN, Boolean.toString(c.value.toboolean()));
                case LuaValue.TNUMBER:
                    double value = c.value.todouble();
                    if (!Double.isFinite(value) || Math.abs(value) >= 0x1p53)
                        throw unsupported("数字超出支持的精度范围");
                    return new Value(Type.NUMBER, Double.toString(value));
                case LuaValue.TSTRING: return new Value(Type.STRING, literal(c.value.checkstring()));
                default: throw unsupported("不支持 nil 或无效常量");
            }
        }
        if (exp instanceof Exp.FieldExp field) {
            if (isGlobalGg(field.lhs)) {
                Double constant = ggConstant(field.name.name);
                if (constant != null) return new Value(Type.NUMBER, Double.toString(constant));
                throw unsupported("未知的 gg 常量 " + field.name.name);
            }
            Value owner = expression(field.lhs);
            if (owner.type == Type.RESULT_ROW) {
                String name = field.name.name;
                if (!name.equals("address") && !name.equals("value") && !name.equals("flags"))
                    throw unsupported("结果行没有字段 " + name);
                return new Value(Type.NUMBER, "(" + owner.code + ")." + name);
            }
            throw unsupported("不支持此字段访问 " + field.name.name);
        }
        if (exp instanceof Exp.IndexExp index) {
            Value owner = expression(index.lhs);
            if (owner.type != Type.RESULT_LIST)
                throw unsupported("暂只支持用数组下标访问结果表");
            Value key = expression(index.exp);
            if (key.type != Type.NUMBER) throw unsupported("结果表下标需要数字");
            return new Value(Type.RESULT_ROW,
                    "(" + owner.code + ")[static_cast<std::size_t>((" + key.code + ") - 1.0)]");
        }
        if (exp instanceof Exp.UnopExp u) {
            if (u.op == Lua.OP_UNM) return new Value(Type.NUMBER, "(-" + typed(u.rhs, Type.NUMBER) + ")");
            if (u.op == Lua.OP_NOT) return new Value(Type.BOOLEAN, "(!" + typed(u.rhs, Type.BOOLEAN) + ")");
            if (u.op == Lua.OP_LEN) {
                Value operand = expression(u.rhs);
                if (operand.type == Type.STRING || operand.type == Type.RESULT_LIST)
                    return new Value(Type.NUMBER,
                            "static_cast<double>((" + operand.code + ").size())");
                throw unsupported("长度运算需要字符串或结果表");
            }
        }
        if (exp instanceof Exp.BinopExp b) {
            Value left = expression(b.lhs);
            Value right = expression(b.rhs);
            if (b.op == Lua.OP_BOR || b.op == Lua.OP_BAND || b.op == Lua.OP_BXOR) {
                if (left.type != Type.NUMBER || right.type != Type.NUMBER)
                    throw unsupported("位运算仅支持数值");
                String op = b.op == Lua.OP_BOR ? "|" : b.op == Lua.OP_BAND ? "&" : "^";
                return new Value(Type.NUMBER,
                        "(static_cast<double>(static_cast<long long>(" + left.code + ") "
                        + op + " static_cast<long long>(" + right.code + ")))");
            }
            String op = switch (b.op) {
                case Lua.OP_ADD -> "+";
                case Lua.OP_SUB -> "-";
                case Lua.OP_MUL -> "*";
                case Lua.OP_DIV -> "/";
                case Lua.OP_LT -> "<";
                case Lua.OP_LE -> "<=";
                case Lua.OP_GT -> ">";
                case Lua.OP_GE -> ">=";
                case Lua.OP_EQ -> "==";
                case Lua.OP_NEQ -> "!=";
                case Lua.OP_AND -> "&&";
                case Lua.OP_OR -> "||";
                default -> throw unsupported("暂不支持此二元运算符");
            };
            if (left.type != right.type) throw unsupported("运算符 " + op + " 两侧类型不同");
            if (b.op == Lua.OP_AND || b.op == Lua.OP_OR) {
                if (left.type != Type.BOOLEAN) throw unsupported("逻辑运算仅支持布尔值");
            } else if (b.op != Lua.OP_EQ && b.op != Lua.OP_NEQ && left.type != Type.NUMBER) {
                throw unsupported("算术和大小比较仅支持数值");
            }
            Type result = switch (b.op) {
                case Lua.OP_ADD, Lua.OP_SUB, Lua.OP_MUL, Lua.OP_DIV -> Type.NUMBER;
                default -> Type.BOOLEAN;
            };
            return new Value(result, "(" + left.code + " " + op + " " + right.code + ")");
        }
        if (exp instanceof Exp.FuncCall call) {
            if (isGgCall(call, "getResultsCount") && argList(call).isEmpty())
                return new Value(Type.NUMBER, "static_cast<double>(rt.getResultsCount())");
            if (isGgCall(call))
                throw unsupported("gg." + ggCallName(call) + " 只能作为独立语句或赋给局部变量");
        }
        throw unsupported("无法独立转换此表达式（" + exp.getClass().getSimpleName() + "）");
    }

    private void memoryStatement(Exp.FuncCall call) {
        String name = ggCallName(call);
        if (name == null) throw unsupported("无法识别的 gg 调用");
        List<Exp> args = argList(call);
        switch (name) {
            case "clearResults" -> {
                requireArgCount(name, args, 0);
                runtimeCall("rt.clearResults()");
            }
            case "searchNumber", "refineNumber" -> emitSearch(name, args);
            case "getResults" -> runtimeCall("rt.getResults(" + getResultsArgs(call) + ")");
            case "getResultsCount" -> {
                requireArgCount(name, args, 0);
                write("(void)rt.getResultsCount();");
            }
            case "editAll" -> {
                requireArgCount(name, args, 2);
                runtimeCall("rt.editAll(" + stringArg(args.get(0)) + ", static_cast<std::uint32_t>("
                        + numberArg(args.get(1)) + "))");
            }
            case "setRanges" -> {
                requireArgCount(name, args, 1);
                runtimeCall("rt.setRanges(static_cast<std::int64_t>(" + numberArg(args.get(0)) + "))");
            }
            case "setValues" -> {
                requireArgCount(name, args, 1);
                emitSetValues(args.get(0));
            }
            case "toast", "alert" -> {
                requireArgCount(name, args, 1);
                write("rt.notice(" + stringArg(args.get(0)) + ");");
            }
            default -> throw unsupported("暂不支持 gg." + name);
        }
    }

    private void emitSearch(String method, List<Exp> args) {
        if (args.isEmpty() || args.size() > 7)
            throw unsupported("gg." + method + " 需要 1 到 7 个参数");
        String text = stringArg(args.get(0));
        String type = args.size() > 1 ? numberArg(args.get(1)) : "127.0";
        String encrypted = args.size() > 2 ? boolArg(args.get(2)) : "false";
        String sign = args.size() > 3 ? numberArg(args.get(3)) : "536870912.0";
        String from = args.size() > 4 ? numberArg(args.get(4)) : "0.0";
        String to = args.size() > 5 ? numberArg(args.get(5)) : "-1.0";
        String limit = args.size() > 6 ? numberArg(args.get(6)) : "0.0";
        runtimeCall("rt." + method + "(" + text + ", static_cast<std::uint32_t>(" + type
                + "), " + encrypted + ", static_cast<std::uint32_t>(" + sign
                + "), static_cast<std::int64_t>(" + from + "), static_cast<std::int64_t>(" + to
                + "), static_cast<std::int64_t>(" + limit + "))");
    }

    private String getResultsArgs(Exp.FuncCall call) {
        List<Exp> args = argList(call);
        if (args.size() > 2)
            throw unsupported("gg.getResults 当前仅支持 maxCount 与 skip 两个参数");
        String max = args.isEmpty() ? "0.0" : numberArg(args.get(0));
        String skip = args.size() > 1 ? numberArg(args.get(1)) : "0.0";
        return "static_cast<std::int64_t>(" + max + "), static_cast<std::int64_t>(" + skip + ")";
    }

    private void emitSetValues(Exp expression) {
        if (!(expression instanceof TableConstructor table))
            throw unsupported("gg.setValues 需要直接写表构造器");
        String entries = "v" + ++nextId;
        write("std::vector<gg::runtime::WriteEntry> " + entries + ";");
        for (TableField outer : table.fields) {
            if (outer.name != null)
                throw unsupported("gg.setValues 外层表必须是数组");
            if (!(outer.rhs instanceof TableConstructor row))
                throw unsupported("gg.setValues 的每个元素都需要 {address=,flags=,value=} 表");
            String address = null;
            String flags = null;
            String value = null;
            for (TableField field : row.fields) {
                if (field.name == null)
                    throw unsupported("gg.setValues 表项需要使用 address/flags/value 字段");
                switch (field.name) {
                    case "address" -> address = numberArg(field.rhs);
                    case "flags" -> flags = numberArg(field.rhs);
                    case "value" -> value = numberArg(field.rhs);
                    default -> throw unsupported("gg.setValues 不支持字段 " + field.name);
                }
            }
            if (address == null || flags == null || value == null)
                throw unsupported("gg.setValues 表项需要 address、flags 和 value");
            write(entries + ".push_back(gg::runtime::WriteEntry{" + address + ", " + flags
                    + ", " + value + "});");
        }
        runtimeCall("rt.setValues(" + entries + ")");
    }

    private void runtimeCall(String expression) {
        write("GG_TRY(rtResult" + ++nextId + ", " + expression + ");");
    }

    private static List<Exp> argList(Exp.FuncCall call) {
        return call.args == null || call.args.exps == null ? Collections.emptyList() : call.args.exps;
    }

    private void requireArgCount(String name, List<Exp> args, int expected) {
        if (args.size() != expected)
            throw unsupported("gg." + name + " 需要 " + expected + " 个参数");
    }

    private String numberArg(Exp exp) {
        Value value = expression(exp);
        if (value.type != Type.NUMBER) throw unsupported("此处需要数值参数");
        return value.code;
    }

    private String boolArg(Exp exp) {
        Value value = expression(exp);
        if (value.type != Type.BOOLEAN) throw unsupported("此处需要布尔参数");
        return value.code;
    }

    private String stringArg(Exp exp) {
        Value value = expression(exp);
        if (value.type != Type.STRING) throw unsupported("此处需要字符串参数");
        return value.code;
    }

    private static boolean usesMemoryApi(GgLuaCppConverter.Function function) {
        boolean[] found = {false};
        function.body.accept(new Visitor() {
            @Override public void visit(Exp.FuncCall call) {
                String name = ggCallName(call);
                if (name != null && MEMORY_API.contains(name)) found[0] = true;
                super.visit(call);
            }
        });
        return found[0];
    }

    private static boolean isGlobalGg(Exp exp) {
        return exp instanceof Exp.NameExp name && name.name.name.equals("gg")
                && !name.name.variable.isLocal() && !name.name.variable.hasassignments;
    }

    private static String ggCallName(Exp.FuncCall call) {
        if (call instanceof Exp.MethodCall) return null;
        if (call.lhs instanceof Exp.FieldExp field && isGlobalGg(field.lhs))
            return field.name.name;
        return null;
    }

    private static boolean isGgCall(Exp.FuncCall call, String name) {
        return name.equals(ggCallName(call));
    }

    private static boolean isGgCall(Exp.FuncCall call) {
        return ggCallName(call) != null;
    }

    private static Double ggConstant(String name) {
        return switch (name) {
            case "TYPE_AUTO" -> 127.0;
            case "TYPE_BYTE" -> 1.0;
            case "TYPE_WORD" -> 2.0;
            case "TYPE_DWORD" -> 4.0;
            case "TYPE_XOR" -> 8.0;
            case "TYPE_FLOAT" -> 16.0;
            case "TYPE_QWORD" -> 32.0;
            case "TYPE_DOUBLE" -> 64.0;
            case "SIGN_EQUAL", "SIGN_FUZZY_EQUAL" -> 536870912.0;
            case "SIGN_NOT_EQUAL", "SIGN_FUZZY_NOT_EQUAL" -> 268435456.0;
            case "SIGN_LESS_OR_EQUAL", "SIGN_FUZZY_LESS" -> 134217728.0;
            case "SIGN_GREATER_OR_EQUAL", "SIGN_FUZZY_GREATER" -> 67108864.0;
            case "REGION_JAVA_HEAP" -> 2.0;
            case "REGION_C_HEAP" -> 1.0;
            case "REGION_C_ALLOC" -> 4.0;
            case "REGION_C_DATA" -> 8.0;
            case "REGION_C_BSS" -> 16.0;
            case "REGION_PPSSPP" -> 262144.0;
            case "REGION_ANONYMOUS" -> 32.0;
            case "REGION_JAVA" -> 65536.0;
            case "REGION_STACK" -> 64.0;
            case "REGION_ASHMEM" -> 524288.0;
            case "REGION_VIDEO" -> 1048576.0;
            case "REGION_OTHER" -> -2080896.0;
            case "REGION_BAD" -> 131072.0;
            case "REGION_CODE_APP" -> 16384.0;
            case "REGION_CODE_SYS" -> 32768.0;
            case "LOAD_VALUES_FREEZE" -> 3.0;
            case "LOAD_VALUES" -> 2.0;
            case "LOAD_APPEND" -> 8.0;
            case "SAVE_AS_TEXT" -> 1.0;
            case "FREEZE_NORMAL" -> 0.0;
            case "FREEZE_MAY_INCREASE" -> 1.0;
            case "FREEZE_MAY_DECREASE" -> 2.0;
            case "FREEZE_IN_RANGE" -> 3.0;
            case "PROT_NONE" -> 0.0;
            case "PROT_READ" -> 2.0;
            case "PROT_WRITE" -> 1.0;
            case "PROT_EXEC" -> 4.0;
            case "POINTER_NO" -> 4.0;
            case "POINTER_READ_ONLY" -> 8.0;
            case "POINTER_WRITABLE" -> 16.0;
            case "POINTER_EXECUTABLE" -> 2.0;
            case "POINTER_EXECUTABLE_WRITABLE" -> 1.0;
            case "DUMP_SKIP_SYSTEM_LIBS" -> 1.0;
            case "TAB_SETTINGS" -> 0.0;
            case "TAB_SEARCH" -> 1.0;
            case "TAB_SAVED_LIST" -> 2.0;
            case "TAB_MEMORY_EDITOR" -> 3.0;
            case "ASM_ARM" -> 4.0;
            case "ASM_THUMB" -> 5.0;
            case "ASM_ARM64" -> 6.0;
            default -> null;
        };
    }

    /** Quote bytes, including NULs, without copying any raw Lua escapes into C++. */
    private static String literal(LuaString string) {
        StringBuilder code = new StringBuilder("std::string(\"");
        for (int i = 0; i < string.length(); i++) {
            int b = string.luaByte(i);
            if (b >= 32 && b < 127 && b != '\\' && b != '"') code.append((char) b);
            else code.append('\\').append(b >> 6).append((b >> 3) & 7).append(b & 7);
        }
        return code.append("\", ").append(string.length()).append(')').toString();
    }
}
