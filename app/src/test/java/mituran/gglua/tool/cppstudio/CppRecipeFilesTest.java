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
}
