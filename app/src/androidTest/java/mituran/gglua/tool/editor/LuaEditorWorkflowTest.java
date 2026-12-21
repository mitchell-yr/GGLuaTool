package mituran.gglua.tool.editor;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;

import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import mituran.gglua.tool.CodeEditorLua;
import mituran.gglua.tool.R;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LuaEditorWorkflowTest {
    private File script;

    private ActivityScenario<CodeEditorLua> launch(String source) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File project = Files.createTempDirectory(context.getCacheDir().toPath(), "editor").toFile();
        script = new File(project, "code.lua");
        Files.write(script.toPath(), source.getBytes(StandardCharsets.UTF_8));
        return ActivityScenario.launch(new Intent(context, CodeEditorLua.class).putExtra("path", project.getPath()));
    }

    private static CodeEditor editor(CodeEditorLua a) { return a.findViewById(R.id.editor); }

    @Test public void diagnosticsClearAfterCorrection() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("local x = 2\nif x then\n")) {
            SystemClock.sleep(950);
            s.onActivity(a -> {
                assertEquals("1 错误", a.<TextView>findViewById(R.id.lua_issues).getText().toString());
                assertNotNull(editor(a).getDiagnostics());
                editor(a).setSelection(2, 0);
                editor(a).insertText("end", 3);
            });
            SystemClock.sleep(900);
            s.onActivity(a -> assertEquals("0 错误", a.<TextView>findViewById(R.id.lua_issues).getText().toString()));
        }
    }

    @Test public void multiLineCommentsAreReversible() throws Exception {
        String source = "alpha\n  beta\ngamma";
        try (ActivityScenario<CodeEditorLua> s = launch(source)) {
            s.onActivity(a -> {
                CodeEditor e = editor(a);
                e.setSelectionRegion(0, 0, 2, 0);
                ArrayList<View> keys = new ArrayList<>();
                a.findViewById(R.id.symbol_container).findViewsWithText(keys, "--", View.FIND_VIEWS_WITH_TEXT);
                keys.get(0).performClick();
                assertEquals("-- alpha\n  -- beta\ngamma", e.getText().toString());
                keys.get(0).performClick();
                assertEquals(source, e.getText().toString());
            });
        }
    }

    @Test public void argumentTypeRanksConstantsFirst() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("gg.searchNumber('10', gg")) {
            s.onActivity(a -> {
                CodeEditor e = editor(a);
                e.requestFocus();
                e.setSelection(0, e.getText().getColumnCount(0));
                e.insertText(".", 1);
                e.getComponent(EditorAutoCompletion.class).requireCompletion();
            });
            SystemClock.sleep(750);
            s.onActivity(a -> {
                EditorAutoCompletion popup = editor(a).getComponent(EditorAutoCompletion.class);
                assertTrue(popup.isShowing());
                assertTrue(popup.select(0));
                assertEquals("gg.searchNumber('10', gg.TYPE_AUTO", editor(a).getText().toString());
            });
        }
    }

    @Test public void cursorAndUnsavedDraftSurviveClosing() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("a=1\nb=2")) {
            s.onActivity(a -> {
                CodeEditor e = editor(a);
                e.setSelection(1, 1);
                e.insertText("b", 1);
            });
        }
        Context context = ApplicationProvider.getApplicationContext();
        String key = java.util.UUID.nameUUIDFromBytes(script.getCanonicalPath().getBytes(StandardCharsets.UTF_8)).toString();
        File draft = new File(context.getNoBackupFilesDir(), "lua-drafts/" + key + ".lua");
        long deadline = SystemClock.uptimeMillis() + 2000;
        while (!draft.isFile() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(40);
        assertEquals("a=1\nbb=2", new String(Files.readAllBytes(draft.toPath()), StandardCharsets.UTF_8));
        assertEquals("a=1\nb=2", new String(Files.readAllBytes(script.toPath()), StandardCharsets.UTF_8));
        try (ActivityScenario<CodeEditorLua> s = ActivityScenario.launch(
                new Intent(context, CodeEditorLua.class).putExtra("path", script.getParent()))) {
            AccessibilityNodeInfo restore = awaitRestoreButton();
            s.onActivity(a -> {
                assertEquals(1, editor(a).getCursor().getLeftLine());
                assertEquals(2, editor(a).getCursor().getLeftColumn());
            });
            assertTrue(restore.performAction(AccessibilityNodeInfo.ACTION_CLICK));
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            s.onActivity(a -> {
                assertEquals("a=1\nbb=2", editor(a).getText().toString());
                editor(a).undo();
                assertEquals("a=1\nb=2", editor(a).getText().toString());
            });
        }
    }

    private static AccessibilityNodeInfo awaitRestoreButton() {
        android.app.UiAutomation ui = androidx.test.platform.app.InstrumentationRegistry
                .getInstrumentation().getUiAutomation();
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("恢复到编辑器")) {
                    if (node.isVisibleToUser() && node.isClickable() && node.isEnabled()) return node;
                }
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("未找到可点击的草稿恢复按钮");
    }

    @Test public void dirtyUndoAndSave() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("a=1")) {
            s.onActivity(a -> {
                TextView title = a.findViewById(R.id.editor_filename);
                CodeEditor e = editor(a);
                e.setSelection(0, 3);
                e.insertText("2", 1);
                assertTrue(title.getText().toString().contains("•"));
                e.undo();
                assertEquals("code.lua", title.getText().toString());
                e.insertText("3", 1);
                a.findViewById(R.id.btn_save).performClick();
                assertEquals("code.lua", title.getText().toString());
            });
            assertEquals("a=13", new String(Files.readAllBytes(script.toPath()), StandardCharsets.UTF_8));
        }
    }

    @Test public void hintTracksNestedArguments() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("")) {
            s.onActivity(a -> editor(a).insertText("gg.searchNumber('1,2', ", 23));
            SystemClock.sleep(600);
            s.onActivity(a -> assertTrue(a.<TextView>findViewById(R.id.lua_parameter_hint)
                    .getText().toString().contains("2/7")));
        }
    }

    @Test public void snippetSelectsPlaceholderAndTabMovesInsideBody() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("    ")) {
            s.onActivity(a -> {
                CodeEditor e = editor(a);
                e.requestFocus();
                e.setSelection(0, 4);
                e.insertText("if", 2);
                e.getComponent(EditorAutoCompletion.class).requireCompletion();
            });
            SystemClock.sleep(650);
            s.onActivity(a -> {
                ArrayList<View> items = new ArrayList<>();
                editor(a).getComponent(EditorAutoCompletion.class).getPopup().getContentView()
                        .findViewsWithText(items, "if … then", View.FIND_VIEWS_WITH_TEXT);
                assertFalse(items.isEmpty());
                View row = items.get(0);
                while (row.getId() != R.id.completion_header) row = (View) row.getParent();
                row.performClick();
            });
            SystemClock.sleep(200);
            s.onActivity(a -> {
                CodeEditor e = editor(a);
                assertTrue(e.getText().toString(), e.getText().toString().startsWith("    if 条件 then\n"));
                assertEquals("    end", e.getText().getLineString(2));
                assertTrue(e.getCursor().isSelected());
                ArrayList<View> keys = new ArrayList<>();
                a.findViewById(R.id.symbol_container).findViewsWithText(keys, "Tab", View.FIND_VIEWS_WITH_TEXT);
                keys.get(0).performClick();
                assertEquals(1, e.getCursor().getLeftLine());
            });
        }
    }
}
