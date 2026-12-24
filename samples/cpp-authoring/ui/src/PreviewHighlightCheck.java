package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import io.github.rosemoe.sora.widget.CodeEditor;
import java.io.File;
import java.io.FileOutputStream;

/** Opens the real simple-recipe preview and records whether read-only TextMate is shown. */
public final class PreviewHighlightCheck extends WorkbenchCheck {
    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            await("foreground launch", () -> current instanceof CppProjectActivity);
            folder = new File(current.getIntent().getStringExtra("path"));
            click("新建模块");
            click("简易模式 · 选择功能配方");
            click("预览完整源码");
            await("recipe preview", () -> current instanceof CppRecipeActivity);
            waitForIdleSync();
            View found = main(() -> find(current.getWindow().getDecorView(),
                    view -> view instanceof CodeEditor));
            check(found instanceof CodeEditor, "preview did not use Sora CodeEditor");
            CodeEditor editor = (CodeEditor) found;
            String content = main(() -> editor.getText().toString());
            check(content.contains("namespace recipe {") && content.contains("GG_MODULE(run)"),
                    "preview is not the complete generated source");
            check(!editor.isEditable(), "preview editor must be read-only");
            check(editor.getColorScheme() != null, "preview has no TextMate colour scheme");
            log.append("Sora preview visible=true editable=false chars=").append(content.length())
                    .append(" scheme=").append(editor.getColorScheme().getClass().getName()).append('\n');
            Bitmap shot = getUiAutomation().takeScreenshot();
            check(shot != null, "screenshot unavailable");
            File dir = new File(getTargetContext().getExternalFilesDir(null), "preview-highlight");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cannot create screenshot dir");
            File out = new File(dir, "preview.png");
            try (FileOutputStream stream = new FileOutputStream(out)) {
                check(shot.compress(Bitmap.CompressFormat.PNG, 100, stream), "png encode failed");
            }
            log.append("screenshot=").append(out.getAbsolutePath()).append('\n');
            log.append("PREVIEW HIGHLIGHT PASS\n");
            result = Activity.RESULT_OK;
        } catch (Throwable error) {
            log.append(Log.getStackTraceString(error));
        }
        report.putString("stream", log.toString());
        finish(result, report);
    }
}
