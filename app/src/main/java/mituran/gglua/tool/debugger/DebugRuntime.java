package mituran.gglua.tool.debugger;

import org.luaj.vm2.*;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.*;
import org.luaj.vm2.lib.jse.JseMathLib;

import java.util.function.Consumer;

/** The only loaders in this environment are the project's precompiled modules. */
public final class DebugRuntime {
    private DebugRuntime() {}

    public static Globals create(Consumer<String> output) {
        Globals g = new Globals();
        g.load(new BaseLib());
        g.load(new PackageLib());
        LuaValue pkg = g.get("package");
        pkg.get("searchers").set(2, LuaValue.NIL);
        pkg.get("searchers").set(3, LuaValue.NIL);
        for (String name : new String[]{"path","loadlib","searchpath"}) pkg.set(name, LuaValue.NIL);
        for (String name : new String[]{"load","loadfile","dofile","collectgarbage"}) g.set(name, LuaValue.NIL);
        g.finder = name -> null;
        g.load(new TableLib());
        g.load(new Bit32Lib());
        g.load(new JseMathLib());
        g.load(new CoroutineLib());
        g.load(new StringLib());
        g.get("string").set("dump", LuaValue.NIL);
        g.set("print", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                StringBuilder line = new StringBuilder();
                for (int i=1; i<=args.narg() && line.length()<8192; i++) {
                    if (i>1) line.append('\t');
                    LuaValue value=args.arg(i);
                    if (value instanceof LuaString s && s.m_length>8192)
                        line.append(s.substring(0,8192).tojstring()).append("…");
                    else line.append(value.tojstring());
                }
                output.accept(line.append('\n').toString());
                return NONE;
            }
        });
        LuaTable os = new LuaTable();
        os.set("exit", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) { throw new DebugVm.Stop(args.optint(1, 0)); }
        });
        os.set("time", new ZeroArgFunction() {
            @Override public LuaValue call() { return LuaValue.valueOf((double)(System.currentTimeMillis()/1000)); }
        });
        os.set("clock", new ZeroArgFunction() {
            final long start = System.nanoTime();
            @Override public LuaValue call() { return LuaValue.valueOf((System.nanoTime()-start) / 1e9); }
        });
        g.set("os", os);
        LuaC.installGG(g);
        return g;
    }
}
