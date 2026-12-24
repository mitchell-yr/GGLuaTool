package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import io.github.rosemoe.sora.widget.CodeEditor;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.zip.ZipFile;
import mituran.gglua.tool.R;

public final class PracticeCheck extends WorkbenchCheck {
    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            await("foreground", () -> current instanceof PracticeActivity);
            SharedPreferences prefs = PracticeRecord.data(getTargetContext());
            check(getTargetContext().getPackageName().endsWith(".check"), "wrong package");
            if (prefs.contains("id")) {
                prefs.edit().clear().commit();
                Activity old = current;
                runOnMainSync(old::recreate);
                await("new launcher", () -> current != old);
            }
            text("同意记录并创建练习项目");
            capture("welcome");
            click("同意记录并创建练习项目");
            text("开始任务 1");
            capture("task");
            folder = PracticeRecord.project(getTargetContext());
            click("开始任务 1");
            click("新建模块");
            click("简易模式 · 选择功能配方");
            change("基址偏移修改", "我的练习");
            click("预览完整源码");
            await("preview", () -> prefs.getBoolean("preview0", false));
            click("保存并编辑");
            await("editor", () -> current instanceof CppSourceEditorActivity);
            CppProject project = CppProject.openExisting(folder);
            String id = project.modules.get(1).id;
            build(project, id, 0);
            long before = project.byId(id).builtAt;
            rate(0);
            check(prefs.getBoolean("exact0",false), "initial compile not recognized");

            click("开始任务 2");
            click("新建模块");
            click("简易模式 · 选择功能配方");
            change("基址偏移修改", "纠错练习");
            change("0x12345678", "4294967296");
            click("预览完整源码");
            await("error screenshot", () -> prefs.getBoolean("range", false));
            change("4294967296", "0x12345678");
            click("预览完整源码");
            await("corrected", () -> prefs.getBoolean("preview1", false));
            click("返回修改");
            text("纠错练习");
            runOnMainSync(() -> current.onBackPressed());
            click("放弃");
            await("workbench", () -> current instanceof CppProjectActivity);
            rate(1);
            click("开始任务 3");
            text("我的练习");
            runOnMainSync(() -> ((CppProjectActivity) current).editModule(project.byId(id)));
            await("reopen", () -> current instanceof CppSourceEditorActivity);
            main(() -> {
                CodeEditor editor = current.findViewById(R.id.editor);
                editor.setText(editor.getText().toString().replace(PracticeRecord.OLD, PracticeRecord.NEW));
                return true;
            });
            build(project, id, before);
            rate(2);
            text("导出记录 ZIP");
            capture("summary");
            check(prefs.getBoolean("exact2", false), "second compile not recognized");
            File output = new File(getTargetContext().getFilesDir(), "smoke.zip");
            try (FileOutputStream f = new FileOutputStream(output)) { PracticeRecord.write(getTargetContext(), f); }
            try (ZipFile zip = new ZipFile(output)) {
                check(zip.size() == 2 && zip.getEntry("range.png").getSize() > 500, "screenshot");
                File md = File.createTempFile("report", ".md", folder);
                Files.copy(zip.getInputStream(zip.getEntry("report.md")), md.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                String reportText = CppProject.readText(md);
                check(reportText.contains("自动化测试数据") && reportText.contains("+" + PracticeRecord.NEW)
                        && reportText.contains("-" + PracticeRecord.OLD) && reportText.contains("经提示完成")
                        && reportText.contains("未完成") && reportText.contains("独立完成")
                        && reportText.contains(prefs.getString("sha0", "missing"))
                        && reportText.contains(prefs.getString("sha2", "missing")), "incomplete report");
            }
            log.append("three tasks, reports, PNG and source diff PASS\nPRACTICE PASS\n");
            result = Activity.RESULT_OK;
        } catch (Throwable e) { log.append(Log.getStackTraceString(e)); }
        report.putString("stream", log.toString());
        finish(result, report);
    }

    private void rate(int step) throws Exception {
        runOnMainSync(() -> current.findViewById(R.id.cpp_back).performClick());
        await("activity", () -> current instanceof PracticeActivity);
        click("观察者记录");
        android.widget.RadioButton rating = (android.widget.RadioButton) text(PracticeRecord.RESULTS[step]);
        main(() -> {
            rating.performClick();
            check(rating.isChecked(), "rating did not change");
            return true;
        });
        main(() -> {
            EditText notes = (EditText) find(rating.getRootView(), v -> v instanceof EditText);
            check(notes != null, "notes");
            notes.setText("自动化测试 " + step);
            return true;
        });
        click(step < 2 ? "保存并继续" : "完成记录");
    }

    private void capture(String name) throws Exception {
        SystemClock.sleep(400);
        main(() -> {
            View v = current.getWindow().getDecorView();
            Bitmap image = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
            v.draw(new Canvas(image));
            try (FileOutputStream out = getTargetContext().openFileOutput(name + ".png", 0)) {
                image.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            image.recycle();
            return true;
        });
    }
}
