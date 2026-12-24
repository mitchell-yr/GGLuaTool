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
}
