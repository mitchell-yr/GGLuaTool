package mituran.gglua.tool;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ProjectStoreTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();
    ProjectStore store;
    File project;

    @Before public void setup() throws Exception {
        store = new ProjectStore(root.getRoot());
        project = store.create("测试 file", dir -> {
            LuaDocument.write(new File(dir,"project_info.json"), "{}");
            LuaDocument.write(new File(dir,"code.lua"),"return 1");
        });
    }

    @Test public void renameRecycleAndRecreateKeepIndependentRecovery() throws Exception {
        File privateRoot = root.newFolder("private");
        new File(project,ProjectStore.ID).delete();
        LuaDocument before = new LuaDocument(new File(project, "code.lua"), privateRoot);
        LuaDocument.write(before.draft,"recover");
        File renamed = store.rename(project, "改名");
        File trash = store.recycle(renamed);
        File replacement = store.create("改名", d -> LuaDocument.write(new File(d,"code.lua"),"new"));
        assertNotEquals(before.key, ProjectStore.key(replacement));
        File restored = store.restore(trash);
        assertEquals("改名_1",restored.getName());
        LuaDocument after = new LuaDocument(new File(restored,"code.lua"), privateRoot);
        assertEquals(before.key, after.key);
        assertEquals("recover", LuaDocument.read(after.draft));
        assertThrows(IOException.class, () -> store.purge(restored));
        store.purge(store.recycle(replacement));
        assertTrue(store.recycled().isEmpty());
        assertTrue(after.source.isFile());
    }

    @Test public void roundTripBothArchiveTypes() throws Exception {
        for (String name : new String[]{"code_backup_123.lua","code_auto_123.lua","old.zip","temp_compiled.luac",
                "modules/math2.lua", ".gg-history/42/code.lua","misc.pending","secret.txt"})
            LuaDocument.write(new File(project,name), "test");
        for (ProjectArchive.Mode mode : new ProjectArchive.Mode[]{ProjectArchive.Mode.BACKUP, ProjectArchive.Mode.SHARE}) {
            File zip = ProjectArchive.pack(project, store.exports, mode);
            File restored = ProjectArchive.extract(zip, root.newFolder());
            assertEquals("return 1",LuaDocument.read(new File(restored,"code.lua")));
            assertTrue(new File(restored,"modules/math2.lua").exists());
            for (String name : new String[]{"code_backup_123.lua","code_auto_123.lua","old.zip",".gg-history/42/code.lua","secret.txt"})
                assertEquals(mode == ProjectArchive.Mode.BACKUP,new File(restored,name).exists());
            for (String name : new String[]{"temp_compiled.luac","misc.pending",ProjectStore.ID})
                assertFalse(new File(restored,name).exists());
        }
    }

    @Test public void versionsAreReversibleAndNeverRecursive() throws Exception {
        String id = ProjectStore.key(project);
        File entry = new File(project,"code.lua");
        File module = LuaModules.create(project,"lib");
        LuaDocument document = new LuaDocument(module,root.newFolder());
        File manual = document.backup("library",true);
        File initial = ProjectVersions.snapshot(project);
        assertFalse(new File(initial,".module-backups").exists());
        LuaDocument.write(entry,"return 42");
        LuaDocument.write(new File(project,"modules/api.lua"),"return true");
        LuaDocument.write(new File(project,"code_backup_123.lua"),"old");
        String diff = ProjectVersions.compare(project,initial);
        assertTrue(diff.contains("return 42") && diff.contains("return 1") && diff.contains("新增  modules/api.lua"));
        assertFalse(diff.contains("backup"));
        ProjectVersions.restore(store,project,initial);
        assertEquals("return 1",LuaDocument.read(entry));
        assertEquals(id,ProjectStore.key(project));
        assertEquals("library",LuaDocument.read(manual));
        assertFalse(new File(project,"modules/api.lua").exists());
        assertTrue(new File(project,"code_backup_123.lua").isFile());
        List<File> snapshots = ProjectVersions.list(project);
        assertEquals(2,snapshots.size());
        assertFalse(new File(snapshots.get(0),ProjectStore.HISTORY).exists());
        ProjectVersions.restore(store,project,snapshots.get(0));
        assertEquals("return 42",LuaDocument.read(entry));
        assertTrue(new File(project,"modules/api.lua").isFile());
        assertThrows(IOException.class,() -> ProjectVersions.delete(project,project));
        ProjectVersions.delete(project,initial);
        assertFalse(initial.exists());
    }

    @Test public void detailsExcludeBackupsAndDeduplicateTags() throws Exception {
        LuaDocument.write(new File(project,"code_backup_123.lua"),"old");
        LuaDocument.write(new File(project,"modules/one.lua"),"a\nb\n");
        ProjectInfo stats = ProjectInfo.measure(project);
        assertEquals(3,stats.lines);
        assertEquals(2,stats.sources);
        assertEquals(Arrays.asList("甲","乙","丙"),ProjectInfo.tags(" 甲，乙、甲 丙,乙 "));
    }

    @Test public void invalidOrInterruptedProjectsNeverPublished() throws Exception {
        for (String bad : new String[]{".","..","sub/p","\\name",".stage","", "a:b"})
            assertThrows(IOException.class, () -> store.rename(project,bad));
        assertThrows(IOException.class, () -> store.create("err", dir -> {
            LuaDocument.write(new File(dir,"code.lua"),"partial");
            throw new IOException("fail");
        }));
        assertEquals(1,store.projects.list().length);
        for (String bad : new String[]{"../bad","x/../bad","x//bad","/path","x/./a","x\\bad","x/code.lua/nested"}) {
            File file = root.newFile();
            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
                for (String name : new String[]{"x/project_info.json","x/code.lua",bad}) {
                    zip.putNextEntry(new ZipEntry(name));
                    zip.write(1);
                    zip.closeEntry();
                }
            }
            assertThrows(IOException.class, () -> ProjectArchive.extract(file,root.newFolder()));
        }
    }
}
