package mituran.gglua.tool.debugger;

import org.luaj.vm2.*;
import org.luaj.vm2.lib.DebugLib;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** One session. Only the executing Lua thread may inspect a live pause. */
public final class DebugVm extends DebugLib {
    public enum Step { RUN, INTO, OVER, OUT }
    public interface Host {
        Step paused(Pause pause);
        void failed(String error, List<Location> frames, List<List<DebugValues.Row>> values);
        default void bound(String file, int[] lines) {}
    }
    public record Location(String file, int line, String name) {}
    static final class Frame {
        final LuaClosure closure;
        final LuaValue[] slots;
        final Varargs extra;
        final String file;
        final int id;
        int pc = -1, line;

        Frame(LuaClosure c, LuaValue[] slots, Varargs extra, int id) {
            this.closure = c;
            this.slots = slots;
            this.extra = extra;
            this.id = id;
            file = source(c.p);
        }
        Location location() {
            int start = closure.p.linedefined;
            return new Location(file, line, (start == 0 ? "主程序" : "函数 · 定义于第 " + start + " 行")+"  #"+id);
        }
    }
    public static final class Stop extends Error {
        public final int code;
        public Stop(int code) { super("调试结束"); this.code = code; }
    }
    public final class Pause {
        public final int sequence = ++pauses;
        public final String reason;
        public final List<Location> frames;
        public final DebugValues values;
        private Pause(String reason, Deque<Frame> stack) {
            this.reason = reason;
            frames = locations(stack);
            values = new DebugValues(globals, new ArrayList<>(stack), protectedTables, systemNames, previous);
        }
    }
    private final Globals globals;
    private final Host host;
    private final Map<String,Set<Integer>> points = new ConcurrentHashMap<>();
    private final ThreadLocal<Deque<Frame>> stacks = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Integer>> protectedCalls = ThreadLocal.withInitial(ArrayDeque::new);
    private final Set<LuaValue> protectedTables = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<String> systemNames = new HashSet<>();
    private final DebugValues.History previous = new DebugValues.History();
    private final Set<Thread> coroutines = ConcurrentHashMap.newKeySet();
    private volatile boolean cancelled, pauseRequested;
    private volatile Thread active;
    private LuaThread stepping;
    private Step step;
    private int depth, pauses, frameIds;
    private int origin;
    private LuaError failedError;
    private List<Location> failedFrames;
    private List<List<DebugValues.Row>> failedRows;

    public DebugVm(Globals globals, Host host, boolean startPaused) {
        this.globals = globals;
        this.host = host;
        step = Step.RUN;
        pauseRequested = startPaused;
    }

    public void breakpoint(String file, int line, boolean enabled) {
        Set<Integer> lines = points.computeIfAbsent(file, k -> ConcurrentHashMap.newKeySet());
        if (enabled) lines.add(line);
        else lines.remove(line);
    }
    public void pause() { pauseRequested = true; }
    public void stop() {
        cancelled = true;
        Thread worker = active;
        if (worker != null) worker.interrupt();
    }
    public void check() {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new Stop(-1);
    }
    public Location current() {
        Frame f = stacks.get().peek();
        return f == null ? new Location("", 0, "") : f.location();
    }
    private static String source(Prototype p) {
        String s = p.source == null ? "?" : p.source.tojstring();
        return s.startsWith("@") ? s.substring(1) : s;
    }
    private static List<Location> locations(Deque<Frame> stack) {
        List<Location> list = new ArrayList<>();
        for (Frame f : stack) {
            if (list.size() >= 128) break;
            list.add(f.location());
        }
        return list;
    }
    // The compiler appends an implicit return, often on a blank line after the script.
    private static int lineAt(Prototype p, int pc) {
        if (pc < 0 || p.lineinfo == null || pc >= p.lineinfo.length) return 0;
        if (pc == p.code.length - 1 && Lua.GET_OPCODE(p.code[pc]) == Lua.OP_RETURN
                && Lua.GETARG_B(p.code[pc]) == 1) return 0;
        return p.lineinfo[pc];
    }
    private static void collect(Prototype p, BitSet lines) {
        for (int i = 0; i < p.code.length; i++) {
            int n = lineAt(p, i);
            if (n > 0) lines.set(n);
        }
        if (p.p != null) for (Prototype child : p.p) collect(child, lines);
    }
    private LuaClosure compile(String name, String text) {
        LuaClosure closure = globals.load(text, "@" + name).checkclosure();
        BitSet lines = new BitSet();
        collect(closure.p, lines);
        host.bound(name, lines.stream().toArray());
        return closure;
    }
    public void run(String entry, Map<String,String> sources) {
        active = Thread.currentThread();
        try {
            check();
            LuaValue preload = globals.get("package").get("preload");
            for (Map.Entry<String,String> file : sources.entrySet()) {
                String name = file.getKey();
                if (name.startsWith("modules/") && name.endsWith(".lua") && !name.equals(entry)) {
                    check();
                    preload.set(name.substring(8, name.length() - 4), compile(name, file.getValue()));
                }
            }
            for (LuaValue key : globals.keys()) {
                systemNames.add(key.tojstring());
                LuaValue v = globals.rawget(key);
                if (v.istable()) protectedTables.add(v);
            }
            protectedTables.add(preload);
            protectedTables.add(globals.get("package").get("loaded"));
            protectedTables.add(globals.get("package").get("searchers"));
            globals.debuglib = this;
            compile(entry, Objects.requireNonNull(sources.get(entry), "入口文件不存在")).invoke();
            check();
        } catch (LuaError error) {
            if (cancelled) throw new Stop(-1);
            boolean captured = error == failedError;
            host.failed(error.getMessage(), captured ? failedFrames : Collections.emptyList(),
                    captured ? failedRows : Collections.emptyList());
        } finally {
            // Yielded LuaJ coroutines otherwise wait for GC after the session ends.
            for (Thread thread : coroutines) thread.interrupt();
            coroutines.clear();
            stepping = null;
            globals.debuglib = null;
            active = null;
            stacks.remove();
            protectedCalls.remove();
            previous.clear();
        }
    }
    @Override public void onCall(LuaClosure closure, Varargs args, LuaValue[] stack) {
        check();
        active = Thread.currentThread();
        if (!globals.running.isMainThread()) coroutines.add(active);
        stacks.get().push(new Frame(closure, stack, args, ++frameIds));
    }
    // pcall and xpcall also produce paired onCall/onReturn callbacks.
    @Override public void onCall(LuaFunction f) { protectedCalls.get().push(stacks.get().size()); }
    @Override public void onReturn() {
        Deque<Frame> stack = stacks.get();
        Deque<Integer> calls = protectedCalls.get();
        if (!calls.isEmpty() && calls.peek() == stack.size()) calls.pop();
        else if (!stack.isEmpty()) stack.pop();
    }
    @Override public String traceback(int level) { return ""; }

    @Override public void onInstruction(int pc, Varargs values, int top) {
        check();
        if (active != Thread.currentThread()) active = Thread.currentThread();
        Deque<Frame> stack = stacks.get();
        Frame f = stack.peek();
        if (f == null) return;
        int line = lineAt(f.closure.p, pc);
        boolean entered = f.line != line || pc <= f.pc;
        f.pc = pc;
        if (line <= 0) return;
        f.line = line;
        if (!entered && !pauseRequested) return;
        String reason = null;
        if (pauseRequested) reason = "暂停";
        else if (points.getOrDefault(f.file, Collections.emptySet()).contains(line)) reason = "命中断点";
        else if (step == Step.INTO || (step != Step.RUN &&
                (stepping == globals.running ? ((step == Step.OVER && f.id == origin) || stack.size() < depth)
                        : stepping.state.status == LuaThread.STATUS_DEAD))) {
            reason = "单步完成";
        }
        if (reason == null) return;
        pauseRequested = false;
        depth = stack.size();
        origin = f.id;
        stepping = globals.running;
        Pause pause = new Pause(reason, stack);
        try {
            step = host.paused(pause);
            check();
        } finally {
            pause.values.release();
        }
    }

    @Override public void onLuaError(LuaError error) {
        if (cancelled || error == failedError || !protectedCalls.get().isEmpty()) return;
        Deque<Frame> stack = stacks.get();
        failedError = error;
        failedFrames = locations(stack);
        failedRows = new ArrayList<>();
        DebugValues snapshot = new DebugValues(globals, new ArrayList<>(stack), protectedTables,
                systemNames, new DebugValues.History());
        for (int i = 0; i < Math.min(stack.size(), 16); ++i) {
            failedRows.add(snapshot.readOnly(i));
        }
        snapshot.release();
    }
}
