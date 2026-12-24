package mituran.gglua.tool.cppstudio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static mituran.gglua.tool.cppstudio.CppOverlaySettings.*;

public class CppRecipeFilesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private CppProject project() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        project.overlay.pages.clear();
        Page page = new Page();
        page.id = "main";
        page.title = "主页";
        Widget trigger = CppOverlaySettings.newWidget(TYPE_BUTTON, "apply");
        trigger.eventName = "customRun";
        page.widgets.add(trigger);
        project.overlay.pages.add(page);
        project.save();
        project.createHeader("ggui.h");
        return CppProject.openExisting(project.dir);
    }

    private byte[] sdk() { return "#pragma once\nconstexpr int kApiVersion = 1;\n".getBytes(StandardCharsets.UTF_8); }
    private byte[] sdkV2() { return "#pragma once\nconstexpr int kApiVersion = 2;\n".getBytes(StandardCharsets.UTF_8); }
    private byte[] searchSdk() {
        return ("#pragma once\nnamespace ggtool { namespace search {\n"
                + "inline constexpr int kSearchApiVersion = 1;\n} }\n").getBytes(StandardCharsets.UTF_8);
    }
    private String searchRecipe() throws Exception {
        return CppMemorySearchRecipe.generate(new CppMemorySearchRecipe.Params());
    }
    private byte[] hostSdk() {
        return ("#pragma once\nnamespace ggtool { namespace host {\n"
                + "inline constexpr int kHostApiVersion = 1;\n} }\n").getBytes(StandardCharsets.UTF_8);
    }
    private String hostRecipe() {
        return "#include \"gghost.h\"\n\nGG_MODULE(run)\n";
    }
    private File hostHeader(CppProject project) {
        return new File(project.includeDir, CppMemorySdk.HOST_SCRIPT);
    }
    private File scriptHeader(CppProject project) {
        return new File(project.includeDir, CppMemorySdk.SCRIPT);
    }
    private File searchHeader(CppProject project) {
        return new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);
    }

    @Test public void savesPeriodAndBindsAutoTriggerToCreatedModule() throws Exception {
        CppProject project = project();
        CppProject.Module periodic = CppRecipeFiles.save(project, "周期模块", "GG_MODULE(run)",
                null, null, sdk(), 1000, "", CppProject.sha256(new File(project.dir, CppProject.CONFIG)));
        assertEquals(1000, periodic.intervalMs);
        CppProject reopened = CppProject.openExisting(project.dir);
        assertEquals(1000, reopened.byId(periodic.id).intervalMs);
        assertEquals("auto", CppControlRecipe.find(reopened.overlay, "apply").target);

        CppProject.Module event = CppRecipeFiles.save(reopened, "事件模块", "GG_MODULE(run)",
                null, null, sdk(), 0, "apply", CppProject.sha256(new File(project.dir, CppProject.CONFIG)));
        CppProject after = CppProject.openExisting(project.dir);
        assertEquals(event.id, CppControlRecipe.find(after.overlay, "apply").target);
        assertEquals(0, after.byId(event.id).intervalMs);
    }

    @Test public void rejectsChangedConfigBeforeInstallingSdkOrWritingModule() throws Exception {
        CppProject project = project();
        String stale = CppProject.sha256(new File(project.dir, CppProject.CONFIG));
        project.overlay.title = "changed";
        project.save();
        IOException error = assertThrows(IOException.class, () -> CppRecipeFiles.save(project,
                "stale", "GG_MODULE(run)", null, null, sdk(), 0, "apply", stale));
        assertTrue(error.getMessage().contains("配置已变化"));
        assertEquals(1, CppProject.openExisting(project.dir).modules.size());
        assertFalse(new File(project.includeDir, CppMemorySdk.SCRIPT).exists());
    }

    @Test public void valueSearchRequiresSdkV2WithoutReplacingAnExistingV1Copy() throws Exception {
        CppProject project = project();
        byte[] oldSdk = "#pragma once\ninline constexpr int kApiVersion = 1;\n"
                .getBytes(StandardCharsets.UTF_8);
        assertTrue(CppMemorySdk.installScriptHeader(project, oldSdk));
        String source = CppValueSearchRecipe.generate(new CppValueSearchRecipe.Params());
        IOException error = assertThrows(IOException.class, () -> CppRecipeFiles.save(project,
                "search", source, null, null, sdk()));
        assertTrue(error.getMessage().contains("API v2"));
        assertEquals(1, project.modules.size());
        assertArrayEquals(oldSdk, Files.readAllBytes(new File(project.includeDir, CppMemorySdk.SCRIPT).toPath()));
    }

    @Test public void failedConfigWriteRestoresAutoBindingAndRemovesCreatedSource() throws Exception {
        CppProject project = project();
        File occupied = new File(project.dir, CppProject.CONFIG + ".pending");
        assertTrue(occupied.mkdir());
        try {
            CppRecipeFiles.save(project, "事件模块", "GG_MODULE(run)", null, null, sdk(),
                    0, "apply", CppProject.sha256(new File(project.dir, CppProject.CONFIG)));
            fail("save unexpectedly succeeded");
        } catch (IOException expected) {
            assertTrue(occupied.isDirectory());
        }
        assertEquals("auto", CppControlRecipe.find(project.overlay, "apply").target);
        assertEquals(1, project.modules.size());
        assertEquals(1, project.srcDir.list().length);
        assertFalse(new File(project.includeDir, CppMemorySdk.SCRIPT).exists());
        assertArrayEquals(new String[]{"apply"}, project.overlay.pages.get(0).widgets.stream()
                .map(w -> w.id).toArray(String[]::new));
        Files.delete(occupied.toPath());
    }

    @Test public void searchRecipeInstallsBothMissingHeadersAndAcceptsGgtoolV2() throws Exception {
        CppProject project = project();
        byte[] script = sdkV2();
        byte[] search = searchSdk();
        String source = searchRecipe();
        assertTrue(CppMemorySdk.requiresSearchApi(source));
        CppProject.Module module = CppRecipeFiles.save(project, "内存搜索", source, null, null, script, search);
        assertArrayEquals(script, Files.readAllBytes(scriptHeader(project).toPath()));
        assertArrayEquals(search, Files.readAllBytes(searchHeader(project).toPath()));
        assertEquals(source, CppProject.readText(project.source(module)));
        CppProject reopened = CppProject.openExisting(project.dir);
        assertEquals(2, reopened.modules.size());
        assertEquals(source, CppProject.readText(reopened.source(reopened.byId(module.id))));
        CppMemorySdk.requireScriptHeader(reopened, 2);
        CppMemorySdk.requireSearchHeader(reopened);
    }

    @Test public void legacyValueSearchStillRequiresOnlyGgtoolV2AndDoesNotInstallSearchHeader() throws Exception {
        CppProject project = project();
        byte[] script = sdkV2();
        String legacy = CppValueSearchRecipe.generate(new CppValueSearchRecipe.Params());
        assertFalse(CppMemorySdk.requiresSearchApi(legacy));
        CppRecipeFiles.save(project, "旧值搜索", legacy, null, null, script, searchSdk());
        assertArrayEquals(script, Files.readAllBytes(scriptHeader(project).toPath()));
        assertFalse("legacy sources do not opt in to ggsearch.h", searchHeader(project).exists());
        assertEquals(2, project.modules.size());
    }

    @Test public void searchRecipeWithExistingGgtoolV1FailsAndRemovesOnlySearchHeaderItInstalled() throws Exception {
        CppProject project = project();
        byte[] oldSdk = "#pragma once\ninline constexpr int kApiVersion = 1;\n".getBytes(StandardCharsets.UTF_8);
        assertTrue(CppMemorySdk.installScriptHeader(project, oldSdk));
        IOException error = assertThrows(IOException.class, () -> CppRecipeFiles.save(project,
                "search", searchRecipe(), null, null, sdkV2(), searchSdk()));
        assertTrue(error.getMessage().contains("API v2"));
        assertEquals(1, project.modules.size());
        assertArrayEquals(oldSdk, Files.readAllBytes(scriptHeader(project).toPath()));
        assertFalse(searchHeader(project).exists());
    }

    @Test public void searchRecipeWithoutSearchBytesFailsAndRollsBackFreshGgtool() throws Exception {
        CppProject project = project();
        IOException error = assertThrows(IOException.class, () -> CppRecipeFiles.save(project,
                "search", searchRecipe(), null, null, sdkV2()));
        assertTrue(error.getMessage().contains("ggsearch.h"));
        assertEquals(1, project.modules.size());
        assertFalse(scriptHeader(project).exists());
        assertFalse(searchHeader(project).exists());
    }

    @Test public void failedSearchSaveRollsBackFreshHeadersButKeepsExistingSearchCopy() throws Exception {
        CppProject project = project();
        File occupied = new File(project.dir, CppProject.CONFIG + ".pending");
        assertTrue(occupied.mkdir());
        try {
            assertThrows(IOException.class, () -> CppRecipeFiles.save(project, "search", searchRecipe(),
                    null, null, sdkV2(), searchSdk()));
        } finally {
            Files.delete(occupied.toPath());
        }
        assertEquals(1, project.modules.size());
        assertEquals(1, project.srcDir.list().length);
        assertFalse(scriptHeader(project).exists());
        assertFalse(searchHeader(project).exists());

        byte[] custom = ("#pragma once\n// user customized search copy\n"
                + "inline constexpr int kSearchApiVersion = 1;\n").getBytes(StandardCharsets.UTF_8);
        CppProject.writeText(searchHeader(project), new String(custom, StandardCharsets.UTF_8));
        assertTrue(occupied.mkdir());
        try {
            assertThrows(IOException.class, () -> CppRecipeFiles.save(project, "search", searchRecipe(),
                    null, null, sdkV2(), searchSdk()));
        } finally {
            Files.delete(occupied.toPath());
        }
        assertArrayEquals(custom, Files.readAllBytes(searchHeader(project).toPath()));
        assertFalse("only the fresh ggtool.h is removed", scriptHeader(project).exists());
        assertEquals(1, project.modules.size());
    }

    @Test public void hostRecipeInstallsAllThreeMissingHeadersAndRequiresEachVersion() throws Exception {
        CppProject project = project();
        byte[] script = sdkV2(), search = searchSdk(), host = hostSdk();
        String source = hostRecipe();
        assertTrue(CppMemorySdk.requiresHostApi(source));
        assertFalse(CppMemorySdk.requiresSearchApi(source));
        CppProject.Module module = CppRecipeFiles.save(project, "主机会话", source, null, null,
                script, search, host);
        assertArrayEquals(script, Files.readAllBytes(scriptHeader(project).toPath()));
        assertArrayEquals(search, Files.readAllBytes(searchHeader(project).toPath()));
        assertArrayEquals(host, Files.readAllBytes(hostHeader(project).toPath()));
        assertEquals(source, CppProject.readText(project.source(module)));
        assertEquals(2, project.modules.size());
        CppMemorySdk.requireScriptHeader(project, 2);
        CppMemorySdk.requireSearchHeader(project, 1);
        CppMemorySdk.requireHostHeader(project, 1);
    }

    @Test public void searchOnlyRecipeDoesNotInstallHostHeader() throws Exception {
        CppProject project = project();
        CppRecipeFiles.save(project, "内存搜索", searchRecipe(), null, null, sdkV2(), searchSdk(), hostSdk());
        assertArrayEquals(searchSdk(), Files.readAllBytes(searchHeader(project).toPath()));
        assertFalse("a search-only recipe does not require gghost.h", hostHeader(project).exists());
    }

    @Test public void legacyRecipeIgnoresSearchAndHostHeaders() throws Exception {
        CppProject project = project();
        String legacy = CppValueSearchRecipe.generate(new CppValueSearchRecipe.Params());
        CppRecipeFiles.save(project, "旧值搜索", legacy, null, null, sdkV2(), searchSdk(), hostSdk());
        assertArrayEquals(sdkV2(), Files.readAllBytes(scriptHeader(project).toPath()));
        assertFalse(searchHeader(project).exists());
        assertFalse(hostHeader(project).exists());
    }

    @Test public void hostRecipeWithoutHostBytesFailsAndRollsBackFreshScriptAndSearchHeaders() throws Exception {
        CppProject project = project();
        IOException error = assertThrows(IOException.class, () -> CppRecipeFiles.save(project,
                "host", hostRecipe(), null, null, sdkV2(), searchSdk(), null));
        assertTrue(error.getMessage().contains("gghost.h"));
        assertEquals(1, project.modules.size());
        assertFalse(scriptHeader(project).exists());
        assertFalse(searchHeader(project).exists());
        assertFalse(hostHeader(project).exists());
    }

    @Test public void hostRecipeWithExistingGgtoolV1FailsAndRollsBackFreshSearchAndHostHeaders() throws Exception {
        CppProject project = project();
        byte[] oldSdk = "#pragma once\ninline constexpr int kApiVersion = 1;\n".getBytes(StandardCharsets.UTF_8);
        assertTrue(CppMemorySdk.installScriptHeader(project, oldSdk));
        IOException error = assertThrows(IOException.class, () -> CppRecipeFiles.save(project,
                "host", hostRecipe(), null, null, sdkV2(), searchSdk(), hostSdk()));
        assertTrue(error.getMessage().contains("API v2"));
        assertEquals(1, project.modules.size());
        assertArrayEquals(oldSdk, Files.readAllBytes(scriptHeader(project).toPath()));
        assertFalse(searchHeader(project).exists());
        assertFalse("fresh gghost.h is rolled back", hostHeader(project).exists());
    }

    @Test public void hostRecipeWithoutSearchHeaderFailsEvenWhenGgtoolV2AndHostExist() throws Exception {
        CppProject project = project();
        assertTrue(CppMemorySdk.installScriptHeader(project, sdkV2()));
        IOException error = assertThrows(IOException.class, () -> CppRecipeFiles.save(project,
                "host", hostRecipe(), null, null, sdkV2(), null, hostSdk()));
        assertTrue(error.getMessage().contains("ggsearch.h"));
        assertEquals(1, project.modules.size());
        assertArrayEquals(sdkV2(), Files.readAllBytes(scriptHeader(project).toPath()));
        assertFalse(searchHeader(project).exists());
        assertFalse("fresh gghost.h is rolled back when ggsearch.h is still missing",
                hostHeader(project).exists());
    }

    @Test public void failedHostSaveRemovesFreshHeadersButKeepsExistingHostCopy() throws Exception {
        CppProject project = project();
        byte[] custom = ("#pragma once\n// user customized host copy\n"
                + "inline constexpr int kHostApiVersion = 1;\n").getBytes(StandardCharsets.UTF_8);
        CppProject.writeText(hostHeader(project), new String(custom, StandardCharsets.UTF_8));
        File occupied = new File(project.dir, CppProject.CONFIG + ".pending");
        assertTrue(occupied.mkdir());
        try {
            assertThrows(IOException.class, () -> CppRecipeFiles.save(project, "host", hostRecipe(),
                    null, null, sdkV2(), searchSdk(), hostSdk()));
        } finally {
            Files.delete(occupied.toPath());
        }
        assertArrayEquals(custom, Files.readAllBytes(hostHeader(project).toPath()));
        assertFalse(scriptHeader(project).exists());
        assertFalse(searchHeader(project).exists());
        assertEquals(1, project.modules.size());
        assertEquals(1, project.srcDir.list().length);
    }
}
