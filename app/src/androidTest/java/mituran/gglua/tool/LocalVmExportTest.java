package mituran.gglua.tool;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.inspector.WindowInspector;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.zip.ZipFile;

import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;
import mituran.gglua.tool.licenseModel.OpenSourceActivity;

import static mituran.gglua.tool.LuaEncryptionModule.EncryptionOption.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LocalVmExportTest {
    @Test @SdkSuppress(minSdkVersion = 29)
    public void editorPublishesOnlyTheProtectedSelection() throws Exception {
        Context app = ApplicationProvider.getApplicationContext();
        File dir = Files.createTempDirectory(app.getCacheDir().toPath(), "vm-editor-").toFile();
        File script = new File(dir, "code.lua"), result = new File(dir, "sample.luac");
        String code = "local function score(n)\n    return n * 7 + 1\nend\nreturn score(6)";
        LuaDocument.write(script, code);
        var profiles = new ExportProfiles(app);
        var previous = profiles.lastUsed();
        Intent intent = new Intent(app, CodeEditorLua.class).putExtra("path", dir.getPath());
        try (ActivityScenario<CodeEditorLua> editor = ActivityScenario.launch(intent)) {
            editor.onActivity(activity -> {
                activity.findViewById(R.id.btn_compile_script).performClick();
                ListView menu = control(androidx.appcompat.R.id.select_dialog_listview);
                assertEquals("导出字节码(.luac)", menu.getAdapter().getItem(1).toString());
                menu.performItemClick(null, 1, 1);
                control(R.id.switch_enable_encryption).performClick();
                control(R.id.manage_encryption_options).performClick();
                control(R.id.reset_options).performClick();
                EditText search = control(R.id.option_search);
                search.setText("VM");
                ListView list = control(R.id.encryption_options_list);
                assertEquals(LOCAL_VM, list.getItemAtPosition(1));
                list.performItemClick(null, 1, 1);
            });
            capture("vm-option");
            editor.onActivity(activity -> {
                control(R.id.apply_options).performClick();
                EditText name = control(R.id.edit_output_filename);
                name.setText("sample.luac");
            });
            capture("vm-export");
            editor.onActivity(activity -> control(R.id.btn_export).performClick());
            long timeout = SystemClock.elapsedRealtime() + 8000;
            while (!result.isFile() && SystemClock.elapsedRealtime() < timeout) SystemClock.sleep(50);
            assertTrue("未发布保护文件", result.isFile());
            try (InputStream input = new FileInputStream(result)) { checkResult(input); }
            assertEquals(code, LuaDocument.read(script));
            assertEquals(previous, profiles.lastUsed());
        } finally {
            ProjectStore.cleanup(dir);
        }
    }

    @androidx.annotation.RequiresApi(29)
    private static <T extends View> T control(int id) {
        var windows = WindowInspector.getGlobalWindowViews();
        for (int i = windows.size() - 1; i >= 0; i--) {
            T match = windows.get(i).findViewById(id);
            if (match != null) return match;
        }
        throw new AssertionError("未找到控件 " + id);
    }

    private static void capture(String name) throws Exception {
        if (!"yes".equals(InstrumentationRegistry.getArguments().getString("captureVm"))) return;
        var test = InstrumentationRegistry.getInstrumentation();
        test.waitForIdleSync();
        SystemClock.sleep(500);
        try (var stream = new FileOutputStream(new File(test.getTargetContext().getCacheDir(), name + ".png"))) {
            test.getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream);
        }
    }

    @Test @SdkSuppress(minSdkVersion = 29)
    public void existingPickerSwitchesExclusivelyAndExportsTheSelection() throws Exception {
        var chosen = EnumSet.noneOf(EncryptionOption.class);
        try (ActivityScenario<OpenSourceActivity> scene = ActivityScenario.launch(OpenSourceActivity.class)) {
            scene.onActivity(activity -> {
                var dialog = new EncryptionOptionsDialog(activity, true);
                dialog.setOnExportListener((name, enabled, options) -> {
                    assertTrue(enabled);
                    chosen.addAll(options);
                });
                dialog.show();
                try {
                    CompoundButton enabled = dialog.findViewById(R.id.switch_enable_encryption);
                    assertFalse(enabled.isChecked());
                    enabled.performClick();
                    dialog.findViewById(R.id.manage_encryption_options).performClick();
                    View picker = WindowInspector.getGlobalWindowViews().stream()
                            .filter(v -> v.findViewById(R.id.option_search) != null).findFirst().get();
                    picker.findViewById(R.id.reset_options).performClick();
                    ListView list = picker.findViewById(R.id.encryption_options_list);
                    ((EditText) picker.findViewById(R.id.option_search)).setText("本地 VM");
                    assertEquals(LOCAL_VM, list.getItemAtPosition(1));
                    list.performItemClick(null, 1, 1);
                    picker.findViewById(R.id.apply_options).performClick();
                    TextView summary = dialog.findViewById(R.id.option_summary);
                    assertEquals(LOCAL_VM.getName(), summary.getText().toString());
                    assertEquals(View.VISIBLE, dialog.findViewById(R.id.option_warning).getVisibility());
                    TextView note = dialog.findViewById(R.id.export_notice);
                    assertTrue(note.getText().toString().contains("不打包明文源码"));
                    dialog.findViewById(R.id.btn_export).performClick();
                } finally {
                    dialog.dismiss();
                }
            });
        }
        assertEquals(EnumSet.of(LOCAL_VM), chosen);
        Context app = ApplicationProvider.getApplicationContext();
        File dir = Files.createTempDirectory(app.getCacheDir().toPath(), "vm-launch-").toFile();
        try {
            File module = LuaModules.create(dir, "threshold");
            LuaDocument.write(module, "return function(n) return n*7+1 end");
            var log = new BuildOutputLogManager();
            var compiler = new LuaCompiler(log);
            String code = "local f=require('threshold') return f(6)";
            File zip = compiler.export(dir, "run.zip", "code.lua", code, true, true, chosen);
            assertNotNull(log.getLogText(), zip);
            assertTrue(compiler.exportNotice().contains("本地 VM"));
            try (ZipFile archive = new ZipFile(zip)) {
                assertEquals(3, archive.size());
                assertNull(archive.getEntry("code_source.lua"));
                try (InputStream in = archive.getInputStream(archive.getEntry("protected_compiled.luac"))) {
                    checkResult(in);
                }
            }
            File luac = compiler.export(dir, "run.luac", "code.lua", code, false, true, chosen);
            assertNotNull(log.getLogText(), luac);
            try (InputStream in = new FileInputStream(luac)) { checkResult(in); }
        } finally {
            ProjectStore.cleanup(dir);
        }
    }

    private void checkResult(InputStream in) {
        var globals = JsePlatform.standardGlobals();
        globals.set("require", LuaValue.NIL);
        globals.set("load", LuaValue.NIL);
        assertEquals(43, globals.load(in, "@vm", "b", globals).call().checkint());
    }

    @Test public void vmMustNeverFallBackToPlainExportIncludingInvalidCombinations() throws Exception {
        Context app = ApplicationProvider.getApplicationContext();
        File dir = Files.createTempDirectory(app.getCacheDir().toPath(), "vm-reject-").toFile();
        try {
            var compilerLog = new BuildOutputLogManager();
            var compiler = new LuaCompiler(compilerLog);
            assertNull(compiler.export(dir, "test.zip", "main.lua", "return 12",
                    true, false, EnumSet.of(LOCAL_VM)));
            assertNull(compiler.export(dir, "test.zip", "main.lua", "return 12",
                    true, true, EnumSet.of(LOCAL_VM, CONTROL_FLOW)));
            assertNull(compiler.export(dir, "test.zip", "main.lua", "return load('secret_marker')",
                    true, true, EnumSet.of(LOCAL_VM)));
            assertTrue(compilerLog.getLogText().contains("第 1 行"));
            assertFalse(compilerLog.getLogText().contains("secret_marker"));
            assertTrue(compiler.exportNotice().isEmpty());
            assertEquals(0, dir.list().length);
        } finally {
            ProjectStore.cleanup(dir);
        }
    }
}
