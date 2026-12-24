package mituran.gglua.tool.cppstudio;

import com.ggtool.clang.plugin.api.CompilerApi;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

public class CppBuildInputsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private CppProject project;
    private CppProject.Module main;
    private File binary;

    @Before public void setup() throws Exception {
        project = CppProject.open(tmp.newFolder());
        main = project.modules.get(0);
        binary = tmp.newFile();
        Files.write(binary.toPath(), new byte[]{1, 2, 3});
    }

    private String digest() throws IOException {
        return CppBuildInputs.pack(project, main).digest;
    }

    @Test public void zipContainsOnlySelectedEntryAndExactSdkAndBindingBytes() throws Exception {
        project.addSourceModule("other");
        File ui = project.createHeader("ggui.h");
        File bindings = project.createHeader("ggui_bindings.h");
        CppOverlaySettings.Widget slider = new CppOverlaySettings.Widget();
        slider.id = "speed"; slider.type = CppOverlaySettings.TYPE_SLIDER; slider.eventName = "speed_change";
        project.overlay.pages.get(0).widgets.add(slider);
        CppBindings.write(bindings, CppBindings.generate(project.overlay));
        byte[] sdk = "#pragma once\n// SDK\n".getBytes(StandardCharsets.UTF_8);
        assertTrue(CppMemorySdk.installScriptHeader(project, sdk));
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(CppBuilder.sourceZip(project, main)))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; )
                assertNull(entries.put(entry.getName(), zip.readAllBytes()));
        }
        assertEquals(4, entries.size());
        assertArrayEquals(Files.readAllBytes(project.source(main).toPath()), entries.get("src/plugin.cpp"));
        assertArrayEquals(sdk, entries.get("include/ggtool.h"));
        assertArrayEquals(Files.readAllBytes(ui.toPath()), entries.get("include/ggui.h"));
        assertArrayEquals(Files.readAllBytes(bindings.toPath()), entries.get("include/ggui_bindings.h"));
        assertTrue(new String(entries.get("include/ggui_bindings.h"), StandardCharsets.UTF_8).contains("id_speed"));
    }

    @Test public void rechecksSourceAtPackAndRefreshEvenWhenBytesMatch() throws Exception {
        project.built(main, binary, digest());
        Files.copy(project.source(main).toPath(), new File(project.dir, "outside.cpp").toPath());
        main.source = "../outside.cpp";
        assertThrows(IOException.class, this::digest);
        assertEquals("编译输入不可用", main.state(project));
    }

    @Test public void rejectsStaleHeaderSnapshotOutsideIncludeDirectory() throws Exception {
        project.built(main, binary, digest());
        File outside = new File(project.dir, "outside.h");
        CppProject.writeText(outside, "// outside");
        for (File file : new File[]{outside, new File(project.includeDir, "../outside.h")}) {
            CppBuildInputs.Status status = new CppBuildInputs.Status(new File[]{file});
            assertEquals("编译输入不可用", main.state(project, status));
        }
    }

    @Test public void preflightRejectsExcessiveSourceAndExpandedBytesBeforeSdkInstall() throws Exception {
        File ui = project.createHeader("ggui.h");
        File source = project.source(main);
        long length = source.length();
        try (RandomAccessFile file = new RandomAccessFile(source, "rw")) {
            file.setLength(CompilerApi.MAX_SOURCE_BYTES + 1L);
            assertTrue(assertThrows(IOException.class, this::digest).getMessage().contains("入口源码过大"));
            file.setLength(length);
        }
        try (RandomAccessFile file = new RandomAccessFile(ui, "rw")) {
            file.setLength(CompilerApi.MAX_EXPANDED_BYTES - length);
            IOException error = assertThrows(IOException.class,
                    () -> CppMemorySdk.installScriptHeader(project, new byte[]{1}));
            assertTrue(error.getMessage().contains("源码与头文件超过编译包限制"));
            assertFalse(new File(project.includeDir, "ggtool.h").exists());
        }
    }

    @Test public void previewCreatesOneOrdinarySourceAndDoesNotReplaceMain() throws Exception {
        String previous = digest();
        String code = "#include \"ggtool.h\"\n// 中文\nGG_MODULE(run)\n";
        CppProject.Module added = project.addSourceModule("控件回显", code);
        assertEquals(previous, digest());
        CppProject reopened = CppProject.open(project.dir);
        assertEquals(2, reopened.modules.size());
        CppProject.Module saved = reopened.byId(added.id);
        assertEquals("控件回显", saved.name);
        assertEquals("等待编译", saved.state(reopened));
        assertEquals(0, saved.intervalMs);
        assertArrayEquals(code.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(reopened.source(saved).toPath()));
        assertFalse(reopened.artifact(saved).exists());
    }

    @Test public void previewSaveFailureRollsBackNewSourceAndModuleOnly() throws Exception {
        File config = new File(project.dir, CppProject.CONFIG);
        byte[] before = Files.readAllBytes(config.toPath());
        File occupied = new File(project.dir, CppProject.CONFIG + ".pending");
        assertTrue(occupied.mkdir());
        try {
            project.addSourceModule("控件回显", "GG_MODULE(run)");
            fail("created module even though config could not be written");
        } catch (IOException expected) {
            assertTrue(occupied.isDirectory());
        }
        assertArrayEquals(before, Files.readAllBytes(config.toPath()));
        assertEquals(1, project.modules.size());
        assertArrayEquals(new String[]{main.source}, project.srcDir.list());
        assertEquals(CppProject.defaultSource(), CppProject.readText(project.source(main)));
    }

    @Test public void invalidPreviewIsRejectedBeforeAnyWrite() throws Exception {
        for (String text : new String[]{null, "", "  \n "}) {
            try {
                project.addSourceModule("empty", text);
                fail("accepted empty source");
            } catch (IOException expected) {
                assertEquals(1, project.modules.size());
                assertArrayEquals(new String[]{main.source}, project.srcDir.list());
            }
        }
    }

    @Test public void tracksEveryHeaderWithoutDependingOnZipTimestampOrProjectRoot() throws Exception {
        File shared = project.createHeader("test/z.hpp");
        File other = project.createHeader("a.h");
        String original = CppProject.readText(shared);
        String compiled = digest();
        assertTrue(compiled.startsWith("inputs-v1:"));
        project.built(main, binary, compiled);
        Files.setLastModifiedTime(shared.toPath(), FileTime.fromMillis(1000000000000L));
        assertEquals(compiled, digest());
        assertEquals("已编译", main.state(project));

        CppProject copy = CppProject.open(tmp.newFolder());
        copy.createHeader("a.h");
        copy.createHeader("test/z.hpp");
        assertEquals(compiled, CppBuildInputs.pack(copy, copy.modules.get(0)).digest);

        CppProject.writeText(shared, "// edit");
        assertEquals("源码已变更", main.state(project));
        CppProject.writeText(shared, original);
        assertEquals("已编译", main.state(project));
        File renamed = new File(project.includeDir, "b.h");
        Files.move(other.toPath(), renamed.toPath());
        assertEquals("源码已变更", main.state(project));
        Files.move(renamed.toPath(), other.toPath());
        assertEquals("已编译", main.state(project));
        File extra = project.createHeader("another.hxx");
        assertEquals("源码已变更", main.state(project));
        Files.delete(extra.toPath());
        assertEquals("已编译", main.state(project));
        Files.delete(shared.toPath());
        assertEquals("源码已变更", main.state(project));
    }

    @Test public void inFlightChangeAndFailurePreserveLastSuccessfulSnapshot() throws Exception {
        File header = project.createHeader("ggui_bindings.h");
        String sent = digest();
        CppProject.writeText(header, "changed during compile");
        project.built(main, binary, sent);
        assertEquals("源码已变更", main.state(project));
        project.buildFailed(main, "compile error");
        CppProject restored = CppProject.open(project.dir);
        CppProject.Module item = restored.modules.get(0);
        assertEquals("上次编译失败", item.state(restored));
        assertEquals(sent, item.sourceSha256);
        assertArrayEquals(Files.readAllBytes(binary.toPath()), Files.readAllBytes(restored.artifact(item).toPath()));
    }

    @Test public void oldDigestRequiresRebuildAndImportedLinkRemainsSourceOnly() throws Exception {
        String legacy = CppProject.sha256(project.source(main));
        project.built(main, binary, legacy);
        assertEquals("头文件未校验，建议重编", main.state(project));
        project.built(main, binary, digest());
        CppProject reopened = CppProject.open(project.dir);
        assertEquals("已编译", reopened.modules.get(0).state(reopened));
        CppProject.Module imported = project.addImportModule("import");
        imported.origin = "imported";
        CppProject.copyFile(binary, project.artifact(imported));
        project.linkExistingSource(imported, main, false);
        project.createHeader("shared.h");
        assertEquals("已导入 · 已关联", imported.state(project));
        assertEquals("源码已变更", main.state(project));
        Files.delete(project.source(main).toPath());
        assertEquals("编译输入不可用", main.state(project));
    }

    @Test public void oneStatusSnapshotPerRefresh() throws Exception {
        File shared = project.createHeader("common.h");
        CppProject.Module second = project.addSourceModule("second");
        project.built(main, binary, digest());
        project.built(second, binary, CppBuildInputs.pack(project, second).digest);
        CppBuildInputs.Status first = new CppBuildInputs.Status(project.headerFiles());
        assertEquals("已编译", main.state(project, first));
        CppProject.writeText(shared, "changed");
        assertEquals("已编译", second.state(project, first));
        CppBuildInputs.Status refresh = new CppBuildInputs.Status(project.headerFiles());
        assertEquals("源码已变更", main.state(project, refresh));
        assertEquals("源码已变更", second.state(project, refresh));
    }

    @Test public void scriptHeaderIsOptionalAndNeverOverwritten() throws Exception {
        File ui = project.createHeader("ggui.h");
        CppProject.writeText(ui, "// custom");
        File header = new File(project.includeDir, "ggtool.h");
        CppProject.open(project.dir);
        assertFalse(header.exists());
        byte[] config = Files.readAllBytes(new File(project.dir, CppProject.CONFIG).toPath());
        byte[] sdk = {1, 2, 3};
        String expected = CppBuildInputs.pack(project, main, sdk).digest;
        assertTrue(CppMemorySdk.installScriptHeader(project, sdk));
        assertEquals(expected, digest());
        assertArrayEquals(sdk, Files.readAllBytes(header.toPath()));
        assertEquals("// custom", CppProject.readText(ui));
        CppProject.writeText(header, "// user");
        assertFalse(CppMemorySdk.installScriptHeader(project, sdk));
        assertEquals("// user", CppProject.readText(header));
        assertArrayEquals(config, Files.readAllBytes(new File(project.dir, CppProject.CONFIG).toPath()));
    }

    @Test public void proposedSearchHeaderJoinsDryRunZipAndDigestWithoutTouchingProject() throws Exception {
        project.createHeader("ggui.h");
        byte[] script = "#pragma once\n// script\n".getBytes(StandardCharsets.UTF_8);
        byte[] search = "#pragma once\n// search\n".getBytes(StandardCharsets.UTF_8);
        assertTrue(CppMemorySdk.installScriptHeader(project, script));
        File searchFile = new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);
        assertFalse(searchFile.exists());

        CppBuildInputs dry = CppBuildInputs.pack(project, main, null, search);
        assertNotEquals(digest(), dry.digest);
        assertFalse("dry run must not install the proposed header", searchFile.exists());
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(dry.zip))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; )
                assertNull(entries.put(entry.getName(), zip.readAllBytes()));
        }
        assertArrayEquals(script, entries.get("include/ggtool.h"));
        assertArrayEquals(search, entries.get("include/ggsearch.h"));
        assertNotNull(entries.get("include/ggui.h"));
        assertArrayEquals(Files.readAllBytes(project.source(main).toPath()), entries.get("src/plugin.cpp"));
        assertEquals(4, entries.size());

        assertTrue(CppMemorySdk.installSearchHeader(project, search));
        assertEquals(dry.digest, digest());
    }

    @Test public void combinedProposedHeadersRejectCollisionAndEntryLimitBeforeWritingAnything() throws Exception {
        project.createHeader("ggui.h");
        project.createHeader(CppMemorySdk.SEARCH_SCRIPT);
        IOException collision = assertThrows(IOException.class,
                () -> CppBuildInputs.pack(project, main, null, new byte[]{1}));
        assertTrue(collision.getMessage().contains("ggsearch.h"));

        CppProject crowded = CppProject.open(tmp.newFolder());
        crowded.createHeader("ggui.h");
        for (int i = 0; i < 125; ++i) crowded.createHeader("h" + i + ".h");
        assertEquals(126, crowded.headerFiles().length);
        byte[] script = "#pragma once\ninline constexpr int kApiVersion = 2;\n".getBytes(StandardCharsets.UTF_8);
        byte[] search = "#pragma once\ninline constexpr int kSearchApiVersion = 1;\n".getBytes(StandardCharsets.UTF_8);
        IOException limit = assertThrows(IOException.class,
                () -> CppMemorySdk.installHeaders(crowded, script, search));
        assertTrue(limit.getMessage().contains("129"));
        assertEquals("combined dry run must not write either header",
                126, crowded.headerFiles().length);
        assertFalse(new File(crowded.includeDir, CppMemorySdk.SCRIPT).exists());
        assertFalse(new File(crowded.includeDir, CppMemorySdk.SEARCH_SCRIPT).exists());
        File[] leftovers = crowded.includeDir.listFiles((dir, name) -> name.endsWith(".pending"));
        assertNotNull(leftovers);
        assertEquals(0, leftovers.length);
    }

    @Test public void proposedHostHeaderJoinsDryRunZipAndDigestAlongsideScriptAndSearch() throws Exception {
        project.createHeader("ggui.h");
        byte[] script = "#pragma once\n// script\n".getBytes(StandardCharsets.UTF_8);
        byte[] search = "#pragma once\n// search\n".getBytes(StandardCharsets.UTF_8);
        byte[] host = "#pragma once\n// host\n".getBytes(StandardCharsets.UTF_8);
        String before = digest();
        CppBuildInputs dry = CppBuildInputs.pack(project, main, script, search, host);
        assertNotEquals(before, dry.digest);
        File scriptFile = new File(project.includeDir, CppMemorySdk.SCRIPT);
        File searchFile = new File(project.includeDir, CppMemorySdk.SEARCH_SCRIPT);
        File hostFile = new File(project.includeDir, CppMemorySdk.HOST_SCRIPT);
        assertFalse(scriptFile.exists());
        assertFalse(searchFile.exists());
        assertFalse(hostFile.exists());
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(dry.zip))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; )
                assertNull(entries.put(entry.getName(), zip.readAllBytes()));
        }
        assertArrayEquals(script, entries.get("include/ggtool.h"));
        assertArrayEquals(search, entries.get("include/ggsearch.h"));
        assertArrayEquals(host, entries.get("include/gghost.h"));
        assertNotNull(entries.get("include/ggui.h"));
        assertEquals(5, entries.size());

        CppMemorySdk.InstalledHeaders installed = CppMemorySdk.installHeaders(project, script, search, host);
        assertTrue(installed.scriptInstalled);
        assertTrue(installed.searchInstalled);
        assertTrue(installed.hostInstalled);
        assertEquals(dry.digest, digest());
    }

    @Test public void combinedProposedHostHeaderRejectsCollisionAndEntryLimitBeforeWritingAnything() throws Exception {
        project.createHeader("ggui.h");
        project.createHeader(CppMemorySdk.HOST_SCRIPT);
        IOException collision = assertThrows(IOException.class,
                () -> CppBuildInputs.pack(project, main, null, null, new byte[]{1}));
        assertTrue(collision.getMessage().contains("gghost.h"));

        CppProject crowded = CppProject.open(tmp.newFolder());
        crowded.createHeader("ggui.h");
        for (int i = 0; i < 123; ++i) crowded.createHeader("h" + i + ".h");
        assertEquals(124, crowded.headerFiles().length);
        byte[] script = "#pragma once\ninline constexpr int kApiVersion = 2;\n".getBytes(StandardCharsets.UTF_8);
        byte[] search = "#pragma once\ninline constexpr int kSearchApiVersion = 1;\n".getBytes(StandardCharsets.UTF_8);
        byte[] host = "#pragma once\ninline constexpr int kHostApiVersion = 1;\n".getBytes(StandardCharsets.UTF_8);
        CppProject.Module crowdedMain = crowded.modules.get(0);
        CppBuildInputs fits = CppBuildInputs.pack(crowded, crowdedMain, script, search, host);
        assertTrue("three proposed headers still fit alongside 124 headers and the source entry",
                fits.digest.startsWith("inputs-v1:"));
        assertFalse(new File(crowded.includeDir, CppMemorySdk.SCRIPT).exists());
        assertFalse(new File(crowded.includeDir, CppMemorySdk.SEARCH_SCRIPT).exists());
        assertFalse(new File(crowded.includeDir, CppMemorySdk.HOST_SCRIPT).exists());

        crowded.createHeader("h123.h");
        assertEquals(125, crowded.headerFiles().length);
        IOException limit = assertThrows(IOException.class,
                () -> CppMemorySdk.installHeaders(crowded, script, search, host));
        assertTrue(limit.getMessage().contains("129"));
        assertEquals(125, crowded.headerFiles().length);
        assertFalse(new File(crowded.includeDir, CppMemorySdk.SCRIPT).exists());
        assertFalse(new File(crowded.includeDir, CppMemorySdk.SEARCH_SCRIPT).exists());
        assertFalse(new File(crowded.includeDir, CppMemorySdk.HOST_SCRIPT).exists());
        File[] leftovers = crowded.includeDir.listFiles((dir, name) -> name.endsWith(".pending"));
        assertNotNull(leftovers);
        assertEquals(0, leftovers.length);
    }

    @Test public void noChangesIfProposedHeaderWouldExceedEntryLimit() throws Exception {
        project.createHeader("ggui.h");
        project.createHeader("ggmemory.h");
        for (int i = 3; i < CompilerApi.MAX_ENTRIES; ++i) project.createHeader("h" + i + ".h");
        String before = digest();
        assertEquals(127, project.headerFiles().length);
        try {
            CppMemorySdk.installScriptHeader(project, new byte[]{1});
            fail("accepted entry #129");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("128"));
        }
        assertEquals(before, digest());
        assertFalse(new File(project.includeDir, "ggtool.h").exists());
        project.createHeader("tooMany.h");
        try {
            digest();
            fail("oversized zip accepted");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("129"));
        }
    }
}
