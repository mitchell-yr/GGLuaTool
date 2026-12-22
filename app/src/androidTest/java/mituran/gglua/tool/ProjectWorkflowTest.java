package mituran.gglua.tool;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.zip.ZipFile;
import org.junit.*;
import org.junit.runner.RunWith;
import org.luaj.vm2.lib.jse.JsePlatform;
import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ProjectWorkflowTest {
    private final Context app = ApplicationProvider.getApplicationContext();
    private File work;
    private ProjectStore store;
    private ProjectTransfer transfer;

    @Before public void setUp() throws Exception {
        work = Files.createTempDirectory(app.getExternalFilesDir(null).toPath(),"projects-").toFile();
        store = new ProjectStore(work);
        transfer = new ProjectTransfer(app,store);
    }

    @After public void cleanUp() {
        if (work != null) ProjectStore.cleanup(work);
    }

    private Uri uri(File file) {
        return FileProvider.getUriForFile(app,app.getPackageName()+".fileprovider",file);
    }

    @Test public void providerImportCopyGroupAndBackupRoundTrip() throws Exception {
        File source = new File(work,"名字.lua");
        LuaDocument.write(source,"\uFEFFreturn 777");
        ProjectTransfer.Preview preview = transfer.prepare(uri(source));
        File project = transfer.install(preview);
        assertEquals("名字",project.getName());
        assertEquals("return 777",LuaDocument.read(new File(project,"code.lua")));
        ProjectInfo.classify(project,"常用","示例，中文 示例");
        File clone = ProjectInfo.copy(store,project);
        assertNotEquals(ProjectStore.key(project),ProjectStore.key(clone));
        assertEquals("示例 中文",ProjectInfo.read(clone).getString("tags"));
        assertEquals("常用",ProjectInfo.read(clone).getString("group"));
        ProjectVersions.snapshot(project);
        File backup = new File(work,"backup.zip");
        transfer.saveTo(project,uri(backup),ProjectArchive.Mode.BACKUP);
        File restored = transfer.install(transfer.prepare(uri(backup)));
        assertEquals("名字_1",restored.getName());
        assertNotEquals(ProjectStore.key(project),ProjectStore.key(restored));
        assertEquals(1,ProjectVersions.list(restored).size());
        File trash = store.recycle(clone);
        assertFalse(clone.exists());
        assertEquals(clone,store.restore(trash));
        File share = new File(work,"share.zip");
        transfer.saveTo(project,uri(share),ProjectArchive.Mode.SHARE);
        assertEquals(0,ProjectVersions.list(transfer.install(transfer.prepare(uri(share)))).size());
    }

    @Test public void invalidProtectedExportNeverPublishesAPlaintextFallback() {
        BuildOutputLogManager log = new BuildOutputLogManager();
        LuaCompiler compiler = new LuaCompiler(log);
        for (var selection : java.util.Arrays.asList(
                java.util.EnumSet.noneOf(LuaEncryptionModule.EncryptionOption.class),
                java.util.EnumSet.of(LuaEncryptionModule.EncryptionOption.GARBAGE_CODE))) {
            assertNull(compiler.export(work, "invalid.zip", "code.lua", "return 1",
                    true, true, selection));
            assertFalse(new File(work, "invalid.zip").exists());
            assertTrue(log.getLogText().contains("选项处理失败"));
        }
        assertNull(compiler.export(work, "invalid.zip", "code.lua", "local a = )",
                true, true, ExportOptions.defaults()));
        assertTrue(log.getLogText().contains("源码语法检查失败"));
        assertFalse(new File(work, "invalid.zip").exists());
    }

    @Test public void controlFlowExportsRoundTripAsBytecodeAndPackage() throws Exception {
        String source = "local sum = 0\n"
                + "for i = 1, 5 do\n"
                + "  if i < 3 then sum = sum + i else sum = sum + 10 end\n"
                + "end\nreturn 'loop-result:' .. sum";
        BuildOutputLogManager log = new BuildOutputLogManager();
        LuaCompiler compiler = new LuaCompiler(log);
        File plain = compiler.export(work, "plain.luac", "code.lua", source, false, false,
                EnumSet.noneOf(EncryptionOption.class));
        assertNotNull(log.getLogText(), plain);

        File single = compiler.export(work, "flow.luac", "code.lua", source, false, true,
                EnumSet.of(EncryptionOption.CONTROL_FLOW));
        assertNotNull(log.getLogText(), single);
        assertTrue(compiler.exportNotice().contains("✓ 控制流混淆"));
        assertTrue(compiler.exportNotice().contains("重排 1/1"));
        assertFalse(Arrays.equals(Files.readAllBytes(plain.toPath()), Files.readAllBytes(single.toPath())));
        try (InputStream chunk = new FileInputStream(single)) {
            var globals = JsePlatform.standardGlobals();
            assertEquals("loop-result:33", globals.load(chunk, "flow", "b", globals).call().tojstring());
        }

        File zip = compiler.export(work, "combined.zip", "code.lua", source, true, true,
                EnumSet.of(EncryptionOption.CONTROL_FLOW, EncryptionOption.STRING_ENCRYPT));
        assertNotNull(log.getLogText(), zip);
        assertFalse(log.getLogText().contains("loop-result:"));
        try (ZipFile archive = new ZipFile(zip)) {
            assertNull(archive.getEntry("code_source.lua"));
            try (var settings = new java.util.Scanner(archive.getInputStream(
                    archive.getEntry("encryption_info.txt")), "UTF-8").useDelimiter("\\A")) {
                String text = settings.next();
                assertTrue(text.contains("✓ 控制流混淆"));
                assertTrue(text.contains("✓ 字符串加密"));
                assertFalse(text.contains("loop-result:"));
            }
            var entry = archive.getEntry("code_compiled.luac");
            assertNotNull(entry);
            byte[] bytes = new byte[Math.toIntExact(entry.getSize())];
            try (DataInputStream chunk = new DataInputStream(archive.getInputStream(entry))) {
                chunk.readFully(bytes);
            }
            assertFalse(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).contains("loop-result:"));
            var globals = JsePlatform.standardGlobals();
            var script = globals.load(new ByteArrayInputStream(bytes), "combined", "b", globals);
            assertEquals("loop-result:33", script.call().tojstring());
        }
    }

    @Test public void skippedControlFlowDoesNotClaimProtectionOrIncludeSource() throws Exception {
        BuildOutputLogManager log = new BuildOutputLogManager();
        LuaCompiler compiler = new LuaCompiler(log);
        var selection = EnumSet.of(EncryptionOption.CONTROL_FLOW, EncryptionOption.STRING_ENCRYPT);
        File zip = compiler.export(work, "short.zip", "code.lua", "return 1", true, true, selection);
        assertNotNull(log.getLogText(), zip);
        assertTrue(compiler.exportNotice().contains("未应用 控制流混淆"));
        assertTrue(log.getLogText().contains("共应用 0 项"));
        try (ZipFile archive = new ZipFile(zip)) {
            assertNull(archive.getEntry("code_source.lua"));
            try (var settings = new java.util.Scanner(archive.getInputStream(
                    archive.getEntry("encryption_info.txt")), "UTF-8").useDelimiter("\\A")) {
                assertFalse(settings.next().contains("✓"));
            }
            try (var info = new java.util.Scanner(archive.getInputStream(
                    archive.getEntry("README.txt")), "UTF-8").useDelimiter("\\A")) {
                assertTrue(info.next().contains("Options applied: 0"));
            }
            try (InputStream bytes = archive.getInputStream(archive.getEntry("code_compiled.luac"))) {
                var env = JsePlatform.standardGlobals();
                assertEquals(1, env.load(bytes, "short", "b", env).call().checkint());
            }
        }
        assertNotNull(compiler.export(work, "normal.luac", "code.lua", "return 1", false, false, selection));
        assertTrue(compiler.exportNotice().isEmpty());
    }

    @Test public void controlFlowReachesBundledModuleAndInnerClosure() throws Exception {
        LuaDocument.write(LuaModules.create(work, "calc"), "return function(n) "
                + "if n < 0 then return -n end return n end");
        BuildOutputLogManager log = new BuildOutputLogManager();
        LuaCompiler compiler = new LuaCompiler(log);
        File file = compiler.export(work, "module.luac", "code.lua",
                "local abs = require('calc'); return abs(-4)+abs(7)", false, true,
                EnumSet.of(EncryptionOption.CONTROL_FLOW));
        assertNotNull(log.getLogText(), file);
        assertTrue(compiler.exportNotice(), compiler.exportNotice().contains("✓ 控制流混淆"));
        try (InputStream bytes = new FileInputStream(file)) {
            var env = JsePlatform.standardGlobals();
            assertEquals(11, env.load(bytes, "module", "b", env).call().checkint());
        }
    }

    @Test public void moduleEditorAndProtectedExport() throws Exception {
        File project = store.create("项目",dir -> ProjectTransfer.initialize(dir,"标准lua项目"));
        File module = LuaModules.create(project,"calc");
        LuaDocument.write(module,"return { value = 10 }");
        try (ActivityScenario<CodeEditorLua> editor = ActivityScenario.launch(
                new Intent(app,CodeEditorLua.class).putExtra("path",project.getPath()).putExtra("module","calc"))) {
            editor.onActivity(a -> {
                TextView title = a.findViewById(R.id.editor_filename);
                assertEquals("calc.lua",title.getText().toString());
                io.github.rosemoe.sora.widget.CodeEditor code = a.findViewById(R.id.editor);
                assertEquals("return { value = 10 }",code.getText().toString());
            });
        }
        BuildOutputLogManager log = new BuildOutputLogManager();
        LuaCompiler compiler = new LuaCompiler(log);
        var options = java.util.EnumSet.of(LuaEncryptionModule.EncryptionOption.STRING_ENCRYPT);
        File zip = compiler.export(project,"test.zip","code.lua","return require('calc').value",true,true,options);
        assertNotNull(log.getLogText(),zip);
        assertFalse(log.getLogText().contains("require('calc')"));
        try (ZipFile archive = new ZipFile(zip)) {
            assertNull(archive.getEntry("code_source.lua"));
            String settings = new java.util.Scanner(archive.getInputStream(archive.getEntry("encryption_info.txt")),
                    "UTF-8").useDelimiter("\\A").next();
            assertTrue(settings.contains("字符串加密"));
            assertFalse(settings.contains("花指令"));
            assertTrue(archive.getEntry("code_compiled.luac").getSize() > 0);
        }
    }
}
