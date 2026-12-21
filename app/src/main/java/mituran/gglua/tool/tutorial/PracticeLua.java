package mituran.gglua.tool.tutorial;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaClosure;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaFunction;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.BaseLib;
import org.luaj.vm2.lib.DebugLib;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JseMathLib;

/** Runs source only, in a fresh VM in the isolated practice service. */
final class PracticeLua {
    static final int MAX_SOURCE = 16 * 1024;
    private static final int MAX_OUTPUT = 8 * 1024;
    private static final long TIMEOUT_NANOS = 3_000_000_000L;

    static final class Result {
        final String text;
        final boolean error;

        Result(String text, boolean error) {
            this.text = text;
            this.error = error;
        }
    }

    private final StringBuilder output = new StringBuilder();
    private final long started = System.nanoTime();
    private boolean hasLine;

    static String inputError(String source) {
        if (source != null && source.length() > MAX_SOURCE) {
            return "代码过长，请控制在 " + MAX_SOURCE + " 个字符以内";
        }
        return source == null || source.trim().isEmpty() ? "请先输入 Lua 代码" : null;
    }

    static Result run(String source) {
        String error = inputError(source);
        return error == null ? new PracticeLua().execute(source) : new Result(error, true);
    }

    private Result execute(String source) {
        boolean compiled = false;
        try {
            checkTime();
            LuaValue chunk = environment().load(source, "@practice.lua");
            compiled = true;
            Varargs values = chunk.invoke();
            checkTime();
            if (values.narg() > 0) line("返回值  ", values);
            return new Result(output.length() == 0 ? "运行完成，没有输出" : output.toString(), false);
        } catch (Halt stop) {
            return failure(stop.getMessage());
        } catch (StackOverflowError overflow) {
            return failure("调用层级过深，请检查递归");
        } catch (RuntimeException ex) {
            String reason = ex.getMessage();
            return failure((compiled ? "运行错误" : "语法错误")
                    + (reason == null ? "" : "\n" + reason.trim()));
        }
    }

    private Globals environment() {
        Globals g = new Globals();
        g.load(new BaseLib());
        for (String key : new String[]{"dofile", "load", "loadfile", "collectgarbage", "getmetatable"}) {
            g.set(key, LuaValue.NIL);
        }

        // LuaJ libraries expect package.loaded during initialization. No module loader is installed.
        LuaTable modules = new LuaTable();
        modules.set("loaded", new LuaTable());
        g.set("package", modules);
        g.load(new TableLib());
        g.load(new JseMathLib());
        LuaTable methods = g.load(new StringLib()).checktable();
        methods.set("dump", LuaValue.NIL);
        // LuaJ retains the first string method table globally. Keep script writes local to this run.
        LuaTable strings = new LuaTable();
        for (LuaValue key : methods.keys()) strings.set(key, methods.get(key));
        g.set("string", strings);
        g.set("package", LuaValue.NIL);

        g.set("print", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                line("", args);
                return NONE;
            }
        });
        LuaTable gg = new LuaTable();
        gg.set("alert", message("alert", LuaValue.ONE));
        gg.set("toast", message("toast", LuaValue.NONE));
        LuaTable meta = new LuaTable();
        meta.set(LuaValue.INDEX, new TwoArgFunction() {
            @Override public LuaValue call(LuaValue table, LuaValue key) {
                throw new LuaError("练习运行器不支持 gg." + key.tojstring() + "，仅模拟 gg.alert 和 gg.toast");
            }
        });
        gg.setmetatable(meta);
        g.set("gg", gg);

        LuaC.installGG(g);
        // Use the VM hook directly, without exposing the debug library to the script.
        g.debuglib = new DebugLib() {
            @Override public void onCall(LuaFunction f) {}
            @Override public void onCall(LuaClosure c, Varargs args, LuaValue[] stack) {}
            @Override public void onReturn() {}
            @Override public String traceback(int level) { return ""; }
            @Override public void onInstruction(int pc, Varargs values, int top) { checkTime(); }
        };
        return g;
    }

    private VarArgFunction message(String method, LuaValue result) {
        return new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                line("[gg." + method + "] ", args.checkvalue(1));
                return result;
            }
        };
    }

    // LuaJ converts Exceptions into Lua errors which a script can catch with pcall.
    private static final class Halt extends Error {
        Halt(String message) { super(message); }
    }

    private void checkTime() {
        if (Thread.currentThread().isInterrupted()) throw new Halt("已停止运行");
        if (System.nanoTime() - started >= TIMEOUT_NANOS) throw new Halt("运行超时，已停止（限时 3 秒）");
    }

    private void line(String prefix, Varargs values) {
        if (hasLine) append("\n");
        hasLine = true;
        append(prefix);
        for (int i = 1; i <= values.narg(); i++) {
            if (i > 1) append("\t");
            append(values.arg(i).tojstring());
        }
    }

    private void append(String text) {
        int remaining = MAX_OUTPUT - output.length();
        if (text.length() > remaining) {
            output.append(text, 0, remaining);
            throw new Halt("输出已达上限，已停止运行");
        }
        output.append(text);
    }

    private Result failure(String reason) {
        if (reason.length() >= MAX_OUTPUT) return new Result(reason.substring(0, MAX_OUTPUT), true);
        output.setLength(Math.min(output.length(), MAX_OUTPUT - reason.length() - 1));
        if (output.length() > 0) output.append('\n');
        return new Result(output.append(reason).toString(), true);
    }
}
