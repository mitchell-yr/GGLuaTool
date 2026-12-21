package mituran.gglua.tool.framework;

import android.app.Application;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;

import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;

import com.android.apksig.ApkVerifier;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Stage one immutable copy so the installer sees exactly the bytes that were checked. */
public final class FrameworkInstaller extends AndroidViewModel {
    private static final long MAX_APK_BYTES = 512L * 1024 * 1024;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    final MutableLiveData<String> outcome = new MutableLiveData<>();
    private File staged;
    volatile boolean checking;

    public FrameworkInstaller(Application app) {
        super(app);
    }

    void prepare(Uri uri) {
        if (checking || staged != null) return;
        checking = true;
        outcome.setValue(null);
        worker.execute(() -> {
            File copy = null;
            String problem;
            try {
                Application app = getApplication();
                copy = File.createTempFile("uframe-", ".apk", app.getCacheDir());
                copyPackage(app, uri, copy);
                if (!copy.setReadOnly()) throw new IOException();
                problem = validate(app, copy);
                if (problem == null) {
                    synchronized (this) {
                        if (worker.isShutdown()) return;
                        staged = copy;
                        copy = null;
                    }
                }
            } catch (Exception e) {
                problem = "无法读取或验证安装包，请重新选择完整的 UFrame Lite APK。";
            } finally {
                if (copy != null) copy.delete();
            }
            checking = false;
            outcome.postValue(problem);
        });
    }

    private static void copyPackage(Application app, Uri uri, File copy) throws IOException {
        long available = copy.getUsableSpace() - 32L * 1024 * 1024;
        long copied = 0;
        try (InputStream input = app.getContentResolver().openInputStream(uri);
             FileOutputStream output = new FileOutputStream(copy)) {
            if (input == null) throw new IOException();
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                copied += count;
                if (copied > MAX_APK_BYTES) throw new IOException();
                available -= count;
                if (available < 0 || Thread.currentThread().isInterrupted()) throw new IOException();
                output.write(buffer, 0, count);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static String validate(Application app, File copy) throws Exception {
        PackageManager pm = app.getPackageManager();
        PackageInfo apk = pm.getPackageArchiveInfo(copy.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (apk == null || !FrameworkPluginClient.PLUGIN_PACKAGE.equals(apk.packageName)) {
            return "所选文件不是 UFrame Lite 安装包，请重新选择。";
        }
        PackageInfo host = pm.getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (apk.signingInfo == null || host.signingInfo == null
                || !sameSigners(host.signingInfo.getApkContentsSigners(), apk.signingInfo.getApkContentsSigners())
                || !new ApkVerifier.Builder(copy).build().verify().isVerified()) {
            return "安装包签名无效或与助手不一致，已停止安装。";
        }
        return null;
    }

    private static boolean sameSigners(Signature[] a, Signature[] b) {
        return a != null && b != null && a.length > 0 && a.length == b.length
                && new HashSet<>(Arrays.asList(a)).equals(new HashSet<>(Arrays.asList(b)));
    }

    synchronized File pending() {
        return staged;
    }

    synchronized void discard() {
        if (staged != null) staged.delete();
        staged = null;
        checking = false;
    }

    @Override
    protected synchronized void onCleared() {
        worker.shutdownNow();
        discard();
    }
}
