package mituran.gglua.tool;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Button;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** The activity owns a single active run. Worker callbacks are serialized on the UI thread. */
final class LuaRunner {
    private final CodeEditorLua activity;
    private final BuildOutputLogManager log;
    private final Button run;
    private final Button compile;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final StringBuilder pending = new StringBuilder();
    private final Runnable flush = this::flushOutput;
    private Thread active;
    private LuaEngine engine;
    private volatile Socket socket;
    private volatile boolean stopping;
    private volatile boolean closed;
    private boolean suppressed;

    LuaRunner(CodeEditorLua activity, BuildOutputLogManager log) {
        this.activity = activity;
        this.log = log;
        run = activity.findViewById(R.id.btn_run_script);
        compile = activity.findViewById(R.id.btn_compile_script);
        run.setOnClickListener(v -> {
            if (active == null) activity.runScript(false);
            else stop();
        });
    }

    boolean running() { return active != null; }

    void start(String text, boolean external, boolean selection) {
        if (running() || closed) return;
        stopping = false;
        suppressed = false;
        log.clear();
        log.logInfo((external ? "原生 GG" : "内置 Lua") + (selection ? " · 运行选区" : " · 运行脚本"));
        compile.setEnabled(false);
        run.setText(external ? "等待 GG 响应" : "停止运行");
        run.setEnabled(!external);
        long start = SystemClock.elapsedRealtime();
        if (!external) engine = new LuaEngine(activity, null);
        active = new Thread(() -> {
            String error = null;
            try {
                if (external) sendToGg(LuaModules.bundle(activity.projectDir(),text));
                else engine.runInEditor(text, this::output);
            } catch (LuaEngine.EndRun exit) {
                if (exit.code != 0) error = "退出码 " + exit.code;
            } catch (StackOverflowError overflow) {
                error = "调用栈溢出";
            } catch (Exception failure) {
                error = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            } finally {
                if (engine != null) engine.close();
                long duration = SystemClock.elapsedRealtime() - start;
                String message = error;
                main.post(() -> finish(message, duration));
            }
        }, "lua-editor-run");
        active.start();
    }

    private void stop() {
        if (active == null || stopping || engine == null) return;
        stopping = true;
        run.setText("正在停止");
        run.setEnabled(false);
        engine.cancelEditorRun();
        active.interrupt();
    }

    private void finish(String error, long duration) {
        if (closed) return;
        main.removeCallbacks(flush);
        flushOutput();
        String elapsed = " · " + duration + " ms";
        if (stopping) log.logWarning("已停止" + elapsed);
        else if (error != null) log.logError("执行失败" + elapsed + "\n" + error);
        else log.logSuccess("执行完成" + elapsed);
        active = null;
        engine = null;
        run.setText("运行脚本");
        run.setEnabled(true);
        compile.setEnabled(true);
    }

    // Batch fast print loops so the main queue remains responsive to Stop.
    private void output(String line) {
        synchronized (pending) {
            if (closed || stopping || suppressed || line.isEmpty()) return;
            if (pending.length() == 0) main.postDelayed(flush, 120);
            int remaining = 16384 - pending.length();
            if (line.length() > remaining) {
                pending.append(line, 0, remaining).append("\n输出过快，已暂停接收更多内容\n");
                suppressed = true;
            } else pending.append(line);
        }
    }

    private void flushOutput() {
        String batch;
        synchronized (pending) {
            batch = pending.toString();
            pending.setLength(0);
        }
        if (!closed && !batch.isEmpty()) log.log(batch, BuildOutputLogManager.LogLevel.INFO);
    }

    void close() {
        closed = true;
        main.removeCallbacks(flush);
        stop();
        Socket connection = socket;
        if (connection != null) try { connection.close(); } catch (IOException ignored) {}
    }

    private void sendToGg(String source) throws Exception {
        try (Socket connection = new Socket()) {
            socket = connection;
            if (closed) return;
            connection.connect(new InetSocketAddress("127.0.0.1", 8080), 3000);
            connection.setSoTimeout(15000);
            // Keep the existing local GG bridge's character-count convention.
            String request = "POST /api/gg/runScript HTTP/1.0\r\nHost: 127.0.0.1:8080\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\nContent-Length: " + source.length()
                    + "\r\nConnection: close\r\n\r\n";
            OutputStream stream = connection.getOutputStream();
            stream.write(request.getBytes(StandardCharsets.UTF_8));
            stream.write(source.getBytes(StandardCharsets.UTF_8));
            stream.flush();
            connection.shutdownOutput();
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8));
            String status = reader.readLine();
            if (status == null || !status.matches("HTTP/\\S+ 200( .*)?")) throw new IOException("GG 请求失败 " + status);
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) { /* headers */ }
            StringBuilder body = new StringBuilder();
            while ((line = reader.readLine()) != null) body.append(line).append('\n');
            JSONObject json = new JSONObject(body.toString());
            String result = json.optString("result", "");
            if (!json.optBoolean("success", false)) throw new IOException(result.isEmpty() ? "GG 未确认执行成功" : result);
            output(result);
        } catch (java.net.ConnectException failure) {
            throw new IOException("请确认 GG 已启动并开启本地 HTTP 服务", failure);
        } catch (java.net.SocketTimeoutException timeout) {
            throw new IOException("GG 响应超时，外部脚本可能仍在执行", timeout);
        } finally {
            socket = null;
        }
    }
}
