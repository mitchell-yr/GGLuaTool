package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import com.ggtool.inject.RuntimeCheck;
import com.ggtool.vmpfixture.NativeFixture;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Self-targeted instrumentation only. Uses the workbench's real build path and
 * private throwaway projects. Only runs examples linked into the signed test APK.
 * Loads compiler outputs only through the existing runtime and never touches user projects.
 */
public final class AuthoringCheck extends Instrumentation {
    private static native int checkExample(String sample);
    private static native int checkProcessBackend();
    private static native boolean fixtureMatches(int third, int found, int first);
    private static native void resetChain(int emptyLayer);
    private static native boolean chainMatches(int value);

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        StringBuilder log = new StringBuilder("\n");
        int status = Activity.RESULT_CANCELED;
        try {
            Context app = getTargetContext();
            log.append(Build.MODEL).append(" API ").append(Build.VERSION.SDK_INT).append('\n');
            String[] samples = {"hello", "ui_preview", "base_offset", "ui", "unique"};
            System.loadLibrary("authoring_examples");
            for (String sample : samples) {
                int cases = checkExample(sample);
                if (cases <= 0) throw new IllegalStateException("no checks for " + sample);
                log.append(sample).append(" bundled NDK PASS (").append(cases).append(")\n");
            }
            int processCases = checkProcessBackend();
            Log.i("AuthoringCheck", "process backend cases=" + processCases);
            if (processCases <= 0) throw new IllegalStateException("no process backend checks");
            log.append("process backend PASS (").append(processCases).append(")\n");
            if (CppBuilder.pluginState(app) != 2) throw new IllegalStateException("compatible signed compiler missing");
            log.append("GGTool Clang ").append(app.getPackageManager()
                    .getPackageInfo(CppBuilder.PLUGIN, 0).versionName).append('\n');
            for (String sample : samples)
                verify(app, sample, log);
            verify(app, "script_minimal", log);
            verify(app, "recipe", log);
            verify(app, "value_search", log);
            verify(app, "value_neighbors", log);
            verify(app, "periodic_write", log);
            for (String name : new String[]{"symbol", "symbol_write", "symbol_offset", "symbol_missing",
                    "pointer_chain", "pointer_chain_write"}) verify(app, name, log);
            verify(app, "process_module", log);
            verifyUiRuntime(app, log);
            for (String name : new String[]{"sched_a", "sched_b_legacy", "sched_c",
                    "inflight_probe", "version_v1", "version_v2"})
                compileOnly(app, name, log);
            for (String[] probe : new String[][]{
                    {"search_zero", "0xDEADBEEF", "256"},
                    {"search_multi", "0", "4096"},
                    {"search_trunc", "0", "2"}})
                compileGeneratedSearch(app, probe[0], probe[1], probe[2], log);
            log.append("SDK CHECK PASS\n");
            status = Activity.RESULT_OK;
        } catch (Exception | LinkageError e) {
            log.append(Log.getStackTraceString(e));
        }
        report.putString("stream", log.toString());
        finish(status, report);
    }

    private static void verify(Context app, String sample, StringBuilder log) throws Exception {
        File root = Files.createTempDirectory(app.getCacheDir().toPath(), "sdk-check-").toFile();
        boolean legacy = "hello".equals(sample);
        File oldSource = new File(root, "code.cpp");
        if (legacy) copy(app, "hello.cpp", oldSource);
        CppProject project = CppProject.open(root);
        CppMemorySdk.ensureHeader(app, project);
        CppProject.Module module = project.modules.get(0);
        if (legacy) {
            if (!CppProject.sha256(oldSource).equals(CppProject.sha256(project.source(module))))
                throw new IllegalStateException("legacy source changed on migration");
            compile(app, sample, project, module, log);
            verifyLegacyLimit(app, project, module, log);
            return;
        }
        if (!CppMemorySdk.installScriptHeader(app, project)) throw new IllegalStateException("expected new SDK");
        if ("ui_preview".equals(sample)) {
            module = CppMemorySdk.addPreview(app, project, sample);
        } else if ("script_minimal".equals(sample)) {
            module = CppMemorySdk.addMinimal(app, project, sample);
        } else if (sample.startsWith("value_")) {
            CppValueSearchRecipe.Params p = new CppValueSearchRecipe.Params();
            if ("value_neighbors".equals(sample)) p.neighbors = "1=555,2=79";
            String generated = CppValueSearchRecipe.generate(p);
            if ("value_search".equals(sample)) {
                File golden = new File(root, "golden.cpp");
                copy(app, "value_search.cpp", golden);
                if (!generated.equals(CppProject.readText(golden).replace("\r\n", "\n")))
                    throw new IllegalStateException("search recipe differs from golden");
            }
            module = project.addSourceModule(p.name, generated);
        } else if (sample.startsWith("symbol") || sample.startsWith("pointer_")) {
            CppAddressRecipe a = new CppAddressRecipe(sample.startsWith("pointer_"));
            a.write = sample.endsWith("_write");
            if ("symbol_offset".equals(sample)) {
                a.index = "2";
                a.data.fieldOffset = "4";
            }
            if ("symbol_missing".equals(sample)) a.symbol = "ggs_missing_test_symbol";
            String generated = a.generate();
            if (!"symbol_offset".equals(sample) && !"symbol_missing".equals(sample)) {
                File golden = new File(root, "golden.cpp");
                copy(app, sample + ".cpp", golden);
                if (!generated.equals(CppProject.readText(golden).replace("\r\n", "\n")))
                    throw new IllegalStateException(sample + " differs from golden");
            }
            module = project.addSourceModule(a.data.name, generated);
        } else if ("recipe".equals(sample)) {
            CppBaseOffsetRecipe.Params defaults = new CppBaseOffsetRecipe.Params();
            String generated = CppBaseOffsetRecipe.generate(defaults);
            File golden = new File(root, "golden.cpp");
            copy(app, "recipe.cpp", golden);
            if (!generated.equals(CppProject.readText(golden).replace("\r\n", "\n")))
                throw new IllegalStateException("generated recipe differs from golden");
            module = project.addSourceModule(defaults.name, generated);
        } else if ("periodic_write".equals(sample)) {
            copy(app, "periodic_write.cpp", project.source(module));
        } else {
            copy(app, ("process_module".equals(sample) ? "self_process" : sample) + ".cpp", project.source(module));
            if (!"process_module".equals(sample))
                copy(app, "fixture.h", new File(project.includeDir, "fixture.h"));
        }
        compile(app, sample, project, module, log);
    }

    private static void verifyLegacyLimit(Context app, CppProject project, CppProject.Module module,
                                          StringBuilder log) throws Exception {
        // Recreate a schema 1 record containing only the historical source hash.
        module.sourceSha256 = CppProject.sha256(project.source(module));
        project.save();
        for (int i = 0; i < 125; i++) project.createHeader("legacy/h" + i + ".h");
        String before = CppBuildInputs.pack(project, module).digest;
        CppProject reopened = CppProject.open(project.dir);
        CppMemorySdk.ensureHeader(app, reopened);
        CppProject.Module old = reopened.byId(module.id);
        if (reopened.headerFiles().length != 127 || !"头文件未校验，建议重编".equals(old.state(reopened)))
            throw new IllegalStateException("unexpected legacy project after reopening");
        try {
            CppMemorySdk.installScriptHeader(app, reopened);
            throw new IllegalStateException("SDK installation exceeded 128 entries");
        } catch (IOException expected) {
            if (!expected.getMessage().contains("129") || !expected.getMessage().contains("128")) throw expected;
        }
        if (new File(reopened.includeDir, CppMemorySdk.SCRIPT).exists()
                || !before.equals(CppBuildInputs.pack(reopened, old).digest)
                || !module.sha256.equals(CppProject.sha256(reopened.artifact(old))))
            throw new IllegalStateException("rejected installation modified project");
        compile(app, "hello_128", reopened, old, log);
        reopened.reload();
        if (!before.equals(reopened.byId(module.id).sourceSha256))
            throw new IllegalStateException("upgraded digest did not persist");
        log.append("legacy PASS (code.cpp migrated, 129 rejected, 128 rebuilt, digest upgraded)\n");
    }

    /** Compile through the real workbench/plugin path but do not invoke the probe. */
    private static void compileOnly(Context app, String sample, StringBuilder log) throws Exception {
        File root = Files.createTempDirectory(app.getCacheDir().toPath(), "scheduler-compile-").toFile();
        CppProject project = CppProject.open(root);
        CppMemorySdk.ensureHeader(app, project);
        if (!CppMemorySdk.installScriptHeader(app, project)) throw new IllegalStateException("expected new SDK");
        CppProject.Module module = project.modules.get(0);
        copy(app, sample + ".cpp", project.source(module));
        CppBuildInputs input = CppBuildInputs.pack(project, module);
        CppBuilder.Output result = CppBuilder.compile(app, input.zip, null);
        File output = new File(project.dir, "compiled-" + sample + ".so");
        Files.write(output.toPath(), result.library);
        String problem = CppElfVerifier.check(output);
        if (problem != null) throw new IllegalStateException(sample + ": " + problem);
        project.built(module, output, input.digest);
        if (!"已编译".equals(module.state(project))) throw new IllegalStateException("build input mismatch");
        File preserved = new File(app.getExternalFilesDir(null), "last-" + sample + ".so");
        Files.copy(output.toPath(), preserved.toPath(), StandardCopyOption.REPLACE_EXISTING);
        log.append("scheduler source ").append(sample).append(" COMPILE OK ")
                .append(result.library.length).append(" bytes ").append(result.totalMs)
                .append(" ms SHA256 ").append(module.sha256).append('\n');
    }

    /** Generate with the production value-search recipe and compile without invoking it. */
    private static void compileGeneratedSearch(Context app, String sample, String value, String limit,
                                                StringBuilder log) throws Exception {
        CppValueSearchRecipe.Params p = new CppValueSearchRecipe.Params();
        p.name = sample; p.value = value; p.limit = limit; p.newValue = "0x00C0FFEE";
        String generated = CppValueSearchRecipe.generate(p);
        File root = Files.createTempDirectory(app.getCacheDir().toPath(), "search-compile-").toFile();
        CppProject project = CppProject.open(root);
        CppMemorySdk.ensureHeader(app, project);
        if (!CppMemorySdk.installScriptHeader(app, project)) throw new IllegalStateException("expected new SDK");
        CppProject.Module module = project.modules.get(0);
        Files.write(project.source(module).toPath(), generated.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        CppBuildInputs input = CppBuildInputs.pack(project, module);
        CppBuilder.Output result = CppBuilder.compile(app, input.zip, null);
        File output = new File(project.dir, "compiled-" + sample + ".so");
        Files.write(output.toPath(), result.library);
        String problem = CppElfVerifier.check(output);
        if (problem != null) throw new IllegalStateException(sample + ": " + problem);
        project.built(module, output, input.digest);
        File preserved = new File(app.getExternalFilesDir(null), "last-" + sample + ".so");
        Files.copy(output.toPath(), preserved.toPath(), StandardCopyOption.REPLACE_EXISTING);
        log.append("search probe ").append(sample).append(" value=").append(value)
                .append(" limit=").append(limit).append(" COMPILE OK ")
                .append(result.library.length).append(" bytes ").append(result.totalMs)
                .append(" ms SHA256 ").append(module.sha256).append('\n');
    }

    private static void compile(Context app, String sample, CppProject project, CppProject.Module module,
                                StringBuilder log) throws Exception {
        CppBuildInputs input = CppBuildInputs.pack(project, module);
        CppBuilder.Output result = CppBuilder.compile(app, input.zip, null);
        File output = new File(project.dir, "compiled-" + sample + ".so");
        Log.i("AuthoringCheck", "compiled " + sample + " at " + output);
        Files.write(output.toPath(), result.library);
        String problem = CppElfVerifier.check(output);
        if (problem != null) throw new IllegalStateException(problem);
        project.built(module, output, input.digest);
        if (!"已编译".equals(module.state(project))) throw new IllegalStateException("build input mismatch");
        File preserved = new File(app.getExternalFilesDir(null), "last-" + sample + ".so");
        Files.copy(output.toPath(), preserved.toPath(), StandardCopyOption.REPLACE_EXISTING);
        Log.i("AuthoringCheck", "invoking " + sample + " through existing runtime");
        String expected = sample.startsWith("hello") ? "hello from cpp module; input=overlay-on"
                : "ui_preview".equals(sample) ? "ready"
                : "base_offset".equals(sample) ? "updated 888 -> 900"
                : "ui".equals(sample) ? "idle"
                : "script_minimal".equals(sample) ? "ready"
                : "process_module".equals(sample) ? "process-module 900 1200 75" : "verified 1200";
        if ("recipe".equals(sample)) {
            verifyFixture(output.getAbsolutePath(), log);
        } else if ("periodic_write".equals(sample)) {
            verifyPeriodicWrite(output.getAbsolutePath(), log);
        } else if (sample.startsWith("symbol") || sample.startsWith("pointer_")) {
            verifyAddress(sample, output.getAbsolutePath(), log);
        } else if (sample.startsWith("value_")) {
            NativeFixture.reset();
            String before = NativeFixture.snapshot();
            try {
                String first = RuntimeCheck.invoke(output.getAbsolutePath(), "overlay-on");
                String after = NativeFixture.snapshot();
                if (!"candidates 1 -> 1, updated 1121 -> 12648430 rc=0".equals(first)
                        || NativeFixture.read(0) != 0x00C0FFEE || !after.equals(before.replace("target=1121,", "target=12648430,")))
                    throw new IllegalStateException(first + " " + after);
                String again = RuntimeCheck.invoke(output.getAbsolutePath(), "overlay-on");
                if (!again.endsWith("rc=21") || !after.equals(NativeFixture.snapshot()))
                    throw new IllegalStateException(again + " " + NativeFixture.snapshot());
            } finally { NativeFixture.reset(); }
            if (!before.equals(NativeFixture.snapshot())) throw new IllegalStateException("reset failed");
            log.append(sample).append(" T0 1121 -> 12648430, other fields unchanged, repeat rc=21, reset PASS\n");
        } else if ("native_ui".equals(sample)) {
            verifyNativeUi(output.getAbsolutePath(), log);
        } else if (sample.startsWith("control_")) {
            verifyControlUi(sample, output.getAbsolutePath(), log);
        } else {
            String runtime = RuntimeCheck.invoke(output.getAbsolutePath(), "overlay-on");
            if (!(expected + " rc=0").equals(runtime))
                throw new IllegalStateException("runtime mismatch for " + sample + ": " + runtime);
        }
        if ("process_module".equals(sample)) {
            if (!fixtureMatches(900, 1200, 75))
                throw new IllegalStateException("independent process fixture mismatch");
            String restored = RuntimeCheck.invoke(output.getAbsolutePath(),
                    "{\"ggui\":2,\"values\":{\"action\":\"restore\"}}");
            if (!"restored rc=0".equals(restored) || !fixtureMatches(888, 1121, 555))
                throw new IllegalStateException("process fixture restore mismatch: " + restored);
            log.append("process_module independent read-back and restore PASS\n");
        }
        if ("ui_preview".equals(sample)) {
            String invalid = RuntimeCheck.invoke(output.getAbsolutePath(), "{");
            if (!"input: invalid UI rc=10".equals(invalid))
                throw new IllegalStateException("runtime error mismatch: " + invalid);
        }
        log.append(sample).append(" runtime PASS\n");
        log.append(sample).append(" ELF PASS ").append(result.library.length)
                .append(" bytes ").append(result.totalMs).append(" ms SHA256 ").append(module.sha256).append('\n');
    }

    private static void verifyAddress(String sample, String path, StringBuilder log) {
        boolean chain = sample.startsWith("pointer_");
        boolean write = sample.endsWith("_write");
        NativeFixture.reset();
        resetChain(0);
        String before = NativeFixture.snapshot();
        String expected = "symbol_write".equals(sample) ? before.replace(",888,", ",305419896,") : before;
        int last = chain && write ? 0x12345678 : 777;
        try {
            String first = RuntimeCheck.invoke(path, "overlay-on");
            String old = chain ? "777" : "888";
            if ("symbol_missing".equals(sample)) {
                if (!first.startsWith("locate:") || !first.contains("check exported data symbol")
                        || !first.endsWith("rc=20")) throw new IllegalStateException(first);
            } else if (!(write ? "updated " + old + " -> 305419896 rc=0" : "value " + old + " rc=0").equals(first))
                throw new IllegalStateException(first);
            if (!expected.equals(NativeFixture.snapshot()) || !chainMatches(last))
                throw new IllegalStateException("unexpected fixture change " + sample);
            if (write) {
                String again = RuntimeCheck.invoke(path, "overlay-on");
                if (!again.endsWith("rc=31") || !expected.equals(NativeFixture.snapshot()) || !chainMatches(last))
                    throw new IllegalStateException(again);
            }
            if (chain) for (int layer = 1; layer <= 2; ++layer) {
                resetChain(layer);
                String result = RuntimeCheck.invoke(path, "overlay-on");
                if (!result.contains("null pointer at layer " + layer) || !result.endsWith("rc=20")
                        || !chainMatches(777)) throw new IllegalStateException(result);
            }
            log.append(sample).append(" ").append(first).append(" JNI PASS\n");
        } finally {
            NativeFixture.reset();
            resetChain(0);
        }
        if (!before.equals(NativeFixture.snapshot()) || !chainMatches(777))
            throw new IllegalStateException("address fixture reset failed");
    }

    private static void verifyFixture(String path, StringBuilder log) {
        String unloaded = RuntimeCheck.invoke(path, "overlay-on");
        if (!"locate: module is not loaded: libvmpfixture.so rc=20".equals(unloaded))
            throw new IllegalStateException("unexpected lookup result: " + unloaded);
        NativeFixture.reset();
        String before = NativeFixture.snapshot();
        if (NativeFixture.read(1) != 555) throw new IllegalStateException(before);
        String changed = before.replace(",888,", ",305419896,");
        try {
            String first = RuntimeCheck.invoke(path, "overlay-on");
            if (!"updated 888 -> 305419896 rc=0".equals(first)
                    || NativeFixture.read(3) != 0x12345678 || !changed.equals(NativeFixture.snapshot()))
                throw new IllegalStateException(first + " " + NativeFixture.snapshot());
            String second = RuntimeCheck.invoke(path, "overlay-on");
            if (!second.contains("unexpected old value") || !second.endsWith("rc=31")
                    || !changed.equals(NativeFixture.snapshot()))
                throw new IllegalStateException(second + " " + NativeFixture.snapshot());
        } finally {
            NativeFixture.reset();
        }
        if (!before.equals(NativeFixture.snapshot())) throw new IllegalStateException("fixture reset failed");
        log.append("recipe golden PASS, lookup rc=20, JNI T3 888 -> 305419896, repeat rc=31, reset PASS\n");
    }

    private static void verifyPeriodicWrite(String path, StringBuilder log) {
        NativeFixture.reset();
        String before = NativeFixture.snapshot();
        String tick = "{\"ggui\":2,\"values\":{\"arm\":\"true\"}}";
        try {
            String first = RuntimeCheck.invoke(path, tick);
            String changed = before.replace(",888,", ",305419896,");
            if (!"updated 888 -> 305419896 rc=0".equals(first)
                    || !changed.equals(NativeFixture.snapshot()))
                throw new IllegalStateException(first + " " + NativeFixture.snapshot());
            String second = RuntimeCheck.invoke(path, tick);
            if (!"already 305419896 rc=0".equals(second)
                    || !changed.equals(NativeFixture.snapshot()))
                throw new IllegalStateException(second + " " + NativeFixture.snapshot());
            NativeFixture.reset();
            String retry = RuntimeCheck.invoke(path, tick);
            if (!"updated 888 -> 305419896 rc=0".equals(retry)
                    || !changed.equals(NativeFixture.snapshot()))
                throw new IllegalStateException(retry + " " + NativeFixture.snapshot());
            NativeFixture.reset();
            String refused = RuntimeCheck.invoke(path,
                    "{\"ggui\":2,\"values\":{\"arm\":\"false\"}}");
            if (!refused.endsWith("rc=50") || !before.equals(NativeFixture.snapshot()))
                throw new IllegalStateException(refused + " " + NativeFixture.snapshot());
            log.append("periodic_write guarded patch idempotent: updated -> already rc=0, reset retry writes again, arm OFF refuses; JNI PASS\n");
        } finally {
            NativeFixture.reset();
        }
        if (!before.equals(NativeFixture.snapshot())) throw new IllegalStateException("periodic reset failed");
    }

    /**
     * Exercise the production UI example and two generated UI recipes in the
     * existing runtime. This is message-level runtime verification: it does not
     * operate the floating window or test the overlay scheduler.
     */
    private static void verifyUiRuntime(Context app, StringBuilder log) throws Exception {
        for (String sample : new String[]{"native_ui", "control_event", "control_periodic"}) {
            File root = Files.createTempDirectory(app.getCacheDir().toPath(), "sdk-ui-check-").toFile();
            CppProject project = CppProject.open(root);
            CppMemorySdk.ensureHeader(app, project);
            if (!CppMemorySdk.installScriptHeader(app, project))
                throw new IllegalStateException("expected script SDK for " + sample);
            CppProject.Module module;
            if ("native_ui".equals(sample)) {
                module = project.modules.get(0);
                copy(app, "native_ui.cpp", project.source(module));
            } else {
                CppControlRecipe.Draft draft = new CppControlRecipe.Draft(true);
                CppOverlaySettings overlay = uiOverlay();
                CppControlRecipe.Plan plan;
                if ("control_event".equals(sample)) {
                    draft.values.put(CppControlRecipe.TIMING, CppControlRecipe.EVENT);
                    draft.values.put(CppControlRecipe.TRIGGER, "apply");
                    draft.values.put(CppControlRecipe.ARM, "arm");
                    draft.values.put(CppControlRecipe.NUMBER, "speed");
                    draft.values.put(CppControlRecipe.LOW, "10");
                    draft.values.put(CppControlRecipe.HIGH, "90");
                    plan = CppControlRecipe.resolve(draft, overlay, null, true, true);
                } else {
                    draft.values.put(CppControlRecipe.TIMING, "1000");
                    draft.values.put(CppControlRecipe.ARM, "arm");
                    draft.values.put(CppControlRecipe.IDLE, "等待周期调用");
                    draft.values.put(CppControlRecipe.REFUSED, "请先打开安全开关");
                    draft.values.put(CppControlRecipe.DONE, "周期调用已接收");
                    plan = CppControlRecipe.resolve(draft, overlay, null, true, false);
                }
                String generated = CppControlRecipe.generate(sample, plan);
                File golden = new File(root, "golden.cpp");
                copy(app, sample + ".cpp", golden);
                if (!generated.equals(CppProject.readText(golden).replace("\r\n", "\n")))
                    throw new IllegalStateException(sample + " generation differs from golden");
                module = project.addSourceModule(sample, generated);
                log.append(sample).append(" generator matches golden PASS\n");
            }
            compile(app, sample, project, module, log);
        }
    }

    private static CppOverlaySettings uiOverlay() {
        CppOverlaySettings overlay = new CppOverlaySettings();
        CppOverlaySettings.Page page = new CppOverlaySettings.Page();
        page.id = "main";
        page.title = "主页";
        CppOverlaySettings.Widget trigger = CppOverlaySettings.newWidget(
                CppOverlaySettings.TYPE_BUTTON, "apply");
        trigger.eventName = "customRun";
        CppOverlaySettings.Widget arm = CppOverlaySettings.newWidget(
                CppOverlaySettings.TYPE_TOGGLE, "arm");
        arm.value = "false";
        CppOverlaySettings.Widget speed = CppOverlaySettings.newWidget(
                CppOverlaySettings.TYPE_SLIDER, "speed");
        speed.min = 5;
        speed.max = 95;
        speed.value = "50";
        page.widgets.add(trigger);
        page.widgets.add(arm);
        page.widgets.add(speed);
        overlay.pages.clear();
        overlay.pages.add(page);
        return overlay;
    }

    private static int uiInvoke(String path, String input, String expected) {
        String actual = RuntimeCheck.invoke(path, input);
        if (!expected.equals(actual))
            throw new IllegalStateException("UI mismatch for " + input + ": expected " + expected
                    + ", got " + actual);
        return 1;
    }

    private static void verifyNativeUi(String path, StringBuilder log) {
        NativeFixture.reset();
        String before = NativeFixture.snapshot();
        if (NativeFixture.read(3) != 888) throw new IllegalStateException(before);
        final String click = "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{";
        int cases = 0;
        try {
            cases += uiInvoke(path, "{", "input: invalid UI rc=10");
            cases += uiInvoke(path, "overlay-on", "ready rc=0");
            cases += uiInvoke(path, "{\"ggui\":2,\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                    "idle rc=0");
            cases += uiInvoke(path,
                    "{\"ggui\":2,\"id\":\"apply\",\"event\":\"change\",\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                    "idle rc=0");
            cases += uiInvoke(path,
                    "{\"ggui\":2,\"id\":\"other\",\"event\":\"click\",\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                    "idle rc=0");
            for (String fields : new String[]{
                    "", "\"arm\":\"false\",", "\"arm\":\"1\",", "\"arm\":\"TRUE\","}) {
                cases += uiInvoke(path, click + fields + "\"speed\":\"75\"}}",
                        "refused: arm is OFF rc=50");
                if (!before.equals(NativeFixture.snapshot()))
                    throw new IllegalStateException("refused UI changed fixture");
            }
            cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"101\"}}",
                    "parameter: speed out of range rc=15");
            cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"7a\"}}",
                    "parameter: speed trailing rc=14");
            cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"abc\"}}",
                    "parameter: speed invalid rc=13");
            cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"\"}}",
                    "parameter: speed empty rc=12");
            cases += uiInvoke(path, click + "\"arm\":\"true\"}}",
                    "parameter: speed missing rc=11");
            if (!before.equals(NativeFixture.snapshot()))
                throw new IllegalStateException("invalid UI parameter changed fixture");
            cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"75\"}}",
                    "applied 75 rc=0");
            String after = NativeFixture.snapshot();
            if (NativeFixture.read(1) != 75 || !before.replace(",555,", ",75,").equals(after))
                throw new IllegalStateException("UI target independent read-back failed: " + after);
        } finally {
            NativeFixture.reset();
        }
        if (!before.equals(NativeFixture.snapshot()))
            throw new IllegalStateException("native UI fixture reset failed");
        log.append("native_ui message matrix PASS (").append(cases).append(")\n");
        log.append("native_ui only T1 555 -> 75; refused and invalid parameters left fixture unchanged\n");
    }

    private static void verifyControlUi(String sample, String path, StringBuilder log) {
        NativeFixture.reset();
        String before = NativeFixture.snapshot();
        final String click = "{\"ggui\":2,\"event\":\"customRun\",\"id\":\"apply\",\"values\":{";
        int cases = 0;
        try {
            if ("control_event".equals(sample)) {
                cases += uiInvoke(path, "overlay-on", "等待触发 rc=0");
                cases += uiInvoke(path, "{\"ggui\":2,\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                        "等待触发 rc=0");
                cases += uiInvoke(path,
                        "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                        "等待触发 rc=0");
                cases += uiInvoke(path,
                        "{\"ggui\":2,\"event\":\"customRun\",\"id\":\"other\",\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                        "等待触发 rc=0");
                cases += uiInvoke(path, click + "\"speed\":\"75\"}}",
                        "refused: 请先打开安全开关 rc=50");
                cases += uiInvoke(path, click + "\"arm\":\"false\",\"speed\":\"75\"}}",
                        "refused: 请先打开安全开关 rc=50");
                cases += uiInvoke(path, click + "\"arm\":\"1\",\"speed\":\"75\"}}",
                        "refused: 请先打开安全开关 rc=50");
                cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"101\"}}",
                        "parameter: 数值无效 · speed out of range rc=15");
                cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"7a\"}}",
                        "parameter: 数值无效 · speed trailing rc=14");
                cases += uiInvoke(path, click + "\"arm\":\"true\",\"speed\":\"75\"}}",
                        "已接收 · 75 rc=0");
            } else {
                cases += uiInvoke(path, "overlay-on", "等待周期调用 rc=0");
                cases += uiInvoke(path,
                        "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"true\"}}",
                        "等待周期调用 rc=0");
                cases += uiInvoke(path, "{\"ggui\":2,\"values\":{\"arm\":\"false\"}}",
                        "refused: 请先打开安全开关 rc=50");
                cases += uiInvoke(path, "{\"ggui\":2,\"values\":{}}",
                        "refused: 请先打开安全开关 rc=50");
                cases += uiInvoke(path, "{\"ggui\":2,\"values\":{\"arm\":\"true\"}}",
                        "周期调用已接收 rc=0");
            }
            if (!before.equals(NativeFixture.snapshot()))
                throw new IllegalStateException(sample + " changed fixture unexpectedly");
        } finally {
            NativeFixture.reset();
        }
        if (!before.equals(NativeFixture.snapshot()))
            throw new IllegalStateException(sample + " fixture reset failed");
        log.append(sample).append(" message matrix PASS (").append(cases).append(")\n");
    }

    private static void copy(Context app, String name, File file) throws Exception {
        try (InputStream stream = app.getAssets().open(name)) {
            Files.copy(stream, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
