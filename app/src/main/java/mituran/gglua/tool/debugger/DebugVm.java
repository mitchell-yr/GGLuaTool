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
        default void log(String message) {}
        default void functions(String file,int[] lines) {}
    }
    public record Location(String file, int line, String name) {}
    static final class Frame {
        final LuaClosure closure;
        final LuaValue[] slots;
        final Varargs extra;
        final String file;
        final int id;
        int pc = -1, line;
        boolean live=true, started;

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
            List<Frame> all=new ArrayList<>();
            frames=new ArrayList<>();
            for (Deque<Frame> group : orderedStacks(stack)) {
                int id=groups.get(group);
                boolean current=stack==group;
                for(Frame frame:group) {
                    if(all.size()>=128) break;
                    all.add(frame);
                    Location loc=frame.location();
                    String prefix=groups.size()==1?"":(current?"当前":"挂起")+"协程 "+id+" · ";
                    frames.add(new Location(loc.file(),loc.line(),prefix+loc.name()));
                }
            }
            values = new DebugValues(globals, all, protectedTables, systemNames, previous);
            values.activeFrames=stack.size();
        }
        void probe(int frame,String path,DebugProbe.Mode mode,String target) {
            if(frame<0 || frame>=values.activeFrames) throw new IllegalArgumentException("只能在当前协程设置");
            if(probes.size()>=16) throw new IllegalArgumentException("最多 16 个数据断点");
            Frame f=values.frame(frame);
            DebugExpression.Binding ref=DebugExpression.bind(globals,f,path);
            LuaValue threshold=switch(mode) {
                case ABOVE,BELOW,EQUAL -> DebugExpression.evaluate(globals,f,target);
                default -> LuaValue.NIL;
            };
            probes.add(new DebugProbe(ref,path,mode,threshold,f));
        }
    }
    private final Globals globals;
    private final Host host;
    final Map<String,Map<Integer,DebugRule>> points=new ConcurrentHashMap<>();
    private final Map<Prototype,Integer> ordinals=new IdentityHashMap<>();
    private final Map<Deque<Frame>,Integer> groups=new IdentityHashMap<>();
    private int groupCount;
    final List<DebugProbe> probes=new ArrayList<>();
    private LuaError observedError;
    private String cursorFile;
    private int cursorLine;
    volatile int exceptionPolicy;
    volatile String include="",exclude="";
    volatile boolean muted;
    private List<Deque<Frame>> orderedStacks(Deque<Frame> current) {
        List<Deque<Frame>> result=new ArrayList<>(groups.keySet());
        result.sort(Comparator.comparingInt(group->group==current?-1:groups.get(group)));
        return result;
    }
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
        if(enabled) rule(new DebugRule(file,line));
        else if(points.containsKey(file)) points.get(file).remove(line);
    }
    void rule(DebugRule rule) {
        rule.validate();
        points.computeIfAbsent(rule.file,k->new ConcurrentHashMap<>()).put(rule.line,rule);
    }
    void cursor(String file,int line) { cursorFile=file; cursorLine=line; }
    private void index(Prototype p,List<Integer> lines,Map<Integer,Integer> counts) {
        if(p.linedefined>0) {
            lines.add(p.linedefined);
            ordinals.put(p,counts.merge(p.linedefined,1,Integer::sum));
        }
        if(p.p!=null) for(Prototype child:p.p) index(child,lines,counts);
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
        List<Integer> functions=new ArrayList<>();
        index(closure.p,functions,new HashMap<>());
        host.functions(name,functions.stream().mapToInt(Integer::intValue).toArray());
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
            groups.clear();
            probes.clear();
            previous.clear();
        }
    }
    @Override public void onCall(LuaClosure closure, Varargs args, LuaValue[] stack) {
        check();
        active = Thread.currentThread();
        if (!globals.running.isMainThread()) coroutines.add(active);
        if(stacks.get().isEmpty()) groups.put(stacks.get(),++groupCount);
        stacks.get().push(new Frame(closure, stack, args, ++frameIds));
    }
    // pcall and xpcall also produce paired onCall/onReturn callbacks.
    @Override public void onCall(LuaFunction f) { protectedCalls.get().push(stacks.get().size()); }
    @Override public void onReturn() {
        Deque<Frame> stack = stacks.get();
        Deque<Integer> calls = protectedCalls.get();
        if (!calls.isEmpty() && calls.peek() == stack.size()) calls.pop();
        else if (!stack.isEmpty()) {
            stack.pop().live=false;
            if(stack.isEmpty()) {
                groups.remove(stack);
                coroutines.remove(Thread.currentThread());
            }
        }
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
        boolean first=!f.started && line>0;
        if(line>0) {f.line=line;f.started=true;}
        entered &= line>0;
        // An empty closure only has an implicit return. Bind its entry to the
        // definition without adding a fake line event for ordinary stepping.
        boolean emptyEntry=!f.started && line==0 && pc==0 && f.closure.p.linedefined>0;
        if(emptyEntry) {
            f.line=f.closure.p.linedefined;
            f.started=true;
        }
        if(!entered && !emptyEntry && !pauseRequested && probes.isEmpty()) return;
        String reason=null;
        if(!muted && (entered || emptyEntry)) {
            Map<Integer,DebugRule> rules=points.get(f.file);
            if(rules!=null) {
                DebugRule r=rules.get(line);
                if(r!=null && !r.function) reason=r.arrive(globals,f,host);
                if((first || emptyEntry) && f.closure.p.linedefined>0) {
                    r=rules.get(f.closure.p.linedefined);
                    if(r!=null && r.function && (r.ordinal==0 || r.ordinal==ordinals.getOrDefault(f.closure.p,0)))
                        reason=combine(reason,r.arrive(globals,f,host));
                }
            }
        }
        if(entered && cursorLine==line && f.file.equals(cursorFile)) {
            cursorFile=null;
            reason=combine(reason,"到达光标");
        }
        if(!probes.isEmpty()) {
            Iterator<DebugProbe> it=probes.iterator();
            while(it.hasNext()) {
                DebugProbe probe=it.next();
                if(!probe.binding.valid().getAsBoolean()) {
                    it.remove();
                    host.log("数据断点已离开作用域 · "+probe.label+"\n");
                    continue;
                }
                try {
                    String hit=probe.check(f,entered || line==0);
                    if(!muted) reason=combine(reason,hit);
                } catch(RuntimeException invalid) {
                    it.remove();
                    String message="数据断点已停用 · "+invalid.getMessage();
                    if(muted) host.log(message+"\n");
                    else reason=combine(reason,message);
                }
            }
        }
        if(pauseRequested && line>0) reason=combine(reason,"暂停");
        if(entered && (step == Step.INTO || (step != Step.RUN &&
                (stepping == globals.running ? ((step == Step.OVER && f.id == origin) || stack.size() < depth)
                        : stepping.state.status == LuaThread.STATUS_DEAD))))
            reason=combine(reason,"单步完成");
        if(reason!=null) halt(reason,stack);
        for(DebugProbe probe:probes) probe.before(f);
    }

    private static String combine(String a,String b) {
        return a==null?b:b==null?a:a+" · "+b;
    }
    private void halt(String reason,Deque<Frame> stack) {
        Frame f=stack.peek();
        pauseRequested = false;
        depth = stack.size();
        origin = f.id;
        stepping = globals.running;
        Pause pause = new Pause(reason, stack);
        try {
            step = host.paused(pause);
            if(step!=Step.RUN) cursorFile=null;
            check();
        } finally {
            for(DebugProbe probe:probes) probe.reset();
            pause.values.release();
        }
    }

    @Override public void onLuaError(LuaError error) {
        if(cancelled || observedError==error) return;
        observedError=error;
        Deque<Frame> stack=stacks.get();
        boolean protectedCall=!protectedCalls.get().isEmpty() || !globals.running.isMainThread();
        String message=String.valueOf(error.getMessage());
        if(!muted && !stack.isEmpty() && (exceptionPolicy==2 || exceptionPolicy==1 && !protectedCall)
                && message.contains(include) && (exclude.isEmpty() || !message.contains(exclude))) {
            host.log("异常抛出 · "+message+"\n");
            halt("异常抛出 · "+message.substring(0,Math.min(message.length(),256)),stack);
        }
        if(protectedCall) return;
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
