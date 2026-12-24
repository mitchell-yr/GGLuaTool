package mituran.gglua.tool.cppstudio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CppEditorStorageTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private File source(File project, String name) throws Exception {
        File file = new File(project, "src/" + name);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), "int initial;\n".getBytes(StandardCharsets.UTF_8));
        return file;
    }

    @Test public void draftRoundTripIsIsolatedFromProjectFiles() throws Exception {
        File project = temp.newFolder("DraftProject");
        File source = source(project, "main.cpp");
        CppEditorStorage storage = new CppEditorStorage(project, source);
        assertNull(storage.readDraft());
        storage.writeDraft("int changed;\n");
        assertEquals("int changed;\n", storage.readDraft());
        assertEquals("int initial;\n", CppProject.readText(source));
        assertEquals("int initial;\n", new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8));
        assertTrue(storage.draftFile().getPath().contains(".cpp-editor"));
        storage.deleteDraft();
        assertNull(storage.readDraft());
        storage.deleteDraft(); // idempotent
    }

    @Test public void draftsAndHistoriesBelongToOneSource() throws Exception {
        File project = temp.newFolder("IsolationProject");
        File first = source(project, "first.cpp");
        File second = source(project, "second.cpp");
        CppEditorStorage a = new CppEditorStorage(project, first);
        CppEditorStorage b = new CppEditorStorage(project, second);
        a.writeDraft("first draft");
        a.backup("first save", true);
        assertNull(b.readDraft());
        assertTrue(b.history().isEmpty());
        assertEquals(1, a.history().size());
        assertTrue(a.history().get(0).manual);
        assertEquals("first save", CppProject.readText(a.history().get(0).file));
    }

    @Test public void automaticBackupsAreCappedButManualBackupsSurvive() throws Exception {
        File project = temp.newFolder("HistoryProject");
        File source = source(project, "main.cpp");
        CppEditorStorage storage = new CppEditorStorage(project, source);
        for (int i = 0; i < CppEditorStorage.MAX_AUTO_BACKUPS + 5; i++) {
            File saved = storage.backup("auto " + i, false);
            saved.setLastModified(1700000000000L + i);
        }
        File manual = storage.backup("manual keep", true);
        manual.setLastModified(1800000000000L);
        List<CppEditorStorage.Backup> history = storage.history();
        int auto = 0, manualCount = 0;
        for (CppEditorStorage.Backup entry : history) {
            if (entry.manual) manualCount++;
            else auto++;
        }
        assertEquals(CppEditorStorage.MAX_AUTO_BACKUPS, auto);
        assertEquals(1, manualCount);
        assertEquals(manual, history.get(0).file);
        assertEquals("manual keep", CppProject.readText(history.get(0).file));
    }

    @Test public void compareReportsFirstChangedBlockAndCommonTail() {
        String current = "a\nb\nc\nd\n";
        String old = "a\nb\nX\nY\nd\n";
        String report = CppEditorStorage.compare(current, old);
        assertTrue(report.contains("从第 3 行开始变化"));
        assertTrue(report.contains("当前 · 1 行"));
        assertTrue(report.contains("c\n"));
        assertTrue(report.contains("备份 · 2 行"));
        assertTrue(report.contains("3  X\n"));
        assertTrue(report.contains("4  Y\n"));
        assertEquals("与当前内容相同", CppEditorStorage.compare(current, current));
        String draftReport = CppEditorStorage.compareDraft("int a;\n", "int b;\n");
        assertTrue(draftReport.contains("草稿 · 1 行"));
        assertTrue(draftReport.contains("1  int b;"));
    }

    @Test public void corruptedOversizedDraftIsRejectedAndOriginalBackupRemainsReadable() throws Exception {
        File project = temp.newFolder("BadDraftProject");
        File source = source(project, "main.cpp");
        CppEditorStorage storage = new CppEditorStorage(project, source);
        File draft = storage.draftFile();
        draft.getParentFile().mkdirs();
        Files.write(draft.toPath(), new byte[4 * 1024 * 1024 + 1]);
        try {
            storage.readDraft();
            throw new AssertionError("oversized draft should fail");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("4 MB"));
        }
        File backup = storage.backup("backup still good", true);
        assertNotNull(backup);
        assertEquals("backup still good", CppProject.readText(backup));
        assertFalse(backup.getPath().startsWith(src(project)));
    }

    private static String src(File project) {
        return new File(project, "src").getAbsolutePath();
    }
}
