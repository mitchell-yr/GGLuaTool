package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import com.ggtool.inject.RuntimeCheck;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Conversion;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Function;

/**
 * Self-targeted real-device check. It uses the production GGLua converter,
 * the signed GGTool Clang 0.5 compiler, the real ModuleRuntime loader and the
 * real /proc/self/mem backend. Only this test process's own mmap fixture is
 * modified. No user project and no third-party process is touched.
 */
public final class GgLuaCheck extends Instrumentation {
    private static final String TAG = "GgLuaCheck";
    private static final String[] HEADERS = {"ggtool.h", "ggsearch.h", "gglua_runtime.h"};
    private static final String INITIAL_SHA256 =
            "65e95ca21fe9672be25599f541d61f9a190e5cd549b9a90d2cb9e58b1cd326f0";
    private static final String D_FIRST_EDIT = """
            function d_first_edit()
             gg.setRanges(gg.REGION_JAVA_HEAP)
             gg.searchNumber("360;0;0;1;-1;1;2;2;0", gg.TYPE_FLOAT, false, gg.SIGN_EQUAL, 0, -1)
             gg.searchNumber("1", gg.TYPE_FLOAT, false, gg.SIGN_EQUAL, 0, -1)
             gg.getResults(14)
             gg.editAll("1000", gg.TYPE_FLOAT)
             gg.toast("修改成功")
            end
            """;

    private static final class Built {
        final String name;
        final File source;
        final File library;
        final String sha256;
        final long millis;

        Built(String name, File source, File library, String sha256, long millis) {
            this.name = name;
            this.source = source;
            this.library = library;
            this.sha256 = sha256;
            this.millis = millis;
        }
    }

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        StringBuilder log = new StringBuilder();
        int status = Activity.RESULT_CANCELED;
        File evidence = null;
        try {
            Context app = getTargetContext();
            evidence = new File(app.getExternalFilesDir(null), "gglua-device");
            if (!evidence.isDirectory() && !evidence.mkdirs()) throw new IllegalStateException("cannot create evidence directory");
            byte[] maps = Files.readAllBytes(new File("/proc/self/maps").toPath());
            Files.write(new File(evidence, "proc-self-maps.txt").toPath(), maps);
            log.append("MAPS snapshot=").append(new String(maps, StandardCharsets.UTF_8).split("\n").length)
                    .append(" lines saved\n");
            PackageInfo plugin = app.getPackageManager().getPackageInfo(CppBuilder.PLUGIN, 0);
            log.append("DEVICE model=").append(Build.MODEL).append(" api=").append(Build.VERSION.SDK_INT)
                    .append(" abi=").append(Build.SUPPORTED_ABIS[0]).append('\n');
            log.append("BUILD fingerprint=").append(Build.FINGERPRINT).append('\n');
            log.append("PLUGIN package=").append(plugin.packageName).append(" version=")
                    .append(plugin.versionName).append(" state=").append(CppBuilder.pluginState(app)).append('\n');
            log.append("TARGET self=").append(app.getPackageName()).append('\n');
            if (CppBuilder.pluginState(app) != 2) throw new IllegalStateException("compatible signed compiler missing");

            GgLuaFixture.reset();
            log.append("REGION ").append(GgLuaFixture.regionInfo()).append('\n');
            String initial = GgLuaFixture.snapshot();
            log.append("SNAPSHOT_INITIAL ").append(initial).append('\n');
            log.append("SNAPSHOT_INITIAL_SHA256 ").append(sha256Text(initial)).append('\n');
            check(INITIAL_SHA256.equals(sha256Text(initial)), "native fixture initial digest mismatch: " + initial);
            String preflight = GgLuaFixture.probe();
            log.append(preflight).append('\n');
            check(preflight.endsWith("PREFLIGHT PASS"), "real-memory candidate preflight failed");
            GgLuaFixture.reset();
            check(initial.equals(GgLuaFixture.snapshot()), "fixture reset after probe changed bytes");

            String lua = readAsset(app, "gglua_conversion_cases.lua");
            List<Function> functions = GgLuaCppConverter.findFunctions(lua);
            check(functions.size() == 4, "expected exactly the four original functions, got " + functions.size());
            String[] names = {"a", "b", "c", "d"};
            Map<String, Built> built = new LinkedHashMap<>();
            for (int i = 0; i < functions.size(); ++i) {
                check(names[i].equals(functions.get(i).name()), "unexpected function at " + i + ": " + functions.get(i));
                Conversion conversion = GgLuaCppConverter.convert(functions.get(i));
                log.append(names[i]).append(" CONVERT ").append(conversion.runnable() ? "PASS" : "FAIL")
                        .append(" chars=").append(conversion.cppSource().length()).append('\n');
                if (!conversion.runnable()) throw new IllegalStateException(names[i] + " not runnable: " + conversion.report());
                built.put(names[i], build(app, names[i], conversion, evidence, log));
            }

            Conversion derived = GgLuaCppConverter.convert(
                    GgLuaCppConverter.findFunctions(D_FIRST_EDIT).get(0));
            log.append("d_first_edit CONVERT ").append(derived.runnable() ? "PASS" : "FAIL")
                    .append(" chars=").append(derived.cppSource().length()).append(" derived=true\n");
            if (!derived.runnable()) throw new IllegalStateException("d prefix not runnable: " + derived.report());
            Built firstEdit = build(app, "d_first_edit", derived, evidence, log);

            GgLuaFixture.reset();
            check(initial.equals(GgLuaFixture.snapshot()), "fixture reset before execution failed");

            // a: group search -> refine -> getResults(10) -> editAll(0.1 FLOAT) -> toast.
            String out = RuntimeCheck.invoke(built.get("a").library.getAbsolutePath(), "overlay-on");
            String after = GgLuaFixture.snapshot();
            log.append("RUN a output=").append(out).append('\n');
            check("修改成功 rc=0".equals(out), "a output mismatch: " + out);
            String expected = replaceLine(initial, "A1=43250000,41f00000,41f00000",
                    "A1=43250000,3dcccccd,3dcccccd");
            expected = replaceLine(expected, "A2=43250000,41f00000", "A2=43250000,3dcccccd");
            check(expected.equals(after), "a fixture mismatch:\nEXPECTED\n" + expected + "\nACTUAL\n" + after);
            log.append("a STATE PASS only A1[1,2] and A2[1] became 0x3dcccccd; AX and all other areas unchanged\n");
            GgLuaFixture.reset();
            check(initial.equals(GgLuaFixture.snapshot()), "fixture reset after a failed");

            // b: three clear/new/refine/editAll rounds with mixed DWORD/FLOAT groups.
            out = RuntimeCheck.invoke(built.get("b").library.getAbsolutePath(), "overlay-on");
            after = GgLuaFixture.snapshot();
            log.append("RUN b output=").append(out).append('\n');
            check("修改成功 rc=0".equals(out), "b output mismatch: " + out);
            expected = replaceLine(initial, "B1=00000019,00000003,40400000,3951b717",
                    "B1=00000019,00000003,453b8000,3951b717");
            expected = replaceLine(expected, "B2=00000019,00000003,0000000c,3951b717",
                    "B2=00000019,00000003,00000bb8,3951b717");
            expected = replaceLine(expected, "B3=000000b4,00000037", "B3=000f423f,00000037");
            check(expected.equals(after), "b fixture mismatch:\nEXPECTED\n" + expected + "\nACTUAL\n" + after);
            log.append("b STATE PASS B1 F32=3000, B2 DWORD=3000, B3 first DWORD=999999; BX1-3 unchanged\n");
            GgLuaFixture.reset();
            check(initial.equals(GgLuaFixture.snapshot()), "fixture reset after b failed");

            // c: alert + getResults(20) + numeric for + address+8 setValues.
            out = RuntimeCheck.invoke(built.get("c").library.getAbsolutePath(), "overlay-on");
            after = GgLuaFixture.snapshot();
            log.append("RUN c output=").append(out).append('\n');
            check("此改修改几率较高 rc=0".equals(out), "c output mismatch: " + out);
            String oldC = valueOf(initial, "C");
            String newC = valueOf(after, "C");
            String normalized = replaceLine(after, "C=" + newC, "C=" + oldC);
            check(initial.equals(normalized), "c changed a non-C area:\n" + after);
            checkC(newC);
            log.append("c STATE PASS rows 0..19 target DWORD became 05f5e0ff at address+8; rows 20..21 and all guards unchanged\n");
            GgLuaFixture.reset();
            check(initial.equals(GgLuaFixture.snapshot()), "fixture reset after c failed");

            // d prefix: observe the intermediate first edit on the real Java-heap-like range.
            out = RuntimeCheck.invoke(firstEdit.library.getAbsolutePath(), "overlay-on");
            after = GgLuaFixture.snapshot();
            log.append("RUN d_first_edit output=").append(out).append('\n');
            check("修改成功 rc=0".equals(out), "d_first_edit output mismatch: " + out);
            expected = replaceLine(initial,
                    "D=43b40000,00000000,00000000,3f800000,bf800000,3f800000,40000000,40000000,00000000",
                    "D=43b40000,00000000,00000000,447a0000,bf800000,447a0000,40000000,40000000,00000000");
            check(expected.equals(after), "d_first_edit fixture mismatch:\nEXPECTED\n" + expected + "\nACTUAL\n" + after);
            log.append("d_first_edit STATE PASS anonymous D[3,5] = 1000.0f; other D fields and file-backed DF unchanged\n");
            GgLuaFixture.reset();
            check(initial.equals(GgLuaFixture.snapshot()), "fixture reset after d_first_edit failed");

            // d original: edit then searchNumber(1000) refines and editAll(1) restores.
            out = RuntimeCheck.invoke(built.get("d").library.getAbsolutePath(), "overlay-on");
            after = GgLuaFixture.snapshot();
            log.append("RUN d output=").append(out).append('\n');
            check("修改成功 rc=0".equals(out), "d output mismatch: " + out);
            check(initial.equals(after), "d did not restore all nine floats and decoys:\n" + after);
            log.append("d STATE PASS D restored to nine initial floats; file-backed DF unchanged\n");
            GgLuaFixture.reset();
            check(initial.equals(GgLuaFixture.snapshot()), "fixture reset after d failed");

            log.append("GGLUA DEVICE CHECK PASS\n");
            status = Activity.RESULT_OK;
        } catch (Throwable failure) {
            log.append("GGLUA DEVICE CHECK FAIL\n");
            log.append(Log.getStackTraceString(failure)).append('\n');
        } finally {
            try {
                log.append("EVIDENCE_DIR ").append(evidence).append('\n');
                if (evidence != null) Files.write(new File(evidence, "summary.txt").toPath(),
                        log.toString().getBytes(StandardCharsets.UTF_8));
                Log.i(TAG, log.toString());
                GgLuaFixture.release();
            } catch (Throwable secondary) {
                log.append("evidence write failed: ").append(secondary).append('\n');
                Log.e(TAG, "evidence write failed", secondary);
            }
        }
        report.putString("stream", log.toString());
        finish(status, report);
    }

    private static Built build(Context app, String name, Conversion conversion, File evidence,
                               StringBuilder log) throws Exception {
        File root = Files.createTempDirectory(app.getCacheDir().toPath(), "gglua-device-").toFile();
        CppProject project = CppProject.open(root);
        for (String header : HEADERS) {
            File target = new File(project.includeDir, header);
            copy(app, "cpp_sdk/" + header, target);
            check(CppProject.sha256(target).equals(sha256Bytes(readAssetBytes(app, "cpp_sdk/" + header))),
                    "installed header differs: " + header);
        }
        CppProject.Module module = project.modules.get(0);
        CppProject.writeText(project.source(module), conversion.cppSource());
        project.rename(module, name);

        CppProject reopened = CppProject.open(root);
        CppProject.Module again = reopened.modules.get(0);
        check(reopened.modules.size() == 1 && name.equals(again.name) && "main.cpp".equals(again.source),
                "reopened project metadata differs");
        check(conversion.cppSource().equals(CppProject.readText(reopened.source(again))),
                "reopened source differs");
        String text = conversion.cppSource();
        check(text.contains("#include \"ggsearch.h\"")
                && text.contains("#include \"gglua_runtime.h\"")
                && text.contains("gg::Result run(gg::Context& ctx)")
                && text.contains("GG_MODULE(run)"), "generated module lacks expected memory entry");

        CppBuildInputs input = CppBuildInputs.pack(reopened, again);
        CppBuilder.Output result = CppBuilder.compile(app, input.zip, null);
        File compiled = new File(reopened.dir, "compiled-" + name + ".so");
        Files.write(compiled.toPath(), result.library);
        String problem = CppElfVerifier.check(compiled);
        if (problem != null) throw new IllegalStateException(name + " ELF: " + problem);
        reopened.built(again, compiled, input.digest);
        File artifact = reopened.artifact(again);
        String digest = CppProject.sha256(artifact);
        check(digest.equals(CppProject.sha256(compiled)), "artifact copy differs");
        File savedSource = new File(evidence, name + ".cpp");
        File savedLibrary = new File(evidence, name + ".so");
        Files.copy(reopened.source(again).toPath(), savedSource.toPath(), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(artifact.toPath(), savedLibrary.toPath(), StandardCopyOption.REPLACE_EXISTING);
        check(digest.equals(CppProject.sha256(savedLibrary)), "evidence library differs");
        log.append(name).append(" COMPILE PASS bytes=").append(result.library.length)
                .append(" ms=").append(result.totalMs).append(" sha256=").append(digest).append('\n');
        log.append(name).append(" PROJECT PASS singleModule=true headers=").append(HEADERS.length)
                .append(" sourceSha256=").append(sha256Text(conversion.cppSource())).append('\n');
        // Keep the loadable path inside the app's private cache: the linker
        // namespace rejects dlopen from /sdcard even when the same app owns it.
        return new Built(name, savedSource, artifact, digest, result.totalMs);
    }

    private static void checkC(String text) {
        String[] rows = text.split(";", -1);
        check(rows.length == 22, "c expected 22 rows, got " + rows.length);
        for (int i = 0; i < rows.length; ++i) {
            String[] word = rows[i].split(",", -1);
            check(word.length == 4, "c row " + i + " width: " + rows[i]);
            check("ffffd8f1".equals(word[0]), "c row " + i + " source changed: " + word[0]);
            check(hex(0x11110000 + i).equals(word[1]), "c row " + i + " guard1 changed: " + word[1]);
            String target = i < 20 ? "05f5e0ff" : hex(0x22220000 + i);
            check(target.equals(word[2]), "c row " + i + " target expected " + target + " got " + word[2]);
            check(hex(0x33330000 + i).equals(word[3]), "c row " + i + " guard3 changed: " + word[3]);
        }
    }

    private static String hex(int value) {
        return String.format(Locale.ROOT, "%08x", value);
    }

    private static String valueOf(String snapshot, String key) {
        for (String line : snapshot.split("\n")) if (line.startsWith(key + "=")) return line.substring(key.length() + 1);
        throw new IllegalStateException("snapshot lacks " + key);
    }

    private static String replaceLine(String snapshot, String from, String to) {
        String padded = "\n" + snapshot + "\n";
        String oldLine = "\n" + from + "\n";
        check(padded.contains(oldLine), "snapshot line missing: " + from);
        String changed = padded.replace(oldLine, "\n" + to + "\n");
        return changed.substring(1, changed.length() - 1);
    }

    private static String readAsset(Context context, String name) throws Exception {
        return new String(readAssetBytes(context, name), StandardCharsets.UTF_8);
    }

    private static byte[] readAssetBytes(Context context, String name) throws Exception {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = in.read(buffer)) != -1; ) out.write(buffer, 0, count);
            return out.toByteArray();
        }
    }

    private static void copy(Context context, String asset, File target) throws Exception {
        try (InputStream in = context.getAssets().open(asset)) {
            Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String sha256Bytes(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : digest) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    private static String sha256Text(String text) throws Exception {
        return sha256Bytes(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
