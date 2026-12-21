package mituran.gglua.tool;

import android.content.Context;
import android.os.SystemClock;
import android.widget.TextView;
import android.widget.Button;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.content.Intent;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import io.github.rosemoe.sora.widget.CodeEditor;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LuaEditingTest {
    private ActivityScenario<CodeEditorLua> launch(String source) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File dir = Files.createTempDirectory(context.getCacheDir().toPath(), "actions").toFile();
        Files.write(new File(dir, "code.lua").toPath(), source.getBytes(StandardCharsets.UTF_8));
        return ActivityScenario.launch(new Intent(context, CodeEditorLua.class).putExtra("path", dir.getPath()));
    }

    @Test public void stopInfiniteLoopAndRejectDuplicateRun() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("while true do end")) {
            TextView[] log = new TextView[1];
            Button[] button = new Button[1];
            s.onActivity(a -> {
                log[0] = a.findViewById(R.id.log_text_view);
                button[0] = a.findViewById(R.id.btn_run_script);
                a.runScript(false);
                a.runScript(false);
                assertEquals("停止运行", button[0].getText().toString());
            });
            SystemClock.sleep(400);
            s.onActivity(a -> button[0].performClick());
            SystemClock.sleep(800);
            s.onActivity(a -> {
                String text = log[0].getText().toString();
                assertTrue(text, text.contains("已停止") && text.contains(" ms"));
                assertFalse(text.contains("执行完成"));
                assertEquals("运行脚本", button[0].getText().toString());
            });
        }
    }

    @Test public void selectionOnlyAndRuntimeLineLinks() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("error('ignored')\nprint(33 // 2)")) {
            TextView[] log = new TextView[1];
            s.onActivity(a -> {
                log[0] = a.findViewById(R.id.log_text_view);
                CodeEditor e = a.findViewById(R.id.editor);
                e.setSelectionRegion(1, 0, 1, e.getText().getColumnCount(1));
                a.runScript(true);
            });
            SystemClock.sleep(800);
            s.onActivity(a -> {
                String output = log[0].getText().toString();
                assertTrue(output, output.contains("执行完成") && output.contains("16"));
                assertFalse(output.contains("ignored"));
                a.closeLog();
                CodeEditor e = a.findViewById(R.id.editor);
                e.setText("local x=1\nerror('bad')");
                a.runScript(false);
            });
            SystemClock.sleep(800);
            s.onActivity(a -> {
                Spanned output = (Spanned) log[0].getText();
                assertTrue(output.toString(), output.toString().contains("执行失败"));
                assertFalse(output.toString().contains("执行完成"));
                ClickableSpan[] links = output.getSpans(0, output.length(), ClickableSpan.class);
                assertTrue(output.toString(), links.length > 0);
                links[0].onClick(log[0]);
                assertEquals(1, a.<CodeEditor>findViewById(R.id.editor).getCursor().getLeftLine());
            });
        }
    }

    @Test public void lineMovesAndDeletionPreserveNeighbors() throws Exception {
        try (ActivityScenario<CodeEditorLua> s = launch("a\nb\nc")) {
            s.onActivity(a -> {
                CodeEditor e = a.findViewById(R.id.editor);
                e.setSelection(1, 0);
                LuaLineActions.apply(e, LuaLineActions.Action.UP);
                assertEquals("b\na\nc", e.getText().toString());
                LuaLineActions.apply(e, LuaLineActions.Action.DOWN);
                assertEquals("a\nb\nc", e.getText().toString());
                LuaLineActions.apply(e, LuaLineActions.Action.DUPLICATE);
                assertEquals("a\nb\nb\nc", e.getText().toString());
                LuaLineActions.apply(e, LuaLineActions.Action.DELETE);
                assertEquals("a\nb\nc", e.getText().toString());
            });
        }
    }

    @Test public void definitionAndFoldingKeepSourceUntouched() throws Exception {
        String text = "local a = 1\nif a then\n    print(a)\nend";
        try (ActivityScenario<CodeEditorLua> s = launch(text)) {
            s.onActivity(a -> {
                CodeEditor e = a.findViewById(R.id.editor);
                e.setSelection(2, 10);
                LuaNavigation navigation = new LuaNavigation(a, e, null);
                navigation.definition();
                assertEquals(0, e.getCursor().getLeftLine());
                assertEquals(6, e.getCursor().getLeftColumn());
                assertTrue(e.isHighlightBracketPair());
                navigation.folds();
                assertEquals(text, e.getText().toString());
            });
        }
    }
}
