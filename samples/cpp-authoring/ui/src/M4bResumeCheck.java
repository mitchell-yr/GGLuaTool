package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.inspector.WindowInspector;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/** Second process after adb force-stop: cold recipe reload, manual edit protection and detach. */
public final class M4bResumeCheck extends WorkbenchCheck {
    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            await("cold project launch", () -> current instanceof CppProjectActivity);
            folder = new File(current.getIntent().getStringExtra("path"));
            CppProject project = CppProject.openExisting(folder);
            File config = new File(folder, CppProject.CONFIG);
            check(project.schema() == 2, "cold reopen lost schema 2");
            check(project.modules.size() == 2, "cold reopen module count");
            CppProject.Module module = project.modules.get(1);
            CppAuthoring saved = module.authoring;
            check(saved != null && saved.supported(), "cold reopen lost recipe association");
            check("0x12345679".equals(saved.parameters.getString("newValue")), "cold reopen lost regenerated parameter");
            check(saved.matches(CppProject.sha256(project.source(module))), "cold reopen generated digest mismatch");
            check("0x12345679".equals(saved.parameters.getString("newValue"))
                    && CppProject.readText(project.source(module)).contains("0x12345679"), "cold source/value mismatch");
            check(project.artifact(module).isFile(), "compiled artifact should survive cold restart");
            String artifactSha = CppProject.sha256(project.artifact(module));
            log.append("M4B RESUME pid=").append(android.os.Process.myPid())
                    .append(" saved parameters and artifact survived force-stop PASS\n");

            openDetails(project, module);
            contains("base_offset v1");
            contains("源码与上次生成摘要一致");
            click("配方选项");
            click("编辑配方参数");
            await("cold recipe form", () -> current instanceof CppRecipeActivity);
            text("已保存配方 · base_offset v1");
            text("0x12345679");
            change("0x12345679", "0x1234567A");
            click("预览完整源码");
            contains("同步更新配方关联、参数和生成源码摘要（schema 2）");
            click("确认覆盖并编辑");
            await("editor after cold regenerate", () -> current instanceof CppSourceEditorActivity);
            project.reload();
            CppProject.Module updated = project.byId(module.id);
            check(updated != null && updated.authoring != null && updated.authoring.supported(), "cold regenerate association");
            check("0x1234567A".equals(updated.authoring.parameters.getString("newValue")), "cold regenerate parameter");
            check(updated.authoring.matches(CppProject.sha256(project.source(updated))), "cold regenerate digest");
            check(CppProject.readText(project.source(updated)).contains("0x1234567A"), "cold regenerate source");
            check(artifactSha.equals(CppProject.sha256(project.artifact(updated))), "artifact bytes changed on source save");
            check("源码已变更".equals(updated.state(project)), "old artifact should be marked stale");
            log.append("cold process form restore, parameter change 79 -> 7A, source regenerated PASS\n");

            runOnMainSync(() -> current.findViewById(mituran.gglua.tool.R.id.cpp_editor_back).performClick());
            await("project before manual edit", () -> current instanceof CppProjectActivity);
            String edited = CppProject.readText(project.source(updated)) + "\n// M4B_HAND_EDIT_KEEP_THIS\n";
            CppProject.writeText(project.source(updated), edited);
            project.reload();
            check(!project.byId(module.id).authoring.matches(CppProject.sha256(project.source(project.byId(module.id)))),
                    "manual edit was not detected");
            openDetails(project, module);
            contains("源码已手工修改（与上次生成摘要不同）");
            click("配方选项");
            contains("源码已手工修改：当前源码与上次生成摘要不同");
            click("编辑配方参数");
            await("manual edited recipe form", () -> current instanceof CppRecipeActivity);
            contains("源码已手工修改：当前源码与上次生成摘要不同");
            text("已保存配方 · base_offset v1");
            check(CppProject.readText(project.source(project.byId(module.id))).contains("M4B_HAND_EDIT_KEEP_THIS"),
                    "manual edit vanished before confirmation");
            capture("m4b-04-manual-edit-form");
            click("预览完整源码");
            contains("⚠ 源码已手工修改：当前源码与上次生成摘要不同");
            text("确认覆盖手工修改并保存");
            check(CppProject.readText(project.source(project.byId(module.id))).contains("M4B_HAND_EDIT_KEEP_THIS"),
                    "preview overwrote manual edit");
            capture("m4b-05-manual-edit-preview");
            click("返回修改");
            runOnMainSync(() -> current.onBackPressed());
            waitForIdleSync();
            if (current instanceof CppRecipeActivity) click("放弃");
            await("project after declined overwrite", () -> current instanceof CppProjectActivity);
            project = CppProject.openExisting(folder);
            module = project.byId(module.id);
            check(CppProject.readText(project.source(module)).contains("M4B_HAND_EDIT_KEEP_THIS"),
                    "declining overwrite lost manual edit");
            check(module.authoring != null && !module.authoring.detached, "decline detached or lost recipe");
            log.append("manual source edit warning, preview warning, decline preserves source PASS\n");

            openDetails(project, module);
            contains("源码已手工修改（与上次生成摘要不同）");
            click("配方选项");
            click("脱离配方");
            contains("脱离配方？");
            click("脱离配方");
            waitForIdleSync();
            project = CppProject.openExisting(folder);
            CppProject.Module detached = project.byId(module.id);
            check(project.schema() == 2, "detach downgraded schema");
            check(detached.authoring != null && detached.authoring.detached, "detach flag not saved");
            check(!detached.authoring.supported(), "detached recipe still regenerable");
            check(edited.equals(CppProject.readText(project.source(detached))), "detach changed manual source");
            check(project.artifact(detached).isFile() && artifactSha.equals(CppProject.sha256(project.artifact(detached))),
                    "detach changed or removed compiled artifact");
            check(detached.sourceSha256.startsWith(CppBuildInputs.PREFIX) && detached.sha256.equals(artifactSha),
                    "detach changed build metadata/artifact hash");
            log.append("detach keeps schema2, exact source bytes, headers and compiled artifact PASS\n");

            openDetails(project, detached);
            contains("已脱离配方；保留当前普通源码、头文件和产物。");
            text("用简易配方覆盖");
            log.append("detached module UI reports no active recipe PASS\n");
            log.append("M4B RESUME PASS\n");
            result = Activity.RESULT_OK;
        } catch (Throwable error) {
            log.append(Log.getStackTraceString(error));
        }
        report.putString("stream", log.toString());
        finish(result, report);
    }

    private View contains(String needle) throws Exception {
        View[] match = new View[1];
        await(needle, () -> main(() -> {
            java.util.List<View> roots = WindowInspector.getGlobalWindowViews();
            for (int i = roots.size() - 1; i >= 0; --i) {
                match[0] = find(roots.get(i), v -> v instanceof TextView
                        && ((TextView) v).getText().toString().contains(needle));
                if (match[0] != null) return true;
            }
            return false;
        }));
        return match[0];
    }

    private void openDetails(CppProject selectedProject, CppProject.Module selected) throws Exception {
        runOnMainSync(() -> ((CppProjectActivity) current).showDetails(selectedProject.byId(selected.id)));
    }

    private void capture(String name) throws Exception {
        SystemClock.sleep(250);
        main(() -> {
            ScrollView scroll = (ScrollView) find(current.getWindow().getDecorView(), v -> v instanceof ScrollView);
            if (scroll == null) return false;
            View body = scroll.getChildAt(0);
            Bitmap bitmap = Bitmap.createBitmap(body.getWidth(), body.getHeight(), Bitmap.Config.ARGB_8888);
            body.draw(new Canvas(bitmap));
            try (FileOutputStream file = getTargetContext().openFileOutput(name + ".png", 0)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, file);
            }
            bitmap.recycle();
            return true;
        });
    }
}
