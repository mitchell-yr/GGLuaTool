package mituran.gglua.tool.cppstudio;

import android.content.Context;
import android.content.res.AssetManager;

import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Device-side counterpart of the verified desktop pipeline: edit the binary
 * manifest with ARSCLib, add the prebuilt bridge and selected module libraries,
 * then sign with apksig. It rejects structures it cannot preserve safely.
 */
final class CppInjector {
    private static final String RUNTIME_LIBRARY = "libggtool_runtime.so";
    private static final String CONFIG_ASSET = "ggtool_inject.json";
    private static final String PROVIDER = "com.ggtool.inject.InjectionOverlayProvider";
    private static final long MAX_MANIFEST = 16L * 1024 * 1024;
    private static final long MAX_UNPACKED = 1024L * 1024 * 1024;
    private static final int MAX_ENTRIES = 20000;

    private CppInjector() {}

    interface Progress { void onProgress(String text); }

    static final class Result {
        final File file;
        final String packageName;
        final String sha256;
        final int modules;

        Result(File file, String packageName, String sha256, int modules) {
            this.file = file;
            this.packageName = packageName;
            this.sha256 = sha256;
            this.modules = modules;
        }
    }

    static Result inject(Context context, CppProject project, List<CppProject.Module> selected,
                         File targetApk, File outputPending, Progress progress) throws Exception {
        if (selected == null || selected.isEmpty()) throw new IOException("没有选择要注入的模块");
        if (selected.size() > 40) throw new IOException("一次最多注入 40 个模块");
        if (!targetApk.isFile() || targetApk.length() < 1024) throw new IOException("目标 APK 不存在或过小");
        if (targetApk.length() > 768L * 1024 * 1024) throw new IOException("目标 APK 超过 768 MiB 限制");
        for (CppProject.Module module : selected) {
            File so = project.artifact(module);
            if (!so.isFile() || so.length() == 0) throw new IOException("模块没有可用产物：" + module.name);
            String problem = CppElfVerifier.check(so);
            if (problem != null) throw new IOException("模块 " + module.name + " 不可注入：" + problem);
            String digest = CppProject.sha256(so);
            if (!digest.equals(module.sha256))
                throw new IOException("模块产物与项目记录不一致，请重新编译或导入：" + module.name);
        }

        File unsigned = new File(outputPending.getParentFile(), outputPending.getName() + ".unsigned");
        File signed = new File(outputPending.getParentFile(), outputPending.getName() + ".signed");
        delete(unsigned); delete(signed); delete(outputPending);
        String packageName;
        try (ZipFile source = new ZipFile(targetApk)) {
            progress.onProgress("检查 APK 结构与 ARM64 兼容性");
            ZipEntry manifestEntry = source.getEntry("AndroidManifest.xml");
            if (manifestEntry == null) throw new IOException("不是可注入的独立 APK：缺少 AndroidManifest.xml");
            if (source.getEntry("assets/" + CONFIG_ASSET) != null
                    || source.getEntry("lib/arm64-v8a/" + RUNTIME_LIBRARY) != null)
                throw new IOException("目标 APK 已经包含 GGTool 注入层，请使用原始 APK");
            Set<String> names = new HashSet<>();
            int count = 0;
            boolean hasArm64 = false, hasOtherAbi = false, hasDex = false;
            for (Enumeration<? extends ZipEntry> e = source.entries(); e.hasMoreElements(); ) {
                ZipEntry entry = e.nextElement();
                String name = entry.getName();
                if (!names.add(name)) throw new IOException("APK 含重复条目：" + name);
                if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains("\0"))
                    throw new IOException("APK 条目路径不安全");
                if (++count > MAX_ENTRIES) throw new IOException("APK 条目数量超过限制");
                if (name.equals("classes.dex")) hasDex = true;
                if (name.startsWith("lib/")) {
                    if (name.startsWith("lib/arm64-v8a/")) hasArm64 = true;
                    else if (name.matches("lib/[^/]+/.+")) hasOtherAbi = true;
                }
                for (CppProject.Module m : selected)
                    if (name.equals("lib/arm64-v8a/" + m.artifactName()))
                        throw new IOException("目标 APK 已存在同名库 " + m.artifactName());
            }
            if (!hasDex) throw new IOException("目标 APK 缺少 classes.dex");
            if (hasOtherAbi && !hasArm64)
                throw new IOException("目标 APK 只有非 ARM64 的原生库，无法在本机注入");
            if (hasOtherAbi)
                progress.onProgress("目标含其他 ABI；注入后运行器只提供 arm64-v8a");

            byte[] manifest = readEntry(source, manifestEntry, MAX_MANIFEST);
            AndroidManifestBlock document = AndroidManifestBlock.load(new ByteArrayInputStream(manifest));
            packageName = document.getPackageName();
            if (packageName == null || packageName.isEmpty()) throw new IOException("清单缺少包名");
            ResXmlElement application = document.getApplicationElement();
            if (application == null) throw new IOException("清单缺少 application 节点");
            for (ResXmlElement provider : application.listElements("provider")) {
                String name = stringAttribute(provider, android.R.attr.name);
                String authorities = stringAttribute(provider, android.R.attr.authorities);
                if (PROVIDER.equals(name) || (authorities != null && authorities.contains(packageName + ".ggtoolinject")))
                    throw new IOException("目标已声明冲突的 Provider：" + (name == null ? authorities : name));
            }
            progress.onProgress("修改 AndroidManifest.xml（悬浮窗权限与初始化 Provider）");
            document.addUsesPermission("android.permission.SYSTEM_ALERT_WINDOW");
            application.getOrCreateAndroidAttribute("extractNativeLibs", android.R.attr.extractNativeLibs)
                    .setValueAsBoolean(true);
            ResXmlElement provider = application.newElement("provider");
            provider.getOrCreateAndroidAttribute("name", android.R.attr.name).setValueAsString(PROVIDER);
            provider.getOrCreateAndroidAttribute("authorities", android.R.attr.authorities)
                    .setValueAsString(packageName + ".ggtoolinject");
            provider.getOrCreateAndroidAttribute("exported", android.R.attr.exported).setValueAsBoolean(false);
            document.refresh();
            ByteArrayOutputStream manifestOutput = new ByteArrayOutputStream();
            document.writeBytes(manifestOutput);
            byte[] patchedManifest = manifestOutput.toByteArray();
            AndroidManifestBlock check = AndroidManifestBlock.load(new ByteArrayInputStream(patchedManifest));
            if (!packageName.equals(check.getPackageName())
                    || !check.getUsesPermissions().contains("android.permission.SYSTEM_ALERT_WINDOW")
                    || check.getApplicationElement().listElements("provider").isEmpty())
                throw new IOException("修改后的 AndroidManifest.xml 回读校验失败");

            String bridgeDexName = nextDexName(names);
            byte[] bridgeDex = readAsset(context, "inject/bridge.dex", 64L * 1024 * 1024);
            byte[] runtime = readAsset(context, "inject/" + RUNTIME_LIBRARY, 64L * 1024 * 1024);
            JSONArray moduleArray = new JSONArray();
            for (CppProject.Module m : selected) {
                moduleArray.put(new JSONObject().put("id", m.id).put("name", m.name)
                        .put("library", m.artifactName()).put("enabled", true).put("intervalMs", m.intervalMs));
            }
            byte[] config = new JSONObject().put("schema", 1).put("modules", moduleArray)
                    .put("overlay", project.overlay.toInjectedJson(project.dir.getName()))
                    .toString(2).getBytes(StandardCharsets.UTF_8);

            progress.onProgress("重建 APK：保留原始条目，追加运行器与 " + selected.size() + " 个模块");
            try (CountingOutputStream counter = new CountingOutputStream(
                         new BufferedOutputStream(new FileOutputStream(unsigned)));
                 ZipOutputStream zip = new ZipOutputStream(counter, StandardCharsets.UTF_8)) {
                long total = 0;
                for (Enumeration<? extends ZipEntry> e = source.entries(); e.hasMoreElements(); ) {
                    ZipEntry in = e.nextElement();
                    String name = in.getName();
                    if (in.isDirectory()) continue;
                    if (name.equals("AndroidManifest.xml") || isOldSignature(name)) continue;
                    copyEntry(source, in, zip, counter, null);
                }
                putAligned(zip, counter, "AndroidManifest.xml", patchedManifest, ZipEntry.DEFLATED, 4);
                putAligned(zip, counter, bridgeDexName, bridgeDex, ZipEntry.DEFLATED, 4);
                putAligned(zip, counter, "lib/arm64-v8a/" + RUNTIME_LIBRARY, runtime, ZipEntry.DEFLATED, 4);
                for (CppProject.Module m : selected) {
                    File so = project.artifact(m);
                    putAligned(zip, counter, "lib/arm64-v8a/" + m.artifactName(), readFile(so, 64L * 1024 * 1024),
                            ZipEntry.DEFLATED, 4);
                    total += so.length();
                    if (total > MAX_UNPACKED) throw new IOException("注入后 APK 解压大小超过限制");
                }
                putAligned(zip, counter, "assets/" + CONFIG_ASSET, config, ZipEntry.DEFLATED, 4);
            }
        }
        progress.onProgress("使用内置测试证书签名并校验");
        sign(context, unsigned, signed);
        ApkVerifier.Result verify = new ApkVerifier.Builder(signed).build().verify();
        if (!verify.isVerified()) {
            StringBuilder why = new StringBuilder();
            for (Object issue : verify.getErrors()) {
                if (why.length() > 0) why.append("; ");
                why.append(issue);
            }
            throw new IOException("注入包签名校验失败：" + why);
        }
        // A cheap structural read-back before publishing.
        try (ZipFile check = new ZipFile(signed)) {
            if (check.getEntry("AndroidManifest.xml") == null || check.getEntry("assets/" + CONFIG_ASSET) == null)
                throw new IOException("签名后的 APK 缺少注入条目");
            ZipEntry lib = check.getEntry("lib/arm64-v8a/" + RUNTIME_LIBRARY);
            if (lib == null || lib.getSize() <= 0) throw new IOException("签名后的 APK 缺少运行器库");
        }
        CppProject.moveReplace(signed, outputPending);
        delete(unsigned);
        String sha = CppProject.sha256(outputPending);
        progress.onProgress("注入完成 · " + outputPending.length() + " bytes · " + selected.size() + " 个模块");
        return new Result(outputPending, packageName, sha, selected.size());
    }

    private static void sign(Context context, File input, File output) throws Exception {
        try (InputStream in = context.getAssets().open("inject/test.keystore")) {
            byte[] keyBytes = readStream(in, 1024 * 1024);
            KeyStore store;
            PrivateKey key;
            java.security.cert.Certificate[] rawChain;
            try {
                store = KeyStore.getInstance("BKS");
                load(store, keyBytes);
            } catch (Exception bks) {
                try {
                    store = KeyStore.getInstance("PKCS12");
                    load(store, keyBytes);
                } catch (Exception pkcs12) {
                    throw new IOException("无法读取内置签名密钥（BKS: " + bks.getMessage()
                            + "; PKCS12: " + pkcs12.getMessage() + "）");
                }
            }
            KeyStore.PasswordProtection protection = new KeyStore.PasswordProtection("android".toCharArray());
            KeyStore.PrivateKeyEntry entry = (KeyStore.PrivateKeyEntry) store.getEntry("cppplugin", protection);
            if (entry == null) throw new IOException("内置签名密钥不可用");
            key = entry.getPrivateKey();
            rawChain = entry.getCertificateChain();
            if (key == null || rawChain == null || rawChain.length == 0) throw new IOException("内置签名密钥不完整");
            List<X509Certificate> chain = new ArrayList<>();
            for (java.security.cert.Certificate c : rawChain)
                if (c instanceof X509Certificate) chain.add((X509Certificate) c);
            ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder("GGTool test key", key, chain).build();
            ApkSigner.Builder builder = new ApkSigner.Builder(Collections.singletonList(signer))
                    .setInputApk(input).setOutputApk(output)
                    .setV1SigningEnabled(true).setV2SigningEnabled(true).setV3SigningEnabled(true)
                    .setV4SigningEnabled(false).setMinSdkVersion(28);
            builder.build().sign();
        }
    }

    private static void load(KeyStore store, byte[] bytes) throws Exception {
        store.load(new ByteArrayInputStream(bytes), "android".toCharArray());
    }

    private static void copyEntry(ZipFile source, ZipEntry in, ZipOutputStream out,
                                  CountingOutputStream counter, byte[] ignored) throws IOException {
        int method = in.getMethod() == ZipEntry.STORED ? ZipEntry.STORED : ZipEntry.DEFLATED;
        ZipEntry target = new ZipEntry(in.getName());
        target.setTime(in.getTime());
        target.setMethod(method);
        if (method == ZipEntry.STORED) {
            target.setSize(in.getSize());
            target.setCrc(in.getCrc());
            target.setCompressedSize(in.getCompressedSize());
        }
        alignNext(out, counter, target);
        out.putNextEntry(target);
        try (InputStream stream = source.getInputStream(in)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = stream.read(buffer)) != -1; ) out.write(buffer, 0, n);
        }
        out.closeEntry();
    }

    private static void putAligned(ZipOutputStream out, CountingOutputStream counter, String name,
                                   byte[] bytes, int method, int align) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(1767225600000L);
        entry.setMethod(method);
        if (method == ZipEntry.STORED) {
            CRC32 crc = new CRC32();
            crc.update(bytes);
            entry.setSize(bytes.length);
            entry.setCrc(crc.getValue());
        }
        alignNext(out, counter, entry);
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }

    /**
     * Add a standard alignment extra field before a STORED local header. The
     * extra field itself is part of the header, so the data begins aligned.
     */
    private static void alignNext(ZipOutputStream out, CountingOutputStream counter, ZipEntry entry) {
        if (entry.getMethod() != ZipEntry.STORED) return;
        int align = entry.getName().endsWith(".so") ? 16384 : 4;
        int nameBytes = entry.getName().getBytes(StandardCharsets.UTF_8).length;
        long base = counter.getBytes() + 30L + nameBytes;
        int extra = (int) ((align - (base % align)) % align);
        if (extra < 4) extra += align;
        byte[] padding = new byte[extra];
        padding[0] = (byte) 0x35; padding[1] = (byte) 0xD9; // Android alignment extra id 0xD935
        padding[2] = (byte) ((extra - 4) & 255);
        padding[3] = (byte) (((extra - 4) >>> 8) & 255);
        entry.setExtra(padding);
    }

    private static String nextDexName(Set<String> names) {
        int highest = 1;
        for (String name : names) {
            if (name.equals("classes.dex")) highest = Math.max(highest, 1);
            else if (name.matches("classes[0-9]+\\.dex")) {
                try { highest = Math.max(highest, Integer.parseInt(name.substring(7, name.length() - 4))); }
                catch (NumberFormatException ignored) { }
            }
        }
        for (int i = highest + 1; i < 1000; i++) {
            String candidate = "classes" + i + ".dex";
            if (!names.contains(candidate)) return candidate;
        }
        throw new IllegalStateException("没有可用的 classesN.dex 名称");
    }

    private static boolean isOldSignature(String name) {
        return name.matches("(?i)^META-INF/(MANIFEST\\.MF|[^/]+\\.(SF|RSA|DSA|EC))$");
    }

    private static String stringAttribute(ResXmlElement element, int id) {
        ResXmlAttribute a = element.searchAttributeByResourceId(id);
        return a != null && a.getValueType() == ValueType.STRING ? a.getValueAsString() : null;
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry, long max) throws IOException {
        if (entry.getSize() > max) throw new IOException("条目过大：" + entry.getName());
        try (InputStream in = zip.getInputStream(entry)) { return readStream(in, max); }
    }

    private static byte[] readFile(File file, long max) throws IOException {
        if (file.length() > max) throw new IOException("文件过大：" + file.getName());
        try (InputStream in = new FileInputStream(file)) { return readStream(in, max); }
    }

    private static byte[] readAsset(Context context, String name, long max) throws IOException {
        try (InputStream in = context.getAssets().open(name)) { return readStream(in, max); }
    }

    private static byte[] readStream(InputStream in, long max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        for (int n; (n = in.read(buffer)) != -1; ) {
            if (out.size() + n > max) throw new IOException("内容超过大小限制");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static void delete(File file) {
        if (file != null && file.exists()) //noinspection ResultOfMethodCallIgnored
            file.delete();
    }

    private static final class CountingOutputStream extends FilterOutputStream {
        private long count;
        CountingOutputStream(OutputStream out) { super(out); }
        long getBytes() { return count; }
        @Override public void write(int b) throws IOException { out.write(b); count++; }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len); count += len;
        }
    }
}
