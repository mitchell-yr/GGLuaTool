package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class CppSimulationTest {
    @Test public void messageBuilderMatchesM1UiRefusalMessages() {
        assertEquals(
                "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                CppSimulation.buildMessage(CppSimulation.UI, CppSimulation.MessageKind.BUTTON,
                        "apply", "click", CppSimulation.ArmState.TRUE, "75", true));
        assertEquals(
                "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"false\"}}",
                CppSimulation.buildUiMessage(CppSimulation.MessageKind.BUTTON, "apply", "click",
                        CppSimulation.ArmState.FALSE, "75", false));
        assertEquals(
                "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{}}",
                CppSimulation.buildUiMessage(CppSimulation.MessageKind.BUTTON, "apply", "click",
                        CppSimulation.ArmState.MISSING, "75", false));
        assertEquals(
                "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"1\"}}",
                CppSimulation.buildUiMessage(CppSimulation.MessageKind.BUTTON, "apply", "click",
                        CppSimulation.ArmState.INVALID, "75", false));
        assertEquals(
                "{\"ggui\":2,\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}",
                CppSimulation.buildUiMessage(CppSimulation.MessageKind.TICK, "apply", "click",
                        CppSimulation.ArmState.TRUE, "75", true));
        assertEquals("overlay-on",
                CppSimulation.buildUiMessage(CppSimulation.MessageKind.LEGACY, "apply", "click",
                        CppSimulation.ArmState.FALSE, "anything", true));
        assertEquals("{",
                CppSimulation.buildUiMessage(CppSimulation.MessageKind.MALFORMED, "apply", "click",
                        CppSimulation.ArmState.FALSE, "anything", true));
        assertEquals("{\"ggui\":2,\"event\":\"change\",\"id\":\"apply\",\"values\":{\"arm\":\"true\",\"speed\":\"\"}}",
                CppSimulation.buildUiMessage(CppSimulation.MessageKind.BUTTON, "apply", "change",
                        CppSimulation.ArmState.TRUE, "", true));
        for (CppSimulation.Scenario scenario : Arrays.asList(
                CppSimulation.BASE_OFFSET, CppSimulation.UNIQUE)) {
            assertEquals("overlay-on", CppSimulation.buildMessage(scenario,
                    CppSimulation.MessageKind.MALFORMED, "any", "any",
                    CppSimulation.ArmState.MISSING, "77", false));
        }
    }

    @Test public void messageBuilderEscapesUserTextAsJson() {
        String message = CppSimulation.buildUiMessage(CppSimulation.MessageKind.BUTTON,
                "a\"b", "c\\d\ne", CppSimulation.ArmState.TRUE, "7\t5", true);
        assertTrue(message.contains("\"id\":\"a\\\"b\""));
        assertTrue(message.contains("\"event\":\"c\\\\d\\ne\""));
        assertTrue(message.contains("\"speed\":\"7\\t5\""));
        assertFalse(message.contains("a\"b"));
    }

    @Test public void faultCatalogCoversM1RefusalScenarios() {
        assertTrue(ids(CppSimulation.UI).equals(Arrays.asList(
                "none", "read", "write", "restore", "verify", "mismatch")));
        assertTrue(ids(CppSimulation.BASE_OFFSET).contains("old_value"));
        assertFalse(ids(CppSimulation.BASE_OFFSET).contains("neighbor"));
        assertTrue(ids(CppSimulation.UNIQUE).containsAll(Arrays.asList(
                "neighbor", "scan", "no_candidate", "multiple", "truncated")));
        for (CppSimulation.Scenario scenario : CppSimulation.SCENARIOS) {
            assertTrue(CppSimulation.isFaultAllowed(scenario, CppSimulation.NONE));
            for (CppSimulation.Fault fault : scenario.faults)
                assertTrue(CppSimulation.isFaultAllowed(scenario, fault));
        }
        assertFalse(CppSimulation.isFaultAllowed(CppSimulation.UI, CppSimulation.OLD_VALUE));
        assertFalse(CppSimulation.isFaultAllowed(CppSimulation.UI, CppSimulation.NEIGHBOR));
    }

    private static List<String> ids(CppSimulation.Scenario scenario) {
        List<String> ids = new ArrayList<>();
        for (CppSimulation.Fault fault : scenario.faults) ids.add(fault.id);
        return ids;
    }

    @Test public void resultParsingKeepsReturnCodeOutputStageAndData() {
        CppSimulation.Result ok = CppSimulation.parse(
                "{\"ok\":true,\"rc\":0,\"output\":\"applied 75\",\"stage\":\"none\","
                        + "\"calls\":1,\"reads\":1,\"writes\":1,\"verifications\":1,"
                        + "\"before\":[1121,555,79,888,0,0,0,0],"
                        + "\"after\":[1121,75,79,888,0,0,0,0]}");
        assertTrue(ok.ok && ok.success());
        assertEquals(0, ok.rc);
        assertEquals("applied 75", ok.output);
        assertEquals("无（成功）", ok.stageLabel());
        assertEquals(1, ok.calls);
        assertEquals(1, ok.reads);
        assertEquals(1, ok.writes);
        assertEquals(1, ok.verifications);
        assertEquals("word[1]: 555 → 75", ok.dataChanges());

        CppSimulation.Result failed = CppSimulation.parse(
                "{\"ok\":true,\"rc\":15,\"output\":\"parameter: speed out of range\","
                        + "\"stage\":\"parameter\",\"calls\":1,\"reads\":0,\"writes\":0,"
                        + "\"verifications\":0,\"before\":[1121,555,79,888,0,0,0,0],"
                        + "\"after\":[1121,555,79,888,0,0,0,0]}");
        assertTrue(failed.ok);
        assertFalse(failed.success());
        assertEquals(15, failed.rc);
        assertEquals("参数（parameter）", failed.stageLabel());
        assertEquals("本次调用内模拟数组没有变化", failed.dataChanges());
        String[] stages = {"input", "locate", "read", "write", "verify", "refused", "internal"};
        for (String stage : stages) assertFalse(stage, CppSimulation.stageLabel(stage).equals(stage));

        CppSimulation.Result invalid = CppSimulation.parse("{\"ok\":false,\"error\":\"unknown fault\"}");
        assertFalse(invalid.ok);
        assertEquals("unknown fault", invalid.error);
        CppSimulation.Result broken = CppSimulation.parse("not json");
        assertFalse(broken.ok);
        assertFalse(broken.error.isEmpty());
    }

    @Test public void missingNativeLibraryDegradesWithoutThrowing() {
        CppSimulation.Result result = CppSimulation.run(
                CppSimulation.UI, "overlay-on", CppSimulation.NONE);
        // JVM unit tests have no packaged arm64 native library; this must be a
        // labelled failure rather than a crash of the editor or compiler.
        assertNotNull(result);
        assertFalse(result.ok);
        assertFalse(result.error.isEmpty());
        assertFalse(CppSimulation.availabilityMessage().isEmpty());
        CppSimulation.Result unsupported = CppSimulation.run(
                CppSimulation.UI, "anything", CppSimulation.OLD_VALUE);
        assertFalse(unsupported.ok);
        assertEquals("该示例未覆盖所选故障场景", unsupported.error);
    }

    @Test public void simulationScreenIsIsolatedFromProjectBuildInjectionAndExport() throws Exception {
        File app = new File(".");
        String base = "src/main/java/mituran/gglua/tool/cppstudio/";
        for (String name : new String[]{"CppSimulation.java", "CppSimulationActivity.java"}) {
            String source = new String(Files.readAllBytes(
                    new File(app, base + name).toPath()), StandardCharsets.UTF_8);
            for (String forbidden : new String[]{"CppProject", "CppBuilder", "CppBuildInputs",
                    "CppInjector", "CppExporter", "CppMemorySdk", "gg_user_entry", "/proc/"}) {
                assertFalse(name + " must not reference " + forbidden, source.contains(forbidden));
            }
        }
        String activity = new String(Files.readAllBytes(
                new File(app, base + "CppSimulationActivity.java").toPath()), StandardCharsets.UTF_8);
        assertFalse("simulation page must not read a project intent", activity.contains("getIntent"));
        assertFalse(new File(app, "src/main/assets/cpp_sdk/libggtool_sim.so").exists());
        File nativeLib = new File(app, "src/main/jniLibs/arm64-v8a/libggtool_sim.so");
        assertTrue("optional simulation library missing from arm64 jniLibs", nativeLib.isFile());
        assertTrue(nativeLib.length() > 1024);
    }
}
