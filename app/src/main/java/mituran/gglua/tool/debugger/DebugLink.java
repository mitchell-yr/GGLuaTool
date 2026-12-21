package mituran.gglua.tool.debugger;

import android.content.*;
import android.os.*;
import java.io.IOException;
import java.util.*;
import java.util.function.BiConsumer;
import static mituran.gglua.tool.debugger.DebugWire.*;

/** A fresh binding and reply endpoint keep previous sessions' replies out of the UI. */
final class DebugLink implements ServiceConnection {
    private final Context context;
    private final BiConsumer<Integer,Bundle> events;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Messenger replies = new Messenger(new Handler(Looper.getMainLooper(), this::receive));
    private final Bundle start = new Bundle();
    private final Map<String,String> files;
    private Messenger remote;
    private boolean bound, closed;
    private final Runnable timeout = () -> finish("无法启动隔离调试进程");

    DebugLink(Context context, Map<String,String> files, String entry, Bundle points, boolean first,
              BiConsumer<Integer,Bundle> events) {
        this.context=context;
        this.files=files;
        this.events=events;
        start.putString("entry",entry);
        start.putBundle("points",points);
        start.putBoolean("first",first);
    }
    void bind() {
        Intent intent = new Intent(context,DebugService.class);
        try {
            if (Build.VERSION.SDK_INT>=29) {
                bound = context.bindIsolatedService(intent,Context.BIND_AUTO_CREATE,
                        "debug"+Long.toHexString(System.nanoTime()),context.getMainExecutor(),this);
            } else bound = context.bindService(intent,this,Context.BIND_AUTO_CREATE);
        } catch (RuntimeException unavailable) { bound=false; }
        if (!bound) timeout.run();
        else main.postDelayed(timeout,10000);
    }
    @Override public void onServiceConnected(ComponentName name,IBinder binder) {
        if (closed) return;
        main.removeCallbacks(timeout);
        remote = new Messenger(binder);
        try {
            ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createPipe();
            try (ParcelFileDescriptor read=pipe[0]) {
                start.putParcelable("source",read);
                send(START,start);
            }
            new Thread(() -> {
                try { sendSources(new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]),files); }
                catch (IOException e) { main.post(() -> finish("调试快照传输中断")); }
            },"Debug-source").start();
        } catch (IOException e) { finish("无法打开调试快照"); }
    }
    private boolean receive(Message msg) {
        if (closed) return true;
        if (msg.what==DONE) finish(msg.getData().getString("text"));
        else events.accept(msg.what,msg.getData());
        return true;
    }
    void send(int what,Bundle data) {
        if (closed || remote==null) return;
        Message m = Message.obtain(null,what);
        m.replyTo=replies;
        m.setData(data);
        try { remote.send(m); }
        catch (RemoteException unavailable) { main.post(() -> finish("调试连接中断")); }
    }
    private void finish(String reason) {
        if (closed) return;
        close();
        events.accept(DONE,text(reason));
    }
    @Override public void onServiceDisconnected(ComponentName name) { finish("调试进程中断，源码已保留"); }
    @Override public void onNullBinding(ComponentName name) { timeout.run(); }
    @Override public void onBindingDied(ComponentName name) { onServiceDisconnected(name); }
    void close() {
        if (closed) return;
        send(STOP,new Bundle());
        closed=true;
        main.removeCallbacksAndMessages(null);
        if (bound) context.unbindService(this);
    }
}
