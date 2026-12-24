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

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/** First process: opt in schema 2, compile, reopen saved parameters and regenerate. */
public final class M4bUiCheck extends WorkbenchCheck {
    private static final String SAVE_RECIPE =
            "同时保存配方参数（可选，升级到 schema 2，重新打开可恢复表单）";

    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            await("foreground project", () -> current instanceof CppProjectActivity);
            folder = new File(current.getIntent().getStringExtra("path"));
            CppProject project = CppProject.openExisting(folder);
            File config = new File(folder, CppProject.CONFIG);
            check(project.schema() == 1, "new project should start at schema 1");
            check(project.modules.size() == 1, "new project should have one starter module");
            log.append("M4B FIRST pid=").append(android.os.Process.myPid()).append('\n');

            click("新建模块");
            click("简易模式 · 选择功能配方");
            await("recipe form", () -> current instanceof CppRecipeActivity);
            text("基址偏移修改");
            click(SAVE_RECIPE);
            click("安全与运行方式  ·  展开");
            click("启用旧值保护（推荐）");
            contains("已关闭旧值保护。当前值可能已被其他操作改变");
            contains("仅保留写后读回，不能证明覆盖的是预期旧值");
            capture("m4b-01-old-value-risk");
            click("启用旧值保护（推荐）");
            click("预览完整源码");
            contains("升级到 schema 2 并保存持久化配方");
            contains("可重新打开修改参数");
            contains("cpp_project.schema1.bak");
            capture("m4b-02-recipe-preview");
            click("保存并编辑");
            await("editor after recipe save", () -> current instanceof CppSourceEditorActivity);

            project.reload();
            check(project.schema() == 2, "schema 2 was not saved");
            check(project.modules.size() == 2, "unexpected module count");
            CppProject.Module module = project.modules.get(1);
            CppAuthoring saved = module.authoring;
            check(saved != null && saved.supported(), "recipe association not persisted");
            check(CppAuthoring.BASE_OFFSET.equals(saved.recipe), "recipe id");
            check(saved.recipeVersion == 1, "recipe version");
            check("0x12345678".equals(saved.parameters.getString("newValue")), "saved parameter value");
            check(saved.matches(CppProject.sha256(project.source(module))), "generated source digest");
            check(saved.generatedSha256.equals(CppAuthoring.sha256(CppProject.readText(project.source(module)))),
                    "generated digest bytes");
            String expected = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params());
            check(expected.equals(CppProject.readText(project.source(module))), "saved source differs from generator");
            File backup = new File(folder, CppProject.SCHEMA1_BACKUP);
            check(backup.isFile(), "schema 1 backup missing");
            check(new JSONObject(CppProject.readText(backup)).getInt("schema") == 1, "backup schema");
            check(!CppProject.readText(config).contains("\"detached\": true"), "new association must be active");
            log.append("schema2 opt-in, parameters, generatedSha256, backup PASS\n");

            check(CppBuilder.pluginState(getTargetContext()) == 2, "GGTool Clang plugin unavailable");
            build(project, module.id, 0);
            check(project.artifact(project.byId(module.id)).isFile(), "compiled artifact missing");
            String builtSha = project.byId(module.id).sha256;
            log.append("recipe compiled PASS ").append(builtSha).append('\n');

            runOnMainSync(() -> ((CppProjectActivity) current).showDetails(project.byId(module.id)));
            contains("base_offset v1");
            contains("源码与上次生成摘要一致");
            click("配方选项");
            contains("当前源码与上次生成摘要一致");
            click("编辑配方参数");
            await("reopened recipe", () -> current instanceof CppRecipeActivity);
            text("已保存配方 · base_offset v1");
            text("0x12345678");
            change("0x12345678", "0x12345679");
            click("预览完整源码");
            contains("同步更新配方关联、参数和生成源码摘要（schema 2）");
            click("确认覆盖并编辑");
            await("editor after regenerate", () -> current instanceof CppSourceEditorActivity);

            project.reload();
            CppProject.Module updated = project.byId(module.id);
            check(updated != null && project.modules.size() == 2, "overwrite changed module identity");
            check(updated.authoring != null && updated.authoring.supported(), "overwrite lost recipe");
            check("0x12345679".equals(updated.authoring.parameters.getString("newValue")), "updated parameter missing");
            check(updated.authoring.matches(CppProject.sha256(project.source(updated))), "updated generated digest");
            String regenerated = CppProject.readText(project.source(updated));
            CppBaseOffsetRecipe.Params expectedParams = new CppBaseOffsetRecipe.Params();
            expectedParams.newValue = "0x12345679";
            check(expected.equals(CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params())),
                    "original default golden changed");
            check(CppBaseOffsetRecipe.generate(expectedParams).equals(regenerated),
                    "regenerated source does not match generator with new parameter and built-in safety checks");
            check(project.artifact(updated).isFile() && builtSha.equals(CppProject.sha256(project.artifact(updated))),
                    "overwrite must keep the old compiled artifact until user rebuilds");
            check("源码已变更".equals(updated.state(project)), "old artifact should be stale after regenerate");
            log.append("cold form values reload, parameter change and confirm overwrite PASS\n");
            capture("m4b-03-regenerated-editor");
            log.append("M4B FIRST PASS path=").append(folder.getAbsolutePath()).append('\n');
            result = Activity.RESULT_OK;
        } catch (Throwable error) {
            log.append(Log.getStackTraceString(error));
            try { dumpTexts(); } catch (Throwable ignored) { }
        }
        report.putString("stream", log.toString());
        finish(result, report);
    }

    private void dumpTexts() throws Exception {
        main(() -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                java.util.ArrayList<String> labels = new java.util.ArrayList<>();
                collectTexts(root, labels);
                log.append("WINDOW ").append(root.getClass().getSimpleName()).append(' ').append(labels).append('\n');
            }
            return true;
        });
    }

    private static void collectTexts(View v, java.util.List<String> out) {
        if (v instanceof TextView) out.add(((TextView) v).getText().toString());
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); ++i) collectTexts(group.getChildAt(i), out);
        }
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
