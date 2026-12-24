package com.ggtool.clang.client;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Looper;

import com.ggtool.clang.plugin.api.CompilerApi;
import com.ggtool.clang.plugin.api.ICompilerService;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Blocking worker-thread connection. Use try-with-resources for one or more jobs. */
public final class CompilerConnection implements ServiceConnection, AutoCloseable {
    private static final String HINT = "请先打开 GGTool Clang 插件，或允许其自启动后重试。";
    private final Context context;
    private final CountDownLatch ready = new CountDownLatch(1);
    private volatile ICompilerService service;
    private volatile String failure;
    private boolean bound;

    private CompilerConnection(Context context) {
        this.context = context.getApplicationContext();
    }

    public static CompilerConnection connect(Context context) throws IOException, InterruptedException {
        if (Looper.myLooper() == Looper.getMainLooper())
            throw new IllegalStateException("connect on a background thread");
        CompilerConnection connection = new CompilerConnection(context);
        try {
            Intent intent = new Intent(CompilerApi.ACTION_COMPILE).setPackage(CompilerApi.PLUGIN_PACKAGE);
            connection.bound = connection.context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            if (!connection.bound) throw new IOException("bindService=false " + HINT);
            if (!connection.ready.await(30, TimeUnit.SECONDS)) throw new IOException("bind timeout " + HINT);
            if (context.getPackageManager().checkSignatures(context.getPackageName(), CompilerApi.PLUGIN_PACKAGE)
                    != android.content.pm.PackageManager.SIGNATURE_MATCH)
                throw new IOException("compiler signature mismatch");
            RemoteCompile.checkProtocol(connection.service());
            return connection;
        } catch (RuntimeException | IOException | InterruptedException error) {
            connection.close();
            throw error;
        }
    }

    public ICompilerService service() throws IOException {
        if (failure != null) throw new IOException(failure + " " + HINT);
        ICompilerService result = service;
        if (result == null || !result.asBinder().isBinderAlive()) throw new IOException("compiler unavailable");
        return result;
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ICompilerService.Stub.asInterface(binder);
        ready.countDown();
    }

    private void fail(String reason) {
        failure = reason;
        ready.countDown();
    }

    @Override public void onServiceDisconnected(ComponentName name) { fail("service disconnected"); }
    @Override public void onBindingDied(ComponentName name) { fail("binding died"); }
    @Override public void onNullBinding(ComponentName name) { fail("null binding"); }

    @Override public void close() {
        if (bound) {
            bound = false;
            context.unbindService(this);
        }
        service = null;
    }
}
