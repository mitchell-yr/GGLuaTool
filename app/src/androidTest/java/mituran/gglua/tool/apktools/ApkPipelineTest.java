package mituran.gglua.tool.apktools;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.nio.file.Files;
import java.util.zip.ZipFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import mituran.gglua.tool.apktools.apksign.ApkSignerWrapper;
import mituran.gglua.tool.apktools.apksign.KeyStoreGenerator;
import mituran.gglua.tool.apktools.apksign.SignatureConfig;

import static org.junit.Assert.*;

public class ApkPipelineTest {
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    @Rule public TemporaryFolder temp = new TemporaryFolder(app.getCacheDir());

    @Test public void keepHardwareAndExport() throws Exception { export(true); }
    @Test public void keepSoftwareAliasAndExport() throws Exception { export(false); }

    private void export(boolean hardware) throws Exception {
        File root = temp.getRoot();
        File input = new File(root, "sample.apk");
        try (InputStream stream = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("fixture.apk")) {
            Files.copy(stream, input.toPath());
        }
        byte[] original = Files.readAllBytes(input.toPath());
        File cert = new File(root, "temporary.bks");
        assertTrue(new KeyStoreGenerator().generateKeyStore(cert.getPath(), "sample", "fixture", "sample",
                "CN=Fixture", 1));
        File icon = new File(root, "input.png");
        try (FileOutputStream out = new FileOutputStream(icon)) {
            Bitmap b = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            b.eraseColor(0xff2277aa);
            assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, out));
            b.recycle();
        }
        ApkModificationOptions opts = new ApkModificationOptions();
        opts.apkPath = input.getPath();
        opts.newPackageName = hardware ? "test.modified.hardware" : "test.sw";
        opts.newAppName = "工具 & 测试";
        opts.newVersionName = "2.4.1";
        opts.newIconPath = icon.getPath();
        opts.deleteEntry = true;
        opts.keepHwAccel = hardware;
        opts.keepSwAccel = !hardware;
        opts.hwActivityName = "test.apkfixture.Home";
        opts.swActivityName = ".Fallback";
        File[] result = {null};
        new ApkModifier(app, root).modify(opts, new ApkModifier.ModifyCallback() {
            @Override public void onProgress(String message) {}
            @Override public void onError(String message) { fail(message); }
            @Override public void onSuccess(String path) { result[0] = new File(path); }
            @Override public void onSignatureRequired(ApkModifier.SignatureSelectionCallback select) {
                select.onSignatureSelected(new SignatureConfig.Config("fixture", cert.getPath(), "sample",
                        "fixture", "sample", false));
            }
        });
        assertArrayEquals(original, Files.readAllBytes(input.toPath()));
        File output = result[0];
        assertNotNull(output);
        assertTrue(ApkSignerWrapper.verifyApk(output));
        assertResourceAlignment(output);
        PackageManager pm = app.getPackageManager();
        PackageInfo info = pm.getPackageArchiveInfo(output.getPath(), PackageManager.GET_ACTIVITIES);
        assertNotNull(info);
        assertEquals(opts.newPackageName, info.packageName);
        assertEquals(opts.newVersionName, info.versionName);
        assertEquals(opts.newAppName, info.applicationInfo.nonLocalizedLabel.toString());
        assertEquals(7, info.getLongVersionCode());
        try (ZipFile zip = new ZipFile(output)) {
            ManifestModifier.LauncherEntryInfo entries = ManifestModifier.read(
                    zip.getInputStream(zip.getEntry("AndroidManifest.xml"))).analyzeLauncherEntries();
            assertEquals(1, entries.launcherActivities.size());
            assertEquals(hardware, entries.launcherActivities.get(0).hardwareAccelerated);
            assertNotNull(zip.getEntry("classes.dex"));
            assertEquals(0, zip.getEntry("resources.arsc").getMethod());
            Bitmap saved = BitmapFactory.decodeStream(zip.getInputStream(zip.getEntry("res/mipmap-mdpi/ic_gg_48dp.png")));
            assertEquals(48, saved.getWidth());
            assertEquals(0xff2277aa, saved.getPixel(1,1));
            saved.recycle();
        }
        if ("yes".equals(InstrumentationRegistry.getArguments().getString("captureFixture"))) {
            Files.copy(output.toPath(), new File(app.getCacheDir(), opts.newPackageName + ".apk").toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Test public void readsRealApplicationAndPreservesProviderAndResourceTypes() throws Exception {
        try (ZipFile installed = new ZipFile(app.getApplicationInfo().sourceDir)) {
            ManifestModifier editor = ManifestModifier.read(installed.getInputStream(installed.getEntry("AndroidManifest.xml")));
            assertEquals(app.getPackageName(), editor.getCurrentPackageName());
            assertFalse(editor.analyzeLauncherEntries().launcherActivities.isEmpty());
            editor.setVersionName("9.1");
            File file = new File(temp.getRoot(), "roundtrip.apk");
            try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(file))) {
                zip.putNextEntry(new java.util.zip.ZipEntry("AndroidManifest.xml"));
                zip.write(editor.encode());
                zip.closeEntry();
                zip.putNextEntry(new java.util.zip.ZipEntry("resources.arsc"));
                try (InputStream in = installed.getInputStream(installed.getEntry("resources.arsc"))) {
                    byte[] buf = new byte[8192];
                    for (int n; (n = in.read(buf)) != -1;) zip.write(buf, 0, n);
                }
                zip.closeEntry();
            }
            PackageManager pm = app.getPackageManager();
            int flags = PackageManager.GET_PROVIDERS | PackageManager.GET_ACTIVITIES;
            PackageInfo original = pm.getPackageInfo(app.getPackageName(), flags);
            PackageInfo parsed = pm.getPackageArchiveInfo(file.getPath(), flags);
            assertNotNull(parsed);
            assertEquals("9.1", parsed.versionName);
            assertEquals(original.applicationInfo.labelRes, parsed.applicationInfo.labelRes);
            assertEquals(original.applicationInfo.icon, parsed.applicationInfo.icon);
            assertEquals(original.activities.length, parsed.activities.length);
            assertEquals(original.providers.length, parsed.providers.length);
            assertEquals(original.providers[0].authority, parsed.providers[0].authority);
        }
    }

    private static void assertResourceAlignment(File output) throws IOException {
        java.nio.ByteBuffer zip = java.nio.ByteBuffer.wrap(Files.readAllBytes(output.toPath()))
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        // The fixture has no ZIP comment. Walk central directory entries to find local headers.
        int end = zip.limit() - 22;
        assertEquals(0x06054b50, zip.getInt(end));
        int pos = zip.getInt(end + 16);
        boolean resources = false;
        for (int i = 0; i < Short.toUnsignedInt(zip.getShort(end + 10)); i++) {
            assertEquals(0x02014b50, zip.getInt(pos));
            int size = Short.toUnsignedInt(zip.getShort(pos + 28));
            String name = new String(zip.array(), pos + 46, size, java.nio.charset.StandardCharsets.UTF_8);
            if (zip.getShort(pos + 10) == 0) {
                int local = zip.getInt(pos + 42);
                int data = local + 30 + Short.toUnsignedInt(zip.getShort(local + 26))
                        + Short.toUnsignedInt(zip.getShort(local + 28));
                assertEquals(name, 0, data % (name.endsWith(".so") ? 16384 : 4));
                if ("resources.arsc".equals(name)) resources = true;
            }
            pos += 46 + size + Short.toUnsignedInt(zip.getShort(pos + 30)) + Short.toUnsignedInt(zip.getShort(pos + 32));
        }
        assertTrue(resources);
    }
}
