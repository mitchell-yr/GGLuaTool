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
                case BREAK -> { if (vm != null) vm.breakpoint(data.getString("file"),data.getInt("line"),data.getBoolean("on")); }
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
            for (String file : points.keySet())
                for (int n : points.getIntArray(file)) vm.breakpoint(file,n,true);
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
            send(DONE,text(stopping ? "已停止" : limit(result)));
        }
    }
    static String limit(String s) {
        if (s == null) return "未知错误";
        return s.length() > 8192 ? s.substring(0,8192)+"…" : s;
    }
    private void print(String s) {
        if (logged >= 65536) return;
        s = limit(s);
        log.append(s);
        logged += s.length();
        if (logged >= 65536) log.append("\n输出已截断\n");
        if (log.length() >= 8192 || SystemClock.uptimeMillis()-lastFlush>120) flush();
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
        rows(data,values.rows());
        send(VALUES,data);
    }
    @Override public DebugVm.Step paused(DebugVm.Pause p) {
        flush();
        Bundle pause = text(p.reason);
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
                switch (op) {
                    case "resume": return DebugVm.Step.valueOf(cmd.getString("step"));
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
