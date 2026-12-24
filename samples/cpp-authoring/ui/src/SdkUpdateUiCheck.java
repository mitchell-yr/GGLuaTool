package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import mituran.gglua.tool.R;

/** Exercises the real SDK update plan dialog and confirms the atomic backup/update. */
public final class SdkUpdateUiCheck extends WorkbenchCheck {
    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            await("foreground launch", () -> current instanceof CppProjectActivity);
            folder = new File(current.getIntent().getStringExtra("path"));
            final CppProject project = CppProject.openExisting(folder);
            final byte[] old = ("// user customized v0\ninline constexpr int kApiVersion = 0;\n"
                    + "// removed by update\n").getBytes(StandardCharsets.UTF_8);
            check(CppMemorySdk.installScriptHeader(project, old), "could not seed old SDK");
            File target = new File(project.includeDir, "ggtool.h");
            File backup = new File(project.includeDir, "ggtool.h.v0.bak");
            File search = new File(project.includeDir, "ggsearch.h");
            File host = new File(project.includeDir, "gghost.h");
            byte[] searchBefore = search.isFile() ? Files.readAllBytes(search.toPath()) : null;
            byte[] hostBefore = host.isFile() ? Files.readAllBytes(host.toPath()) : null;
            final View env = current.findViewById(R.id.cpp_environment);
            main(() -> env.performClick());
            click("更新 SDK 副本");
            text("备份并更新");
            View plan = text("取消");
            log.append("plan dialog shown, confirm button found\n");
            Bitmap shot = getUiAutomation().takeScreenshot();
            if (shot != null) {
                File out = new File(getTargetContext().getExternalFilesDir(null), "sdk-update-dialog.png");
                try (FileOutputStream stream = new FileOutputStream(out)) {
                    shot.compress(Bitmap.CompressFormat.PNG, 100, stream);
                }
                log.append("screenshot=").append(out.getAbsolutePath()).append('\n');
            }
            check(!backup.exists(), "backup existed before confirm");
            byte[] expected = CppMemorySdk.scriptHeader(getTargetContext());
            click("备份并更新");
            await("sdk atomically updated", () -> java.util.Arrays.equals(expected,
                    Files.readAllBytes(target.toPath())));
            waitForIdleSync();
            check(java.util.Arrays.equals(old, Files.readAllBytes(backup.toPath())), "backup bytes differ");
            check(searchBefore == null || java.util.Arrays.equals(searchBefore, Files.readAllBytes(search.toPath())),
                    "ggsearch.h changed");
            check(hostBefore == null || java.util.Arrays.equals(hostBefore, Files.readAllBytes(host.toPath())),
                    "gghost.h changed");
            log.append("backup=ggtool.h.v0.bak bytes=").append(old.length).append('\n');
            log.append("updated bytes=").append(expected.length).append(" ggsearch/gghost unchanged\n");
            log.append("SDK UPDATE UI PASS\n");
            result = Activity.RESULT_OK;
        } catch (Throwable error) {
            log.append(Log.getStackTraceString(error));
        }
        report.putString("stream", log.toString());
        finish(result, report);
    }
}
