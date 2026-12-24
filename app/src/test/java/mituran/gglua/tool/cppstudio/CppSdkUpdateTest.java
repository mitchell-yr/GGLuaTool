package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class CppSdkUpdateTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private static final byte[] OLD = ("// user customized copy\n"
            + "namespace ggtool { inline constexpr int kApiVersion = 1;\n"
            + "// removed in next\n}\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEXT = ("// bundled next copy\n"
            + "namespace ggtool { inline constexpr int kApiVersion = 2;\n"
            + "// added in next\n}\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] OLD_SEARCH = ("// user customized search copy\n"
            + "namespace ggtool { namespace search { inline constexpr int kSearchApiVersion = 1;\n"
            + "// removed in next search\n} }\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEXT_SEARCH = ("// bundled next search copy\n"
            + "namespace ggtool { namespace search { inline constexpr int kSearchApiVersion = 2;\n"
            + "// added in next search\n} }\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] OLD_HOST = ("// user customized host copy\n"
            + "namespace ggtool { namespace host { inline constexpr int kHostApiVersion = 1;\n"
            + "// removed in next host\n} }\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEXT_HOST = ("// bundled next host copy\n"
            + "namespace ggtool { namespace host { inline constexpr int kHostApiVersion = 2;\n"
            + "// added in next host\n} }\n").getBytes(StandardCharsets.UTF_8);

    @Test public void explicitUpdateBacksUpOldCopyAndOnlyReplacesScriptHeader() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        File ggui = new File(project.includeDir, "ggui.h");
        File memory = new File(project.includeDir, "ggmemory.h");
        CppProject.writeText(ggui, "// keep ui copy");
        CppProject.writeText(memory, "// keep memory copy");
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        File target = new File(project.includeDir, "ggtool.h");
        File backup = new File(project.includeDir, "ggtool.h.v1.bak");

        CppMemorySdk.UpdatePlan plan = CppMemorySdk.planScriptHeaderUpdate(project, NEXT);
        assertEquals(1, plan.previousVersion);
        assertEquals(2, plan.nextVersion);
        assertEquals("ggtool.h.v1.bak", plan.backupName);
        assertTrue(plan.addedLines > 0);
        assertTrue(plan.removedLines > 0);
        assertTrue(plan.summary().contains("API v1 → 内置 API v2"));
        assertTrue(plan.summary().contains("ggtool.h.v1.bak"));
        assertFalse("planning must not write a backup", backup.exists());
        assertArrayEquals("user had not confirmed yet", OLD, Files.readAllBytes(target.toPath()));

        CppMemorySdk.UpdatePlan applied = CppMemorySdk.updateScriptHeader(project, NEXT);
        assertEquals("ggtool.h.v1.bak", applied.backupName);
        assertArrayEquals(OLD, Files.readAllBytes(backup.toPath()));
        assertArrayEquals(NEXT, Files.readAllBytes(target.toPath()));
        assertEquals("// keep ui copy", CppProject.readText(ggui));
        assertEquals("// keep memory copy", CppProject.readText(memory));
        CppMemorySdk.requireScriptHeader(project, 2);
    }

    @Test public void unchangedUnknownOrOccupiedBackupNeverReplacesProjectCopy() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        assertThrows(IOException.class, () -> CppMemorySdk.updateScriptHeader(project, NEXT));
        assertTrue(CppMemorySdk.installScriptHeader(project, NEXT));
        IOException same = assertThrows(IOException.class,
                () -> CppMemorySdk.planScriptHeaderUpdate(project, NEXT));
        assertTrue(same.getMessage().contains("已是最新"));
        File target = new File(project.includeDir, "ggtool.h");
        CppProject.writeText(target, "// no version marker\n");
        CppMemorySdk.UpdatePlan unknown = CppMemorySdk.planScriptHeaderUpdate(project, NEXT);
        assertEquals(-1, unknown.previousVersion);
        assertEquals("ggtool.h.vunknown.bak", unknown.backupName);
        File occupied = new File(project.includeDir, unknown.backupName);
        CppProject.writeText(occupied, "// user's own backup name");
        IOException blocked = assertThrows(IOException.class,
                () -> CppMemorySdk.updateScriptHeader(project, NEXT));
        assertTrue(blocked.getMessage().contains("备份文件"));
        assertEquals("// no version marker\n", CppProject.readText(target));
        assertEquals("// user's own backup name", CppProject.readText(occupied));
    }

    @Test public void searchHeaderHasItsOwnVersionMarkerAndRequirement() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        assertEquals(1, CppMemorySdk.searchApiVersion(OLD_SEARCH));
        assertEquals(2, CppMemorySdk.searchApiVersion(NEXT_SEARCH));
        assertEquals("ggtool.h has no search marker", -1, CppMemorySdk.searchApiVersion(OLD));
        assertEquals(-1, CppMemorySdk.searchApiVersion("// no marker".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> CppMemorySdk.requireSearchHeader(project));
        assertTrue(CppMemorySdk.installSearchHeader(project, OLD_SEARCH));
        assertFalse(CppMemorySdk.installSearchHeader(project, NEXT_SEARCH));
        File search = new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);
        assertArrayEquals(OLD_SEARCH, Files.readAllBytes(search.toPath()));
        CppMemorySdk.requireSearchHeader(project);
        IOException oldSearch = assertThrows(IOException.class,
                () -> CppMemorySdk.requireSearchHeader(project, 2));
        assertTrue(oldSearch.getMessage().contains("搜索 API v2"));
        CppProject.writeText(search, "// no marker\n");
        assertThrows(IOException.class, () -> CppMemorySdk.requireSearchHeader(project));
        assertEquals("// no marker\n", CppProject.readText(search));
    }

    @Test public void searchRequirementIsDetectedOnlyFromExplicitSearchMarkers() {
        assertTrue(CppMemorySdk.requiresSearchApi("#include \"ggsearch.h\"\n"));
        assertTrue(CppMemorySdk.requiresSearchApi("  #  include <ggsearch.h>\n"));
        assertTrue(CppMemorySdk.requiresSearchApi("namespace gs = ggtool::search;\n"));
        assertFalse(CppMemorySdk.requiresSearchApi("#include \"ggtool.h\"\n// search\n"));
        assertFalse(CppMemorySdk.requiresSearchApi(null));
    }

    @Test public void multiHeaderUpdateBacksUpEachReplacedFileAndLeavesOtherHeadersAlone() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        File ui = new File(project.includeDir, "ggui.h");
        File memory = new File(project.includeDir, "ggmemory.h");
        CppProject.writeText(ui, "// keep ui copy");
        CppProject.writeText(memory, "// keep memory copy");
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        assertTrue(CppMemorySdk.installSearchHeader(project, OLD_SEARCH));
        File script = new File(project.includeDir, CppMemorySdk.SCRIPT);
        File search = new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);
        File scriptBackup = new File(project.includeDir, "ggtool.h.v1.bak");
        File searchBackup = new File(project.includeDir, "ggsearch.h.v1.bak");

        CppMemorySdk.SdkUpdatePlan plan = CppMemorySdk.planHeaderUpdates(project, NEXT, NEXT_SEARCH);
        assertFalse(plan.isEmpty());
        assertEquals(2, plan.updates.size());
        assertEquals("ggtool.h.v1.bak", plan.script.backupName);
        assertEquals("ggsearch.h.v1.bak", plan.search.backupName);
        assertEquals(1, plan.script.previousVersion);
        assertEquals(2, plan.script.nextVersion);
        assertEquals(1, plan.search.previousVersion);
        assertEquals(2, plan.search.nextVersion);
        assertTrue(plan.summary().contains("ggtool.h.v1.bak"));
        assertTrue(plan.summary().contains("ggsearch.h.v1.bak"));
        assertFalse("planning must not write a script backup", scriptBackup.exists());
        assertFalse("planning must not write a search backup", searchBackup.exists());
        assertArrayEquals(OLD, Files.readAllBytes(script.toPath()));
        assertArrayEquals(OLD_SEARCH, Files.readAllBytes(search.toPath()));

        CppMemorySdk.SdkUpdatePlan applied = CppMemorySdk.updateHeaders(project, NEXT, NEXT_SEARCH);
        assertEquals(2, applied.updates.size());
        assertArrayEquals(OLD, Files.readAllBytes(scriptBackup.toPath()));
        assertArrayEquals(OLD_SEARCH, Files.readAllBytes(searchBackup.toPath()));
        assertArrayEquals(NEXT, Files.readAllBytes(script.toPath()));
        assertArrayEquals(NEXT_SEARCH, Files.readAllBytes(search.toPath()));
        assertEquals("// keep ui copy", CppProject.readText(ui));
        assertEquals("// keep memory copy", CppProject.readText(memory));
        CppMemorySdk.requireScriptHeader(project, 2);
        CppMemorySdk.requireSearchHeader(project, 2);

        CppMemorySdk.SdkUpdatePlan latest = CppMemorySdk.planHeaderUpdates(project, NEXT, NEXT_SEARCH);
        assertTrue(latest.isEmpty());
        assertTrue(latest.summary().contains("已是最新"));
        CppMemorySdk.updateHeaders(project, NEXT, NEXT_SEARCH);
        assertArrayEquals(NEXT, Files.readAllBytes(script.toPath()));
        assertArrayEquals(NEXT_SEARCH, Files.readAllBytes(search.toPath()));
    }

    @Test public void multiHeaderUpdateInstallsMissingSearchHeaderWithoutBackup() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        File search = new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);

        CppMemorySdk.SdkUpdatePlan plan = CppMemorySdk.planHeaderUpdates(project, NEXT, NEXT_SEARCH);
        assertNotNull(plan.script);
        assertNotNull(plan.search);
        assertTrue(plan.search.isNewFile());
        assertNull(plan.search.backupName);
        assertEquals(-1, plan.search.previousVersion);
        assertEquals(2, plan.search.nextVersion);
        assertTrue(plan.summary().contains("新建 include/ggsearch.h"));
        assertFalse(search.exists());

        CppMemorySdk.updateHeaders(project, NEXT, NEXT_SEARCH);
        assertArrayEquals(NEXT, Files.readAllBytes(
                new File(project.includeDir, CppMemorySdk.SCRIPT).toPath()));
        assertArrayEquals(NEXT_SEARCH, Files.readAllBytes(search.toPath()));
        assertTrue(new File(project.includeDir, "ggtool.h.v1.bak").isFile());
        assertFalse("a newly installed header has nothing to back up",
                new File(project.includeDir, "ggsearch.h.v1.bak").exists());
        CppMemorySdk.requireSearchHeader(project, 2);
    }

    @Test public void occupiedBackupAbortsMultiHeaderUpdateBeforeAnyFileIsWritten() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        assertTrue(CppMemorySdk.installSearchHeader(project, OLD_SEARCH));
        File script = new File(project.includeDir, CppMemorySdk.SCRIPT);
        File search = new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);
        File occupied = new File(project.includeDir, "ggsearch.h.v1.bak");
        CppProject.writeText(occupied, "// user's own backup name");

        IOException blocked = assertThrows(IOException.class,
                () -> CppMemorySdk.planHeaderUpdates(project, NEXT, NEXT_SEARCH));
        assertTrue(blocked.getMessage().contains("ggsearch.h.v1.bak"));
        assertThrows(IOException.class, () -> CppMemorySdk.updateHeaders(project, NEXT, NEXT_SEARCH));
        assertArrayEquals(OLD, Files.readAllBytes(script.toPath()));
        assertArrayEquals(OLD_SEARCH, Files.readAllBytes(search.toPath()));
        assertFalse("earlier file must not be backed up when a later backup is occupied",
                new File(project.includeDir, "ggtool.h.v1.bak").exists());
        assertEquals("// user's own backup name", CppProject.readText(occupied));
    }

    @Test public void multiHeaderPlanningRequiresExistingScriptHeaderAndKnownNextVersions() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        IOException missing = assertThrows(IOException.class,
                () -> CppMemorySdk.planHeaderUpdates(project, NEXT, NEXT_SEARCH));
        assertTrue(missing.getMessage().contains("ggtool.h"));
        assertFalse(new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT).exists());
        assertThrows(IOException.class, () -> CppMemorySdk.planHeaderUpdates(project, null, null));
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        IOException noMarker = assertThrows(IOException.class, () -> CppMemorySdk.planHeaderUpdates(
                project, NEXT, "// bundled search without a version\n".getBytes(StandardCharsets.UTF_8)));
        assertTrue(noMarker.getMessage().contains("ggsearch.h"));
        assertFalse(new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT).exists());
        IOException noScriptMarker = assertThrows(IOException.class, () -> CppMemorySdk.planHeaderUpdates(
                project, "// bundled script without a version\n".getBytes(StandardCharsets.UTF_8),
                NEXT_SEARCH));
        assertTrue(noScriptMarker.getMessage().contains("ggtool.h"));
        assertFalse(new File(project.includeDir, "ggtool.h.v1.bak").exists());
    }

    @Test public void hostHeaderHasItsOwnVersionMarkerAndRequirement() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        assertEquals(1, CppMemorySdk.hostApiVersion(OLD_HOST));
        assertEquals(2, CppMemorySdk.hostApiVersion(NEXT_HOST));
        assertEquals(-1, CppMemorySdk.hostApiVersion(OLD_SEARCH));
        assertEquals(-1, CppMemorySdk.hostApiVersion(OLD));
        assertThrows(IOException.class, () -> CppMemorySdk.requireHostHeader(project));
        assertTrue(CppMemorySdk.installHostHeader(project, OLD_HOST));
        assertFalse(CppMemorySdk.installHostHeader(project, NEXT_HOST));
        File host = new File(project.includeDir, CppMemorySdk.HOST_SCRIPT);
        assertArrayEquals(OLD_HOST, Files.readAllBytes(host.toPath()));
        CppMemorySdk.requireHostHeader(project);
        IOException oldHost = assertThrows(IOException.class,
                () -> CppMemorySdk.requireHostHeader(project, 2));
        assertTrue(oldHost.getMessage().contains("主机 API v2"));
        CppProject.writeText(host, "// no marker\n");
        assertThrows(IOException.class, () -> CppMemorySdk.requireHostHeader(project));
        assertEquals("// no marker\n", CppProject.readText(host));
    }

    @Test public void hostRequirementIsDetectedOnlyFromExplicitHostMarkers() {
        assertTrue(CppMemorySdk.requiresHostApi("#include \"gghost.h\"\n"));
        assertTrue(CppMemorySdk.requiresHostApi(" # include <gghost.h>\n"));
        assertTrue(CppMemorySdk.requiresHostApi("namespace gh = ggtool::host;\n"));
        assertFalse(CppMemorySdk.requiresHostApi("#include \"ggsearch.h\"\nnamespace gs = ggtool::search;\n"));
        assertFalse(CppMemorySdk.requiresHostApi(null));
        assertFalse(CppMemorySdk.requiresSearchApi("namespace gh = ggtool::host;\n"));
        assertFalse(CppMemorySdk.requiresHostApi("namespace gs = ggtool::search;\n"));
    }

    @Test public void multiHeaderUpdateCoversHostHeaderWithItsOwnBackup() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        File ui = new File(project.includeDir, "ggui.h");
        CppProject.writeText(ui, "// keep ui copy");
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        assertTrue(CppMemorySdk.installSearchHeader(project, OLD_SEARCH));
        assertTrue(CppMemorySdk.installHostHeader(project, OLD_HOST));
        File script = new File(project.includeDir, CppMemorySdk.SCRIPT);
        File search = new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);
        File host = new File(project.includeDir, CppMemorySdk.HOST_SCRIPT);
        File hostBackup = new File(project.includeDir, "gghost.h.v1.bak");

        CppMemorySdk.SdkUpdatePlan plan =
                CppMemorySdk.planHeaderUpdates(project, NEXT, NEXT_SEARCH, NEXT_HOST);
        assertFalse(plan.isEmpty());
        assertEquals(3, plan.updates.size());
        assertEquals("ggtool.h.v1.bak", plan.script.backupName);
        assertEquals("ggsearch.h.v1.bak", plan.search.backupName);
        assertEquals("gghost.h.v1.bak", plan.host.backupName);
        assertEquals(1, plan.host.previousVersion);
        assertEquals(2, plan.host.nextVersion);
        assertEquals("ggtool.h", plan.updates.get(0).name);
        assertEquals("ggsearch.h", plan.updates.get(1).name);
        assertEquals("gghost.h", plan.updates.get(2).name);
        assertTrue(plan.summary().contains("gghost.h.v1.bak"));
        assertFalse("planning must not write a host backup", hostBackup.exists());
        assertArrayEquals(OLD_HOST, Files.readAllBytes(host.toPath()));

        CppMemorySdk.updateHeaders(project, NEXT, NEXT_SEARCH, NEXT_HOST);
        assertArrayEquals(OLD, Files.readAllBytes(new File(project.includeDir, "ggtool.h.v1.bak").toPath()));
        assertArrayEquals(OLD_SEARCH, Files.readAllBytes(
                new File(project.includeDir, "ggsearch.h.v1.bak").toPath()));
        assertArrayEquals(OLD_HOST, Files.readAllBytes(hostBackup.toPath()));
        assertArrayEquals(NEXT, Files.readAllBytes(script.toPath()));
        assertArrayEquals(NEXT_SEARCH, Files.readAllBytes(search.toPath()));
        assertArrayEquals(NEXT_HOST, Files.readAllBytes(host.toPath()));
        assertEquals("// keep ui copy", CppProject.readText(ui));
        CppMemorySdk.requireHostHeader(project, 2);

        CppProject older = CppProject.open(temporary.newFolder());
        older.createHeader("ggui.h");
        assertTrue(CppMemorySdk.installScriptHeader(older, OLD));
        assertTrue(CppMemorySdk.installSearchHeader(older, OLD_SEARCH));
        assertTrue(CppMemorySdk.installHostHeader(older, OLD_HOST));
        CppMemorySdk.SdkUpdatePlan withoutHost = CppMemorySdk.planHeaderUpdates(older, NEXT, NEXT_SEARCH);
        assertEquals("the old three-argument planner leaves gghost.h alone", 2, withoutHost.updates.size());
        assertNull(withoutHost.host);
        CppMemorySdk.updateHeaders(older, NEXT, NEXT_SEARCH);
        assertArrayEquals(NEXT, Files.readAllBytes(new File(older.includeDir, CppMemorySdk.SCRIPT).toPath()));
        assertArrayEquals(NEXT_SEARCH, Files.readAllBytes(
                new File(older.includeDir, CppMemorySdk.SEARCH_SCRIPT).toPath()));
        assertArrayEquals(OLD_HOST, Files.readAllBytes(
                new File(older.includeDir, CppMemorySdk.HOST_SCRIPT).toPath()));
        assertFalse(new File(older.includeDir, "gghost.h.v1.bak").exists());
    }

    @Test public void hostHeaderIsInstalledAsNewFileWithoutBackup() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        assertTrue(CppMemorySdk.installSearchHeader(project, OLD_SEARCH));
        File host = new File(project.includeDir, CppMemorySdk.HOST_SCRIPT);

        CppMemorySdk.SdkUpdatePlan plan = CppMemorySdk.planHeaderUpdates(project, null, null, NEXT_HOST);
        assertNull(plan.script);
        assertNull(plan.search);
        assertNotNull(plan.host);
        assertTrue(plan.host.isNewFile());
        assertNull(plan.host.backupName);
        assertEquals(-1, plan.host.previousVersion);
        assertEquals(2, plan.host.nextVersion);
        assertTrue(plan.summary().contains("新建 include/gghost.h"));
        assertFalse(host.exists());

        CppMemorySdk.updateHeaders(project, null, null, NEXT_HOST);
        assertArrayEquals(NEXT_HOST, Files.readAllBytes(host.toPath()));
        assertFalse("a newly installed host header has nothing to back up",
                new File(project.includeDir, "gghost.h.v1.bak").exists());
        CppMemorySdk.requireHostHeader(project, 2);
    }

    @Test public void occupiedHostBackupAbortsAllThreeHeaderWrites() throws Exception {
        CppProject project = CppProject.open(temporary.newFolder());
        project.createHeader("ggui.h");
        assertTrue(CppMemorySdk.installScriptHeader(project, OLD));
        assertTrue(CppMemorySdk.installSearchHeader(project, OLD_SEARCH));
        assertTrue(CppMemorySdk.installHostHeader(project, OLD_HOST));
        File occupied = new File(project.includeDir, "gghost.h.v1.bak");
        CppProject.writeText(occupied, "// user's own backup name");

        IOException blocked = assertThrows(IOException.class,
                () -> CppMemorySdk.updateHeaders(project, NEXT, NEXT_SEARCH, NEXT_HOST));
        assertTrue(blocked.getMessage().contains("gghost.h.v1.bak"));
        assertArrayEquals(OLD, Files.readAllBytes(new File(project.includeDir, CppMemorySdk.SCRIPT).toPath()));
        assertArrayEquals(OLD_SEARCH, Files.readAllBytes(
                new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT).toPath()));
        assertArrayEquals(OLD_HOST, Files.readAllBytes(
                new File(project.includeDir, CppMemorySdk.HOST_SCRIPT).toPath()));
        assertFalse(new File(project.includeDir, "ggtool.h.v1.bak").exists());
        assertFalse(new File(project.includeDir, "ggsearch.h.v1.bak").exists());
        assertEquals("// user's own backup name", CppProject.readText(occupied));
    }
}
