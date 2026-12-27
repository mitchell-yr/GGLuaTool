package mituran.gglua.tool.cppstudio;

import org.luaj.vm2.ast.Exp;
import org.luaj.vm2.ast.FuncBody;
import org.luaj.vm2.ast.Name;
import org.luaj.vm2.ast.Stat;
import org.luaj.vm2.ast.SyntaxElement;
import org.luaj.vm2.ast.Visitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Analyze a snapshot of the editor. No chunk, initializer or function is ever executed. */
public final class GgLuaCppConverter {
    private GgLuaCppConverter() {}

    public static final class Function {
        private final String source;
        private final String name;
        private final String parameters;
        private final int start, end, line, endLine;
        final FuncBody body;

        Function(String source, String name, FuncBody body, Stat declaration, int start, int end) {
            this.source = source;
            this.name = name;
            this.body = body;
            this.start = start;
            this.end = end;
            this.line = declaration.beginLine;
            this.endLine = declaration.endLine;
            List<String> args = new ArrayList<>();
            if (body.parlist.names != null)
                for (Name n : body.parlist.names) args.add(n.name);
            if (body.parlist.isvararg) args.add("...");
            this.parameters = String.join(", ", args);
        }

        public String name() { return name; }
        public String parameters() { return parameters; }
        public int startOffset() { return start; }
        public int endOffset() { return end; }
        public int line() { return line; }
        public int endLine() { return endLine; }
        public String luaSource() { return source.substring(start, end); }

        private Exp.FuncCall terminalToast() {
            List<Stat> statements = body.block.stats;
            if (statements.isEmpty() || !(statements.get(statements.size() - 1)
                    instanceof Stat.FuncCallStat last)) return null;
            Exp.FuncCall call = last.funccall;
            if (call instanceof Exp.MethodCall || !(call.lhs instanceof Exp.FieldExp field)
                    || !(field.lhs instanceof Exp.NameExp table) || !table.name.name.equals("gg")
                    || table.name.variable.isLocal() || table.name.variable.hasassignments
                    || !field.name.name.equals("toast") || call.args.exps == null
                    || call.args.exps.size() != 1) return null;
            return call;
        }

        @Override public String toString() {
            return name + "(" + parameters + ")  ·  第 " + line
                    + (line == endLine ? "" : "–" + endLine) + " 行";
        }
    }

    public static final class Diagnostic {
        private final int line;
        private final String message;

        Diagnostic(int line, String message) {
            this.line = line;
            this.message = message;
        }

        public int line() { return line; }
        public String message() { return message; }
        @Override public String toString() { return "第 " + line + " 行  " + message; }
    }

    public static final class Conversion {
        private final Function function;
        private final String cpp;
        private final List<Diagnostic> diagnostics;
        private final boolean toastOutput;

        private Conversion(Function function, String cpp, List<Diagnostic> diagnostics, boolean toastOutput) {
            this.function = function;
            this.cpp = cpp;
            this.diagnostics = Collections.unmodifiableList(new ArrayList<>(diagnostics));
            this.toastOutput = toastOutput;
        }

        public Function function() { return function; }
        public String cppSource() { return cpp; }
        public boolean runnable() { return !cpp.isEmpty(); }
        public List<Diagnostic> diagnostics() { return diagnostics; }

        public boolean canRedirectToast() {
            return !toastOutput && diagnostics.size() == 1 && function.terminalToast() != null
                    && diagnostics.get(0).message().contains("gg.toast")
                    && diagnostics.get(0).line() == function.terminalToast().beginLine
                    && onlyGgCall(function, function.terminalToast());
        }

        /** Explicit opt-in for a single terminal notification, never a blocking dialog. */
        public Conversion redirectToast() {
            if (!canRedirectToast()) throw new IllegalStateException("无法将此提示改为模块输出");
            return convert(function, function.terminalToast());
        }

        public String report() {
            return report("将创建一个独立的标准 C++ 项目。");
        }

        /** Preview for adding this function to the C++ project that is already open. */
        public String reportForCurrentProject() {
            return report("将添加为当前 C++ 工程的独立模块，原有模块和源码保持不变。");
        }

        private String report(String destination) {
            StringBuilder text = new StringBuilder(function.toString());
            if (runnable()) {
                text.append('\n').append(destination);
                text.append(toastOutput ? "提示文字写入模块输出，不显示弹窗。" : "返回值写入模块输出。");
                if (!function.parameters.isEmpty())
                    text.append("\n输入按参数顺序填写数字，用空格分隔。");
            } else {
                text.append("\n未生成源码，以下内容需要原脚本环境或超出转换范围。");
                for (Diagnostic item : diagnostics) text.append('\n').append(item);
            }
            return text.toString();
        }
    }

    public static final class ParseFailure extends IllegalArgumentException {
        private final int line;

        ParseFailure(int line, String message) {
            super(message);
            this.line = Math.max(1, line);
        }

        public int line() { return line; }
    }

    public static List<Function> findFunctions(String source) {
        if (source == null || source.isEmpty()) return Collections.emptyList();
        return LuaFunctionParser.parse(source);
    }

    public static Conversion convert(Function function) {
        return convert(function, null);
    }

    private static Conversion convert(Function function, Exp.FuncCall toast) {
        Objects.requireNonNull(function);
        List<Diagnostic> problems = new ArrayList<>();
        try {
            if (function.name.contains(":"))
                problems.add(new Diagnostic(function.line, "方法依赖隐式参数 self"));
            if (function.body.parlist.isvararg)
                problems.add(new Diagnostic(function.line, "不支持可变参数"));
            function.body.block.accept(new Dependencies(problems, function.line, toast));
            if (problems.isEmpty()) {
                String source = new LuaCppEmitter().emit(function, toast);
                return new Conversion(function, source, problems, toast != null);
            }
        } catch (LuaCppEmitter.Unsupported e) {
            problems.add(new Diagnostic(e.line, e.getMessage()));
        } catch (StackOverflowError tooDeep) {
            problems.add(new Diagnostic(function.line, "表达式嵌套过深，无法转换"));
        }
        return new Conversion(function, "", problems, toast != null);
    }

    private static boolean onlyGgCall(Function function, Exp.FuncCall allowed) {
        boolean[] other = {false};
        function.body.accept(new Visitor() {
            @Override public void visit(Exp.FuncCall call) {
                if (call != allowed && Dependencies.qualifiedName(call.lhs).startsWith("gg."))
                    other[0] = true;
                super.visit(call);
            }
        });
        return !other[0];
    }

    // Inspect calls even inside arguments, assignments, loops and nested functions.
    // Each occurrence keeps its original line, including repeated calls to the same API.
    private static final class Dependencies extends Visitor {
        private final List<Diagnostic> problems;
        private final int fallback;
        private final Exp.FuncCall toast;

        Dependencies(List<Diagnostic> problems, int fallback, Exp.FuncCall toast) {
            this.problems = problems;
            this.fallback = fallback;
            this.toast = toast;
        }

        private void issue(SyntaxElement node, String message) {
            problems.add(new Diagnostic(node.beginLine > 0 ? node.beginLine : fallback, message));
        }

        @Override public void visit(Exp.FuncCall call) {
            if (call == toast) {
                super.visit(call);
                return;
            }
            String name = qualifiedName(call.lhs);
            if (call.lhs instanceof Exp.FieldExp field && field.lhs instanceof Exp.NameExp table
                    && table.name.variable.isLocal()) {
                issue(call, name + " · 依赖局部对象");
                super.visit(call);
                return;
            }
            boolean lowered = false;
            switch (name) {
                // These host calls are lowered by LuaCppEmitter.  It either
                // emits a complete C++ module or rejects the whole function
                // with a line-numbered diagnostic; no partial source escapes.
                case "gg.toast":
                case "gg.alert":
                case "gg.clearResults":
                case "gg.setRanges":
                case "gg.searchNumber":
                case "gg.refineNumber":
                case "gg.getResults":
                case "gg.getResultsCount":
                case "gg.setValues":
                case "gg.editAll":
                    lowered = true;
                    break;
                default:
                    break;
            }
            if (!lowered) issue(call, name + " · 无法独立转换此调用");
            super.visit(call);
        }

        @Override public void visit(Exp.MethodCall call) {
            issue(call, qualifiedName(call.lhs) + ":" + call.name + " · 依赖对象方法");
            super.visit(call);
        }

        @Override public void visit(Stat.LocalFuncDef stat) {
            issue(stat, "嵌套函数 " + stat.name.name);
            super.visit(stat);
        }

        @Override public void visit(Stat.FuncDef stat) {
            issue(stat, "嵌套函数 " + stat.name.name.name);
            super.visit(stat);
        }

        @Override public void visit(Exp.AnonFuncDef exp) {
            issue(exp, "嵌套匿名函数");
            super.visit(exp);
        }

        private static String qualifiedName(Exp exp) {
            if (exp instanceof Exp.NameExp name) return name.name.name;
            if (exp instanceof Exp.FieldExp field) return qualifiedName(field.lhs) + "." + field.name.name;
            if (exp instanceof Exp.ParensExp parens) return qualifiedName(parens.exp);
            return "动态调用";
        }
    }
}
