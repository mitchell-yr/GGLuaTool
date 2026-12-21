package mituran.gglua.tool.editor;

import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import mituran.gglua.tool.CodeEditorLua;
import mituran.gglua.tool.R;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class LuaCompletionPopupTest {
    // Keep the incomplete statement above the cursor from the reported example.
    private static final String SOURCE = "local a = 1\nlocal b = 2\nif (a=1) end\n";

    @Test public void imeDotShowsGgMembers() throws Exception {
        checkPopup("gg", ".", "searchNumber", "gg.searchNumber(\"|\", gg.TYPE_AUTO)");
    }

    @Test public void symbolBarDotShowsGgMembers() throws Exception {
        checkPopup("gg", null, "searchNumber", "gg.searchNumber(\"|\", gg.TYPE_AUTO)");
    }

    @Test public void rapidTypingShowsGgMembers() throws Exception {
        checkPopup("", "gg.", "searchNumber", "gg.searchNumber(\"|\", gg.TYPE_AUTO)");
    }

    @Test public void rapidTypingFiltersByInitials() throws Exception {
        checkPopup("", "gg.sN", "searchNumber", "gg.searchNumber(\"|\", gg.TYPE_AUTO)");
    }

    @Test public void rapidTypingInsertsConstantWithoutParentheses() throws Exception {
        checkPopup("", "gg.TYPE_DW", "TYPE_DWORD", "gg.TYPE_DWORD");
    }

    @Test public void luaLibraryCompletionStillWorks() throws Exception {
        checkPopup("", "prin", "print", "print");
    }

    @Test public void customIdentifiersStillComplete() throws Exception {
        checkPopup("", "customCou", "customCounter", "customCounter");
    }

    @Test public void singleLetterPrioritizesIf() throws Exception {
        checkPopup("", "i", "if", "if");
    }

    @Test public void endKeywordIsInsertedWithoutParentheses() throws Exception {
        checkPopup("", "en", "end", "end", scenario ->
                tap(scenario, "end", R.id.completion_summary));
    }

    @Test public void thenAndElseifAreAvailable() throws Exception {
        checkPopup("", "th", "then", "then");
        checkPopup("", "elsei", "elseif", "elseif");
    }

    @Test public void ioDotOffersFileOpenWithEditableFilename() throws Exception {
        checkPopup("io", ".", "open", "io.open(\"|\")", scenario ->
                tap(scenario, "open", R.id.completion_name));
    }

    @Test public void stringFormatPlacesCaretInsideParentheses() throws Exception {
        checkPopup("", "string.for", "format", "string.format(|)");
    }

    @Test public void moduleFieldsAndNoArgCallsPutCaretAtEnd() throws Exception {
        checkPopup("", "math.pi", "pi", "math.pi");
        checkPopup("", "os.cl", "clock", "os.clock()");
    }

    @Test public void tappingSecondRowInsertsThatTemplate() throws Exception {
        checkPopup("gg", ".", "searchAddress", "gg.searchAddress(\"|\", -1, gg.TYPE_AUTO)", scenario ->
                tap(scenario, "searchAddress", R.id.completion_name));
    }

    @Test public void parameterToggleDoesNotInsertOrDismissSingleMatch() throws Exception {
        checkPopup("", "gg.searchN", "searchNumber", "gg.searchNumber(\"|\", gg.TYPE_AUTO)", scenario -> {
            checkDetails(scenario, false);
            tap(scenario, "searchNumber", R.id.completion_toggle);
            checkDetails(scenario, true);
            scenario.onActivity(activity -> {
                LinearLayout rows = popupContent(activity).findViewById(R.id.completion_parameters);
                assertEquals(7, rows.getChildCount());
                checkParameter(rows, 0, "text", "必填", "");
                checkParameter(rows, 1, "type", "默认", "gg.TYPE_AUTO");
                checkParameter(rows, 2, "encrypted", "默认", "false");
                checkParameter(rows, 3, "sign", "默认", "gg.SIGN_EQUAL");
                checkParameter(rows, 6, "limit", "默认", "0");
            });
            tap(scenario, "searchNumber", R.id.completion_toggle);
            checkDetails(scenario, false);
            tap(scenario, "searchNumber", R.id.completion_summary);
        });
    }

    @Test public void expandingSecondCandidateUsesItsOwnParameters() throws Exception {
        checkPopup("gg", ".", "searchAddress", "gg.searchAddress(\"|\", -1, gg.TYPE_AUTO)", scenario -> {
            tap(scenario, "searchNumber", R.id.completion_toggle);
            tap(scenario, "searchNumber", R.id.completion_toggle);
            tap(scenario, "searchAddress", R.id.completion_toggle);
            scenario.onActivity(activity -> {
                ArrayList<View> panels = new ArrayList<>();
                popupContent(activity).findViewsWithText(panels, "mask", View.FIND_VIEWS_WITH_TEXT);
                assertTrue(panels.stream().anyMatch(View::isShown));
                View panel = panels.get(0);
                while (panel.getId() != R.id.completion_signature) panel = (View) panel.getParent();
                android.graphics.Rect visible = new android.graphics.Rect();
                assertTrue(panel.getLocalVisibleRect(visible));
                assertEquals(panel.getHeight(), visible.height());
            });
            tap(scenario, "searchAddress", R.id.completion_name);
        });
    }

    @Test public void optionalLibraryArgumentUsesItsOwnRow() throws Exception {
        checkPopup("", "io.op", "open", "io.open(\"|\")", scenario -> {
            tap(scenario, "open", R.id.completion_toggle);
            scenario.onActivity(activity -> {
                LinearLayout rows = popupContent(activity).findViewById(R.id.completion_parameters);
                assertEquals(2, rows.getChildCount());
                checkParameter(rows, 0, "filename", "必填", "");
                checkParameter(rows, 1, "mode", "可选", "");
            });
            tap(scenario, "open", R.id.completion_name);
        });
    }

    @Test public void longSignatureKeepsHeaderAccessible() throws Exception {
        checkPopup("", "gg.getResults", "getResults", "gg.getResults(|100)", scenario -> {
            tap(scenario, "getResults", R.id.completion_toggle);
            swipeParameters(scenario);
            scenario.onActivity(activity -> {
                ScrollView panel = popupContent(activity).findViewById(R.id.completion_signature);
                LinearLayout rows = panel.findViewById(R.id.completion_parameters);
                assertEquals(9, rows.getChildCount());
                checkParameter(rows, 8, "pointer", "默认", "nil");
                assertTrue(panel.getScrollY() > 0);
                assertTrue(rows.getChildAt(8).getLocalVisibleRect(new android.graphics.Rect()));
            });
            tap(scenario, "getResults", R.id.completion_toggle);
            tap(scenario, "getResults", R.id.completion_name);
        });
    }

    private static void swipeParameters(ActivityScenario<CodeEditorLua> scenario) {
        android.graphics.Rect bounds = new android.graphics.Rect();
        scenario.onActivity(activity -> {
            View panel = popupContent(activity).findViewById(R.id.completion_signature);
            int[] origin = new int[2];
            panel.getLocationOnScreen(origin);
            bounds.set(origin[0], origin[1], origin[0] + panel.getWidth(), origin[1] + panel.getHeight());
        });
        long start = SystemClock.uptimeMillis();
        for (int i = 0; i <= 10; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN
                    : i == 10 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    bounds.centerX(), bounds.bottom - bounds.height() * (i + 1) / 12f, 0);
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            getInstrumentation().sendPointerSync(event);
            event.recycle();
            SystemClock.sleep(12);
        }
        SystemClock.sleep(450);
        getInstrumentation().waitForIdleSync();
    }

    private static void checkParameter(LinearLayout rows, int index, String name, String status, String value) {
        View row = rows.getChildAt(index);
        assertEquals(name, row.<TextView>findViewById(R.id.parameter_name).getText().toString());
        assertEquals(status, row.<TextView>findViewById(R.id.parameter_status).getText().toString());
        assertEquals(value, row.<TextView>findViewById(R.id.parameter_default).getText().toString());
    }

    private static View popupContent(CodeEditorLua activity) {
        CodeEditor editor = activity.findViewById(R.id.editor);
        return editor.getComponent(EditorAutoCompletion.class).getPopup().getContentView();
    }

    private static void checkDetails(ActivityScenario<CodeEditorLua> scenario, boolean open) {
        scenario.onActivity(activity -> {
            CodeEditor editor = activity.findViewById(R.id.editor);
            assertEquals(SOURCE + "gg.searchN", editor.getText().toString());
            View content = popupContent(activity);
            assertTrue(content.isShown());
            assertEquals(open, content.findViewById(R.id.completion_signature).isShown());
        });
    }

    private static void tap(ActivityScenario<CodeEditorLua> scenario, String candidate, int target) {
        Point center = new Point();
        scenario.onActivity(activity -> {
            ArrayList<View> names = new ArrayList<>();
            popupContent(activity).findViewsWithText(names, candidate, View.FIND_VIEWS_WITH_TEXT);
            assertTrue("Missing " + candidate, !names.isEmpty());
            View row = names.get(0);
            while (row.getId() != R.id.completion_header) row = (View) row.getParent();
            View view = row.findViewById(target);
            assertTrue(view.isShown() && view.getWidth() > 0 && view.getHeight() > 0);
            // The disclosure arrow rotates on expansion. Its parent stays untransformed.
            int[] point = new int[2];
            ((View) view.getParent()).getLocationOnScreen(point);
            center.set(point[0] + view.getLeft() + view.getWidth() / 2,
                    point[1] + view.getTop() + view.getHeight() / 2);
        });
        long start = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    center.x, center.y, 0);
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            getInstrumentation().sendPointerSync(event);
            event.recycle();
        }
        SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration() + 50);
        getInstrumentation().waitForIdleSync();
    }

    private void checkPopup(String initial, String keys, String candidate, String expected) throws Exception {
        checkPopup(initial, keys, candidate, expected, null);
    }

    private void checkPopup(String initial, String keys, String candidate, String expected,
                            Consumer<ActivityScenario<CodeEditorLua>> touchSelection) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File project = Files.createTempDirectory(context.getCacheDir().toPath(), "completion").toFile();
        File script = new File(project, "code.lua");
        // Keep if/end out of the keyword tests so they cannot come from previous words.
        String source = initial.equals("gg") || (keys != null && keys.startsWith("gg.")) ? SOURCE
                : "local a = 1\nlocal b = 2\nlocal customCounter = 3\n";
        Files.write(script.toPath(), (source + initial).getBytes(StandardCharsets.UTF_8));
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
            if (touchSelection != null) touchSelection.accept(scenario);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                if (touchSelection == null) assertTrue(editor.getComponent(EditorAutoCompletion.class).select(0));
                assertEquals(source + expected.replace("|", ""), editor.getText().toString());
                int caret = expected.contains("|") ? expected.indexOf('|') : expected.length();
                assertEquals(caret, editor.getCursor().getLeftColumn());
            });
        } finally {
            script.delete();
            project.delete();
        }
    }
}
