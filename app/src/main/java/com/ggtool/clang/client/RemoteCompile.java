package com.ggtool.clang.client;

import android.os.ParcelFileDescriptor;

import com.ggtool.clang.plugin.api.CompileResult;
import com.ggtool.clang.plugin.api.CompilerApi;
import com.ggtool.clang.plugin.api.ICompileCallback;
import com.ggtool.clang.plugin.api.ICompilerService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Client-side PFD plumbing for one one-way AIDL compile request.
 *
 * source: client write end -> pipe -> service read end
 * .so:    service write end -> pipe -> client read end
 * log:    service write end -> pipe -> client read end
 *
 * The result metadata and progress callbacks arrive asynchronously on Binder
 * threads. No source, log or artifact bytes are put in a Binder Parcel.
 */
public final class RemoteCompile implements AutoCloseable {
    final String requestId;
    final ICompilerService service;
    final byte[] source;
    final int optimizationLevel;
    final int timeoutMs;
    final boolean verbose;

    final CountDownLatch finished = new CountDownLatch(1);
    final CountDownLatch compilingStarted = new CountDownLatch(1);
    final CountDownLatch linkingStarted = new CountDownLatch(1);
    final CountDownLatch queued = new CountDownLatch(1);
    final AtomicInteger callbacks = new AtomicInteger();
    final AtomicReference<CompileResult> result = new AtomicReference<>();
    final AtomicReference<Throwable> callFailure = new AtomicReference<>();
    private final AtomicReference<Throwable> readFailure = new AtomicReference<>();
    private boolean started, drained;
    private final android.os.IBinder.DeathRecipient death = () -> {
        if (result.get() == null) {
            callFailure.compareAndSet(null, new IOException("compiler process died"));
            finished.countDown();
        }
    };

    public interface Progress {
        void onProgress(int stage, int percent, String detail);
    }
    private volatile Progress listener;

    /** Listener runs on a Binder thread. Post UI changes to the main thread. */
    public void setProgressListener(Progress listener) { this.listener = listener; }

    final AtomicReference<Throwable> sourceFeedFailure = new AtomicReference<>();
    final List<String> progress = Collections.synchronizedList(new ArrayList<>());
    final ByteArrayOutputStream outputBytes = new ByteArrayOutputStream();
    final ByteArrayOutputStream logBytes = new ByteArrayOutputStream();

    private final ParcelFileDescriptor sourceRead;
    private final ParcelFileDescriptor sourceWrite;
    private final ParcelFileDescriptor outputRead;
    private final ParcelFileDescriptor outputWrite;
    private final ParcelFileDescriptor logRead;
    private final ParcelFileDescriptor logWrite;
    private Thread sourceFeeder;
    private Thread outputReader;
    private Thread logReader;

    volatile long finishedNanos;
    volatile long cancelCallNanos = -1;
    volatile int lastStage = -1;
    volatile String lastDetail = "";

    private final ICompileCallback.Stub callback = new ICompileCallback.Stub() {
        @Override
        public void onProgress(int stage, int percent, String detail) {
            lastStage = stage;
            lastDetail = detail == null ? "" : detail;
            progress.add(CompilerApi.stageName(stage) + " " + percent + "% " + lastDetail);
            if (stage == CompilerApi.STAGE_QUEUED) queued.countDown();
            if (stage == CompilerApi.STAGE_COMPILING) compilingStarted.countDown();
            if (stage == CompilerApi.STAGE_LINKING) linkingStarted.countDown();
            Progress target = listener;
            if (target != null) target.onProgress(stage, percent, lastDetail);
        }

        @Override
        public void onFinished(CompileResult value) {
            callbacks.incrementAndGet();
            finishedNanos = System.nanoTime();
            result.set(value);
            finished.countDown();
        }
    };

    public RemoteCompile(ICompilerService service, String requestId, byte[] source,
                  int optimizationLevel, int timeoutMs, boolean verbose) throws IOException {
        checkProtocol(service);
        this.service = service;
        this.requestId = requestId;
        this.source = source;
        this.optimizationLevel = optimizationLevel;
        this.timeoutMs = timeoutMs;
        this.verbose = verbose;
        ParcelFileDescriptor[] sourcePipe = ParcelFileDescriptor.createPipe();
        ParcelFileDescriptor[] outputPipe;
        ParcelFileDescriptor[] logPipe;
        try {
            outputPipe = ParcelFileDescriptor.createPipe();
            try {
                logPipe = ParcelFileDescriptor.createPipe();
            } catch (IOException failure) {
                outputPipe[0].close();
                outputPipe[1].close();
                throw failure;
            }
        } catch (IOException failure) {
            sourcePipe[0].close();
            sourcePipe[1].close();
            throw failure;
        }
        sourceRead = sourcePipe[0];
        sourceWrite = sourcePipe[1];
        outputRead = outputPipe[0];
        outputWrite = outputPipe[1];
        logRead = logPipe[0];
        logWrite = logPipe[1];
    }

    public static void checkProtocol(ICompilerService service) throws IOException {
        try {
            checkProtocol(service.getProtocolVersion(), service.getCapabilities());
        } catch (android.os.RemoteException disconnected) {
            throw new IOException("compiler disconnected", disconnected);
        }
    }

    static void checkProtocol(int version, String[] capabilities) throws IOException {
        if (version != CompilerApi.PROTOCOL_VERSION || capabilities == null)
            throw new IOException("requires GGTool Clang protocol 2");
        List<String> caps = Arrays.asList(capabilities);
        for (String key : Arrays.asList("protocol=" + version, "input=" + CompilerApi.INPUT,
                "wrapper=" + CompilerApi.WRAPPER, "target=" + CompilerApi.TARGET_TRIPLE,
                "transport=ParcelFileDescriptor")) {
            if (!caps.contains(key)) throw new IOException("missing capability " + key);
        }
    }

    public void start() {
        if (started) throw new IllegalStateException("request already started");
        started = true;
        sourceFeeder = new Thread(() -> {
            try (ParcelFileDescriptor.AutoCloseOutputStream out =
                         new ParcelFileDescriptor.AutoCloseOutputStream(sourceWrite)) {
                out.write(source);
                out.flush();
            } catch (Throwable failure) {
                sourceFeedFailure.set(failure);
            }
        }, "project-source-" + requestId);
        outputReader = new Thread(() -> copyPipe(
                new ParcelFileDescriptor.AutoCloseInputStream(outputRead), outputBytes),
                "project-output-" + requestId);
        logReader = new Thread(() -> copyPipe(
                new ParcelFileDescriptor.AutoCloseInputStream(logRead), logBytes),
                "project-log-" + requestId);
        sourceFeeder.start();
        outputReader.start();
        logReader.start();
        try {
            service.asBinder().linkToDeath(death, 0);
            service.compileProject(requestId, sourceRead, outputWrite, logWrite, optimizationLevel,
                    timeoutMs, verbose, callback);
        } catch (Throwable failure) {
            callFailure.set(failure);
            // No reliable submit means the service will never drain these ends.
            closeQuietly(sourceRead);
            closeQuietly(outputWrite);
            closeQuietly(logWrite);
            finished.countDown();
            return;
        }
        // Binder duplicated the descriptors into the service transaction. Drop
        // our copies of its endpoints so the output/log readers can see EOF.
        closeQuietly(sourceRead);
        closeQuietly(outputWrite);
        closeQuietly(logWrite);
    }

    private void copyPipe(InputStream input, ByteArrayOutputStream sink) {
        try (InputStream in = input) {
            byte[] buffer = new byte[16 * 1024];
            for (int read; (read = in.read(buffer)) != -1; ) {
                int limit = sink == outputBytes ? CompilerApi.MAX_OUTPUT_BYTES : 10 * 1024 * 1024;
                if (sink.size() + read > limit) throw new IOException("pipe size exceeds limit");
                sink.write(buffer, 0, read);
            }
        } catch (IOException failure) {
            readFailure.compareAndSet(null, failure);
        }
    }

    public boolean awaitFinished(long timeout, TimeUnit unit) throws InterruptedException, IOException {
        boolean done = finished.await(timeout, unit);
        if (!done) return false;
        joinThread(sourceFeeder);
        joinThread(outputReader);
        joinThread(logReader);
        if (callFailure.get() != null) throw new IOException("Binder submission failed", callFailure.get());
        if (readFailure.get() != null) throw new IOException("pipe read failed", readFailure.get());
        if (sourceFeeder.isAlive() || outputReader.isAlive() || logReader.isAlive())
            throw new IOException("pipe not closed after callback");
        drained = true;
        return true;
    }

    boolean awaitCompiling(long timeout, TimeUnit unit) throws InterruptedException {
        return compilingStarted.await(timeout, unit);
    }

    public void cancel() throws android.os.RemoteException {
        cancelCallNanos = System.nanoTime();
        service.cancel(requestId);
    }

    byte[] output() { return outputBytes.toByteArray(); }

    public String log() { return new String(logBytes.toByteArray(), StandardCharsets.UTF_8); }

    public CompileResult result() { return result.get(); }

    /** Call only after awaitFinished. Partial or failed transfers are never published. */
    public byte[] verifiedOutput() throws IOException {
        CompileResult value = result();
        if (!drained || callbacks.get() != 1 || value == null || !value.isOk()
                || !requestId.equals(value.requestId) || sourceFeedFailure.get() != null
                || value.artifactBytes != outputBytes.size() || outputBytes.size() < 1024)
            throw new IOException("no complete successful result");
        byte[] bytes = output();
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
                hex.append(String.format(java.util.Locale.ROOT, "%02x", b));
            if (!value.sha256.contentEquals(hex)) throw new IOException("artifact SHA-256 mismatch");
            return bytes;
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    long cancelLatencyMs() {
        long call = cancelCallNanos;
        long done = finishedNanos;
        if (call < 0 || done < 0) return -1;
        return Math.max(0, (done - call) / 1_000_000L);
    }

    private static void joinThread(Thread thread) throws InterruptedException {
        if (thread != null) thread.join(5000);
    }

    @Override
    public void close() {
        try { service.asBinder().unlinkToDeath(death, 0); } catch (RuntimeException ignored) {}
        if (started && queued.getCount() == 0 && finished.getCount() != 0) {
            try { cancel(); } catch (android.os.RemoteException ignored) {}
        }
        closeQuietly(sourceRead);
        closeQuietly(sourceWrite);
        closeQuietly(outputRead);
        closeQuietly(outputWrite);
        closeQuietly(logRead);
        closeQuietly(logWrite);
    }

    private static void closeQuietly(ParcelFileDescriptor descriptor) {
        if (descriptor == null) return;
        try {
            descriptor.close();
        } catch (Throwable ignored) {
        }
    }
}
