package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** A recipe save with an outdated SDK offers the confirmed backup/update action. */
public final class RecipeSdkActionCheck extends WorkbenchCheck {
    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            await("foreground launch", () -> current instanceof CppProjectActivity);
            folder = new File(current.getIntent().getStringExtra("path"));
            CppProject project = CppProject.openExisting(folder);
            byte[] old = "// user old v0\ninline constexpr int kApiVersion = 0;\n".getBytes(StandardCharsets.UTF_8);
            check(CppMemorySdk.installScriptHeader(project, old), "could not seed old SDK");
            int before = project.srcDir.listFiles((dir, name) -> name.endsWith(".cpp")).length;
            click("新建模块");
            click("简易模式 · 选择功能配方");
            click("预览完整源码");
            await("recipe preview", () -> current instanceof CppRecipeActivity);
            click("保存并编辑");
            text("更新 SDK 副本");
            text("保存失败，已保留输入");
            log.append("outdated SDK failure offers explicit update action\n");
            click("更新 SDK 副本");
            text("备份并更新");
            click("备份并更新");
            byte[] expected = CppMemorySdk.scriptHeader(getTargetContext());
            File target = new File(project.includeDir, "ggtool.h");
            File backup = new File(project.includeDir, "ggtool.h.v0.bak");
            await("recipe SDK updated", () -> java.util.Arrays.equals(expected, Files.readAllBytes(target.toPath())));
            waitForIdleSync();
            check(java.util.Arrays.equals(old, Files.readAllBytes(backup.toPath())), "backup mismatch");
            int after = project.srcDir.listFiles((dir, name) -> name.endsWith(".cpp")).length;
            check(before == after, "updating SDK must not auto-save incomplete recipe");
            log.append("backup=ggtool.h.v0.bak updated=").append(expected.length)
                    .append(" sourceModules=").append(after).append(" (not auto-saved)\n");
            log.append("RECIPE SDK ACTION PASS\n");
            result = Activity.RESULT_OK;
        } catch (Throwable error) {
            log.append(Log.getStackTraceString(error));
        }
        report.putString("stream", log.toString());
        finish(result, report);
    }
}
