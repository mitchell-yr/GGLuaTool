package mituran.gglua.tool.cppstudio;

import org.junit.Test;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

public class CppProjectTest {
    private File temp() throws Exception {
        File folder = Files.createTempDirectory("cpp-project-test").toFile();
        folder.deleteOnExit();
        return folder;
    }

    @Test public void migratesLegacyCodeAndKeepsModulesIndependent() throws Exception {
        File dir = temp();
        CppProject.writeText(new File(dir, "code.cpp"),
                "#include <string>\nint gg_user_entry(const std::string&, std::string& o){o=\"legacy\";return 7;}\n");
        CppProject project = CppProject.open(dir);
        assertEquals(1, project.modules.size());
        CppProject.Module main = project.modules.get(0);
        assertEquals("main.cpp", main.source);
        assertTrue(CppProject.readText(project.source(main)).contains("legacy"));
        assertEquals("等待编译", main.state(project));

        CppProject.Module second = project.addSourceModule("第二个模块");
        assertNotEquals(main.id, second.id);
        assertNotEquals(main.source, second.source);
        assertEquals(2, project.modules.size());
        assertEquals("等待编译", second.state(project));

        File dummy = new File(dir, "fake.so");
        Files.write(dummy.toPath(), new byte[]{1, 2, 3, 4});
        project.built(second, dummy, CppBuildInputs.pack(project, second).digest);
        assertEquals("已编译", second.state(project));
        assertTrue(project.artifact(second).isFile());
        assertEquals(CppProject.sha256(dummy), second.sha256);

        Files.write(project.source(second).toPath(), "// edited".getBytes(StandardCharsets.UTF_8));
        assertEquals("源码已变更", second.state(project));
        project.buildFailed(second, "syntax error");
        assertEquals("上次编译失败", second.state(project));
        assertTrue(project.artifact(second).isFile()); // failed rebuild retains last good library

        second.intervalMs = 1000;
        project.save();
        CppProject reopened = CppProject.open(dir);
        CppProject.Module persisted = reopened.byId(second.id);
        assertNotNull(persisted);
        assertEquals(1000, persisted.intervalMs);
        assertEquals("上次编译失败", persisted.state(reopened));
        assertEquals(2, reopened.modules.size());
    }

    @Test public void importedSourceLinkIsExplicitAndCanBeRemoved() throws Exception {
        File dir = temp();
        CppProject project = CppProject.open(dir);
        CppProject.Module source = project.modules.get(0);
        CppProject.Module imported = project.addImportModule("我的补丁");
        File dummy = new File(dir, "imported.so");
        Files.write(dummy.toPath(), new byte[]{9, 8, 7});
        // Artifact installation checks ELF elsewhere; copy a file to model its metadata lifecycle here.
        File so = project.artifact(imported);
        CppProject.copyFile(dummy, so);
        imported.origin = "imported";
        imported.sha256 = CppProject.sha256(so);
        assertEquals("已导入", imported.state(project));
        project.linkExistingSource(imported, source, false);
        assertEquals(source.source, imported.source);
        assertEquals("已导入 · 已关联", imported.state(project));
        Files.write(project.source(source).toPath(), "// linked source moved".getBytes(StandardCharsets.UTF_8));
        assertEquals("源码已变更", imported.state(project));
        project.unlinkSource(imported);
        assertNull(imported.source);
        assertEquals("已导入", imported.state(project));
        assertTrue(project.artifact(imported).isFile());
    }

    @Test public void rejectsTraversalAndRemovesOnlyItsOwnArtifact() throws Exception {
        File dir = temp();
        CppProject project = CppProject.open(dir);
        CppProject.Module m = project.modules.get(0);
        try {
            project.createHeader("../outside.h");
            fail("path traversal accepted");
        } catch (Exception expected) { /* expected */ }
        File fakeSo = project.artifact(m);
        Files.write(fakeSo.toPath(), new byte[]{1});
        project.removeModule(m);
        assertFalse(fakeSo.exists());
        assertTrue(project.source(m).isFile()); // source is kept for deliberate reuse
    }

    @Test public void sourceZipContainsOnlyOneEntryCppAndEverySharedHeader() throws Exception {
        File dir = temp();
        CppProject project = CppProject.open(dir);
        CppProject.Module module = project.modules.get(0);
        project.createHeader("common.h");
        File nested = project.createHeader("utils/memory.hpp");
        CppProject.writeText(nested, "#pragma once\ninline int qa() { return 7; }\n");
        CppProject.writeText(project.source(module), "#include \"common.h\"\n#include \"utils/memory.hpp\"\n");
        ByteArrayOutputStream files = new ByteArrayOutputStream();
        byte[] data = CppBuilder.sourceZip(project, module);
        assertTrue(data.length > 0 && data.length < 8 * 1024 * 1024);
        int cpp = 0;
        boolean common = false, nestedHeader = false;
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data));
        for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
            if (entry.getName().equals("src/plugin.cpp")) cpp++;
            if (entry.getName().equals("include/common.h")) common = true;
            if (entry.getName().equals("include/utils/memory.hpp")) nestedHeader = true;
        }
        zip.close();
        assertEquals(1, cpp);
        assertTrue(common);
        assertTrue(nestedHeader);
    }
}
