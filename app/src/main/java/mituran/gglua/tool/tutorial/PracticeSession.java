package mituran.gglua.tool.tutorial;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import java.util.function.BiConsumer;

/** One binding per run. All state, including completion and cancellation, is on the UI thread. */
final class PracticeSession implements ServiceConnection {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper(), message -> {
        service = null; // Finished normally; unbind without sending a cancellation.
        finish(message.getData().getString("output"), message.arg1 != 0);
        return true;
    });
    private final Messenger replies = new Messenger(main);
    private final Runnable timeout = () -> finish("运行超时，已停止", true);
    private BiConsumer<String, Boolean> completed;
    private Messenger service;
    private String source;

    PracticeSession(Context context) {
        this.context = context.getApplicationContext();
    }

    void start(String code, BiConsumer<String, Boolean> completed) {
        if (source != null) throw new IllegalStateException("PracticeSession is single-use");
        this.completed = completed;
        source = code;
        Intent intent = new Intent(context, PracticeService.class);
        boolean bound;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                String instance = "lesson" + Long.toHexString(System.nanoTime());
                bound = context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE,
                        instance, context.getMainExecutor(), this);
            } else {
                bound = context.bindService(intent, this, Context.BIND_AUTO_CREATE);
            }
        } catch (RuntimeException unavailable) {
            bound = false;
        }
        if (bound) main.postDelayed(timeout, 10000);
        else finish("无法启动运行器，请重试", true);
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        if (completed == null) return;
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, 4000);
        service = new Messenger(binder);
        Message request = Message.obtain(null, PracticeService.RUN);
        request.replyTo = replies;
        request.getData().putString("source", source);
        try {
            service.send(request);
        } catch (RemoteException e) {
            onServiceDisconnected(name);
        }
    }

    @Override public void onNullBinding(ComponentName name) {
        finish("无法启动隔离运行器", true);
    }

    @Override public void onBindingDied(ComponentName name) {
        onServiceDisconnected(name);
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        service = null;
        finish("运行器意外中断，请检查代码后重试", true);
    }

    void cancel() {
        if (completed == null) return;
        completed = null;
        main.removeCallbacks(timeout);
        if (service != null) {
            Message cancel = Message.obtain(null, PracticeService.CANCEL);
            cancel.replyTo = replies;
            try {
                service.send(cancel);
            } catch (RemoteException ignored) {
                // The isolated process has already exited.
            }
        }
        try {
            context.unbindService(this);
        } catch (IllegalArgumentException ignored) {
            // Binding failed before the connection was registered.
        }
    }

    private void finish(String output, boolean error) {
        if (completed == null) return;
        BiConsumer<String, Boolean> callback = completed;
        cancel();
        callback.accept(output, error);
    }
}
