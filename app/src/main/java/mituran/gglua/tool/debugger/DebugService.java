package mituran.gglua.tool.debugger;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import org.luaj.vm2.*;
import org.luaj.vm2.lib.VarArgFunction;
import mituran.gglua.tool.LuaEngine;

import java.io.*;
import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;

import static mituran.gglua.tool.debugger.DebugWire.*;

/** A dedicated isolated process owns every live Lua value, including coroutine stacks. */
public final class DebugService extends Service implements DebugVm.Host {
    private final Handler main = new Handler(Looper.getMainLooper(), this::receive);
    private final LinkedBlockingQueue<Bundle> commands = new LinkedBlockingQueue<>(32);
    private final LinkedBlockingQueue<Bundle> answers = new LinkedBlockingQueue<>(1);
    private final StringBuilder log = new StringBuilder();
    private Messenger client;
    private volatile DebugVm vm;
    private volatile boolean stopping;
    private volatile int requestId;
    private volatile int waiting;
    private Thread worker;
    private long lastFlush;
    private int logged;
    private boolean failed;
    private final List<String> watches=new ArrayList<>();
    private void configure(Bundle data) {
        if(data.containsKey("policy")) {
            vm.exceptionPolicy=data.getInt("policy");
            vm.include=data.getString("include","");
            vm.exclude=data.getString("exclude","");
            vm.muted=data.getBoolean("muted");
        }
        if(data.containsKey("delete")) vm.breakpoint(data.getString("delete"),data.getInt("line"),false);
        if(data.containsKey("rule")) vm.rule(DebugRule.unpack(data.getStringArray("rule")));
    }
    @Override public void log(String message) { print(message); }
    @Override public void functions(String file,int[] lines) {
        if(lines.length>32000 || lines.length==0) return;
        Bundle data=text(file);
        data.putIntArray("functions",lines);
        send(FUNCTIONS,data);
    }
    private void stats() {
        if(vm==null) return;
        Bundle b=new Bundle();
        for(Map<Integer,DebugRule> rules:vm.points.values()) for(DebugRule r:rules.values()) {
            b.putLongArray(r.key(),new long[]{r.visits,r.hits,r.last,r.removed?1:0,r.invalid?1:0});
        }
        send(STATS,b);
    }

    @Override public IBinder onBind(Intent intent) {
        return android.os.Process.isIsolated() ? new Messenger(main).getBinder() : null;
    }
    private boolean receive(Message m) {
        if (m.replyTo == null) return true;
        Bundle data = m.getData();
        if (m.what == START && client == null) {
            client = m.replyTo;
            worker = new Thread(() -> execute(data),"GGLua-debug");
            worker.start();
        } else if (m.replyTo.equals(client)) {
            switch (m.what) {
                case STOP -> stopExecution();
                case PAUSE -> { if (vm != null) vm.pause(); }
                case BREAK -> { if(vm!=null) configure(data); }
                case ACTION -> { if (!commands.offer(data)) send(NOTICE,text("请稍后再试")); }
                case ANSWER -> {
                    if (waiting != 0 && waiting == data.getInt("request") && answers.offer(data)) break;
                    ParcelFileDescriptor fd = data.getParcelable("fd");
                    if (fd != null) try { fd.close(); } catch (IOException ignored) {}
                }
            }
        }
        return true;
    }
    private void stopExecution() {
        stopping = true;
        if (vm != null) vm.stop();
        if (worker != null) worker.interrupt();
        main.postDelayed(this::terminate,350);
    }
    private void terminate() {
        if (android.os.Process.isIsolated()) android.os.Process.killProcess(android.os.Process.myPid());
    }
    @Override public void onDestroy() {
        stopExecution();
        super.onDestroy();
    }
    private void send(int type, Bundle data) {
        Message message = Message.obtain(null, type);
        message.setData(data);
        try { client.send(message); }
        catch (RemoteException gone) { main.post(this::stopExecution); }
    }
    private void execute(Bundle data) {
        String result = "运行完成";
        try (DebugIo io = new DebugIo(this::open, this::print)) {
            ParcelFileDescriptor pipe = data.getParcelable("source");
            Map<String,String> files = readSources(new ParcelFileDescriptor.AutoCloseInputStream(pipe));
            Globals g = DebugRuntime.create(this::print);
            g.load(io);
            g.get("io").set("popen",LuaValue.NIL);
            LuaEngine.installDebugGg(g,this::print);
            interactions(g.get("gg"));
            vm = new DebugVm(g,this,data.getBoolean("first"));
            Bundle points = data.getBundle("points");
            configure(points);
            watches.addAll(points.getStringArrayList("watches"));
            for(int i=0;i<points.getInt("count");i++) vm.rule(DebugRule.unpack(points.getStringArray("r"+i)));
            if (stopping) return;
            vm.run(data.getString("entry"),files);
            if (failed) result="运行异常";
        } catch (DebugVm.Stop stopped) {
            result = stopped.code == 0 ? "运行完成" : "退出码 " + stopped.code;
        } catch (StackOverflowError deep) {
            result="调用层级过深";
        } catch (Exception e) {
            result="运行失败 · " + e.getMessage();
        } finally {
            flush();
            stats();
            send(DONE,text(stopping ? "已停止" : limit(result)));
        }
    }
    static String limit(String s) {
        if (s == null) return "未知错误";
        return s.length() > 8192 ? s.substring(0,8192)+"…" : s;
    }
    private void print(String s) {
        int remaining=65536-logged;
        if (remaining<=0) return;
        s=limit(s);
        int count=Math.min(remaining,s.length());
        log.append(s,0,count);
        logged+=count;
        if (logged>=65536) {
            // No further writes will trigger a flush, even if the script keeps running.
            log.append("\n输出已截断\n");
            flush();
        } else if (log.length()>=8192 || SystemClock.uptimeMillis()-lastFlush>120) flush();
    }
    private void flush() {
        if (log.length()==0) return;
        send(LOG,text(log.toString()));
        log.setLength(0);
        lastFlush=SystemClock.uptimeMillis();
    }
    @Override public void bound(String file,int[] lines) {
        Bundle b = text(file);
        BitSet bits = new BitSet();
        for (int line : lines) bits.set(line);
        byte[] map=bits.toByteArray();
        if (map.length<100000) b.putByteArray("lines",map);
        send(BOUND,b);
    }
    @Override public void failed(String error,List<DebugVm.Location> frames,List<List<DebugValues.Row>> values) {
        failed = true;
        flush();
        Bundle b = text(limit(error));
        locations(b,frames);
        send(ERROR,b);
        for (int i=0; i<values.size(); i++) {
            Bundle page = new Bundle();
            page.putInt("frame",i);
            rows(page,values.get(i));
            send(VALUES,page);
        }
    }
    private void page(DebugVm.Pause p, int frame, int parent, int offset) {
        DebugValues.Page values = p.values.page(frame,parent,offset);
        Bundle data = new Bundle();
        data.putInt("seq",p.sequence);
        data.putInt("frame",frame);
        data.putInt("parent",parent);
        data.putInt("offset",offset);
        data.putBoolean("more",values.more());
        data.putBoolean("add",values.addable());
        data.putBoolean("undo",p.values.canUndo());
        data.putBoolean("suspended",frame>=p.values.activeFrames);
        ArrayList<DebugValues.Row> observed=new ArrayList<>();
        for(String name:watches) {
            try { observed.add(p.values.evaluate(frame,name)); }
            catch(RuntimeException e) {
                observed.add(new DebugValues.Row("监视",name,"不可用",e.getMessage(),"",0,false,false));
            }
        }
        Bundle watch=new Bundle();
        rows(watch,observed);
        data.putBundle("watch",watch);
        data.putStringArrayList("probes",new ArrayList<>());
        for(DebugProbe probe:vm.probes) data.getStringArrayList("probes").add(probe.description());
        rows(data,values.rows());
        send(VALUES,data);
    }
    @Override public DebugVm.Step paused(DebugVm.Pause p) {
        flush();
        stats();
        Bundle pause = text(limit(p.reason));
        locations(pause,p.frames);
        pause.putInt("seq",p.sequence);
        send(HALT,pause);
        page(p,0,0,0);
        while (!stopping) {
            vm.check();
            try {
                Bundle cmd = commands.take();
                if (cmd.getInt("seq") != p.sequence) continue;
                String op = cmd.getString("op");
                int parent = cmd.getInt("parent");
                String type = cmd.getString("type"), value = cmd.getString("value");
                int frame=cmd.getInt("frame");
                if(Arrays.asList("set","add","apply","undo").contains(op)) p.values.editing(frame);
                switch (op) {
                    case "resume":
                        if(cmd.containsKey("cursor")) vm.cursor(cmd.getString("cursor"),cmd.getInt("line"));
                        return DebugVm.Step.valueOf(cmd.getString("step"));
                    case "watches":
                        watches.clear();
                        watches.addAll(cmd.getStringArrayList("watches"));
                        break;
                    case "probe":
                        p.probe(frame,value,DebugProbe.Mode.valueOf(type),cmd.getString("target"));
                        break;
                    case "removeProbe": vm.probes.remove(cmd.getInt("id")); break;
                    case "eval": case "preview": case "history":
                        Bundle response=new Bundle(cmd);
                        try {
                            if(op.equals("preview")) {
                                DebugValues.Preview preview=p.values.preview(frame,value);
                                response.putString("text",preview.summary());
                                response.putInt("id",preview.id());
                            } else if(op.equals("eval")) {
                                DebugValues.Row result=p.values.evaluate(frame,value);
                                response.putString("text",result.type()+"  "+result.text());
                                if(result.table()) response.putInt("table",result.handle());
                            } else response.putString("text",p.values.report());
                        } catch(RuntimeException invalid) {
                            response.putString("op","evalError");
                            response.putString("text",limit(invalid.getMessage()));
                        }
                        send(RESULT,response);
                        continue;
                    case "apply": p.values.applyPreview(cmd.getInt("id")); break;
                    case "set": p.values.set(cmd.getInt("id"),type,value); break;
                    case "add": p.values.add(parent,cmd.getBoolean("numeric"),cmd.getString("key"),type,value); break;
                    case "undo": p.values.undo(); break;
                    case "page": break;
                    default: continue;
                }
                page(p,cmd.getInt("frame"),parent,cmd.getInt("offset"));
            } catch (InterruptedException stopped) {
                throw new DebugVm.Stop(-1);
            } catch (RuntimeException invalid) {
                send(NOTICE,text(limit(invalid.getMessage())));
            }
        }
        throw new DebugVm.Stop(-1);
    }
    private Bundle ask(String kind, Bundle b) {
        vm.check();
        flush();
        waiting = ++requestId;
        b.putInt("request",waiting);
        b.putString("kind",kind);
        DebugVm.Location at=vm.current();
        b.putString("location",at.file()+"  第 "+at.line()+" 行");
        send(REQUEST,b);
        try {
            Bundle answer=answers.take();
            vm.check();
            return answer;
        } catch (InterruptedException stopped) {
            throw new DebugVm.Stop(-1);
        } finally { waiting=0; }
    }
    private Closeable open(String name,String mode) throws IOException {
        Bundle b = text(name);
        b.putString("mode",mode);
        Bundle answer = ask("file",b);
        ParcelFileDescriptor fd = answer.getParcelable("fd");
        if (fd == null) throw new IOException(answer.getString("error","未授权访问此文件"));
        return mode.equals("r") ? new ParcelFileDescriptor.AutoCloseInputStream(fd)
                : new ParcelFileDescriptor.AutoCloseOutputStream(fd);
    }

    private static String label(LuaValue v) {
        String s = v.isnil() ? "" : DebugValues.describe(v);
        return s.length()>256 ? s.substring(0,256) : s;
    }
    private void interactions(LuaValue gg) {
        for (String kind : new String[]{"alert","choice","multiChoice","prompt"}) {
            gg.set(kind,new VarArgFunction() {
                @Override public Varargs invoke(Varargs args) {
                    boolean prompt = kind.equals("prompt"), alert = kind.equals("alert");
                    Bundle b = text(alert ? label(args.arg1()) : prompt ? "请输入" : label(args.arg(3)));
                    LuaTable table = alert ? null : args.checktable(1);
                    int size = alert ? 3 : table.rawlen();
                    if (size>100 || size<1) throw new LuaError("调试交互支持 1–100 项");
                    String[] labels = new String[size], defaults = new String[size], types = new String[size];
                    for (int i=0; i<size; i++) {
                        labels[i]=label(alert ? args.arg(i+2) : table.rawget(i+1));
                        defaults[i]=args.arg(2).istable() ? label(args.arg(2).rawget(i+1)) : "";
                        types[i]=prompt && args.arg(3).istable() ? label(args.arg(3).rawget(i+1)) : "";
                    }
                    b.putStringArray("items",labels);
                    b.putStringArray("defaults",defaults);
                    b.putStringArray("types",types);
                    if (kind.equals("choice")) b.putInt("selected",args.optint(2,0));
                    Bundle answer=ask(kind,b);
                    int choice=answer.getInt("choice");
                    if (alert) return valueOf(choice);
                    if (kind.equals("choice")) return choice>0 ? valueOf(choice) : NIL;
                    String[] result=answer.getStringArray("result");
                    if (result==null) return NIL;
                    LuaTable out = new LuaTable();
                    for (int i=0; i<result.length; i++) {
                        if (!prompt) { if (Boolean.parseBoolean(result[i])) out.set(i+1, TRUE); }
                        else out.set(i+1,types[i].equals("checkbox") ? valueOf(Boolean.parseBoolean(result[i])) : valueOf(result[i]));
                    }
                    return out;
                }
            });
        }
    }
}
