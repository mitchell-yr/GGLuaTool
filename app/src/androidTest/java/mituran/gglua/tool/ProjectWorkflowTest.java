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
import java.util.zip.ZipFile;
import org.junit.*;
import org.junit.runner.RunWith;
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
        boolean[] options = new boolean[LuaEncryptionModule.EncryptionOption.values().length];
        options[1] = true;
        File zip = compiler.export(project,"test.zip","code.lua","return require('calc').value",true,true,options);
        assertNotNull(log.getLogText(),zip);
        assertFalse(log.getLogText().contains("require('calc')"));
        try (ZipFile archive = new ZipFile(zip)) {
            assertNull(archive.getEntry("code_source.lua"));
            assertTrue(archive.getEntry("code_compiled.luac").getSize() > 0);
        }
    }
}
