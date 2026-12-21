package mituran.gglua.tool.tutorial;

import android.app.Activity;
import android.content.Intent;
import android.os.SystemClock;
import android.text.Spanned;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import io.noties.markwon.image.AsyncDrawableSpan;
import mituran.gglua.tool.MarkdownViewerActivity;
import mituran.gglua.tool.R;

import static org.junit.Assert.*;

public class PracticeReaderTest {
    private static void await(ActivityScenario<?> scene, String message, Predicate<Activity> check) {
        long deadline = SystemClock.elapsedRealtime() + 12000;
        AtomicBoolean ready = new AtomicBoolean();
        do {
            scene.onActivity(a -> ready.set(check.test(a)));
            if (ready.get()) return;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail(message);
    }

    private static String text(Activity a, int id) {
        return ((TextView) a.findViewById(id)).getText().toString();
    }

    private static void open(ActivityScenario<?> scene, String title) {
        scene.onActivity(a -> ((EditText) a.findViewById(R.id.directory_query)).setText(title));
        await(scene, title, a -> {
            RecyclerView list = a.findViewById(R.id.chapter_recycler);
            RecyclerView.ViewHolder first = list.findViewHolderForAdapterPosition(0);
            return !list.hasPendingAdapterUpdates() && first != null && first.itemView.performClick();
        });
        scene.onActivity(a -> a.findViewById(R.id.search_close).performClick());
    }

    private static void capture(String name) throws Exception {
        if (!"yes".equals(InstrumentationRegistry.getArguments().getString("capture"))) return;
        var test = InstrumentationRegistry.getInstrumentation();
        test.waitForIdleSync();
        SystemClock.sleep(450);
        try (FileOutputStream stream = new FileOutputStream(
                new File(test.getTargetContext().getCacheDir(), name + ".png"))) {
            test.getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream);
        }
    }

    @Test public void editRunSearchRestoreAndStopInChapter() throws Exception {
        try (var scene = ActivityScenario.launch(GGTutorialActivity.class)) {
            open(scene, "第九章：使用脚本");
            scene.onActivity(a -> {
                assertEquals(View.GONE, a.findViewById(R.id.practice_output).getVisibility());
                assertTrue(text(a, R.id.practice_source).contains("count = 3"));
                a.findViewById(R.id.practice_run).performClick();
            });
            await(scene, "example result", a -> a.findViewById(R.id.practice_output).isShown());
            scene.onActivity(a -> assertEquals("第 1 次练习\n第 2 次练习\n第 3 次练习", text(a, R.id.practice_output)));
            capture("practice");
            scene.onActivity(a -> {
                ((EditText) a.findViewById(R.id.practice_source)).setText("print('练习草稿')");
                ((EditText) a.findViewById(R.id.search_input)).setText("练习草稿");
                assertEquals("1/1", text(a, R.id.search_counter));
                a.findViewById(R.id.search_close).performClick();
                a.findViewById(R.id.chapter_prev).performClick();
                a.findViewById(R.id.chapter_next).performClick();
                assertEquals("print('练习草稿')", text(a, R.id.practice_source));
                a.findViewById(R.id.practice_run).performClick();
            });
            await(scene, "edited result", a -> a.findViewById(R.id.practice_output).isShown());
            scene.recreate();
            scene.onActivity(a -> {
                assertEquals("练习草稿", text(a, R.id.practice_output));
                a.findViewById(R.id.practice_reset).performClick();
                assertTrue(text(a, R.id.practice_source).contains("count = 3"));
                ((EditText) a.findViewById(R.id.practice_source)).setText("while true do end");
                a.findViewById(R.id.practice_run).performClick();
                assertEquals("停止", text(a, R.id.practice_run));
                a.findViewById(R.id.practice_run).performClick();
                assertEquals("已停止运行", text(a, R.id.practice_output));
            });
        }
    }

    @Test public void assetImagesAndToolbarPractice() throws Exception {
        try (var scene = ActivityScenario.launch(GGTutorialActivity.class)) {
            open(scene, "第二章：基础知识");
            int[] imageCounts = {1, 3, 7, 4, 2, 0, 4};
            for (int index = 0; index < imageCounts.length; index++) {
                if (index > 0) scene.onActivity(a -> a.findViewById(R.id.chapter_next).performClick());
                int count = imageCounts[index];
                if (count == 0) continue;
                await(scene, "chapter " + (index + 2) + " images", a -> {
                    Spanned content = (Spanned) ((TextView) a.findViewById(R.id.content_text)).getText();
                    AsyncDrawableSpan[] images = content.getSpans(0, content.length(), AsyncDrawableSpan.class);
                    for (AsyncDrawableSpan image : images) {
                        if (!image.getDrawable().hasResult()) return false;
                    }
                    return images.length == count;
                });
                if (index == 1) capture("practice-images");
            }
            scene.onActivity(a -> {
                assertNull(a.findViewById(R.id.practice_source));
                a.findViewById(R.id.action_practice).performClick();
                assertTrue(text(a, R.id.practice_source).contains("print"));
            });
            await(scene, "toolbar scrolls to editor", a -> a.findViewById(R.id.practice_source)
                    .getGlobalVisibleRect(new android.graphics.Rect()));
        }
    }

    @Test public void functionExamplesAreEditableAndPrototypesStayInTheText() {
        try (var scene = ActivityScenario.launch(GGFunctionDocumentViewActivity.class)) {
            open(scene, "前言与概论");
            scene.onActivity(a -> {
                assertTrue(text(a, R.id.practice_source).contains("local name"));
                a.findViewById(R.id.chapter_next).performClick();
                assertTrue(text(a, R.id.content_text).contains("int alert("));
                assertTrue(text(a, R.id.practice_source).startsWith("gg.alert("));
                a.findViewById(R.id.practice_run).performClick();
            });
            await(scene, "alert output", a -> a.findViewById(R.id.practice_output).isShown());
            scene.onActivity(a -> assertTrue(text(a, R.id.practice_output).startsWith("[gg.alert] script ended")));
        }
    }

    @Test public void pluginRendersOnlyExplicitPracticeBlocks() {
        Intent intent = new Intent(InstrumentationRegistry.getInstrumentation().getTargetContext(),
                MarkdownViewerActivity.class).putExtra("content",
                "# A\n\n```lua\nint alert()\n```\n\n```lua runner\nprint('a')\n```\n\nB\n\n~~~runner\nprint('b')\n~~~\n\nC");
        try (ActivityScenario<Activity> scene = ActivityScenario.launch(intent)) {
            scene.onActivity(a -> {
                MarkdownPreview preview = a.findViewById(R.id.plugin_preview);
                assertEquals(5, preview.getChildCount());
                assertTrue(text(a, R.id.content_text).contains("int alert()"));
                assertEquals("print('a')", text(a, R.id.practice_source));
                assertEquals("print('b')", ((EditText) preview.getChildAt(3)
                        .findViewById(R.id.practice_source)).getText().toString());
                assertEquals(View.GONE, a.findViewById(R.id.practice_output).getVisibility());
            });
        }
    }
}
