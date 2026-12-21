package mituran.gglua.tool;

import android.content.Context;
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
