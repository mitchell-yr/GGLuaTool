package mituran.gglua.tool.cppstudio;

import android.content.Context;
import android.content.pm.PackageManager;

import com.ggtool.clang.client.CompilerConnection;
import com.ggtool.clang.client.RemoteCompile;
import com.ggtool.clang.plugin.api.CompileResult;
import com.ggtool.clang.plugin.api.CompilerApi;

import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Builds exactly one module into one library through the signed compiler plugin. */
final class CppBuilder {
    static final String PLUGIN = CompilerApi.PLUGIN_PACKAGE;
    static final String MODULE_ABI = "ggmodule-c-v1";

    private CppBuilder() {}

    static boolean isPluginInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(PLUGIN, 0);
            return true;
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    /** 0 = missing, 1 = installed but old/other signature, 2 = ready for module ABI. */
    static int pluginState(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager().getPackageInfo(PLUGIN, 0);
            if (info.getLongVersionCode() < 5) return 1;
            if (context.getPackageManager().checkSignatures(context.getPackageName(), PLUGIN)
                    != PackageManager.SIGNATURE_MATCH) return 1;
            return 2;
        } catch (PackageManager.NameNotFoundException missing) {
            return 0;
        }
    }

    static byte[] sourceZip(CppProject project, CppProject.Module module) throws IOException {
        return CppBuildInputs.pack(project, module).zip;
    }

    interface Progress {
        void onProgress(String text);
    }

    static final class Output {
        final byte[] library;
        final String log;
        final long totalMs;

        Output(byte[] library, String log, long totalMs) {
            this.library = library;
            this.log = log;
            this.totalMs = totalMs;
        }
    }

    /** Runs on a worker thread. Never return partial bytes: RemoteCompile verifies size and SHA-256. */
    static Output compile(Context context, byte[] zip, Progress progress) throws Exception {
        try (CompilerConnection connection = CompilerConnection.connect(context)) {
            String[] capabilities = connection.service().getCapabilities();
            if (capabilities == null || !Arrays.asList(capabilities).contains("moduleAbi=" + MODULE_ABI))
                throw new IOException("编译器插件版本过旧，请安装支持多模块 ABI 的 GGTool Clang 0.5.0");
            String requestId = UUID.randomUUID().toString();
            long started = System.nanoTime();
            try (RemoteCompile job = new RemoteCompile(connection.service(), requestId, zip, 2, 120000, false)) {
                job.setProgressListener((stage, percent, detail) -> {
                    if (progress != null) progress.onProgress(CompilerApi.stageName(stage) + " " + percent + "%");
                });
                job.start();
                if (!job.awaitFinished(130, TimeUnit.SECONDS)) {
                    job.cancel();
                    throw new IOException("等待编译结果超时");
                }
                CompileResult result = job.result();
                if (result == null || !result.isOk()) {
                    String message = result == null ? "插件没有返回编译结果"
                            : CompilerApi.statusName(result.status) + ": " + result.message;
                    throw new IOException(message + "\n" + tail(job.log(), 5000));
                }
                byte[] library = job.verifiedOutput();
                return new Output(library, job.log(), (System.nanoTime() - started) / 1_000_000L);
            }
        }
    }

    static String resolveMissingPluginMessage() {
        return "未安装 GGTool Clang 编译插件，请先安装 0.5.0 或更高版本并打开一次";
    }

    private static String tail(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(value.length() - max);
    }
}
