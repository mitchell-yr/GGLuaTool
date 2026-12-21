package mituran.gglua.tool.tutorial;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;

/** Runs one lesson at a time, outside the reader process and without its permissions. */
public final class PracticeService extends Service {
    static final int RUN = 1, CANCEL = 2;
    private final Handler main = new Handler(Looper.getMainLooper(), this::handle);
    private Messenger client;
    private Thread worker;

    // A library call can stall without reaching the Lua instruction hook.
    private final Runnable abort = () -> {
        if (worker != null && worker.isAlive() && Process.isIsolated()) {
            Process.killProcess(Process.myPid());
        }
    };

    @Override public IBinder onBind(Intent intent) {
        return Process.isIsolated() ? new Messenger(main).getBinder() : null;
    }

    private boolean handle(Message request) {
        Messenger reply = request.replyTo;
        if (reply == null) return true;
        if (request.what == CANCEL) {
            if (reply.equals(client)) stopWorker();
            return true;
        }
        if (request.what != RUN) return false;
        if (worker != null) {
            // On Android 9 all clients bind to the same isolated service.
            send(reply, "运行器正忙，请稍后再试", true);
            return true;
        }

        String code = request.getData().getString("source", "");
        client = reply;
        worker = new Thread(() -> {
            PracticeLua.Result result = PracticeLua.run(code);
            main.post(() -> {
                main.removeCallbacks(abort);
                worker = null;
                client = null;
                send(reply, result.text, result.error);
            });
        }, "TutorialLua");
        worker.start();
        main.postDelayed(abort, 5000);
        return true;
    }

    private static void send(Messenger client, String text, boolean error) {
        Message result = Message.obtain();
        result.getData().putString("output", text);
        result.arg1 = error ? 1 : 0;
        try {
            client.send(result);
        } catch (RemoteException ignored) {
            // The reader has already closed.
        }
    }

    private void stopWorker() {
        if (worker == null) return;
        worker.interrupt();
        main.postDelayed(abort, 200);
    }

    @Override public void onDestroy() {
        stopWorker();
        super.onDestroy();
    }
}
