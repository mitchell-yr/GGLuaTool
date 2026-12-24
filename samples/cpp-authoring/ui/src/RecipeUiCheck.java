package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.ScrollView;
import java.io.File;
import java.io.FileOutputStream;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.R;

public final class RecipeUiCheck extends WorkbenchCheck {
    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            await("foreground launch", () -> current instanceof CppProjectActivity);
            folder = new File(current.getIntent().getStringExtra("path"));
            checkWorkflow();
            log.append("RECIPE UI PASS\n");
            result = Activity.RESULT_OK;
        } catch (Throwable error) {
            log.append(Log.getStackTraceString(error));
        }
        report.putString("stream", log.toString());
        finish(result, report);
    }

    private void checkWorkflow() throws Exception {
        CppProject project = CppProject.openExisting(folder);
        File config = new File(folder, CppProject.CONFIG);
        String initial = CppProject.sha256(config);
        boolean missing = CppBuilder.pluginState(getTargetContext()) == 0;
        if (missing) text("未安装 Clang");
        click("新建模块");
        click("简易模式 · 选择功能配方");
        change("基址偏移修改", "M2a");
        click("预览完整源码");
        click("返回修改");
        runOnMainSync(() -> current.onBackPressed());
        click("放弃");
        await("workbench", () -> current instanceof CppProjectActivity);
        check(initial.equals(CppProject.sha256(config)) && !new File(project.includeDir,"ggtool.h").exists()
                && project.srcDir.list().length == 1, "cancel modified files");
        log.append("cancel PASS\n");

        click("新建模块");
        click("简易模式 · 选择功能配方");
        change("基址偏移修改", "M2a");
        change("0x12345678", "4294967296");
        click("预览完整源码");
        text("固定新值超出范围，最大为 4294967295（0xFFFFFFFF）");
        text("M2a");
        capture("range");
        change("4294967296", "0x12345678");
        click("安全与运行方式  ·  展开");
        click("预览完整源码");
        text("保存并编辑");
        Activity preview = current;
        runOnMainSync(preview::recreate);
        await("recreate", () -> current != preview && current instanceof CppRecipeActivity);
        text("保存并编辑");
        capture("preview");
        click("返回修改");
        text("888");
        text("M2a");
        click("预览完整源码");
        check(initial.equals(CppProject.sha256(config)), "preview modified config");
        File occupied = new File(folder, CppProject.CONFIG + ".pending");
        check(occupied.mkdir(), "could not simulate failed write");
        click("保存并编辑");
        text("保存失败，已保留输入");
        check(initial.equals(CppProject.sha256(config)) && !new File(project.includeDir,"ggtool.h").exists()
                && project.srcDir.list().length == 1, "save failure left files");
        check(occupied.delete(), "test directory should be empty");
        click("返回修改");
        text("M2a");
        text("0x12345678");
        click("预览完整源码");
        log.append("failed save, header rollback and retry PASS\n");
        click("保存并编辑");
        await("editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        CppProject.Module module = project.modules.get(1);
        String code = CppProject.readText(project.source(module));
        check(module.name.equals("M2a") && module.builtAt == 0 && !project.artifact(module).exists()
                && code.equals(CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params())), "save mismatch");
        log.append("field correction, recreate, save without build PASS\n");
        if (!missing) {
            build(project, module.id, 0);
            open(project.byId(module.id));
        }
        String edited = code.replace("0x12345678u", "0x12345679u");
        main(() -> {
            CodeEditor editor = current.findViewById(R.id.editor);
            check(editor.getText().toString().equals(code), "editor mismatch");
            editor.setText(edited);
            return true;
        });
        if (missing) {
            runOnMainSync(() -> current.findViewById(R.id.cpp_btn_compile).performClick());
            waitForIdleSync();
            project.reload();
            check(current instanceof CppSourceEditorActivity && !project.artifact(module).exists()
                    && project.byId(module.id).builtAt == 0
                    && edited.equals(CppProject.readText(project.source(module))), "false success or lost edit");
            log.append("missing compiler PASS: edited, saved, no build\n");
            return;
        }
        build(project, module.id, project.byId(module.id).builtAt);
        check(edited.equals(CppProject.readText(project.source(module))), "edit missing");
        log.append("kNewValue 0x12345678u -> 0x12345679u PASS\n");

        for (String mode : new String[]{"脚本模式 · ggtool.h 最小业务函数", "专业模式 · 手写原始入口"}) {
            click("新建模块");
            click(mode);
            click("创建并编辑");
            await("new editor", () -> current instanceof CppSourceEditorActivity);
            runOnMainSync(() -> current.findViewById(R.id.cpp_editor_back).performClick());
            await("project", () -> current instanceof CppProjectActivity);
        }
        project.reload();
        check(project.modules.size() == 4
            && CppProject.readText(project.source(project.modules.get(2))).contains("GG_MODULE(run)")
            && CppProject.readText(project.source(project.modules.get(3))).equals(CppProject.defaultSource()),
            "three modes");
        runOnMainSync(() -> ((CppProjectActivity) current).showDetails(project.byId(module.id)));
        click("用简易配方覆盖");
        click("预览完整源码");
        text("确认覆盖并编辑");
        check(edited.equals(CppProject.readText(project.source(module))), "premature overwrite");
        click("确认覆盖并编辑");
        await("overwrite editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        check(code.equals(CppProject.readText(project.source(module)))
                && "源码已变更".equals(project.byId(module.id).state(project)), "overwrite mismatch");
        log.append("three entries, confirmed overwrite, stale SO PASS\n");
        runOnMainSync(() -> current.findViewById(R.id.cpp_editor_back).performClick());
        await("project", () -> current instanceof CppProjectActivity);
        click("新建模块");
        click("简易模式 · 选择功能配方");
        text("Dword · 4 字节整数");
        android.widget.RadioButton qword = (android.widget.RadioButton) text("Qword · 8 字节整数");
        runOnMainSync(qword::performClick);
        change("0x12345678", "4294967296");
        click("预览完整源码");
        text("保存并编辑");
        click("返回修改");
        click("值搜索");
        text("值搜索修改");
        capture("search");
        change("1121", "4294967296");
        click("预览完整源码");
        text("搜索值超出范围，最大为 4294967295（0xFFFFFFFF）");
        change("4294967296", "1121");
        main(() -> {
            android.widget.EditText empty = (android.widget.EditText) find(current.getWindow().getDecorView(),
                    v -> v instanceof android.widget.EditText && ((android.widget.EditText) v).length() == 0);
            empty.setText("1=555,2=79");
            return true;
        });
        click("基址 + 偏移");
        text("4294967296");
        check(((android.widget.RadioButton) text("Qword · 8 字节整数")).isChecked(), "lost Qword");
        click("值搜索");
        text("1=555,2=79");
        click("预览完整源码");
        text("保存并编辑");
        Activity searchPreview = current;
        runOnMainSync(searchPreview::recreate);
        await("search restore", () -> current != searchPreview && current instanceof CppRecipeActivity);
        text("保存并编辑");
        capture("search-preview");
        click("保存并编辑");
        await("search editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        CppProject.Module search = project.modules.get(4);
        CppValueSearchRecipe.Params input = new CppValueSearchRecipe.Params();
        input.neighbors = "1=555,2=79";
        check(search.name.equals(input.name) && search.builtAt == 0
                && CppValueSearchRecipe.generate(input).equals(CppProject.readText(project.source(search))),
                "search source mismatch");
        build(project, search.id, 0);
        log.append("Dword, Qword, search validation, switch drafts, recreate and compile PASS\n");
        checkAddressRecipes(project);
    }

    private void checkAddressRecipes(CppProject project) throws Exception {
        click("新建模块");
        click("简易模式 · 选择功能配方");
        click("导出符号");
        text("ggs_vmp_target");
        capture("symbol");
        change("3", "0x4000000000000000");
        click("预览完整源码");
        text("数组下标超出范围，最大为 4611686018427387903（0x3FFFFFFFFFFFFFFF）");
        change("0x4000000000000000", "3");
        click("修改数值（不勾选时只读取）");
        change("0x12345678", "999");
        click("指针链");
        text("ggs_authoring_root");
        click("在起点先读取一次指针");
        change("0,0", "4");
        click("预览完整源码");
        text("未勾选起点读取时，至少填两个偏移，最后一个用于定位字段");
        change("4", "0,0");
        click("在起点先读取一次指针");
        click("从导出符号开始（取消后用模块偏移）");
        click("预览完整源码");
        text("模块偏移不能为空");
        click("从导出符号开始（取消后用模块偏移）");
        Activity form = current;
        runOnMainSync(form::recreate);
        await("restore address drafts", () -> current != form && current instanceof CppRecipeActivity);
        text("ggs_authoring_root");
        capture("chain");
        click("导出符号");
        text("999");
        CppAddressRecipe a = new CppAddressRecipe(false);
        a.write = true;
        a.data.newValue = "999";
        saveAddress(project, a);
        click("新建模块");
        click("简易模式 · 选择功能配方");
        click("指针链");
        saveAddress(project, new CppAddressRecipe(true));
        log.append("symbol write, chain read, validation, restore, save and compile PASS\n");
    }

    private void saveAddress(CppProject project, CppAddressRecipe a) throws Exception {
        int index = project.modules.size();
        click("预览完整源码");
        text(a.generate());
        click("保存并编辑");
        await("address editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        CppProject.Module module = project.modules.get(index);
        check(module.name.equals(a.data.name) && module.builtAt == 0
                && a.generate().equals(CppProject.readText(project.source(module))), "address save mismatch");
        build(project, module.id, 0);
    }

    private void open(CppProject.Module module) throws Exception {
        runOnMainSync(() -> ((CppProjectActivity) current).editModule(module));
        await("reopen editor", () -> current instanceof CppSourceEditorActivity);
    }
    private void capture(String name) throws Exception {
        SystemClock.sleep(350);
        main(() -> {
            ScrollView scroll = (ScrollView) find(current.getWindow().getDecorView(), v -> v instanceof ScrollView);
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
