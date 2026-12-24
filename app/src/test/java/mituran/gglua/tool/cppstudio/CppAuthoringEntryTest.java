package mituran.gglua.tool.cppstudio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class CppAuthoringEntryTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final byte[] HEADER = "constexpr int kApiVersion = 1;".getBytes(StandardCharsets.UTF_8);

    @Test public void previewCannotMigrateAndFailureRollsBackOnlyFreshSdk() throws Exception {
        File dir = tmp.newFolder();
        assertThrows(IOException.class, () -> CppProject.openExisting(dir));
        assertEquals(0, dir.list().length);
        CppProject project = CppProject.open(dir);
        project.createHeader("ggui.h");
        File sdk = new File(project.includeDir, "ggtool.h");
        String before = CppProject.sha256(new File(dir, CppProject.CONFIG));
        assertThrows(IOException.class, () -> CppRecipeFiles.save(project, "empty", "", null, null, HEADER));
        assertFalse(sdk.exists());
        assertEquals(1, project.modules.size());
        assertTrue(CppMemorySdk.installScriptHeader(project, HEADER));
        assertThrows(IOException.class, () -> CppRecipeFiles.save(project, "empty", "", null, null, HEADER));
        assertArrayEquals(HEADER, Files.readAllBytes(sdk.toPath()));
        assertEquals(before, CppProject.sha256(new File(dir, CppProject.CONFIG)));
        assertEquals(1, project.srcDir.list().length);
    }

    @Test public void stalePeriodicAndSharedOverwriteTargetsAreRejected() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        project.createHeader("ggui.h");
        CppProject.Module target = project.modules.get(0);
        String version = CppRecipeFiles.targetVersion(project, target);
        CppProject.writeText(project.source(target), "// changed elsewhere");
        String source = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params());
        assertThrows(IOException.class, () ->
                CppRecipeFiles.save(project, target.name, source, target.id, version, HEADER));
        assertEquals("// changed elsewhere", CppProject.readText(project.source(target)));
        assertFalse(new File(project.includeDir, "ggtool.h").exists());
        target.intervalMs = 500;
        assertThrows(IOException.class, () -> CppRecipeFiles.targetVersion(project, target));
        target.intervalMs = 0;
        CppProject.Module second = project.addImportModule("also linked");
        second.source = target.source;
        assertThrows(IOException.class, () -> CppRecipeFiles.targetVersion(project, target));
        second.source = null;
        String current = CppRecipeFiles.targetVersion(project, target);
        CppRecipeFiles.save(project, target.name, source, target.id, current, HEADER);
        assertEquals(source, CppProject.readText(project.source(target)));
    }

    @Test public void sourceExportIncludesEachSourceOnceAndAllHeaders() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        project.createHeader("ggui.h");
        project.createHeader("ggmemory.h");
        CppOverlaySettings.Page page = new CppOverlaySettings.Page();
        page.id = "main";
        page.title = "主页";
        CppOverlaySettings.Widget trigger = CppOverlaySettings.newWidget(
                CppOverlaySettings.TYPE_BUTTON, "apply");
        trigger.eventName = "runRecipe";
        CppOverlaySettings.Widget arm = CppOverlaySettings.newWidget(
                CppOverlaySettings.TYPE_TOGGLE, "arm");
        arm.value = "false";
        page.widgets.add(trigger);
        page.widgets.add(arm);
        project.overlay.pages.clear();
        project.overlay.pages.add(page);
        project.save();
        String generated = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params());
        CppProject.Module recipe = CppRecipeFiles.save(project, "recipe", generated, null, null, HEADER);
        CppProject.Module script = project.addSourceModule("script", readMinimal());
        project.addSourceModule("search", CppValueSearchRecipe.generate(new CppValueSearchRecipe.Params()));
        CppControlRecipe.Draft controlDraft = new CppControlRecipe.Draft(false);
        controlDraft.values.put(CppControlRecipe.TIMING, CppControlRecipe.EVENT);
        controlDraft.values.put(CppControlRecipe.TRIGGER, "apply");
        controlDraft.values.put(CppControlRecipe.ARM, "arm");
        CppControlRecipe.Plan controlPlan = CppControlRecipe.resolve(controlDraft, project.overlay,
                null, false, false);
        CppProject.Module control = CppRecipeFiles.save(project, "control",
                CppControlRecipe.generate("control", controlPlan), null, null, HEADER,
                0, controlPlan.bindId, CppProject.sha256(new File(project.dir, CppProject.CONFIG)));
        for (boolean chain : new boolean[]{false, true}) {
            CppAddressRecipe address = new CppAddressRecipe(chain);
            project.addSourceModule(address.data.name, address.generate());
            address.write = true;
            project.addSourceModule(address.data.name + "修改", address.generate());
        }
        project.addImportModule("shared").source = recipe.source;
        File output = CppExporter.exportSources(project, new File(tmp.getRoot(), "sources.zip"));
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(output)) {
            for (String name : new String[]{"ggui.h","ggmemory.h","ggtool.h"})
                assertNotNull(zip.getEntry("sources/include/" + name));
            assertNotNull(zip.getEntry("sources/main.cpp"));
            assertNotNull(zip.getEntry("sources/" + script.source));
            assertTrue(new String(zip.getInputStream(zip.getEntry("sources/" + control.source)).readAllBytes(),
                    StandardCharsets.UTF_8).contains("runRecipe"));
            assertEquals(generated, new String(zip.getInputStream(zip.getEntry("sources/" + recipe.source))
                    .readAllBytes(), StandardCharsets.UTF_8));
            String index = new String(zip.getInputStream(zip.getEntry("cpp_export.json")).readAllBytes(),
                    StandardCharsets.UTF_8);
            for (CppProject.Module m : project.modules) {
                assertArrayEquals(Files.readAllBytes(project.source(m).toPath()),
                        zip.getInputStream(zip.getEntry("sources/" + m.source)).readAllBytes());
            }
            assertEquals(10, new org.json.JSONObject(index).getJSONArray("modulesWithSource").length());
            assertEquals(13, zip.size());
        }
    }

    @Test public void allThreeEntrySourcesCoexistInSchemaOneAndSurviveReload() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        project.createHeader("ggui.h");
        byte[] sdk = "// user copy\ninline constexpr int kApiVersion = 1;\n".getBytes(StandardCharsets.UTF_8);
        assertTrue(CppMemorySdk.installScriptHeader(project, sdk));
        assertFalse(CppMemorySdk.installScriptHeader(project, "// replacement".getBytes(StandardCharsets.UTF_8)));
        CppMemorySdk.requireScriptHeader(project);
        assertArrayEquals(sdk, Files.readAllBytes(new File(project.includeDir, "ggtool.h").toPath()));

        CppProject.Module professional = project.modules.get(0);
        CppProject.Module simple = project.addSourceModule("简易", CppBaseOffsetRecipe.generate(
                new CppBaseOffsetRecipe.Params()));
        CppProject.Module script = project.addSourceModule("脚本", readMinimal());
        simple.intervalMs = 0;
        project.save();

        CppProject reopened = CppProject.open(project.dir);
        assertEquals(3, reopened.modules.size());
        assertEquals(CppProject.defaultSource(), read(reopened.source(professional).toPath()));
        assertEquals(CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params()),
                read(reopened.source(simple).toPath()));
        assertEquals(readMinimal(), read(reopened.source(script).toPath()));
        assertTrue(read(new File(project.dir, "cpp_project.json").toPath()).contains("\"schema\": 1"));
        assertEquals(0, reopened.byId(simple.id).intervalMs);
    }

    @Test public void sdkVersionIsCheckedWithoutReplacingUserCopy() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        project.createHeader("ggui.h");
        byte[] old = "inline constexpr int kApiVersion = 0;\n".getBytes(StandardCharsets.UTF_8);
        CppMemorySdk.installScriptHeader(project, old);
        IOException oldError = assertThrows(IOException.class, () -> CppMemorySdk.requireScriptHeader(project));
        assertTrue(oldError.getMessage().contains("API v1"));
        CppProject.writeText(new File(project.includeDir, "ggtool.h"), "// no version\n");
        assertThrows(IOException.class, () -> CppMemorySdk.requireScriptHeader(project));
        assertEquals("// no version\n", read(new File(project.includeDir, "ggtool.h").toPath()));
        assertFalse(CppMemorySdk.installScriptHeader(project, "inline constexpr int kApiVersion = 1;".getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void failedModuleSaveLeavesNoEmptyModuleOrOrphanSource() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        File config = new File(project.dir, "cpp_project.json");
        String original = read(config.toPath());
        Files.delete(config.toPath());
        Files.createDirectory(config.toPath());
        int modules = project.modules.size();
        String code = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params());
        assertThrows(Exception.class, () -> project.addSourceModule("must roll back", code));
        assertEquals(modules, project.modules.size());
        File[] sources = project.srcDir.listFiles((dir, name) -> name.endsWith(".cpp"));
        assertNotNull(sources);
        assertEquals(1, sources.length);
        Files.delete(config.toPath());
        CppProject.writeText(config, original);
    }

    private static String readMinimal() throws Exception {
        Path app = Files.isDirectory(Path.of("src/main/assets")) ? Path.of(".") : Path.of("app");
        return read(app.resolve("../samples/cpp-authoring/script_minimal.cpp"));
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
