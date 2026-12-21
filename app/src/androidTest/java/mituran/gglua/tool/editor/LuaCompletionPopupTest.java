package mituran.gglua.tool.editor;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.LinearLayout;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import mituran.gglua.tool.CodeEditorLua;
import mituran.gglua.tool.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class LuaCompletionPopupTest {
    // Keep the incomplete statement above the cursor from the reported example.
    private static final String SOURCE = "local a = 1\nlocal b = 2\nif (a=1) end\n";

    @Test public void imeDotShowsGgMembers() throws Exception {
        checkPopup("gg", ".", "searchNumber", "gg.searchNumber(\"\", gg.TYPE_AUTO)");
    }

    @Test public void symbolBarDotShowsGgMembers() throws Exception {
        checkPopup("gg", null, "searchNumber", "gg.searchNumber(\"\", gg.TYPE_AUTO)");
    }

    @Test public void rapidTypingShowsGgMembers() throws Exception {
        checkPopup("", "gg.", "searchNumber", "gg.searchNumber(\"\", gg.TYPE_AUTO)");
    }

    @Test public void rapidTypingFiltersByInitials() throws Exception {
        checkPopup("", "gg.sN", "searchNumber", "gg.searchNumber(\"\", gg.TYPE_AUTO)");
    }

    @Test public void rapidTypingInsertsConstantWithoutParentheses() throws Exception {
        checkPopup("", "gg.TYPE_DW", "TYPE_DWORD", "gg.TYPE_DWORD");
    }

    @Test public void luaLibraryCompletionStillWorks() throws Exception {
        checkPopup("", "prin", "print", "print");
    }

    private void checkPopup(String initial, String keys, String candidate, String expected) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File project = Files.createTempDirectory(context.getCacheDir().toPath(), "completion").toFile();
        File script = new File(project, "code.lua");
        Files.write(script.toPath(), (SOURCE + initial).getBytes(StandardCharsets.UTF_8));
        Intent intent = new Intent(context, CodeEditorLua.class).putExtra("path", project.getPath());
        try (ActivityScenario<CodeEditorLua> scenario = ActivityScenario.launch(intent)) {
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.requestFocus();
                if (initial.isEmpty()) {
                    editor.setSelection(2, editor.getText().getColumnCount(2));
                    editor.insertText("\n", 1);
                } else {
                    editor.setSelection(3, initial.length());
                }
                if (keys == null) {
                    LinearLayout symbols = activity.findViewById(R.id.symbol_container);
                    assertTrue(symbols.getChildAt(1).performClick());
                } else {
                    InputConnection ime = editor.onCreateInputConnection(new EditorInfo());
                    for (int i = 0; i < keys.length(); i++) {
                        assertTrue(ime.commitText(keys.substring(i, i + 1), 1));
                    }
                }
                assertEquals(initial + (keys == null ? "." : keys), editor.getText().getLineString(3));
            });
            AtomicBoolean visible = new AtomicBoolean();
            long stop = SystemClock.uptimeMillis() + 3000;
            do {
                SystemClock.sleep(50);
                scenario.onActivity(activity -> {
                    CodeEditor editor = activity.findViewById(R.id.editor);
                    EditorAutoCompletion popup = editor.getComponent(EditorAutoCompletion.class);
                    if (!popup.isShowing()) return;
                    ArrayList<View> rows = new ArrayList<>();
                    popup.getPopup().getContentView().findViewsWithText(rows, candidate, View.FIND_VIEWS_WITH_TEXT);
                    visible.set(rows.stream().anyMatch(View::isShown));
                });
            } while (!visible.get() && SystemClock.uptimeMillis() < stop);
            assertTrue("Missing visible candidate " + candidate, visible.get());
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                assertTrue(editor.getComponent(EditorAutoCompletion.class).select(0));
                assertEquals(SOURCE + expected, editor.getText().toString());
                int caret = expected.contains("\"") ? expected.indexOf('"') + 1 : expected.length();
                assertEquals(caret, editor.getCursor().getLeftColumn());
            });
        } finally {
            script.delete();
            project.delete();
        }
    }
}
