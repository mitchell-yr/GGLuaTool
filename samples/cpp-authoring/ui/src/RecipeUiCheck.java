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
import com.google.android.material.textfield.TextInputLayout;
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
        text("搜索值超出范围，最小为 0，最大为 4294967295");
        change("4294967296", "1121");

        // Type/compare/includeReadOnly controls disable the write checkbox without losing its intent.
        click("F32 · 4 字节浮点数");
        android.widget.CheckBox write = (android.widget.CheckBox) text("完整且唯一时修改数值");
        main(() -> { check(!write.isEnabled() && write.isChecked(), "float must disable write"); return true; });
        click("U32 · 4 字节无符号整数");
        android.widget.RadioButton checkF32 = (android.widget.RadioButton) text("F32 · 4 字节浮点数");
        android.widget.RadioButton checkU32 = (android.widget.RadioButton) text("U32 · 4 字节无符号整数");
        main(() -> { check(write.isEnabled() && write.isChecked(), "integer Eq must enable write: enabled="
                + write.isEnabled() + " checked=" + write.isChecked() + " f32=" + checkF32.isChecked()
                + " u32=" + checkU32.isChecked()); return true; });
        click("闭区间 (InRange)");
        main(() -> { check(!write.isEnabled(), "range must disable write"); return true; });
        changeField("区间下界", "10");
        changeField("区间上界", "100");
        click("等于 (Eq)");
        click("包含只读映射（只读报告，不写入）");
        main(() -> { check(!write.isEnabled(), "read-only scope must disable write"); return true; });
        click("包含只读映射（只读报告，不写入）");
        main(() -> { check(write.isEnabled() && write.isChecked(), "writable scope restores write"); return true; });
        click("安全与运行方式  ·  展开");
        click("固定步长 (Stride)");
        changeField("对齐步长（字节）", "4");
        changeField("候选上限", "128");

        click("基址 + 偏移");
        text("4294967296");
        check(((android.widget.RadioButton) text("Qword · 8 字节整数")).isChecked(), "lost Qword");
        click("值搜索");
        check(((android.widget.RadioButton) text("U32 · 4 字节无符号整数")).isChecked(), "lost search type");
        check(((android.widget.RadioButton) text("固定步长 (Stride)")).isChecked(), "lost search alignment");
        check("128".equals(field("候选上限").getText().toString()), "lost search limit");
        check("4".equals(field("对齐步长（字节）").getText().toString()), "lost search stride");
        click("预览完整源码");
        text("保存并编辑");
        check(containsText("Partial") && containsText("include/ggsearch.h"), "search preview summary/header missing");
        Activity searchPreview = current;
        runOnMainSync(searchPreview::recreate);
        await("search restore", () -> current != searchPreview && current instanceof CppRecipeActivity);
        text("保存并编辑");
        capture("search-preview");
        click("保存并编辑");
        await("search editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        CppProject.Module search = project.modules.get(4);
        CppMemorySearchRecipe.Params input = new CppMemorySearchRecipe.Params();
        input.maxHits = "128";
        input.alignment = "stride";
        input.stride = "4";
        check(search.name.equals(input.name) && search.builtAt == 0
                && CppMemorySearchRecipe.generate(input).equals(CppProject.readText(project.source(search)))
                && new File(project.includeDir, "ggsearch.h").isFile(),
                "search source mismatch");
        build(project, search.id, 0);
        log.append("Dword, Qword, value_search_v2 validation, switch drafts, recreate and compile PASS\n");
        checkAddressRecipes(project);
        checkUnknownSearchRecipe(project);
        checkBytePatternRecipe(project);
        checkPatternGroupRecipe(project);
    }

    private void checkUnknownSearchRecipe(CppProject project) throws Exception {
        await("project for unknown", () -> current instanceof CppProjectActivity);
        // A prior build can leave the project RecyclerView at its bottom. The
        // "新建模块" header row is only composed after scrolling back to zero.
        runOnMainSync(() -> ((androidx.recyclerview.widget.RecyclerView)
                current.findViewById(R.id.cpp_files)).scrollToPosition(0));
        SystemClock.sleep(250);
        waitForIdleSync();
        click("新建模块");
        click("简易模式 · 选择功能配方");
        click("未知值搜索");
        capture("unknown-search");
        click("变化量区间内 (DeltaInRange)");
        changeField("变化量下界", "-10");
        changeField("变化量上界", "10");
        click("I32 · 4 字节有符号整数");
        click("包含只读映射（只读报告）");
        click("安全与运行方式  ·  展开");
        click("逐字节 (Byte)");
        changeField("候选上限", "256");
        click("预览完整源码");
        text("保存并编辑");
        check(containsText("Partial") && containsText("include/gghost.h"),
                "unknown preview summary/header missing");
        Activity preview = current;
        runOnMainSync(preview::recreate);
        await("unknown restore", () -> current != preview && current instanceof CppRecipeActivity);
        text("保存并编辑");
        capture("unknown-search-preview");
        click("保存并编辑");
        await("unknown editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        CppProject.Module module = project.modules.get(project.modules.size() - 1);
        CppUnknownSearchRecipe.Params input = new CppUnknownSearchRecipe.Params();
        input.type = "i32";
        input.change = "delta_in_range";
        input.deltaLow = "-10";
        input.deltaHigh = "10";
        input.includeReadOnly = true;
        input.alignment = "byte";
        input.maxHits = "256";
        check(module.name.equals(input.name) && module.builtAt == 0
                && CppUnknownSearchRecipe.generate(input).equals(CppProject.readText(project.source(module)))
                && new File(project.includeDir, "gghost.h").isFile(),
                "unknown search source mismatch");
        build(project, module.id, 0);
        log.append("unknown_search draft, recreate, save and compile PASS\n");
    }

    private void checkBytePatternRecipe(CppProject project) throws Exception {
        await("project for byte pattern", () -> current instanceof CppProjectActivity);
        // Building the previous module leaves the file list near its bottom;
        // the "新建模块" header row is only composed once position zero is visible.
        runOnMainSync(() -> ((androidx.recyclerview.widget.RecyclerView)
                current.findViewById(R.id.cpp_files)).scrollToPosition(0));
        SystemClock.sleep(250);
        waitForIdleSync();
        click("新建模块");
        click("简易模式 · 选择功能配方");
        click("字节模式");
        capture("byte-pattern");
        changeField("字节模式内容", "DE A? ??\nEF");
        click("包含只读映射（只读报告）");
        click("安全与运行方式  ·  展开");
        click("固定步长 (Stride)");
        changeField("对齐步长（字节）", "2");
        changeField("候选上限", "256");
        click("预览完整源码");
        text("保存并编辑");
        check(containsText("字节数 4 · 通配字节 2") && containsText("步长 2 字节")
                        && containsText("include/ggsearch.h") && !containsText("include/gghost.h"),
                "byte pattern preview summary/header missing");
        Activity preview = current;
        runOnMainSync(preview::recreate);
        await("byte pattern restore", () -> current != preview && current instanceof CppRecipeActivity);
        text("保存并编辑");
        check(containsText("字节数 4 · 通配字节 2"), "byte pattern preview lost counts after recreate");
        capture("byte-pattern-preview");
        click("保存并编辑");
        await("byte pattern editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        CppProject.Module module = project.modules.get(project.modules.size() - 1);
        CppBytePatternRecipe.Params input = new CppBytePatternRecipe.Params();
        input.pattern = "DE A? ??\nEF";
        input.includeReadOnly = true;
        input.alignment = "stride";
        input.stride = "2";
        input.maxHits = "256";
        check(module.name.equals(input.name) && module.builtAt == 0
                && CppBytePatternRecipe.generate(input).equals(CppProject.readText(project.source(module)))
                && new File(project.includeDir, "ggsearch.h").isFile(),
                "byte pattern source mismatch");
        build(project, module.id, 0);
        log.append("byte_pattern draft, wildcard counts, recreate, save and compile PASS\n");
    }

    private void checkPatternGroupRecipe(CppProject project) throws Exception {
        await("project for pattern group", () -> current instanceof CppProjectActivity);
        runOnMainSync(() -> ((androidx.recyclerview.widget.RecyclerView)
                current.findViewById(R.id.cpp_files)).scrollToPosition(0));
        SystemClock.sleep(250);
        waitForIdleSync();
        click("新建模块");
        click("简易模式 · 选择功能配方");
        click("值组模式");
        capture("pattern-group");
        String pattern = "0:i8 < 127\n1:u8 <= 255\n2:f32 = -0.0\n6:f64 in -inf inf";
        changeField("类型化值组条件", pattern);
        click("包含只读映射（只读报告）");
        click("安全与运行方式  ·  展开");
        click("固定步长 (Stride)");
        changeField("对齐步长（字节）", "4");
        changeField("候选上限", "128");
        click("预览完整源码");
        text("保存并编辑");
        check(containsText("条件数 4 · span 14 字节 · 首条件类型 i8")
                        && containsText("步长 4 字节")
                        && containsText("include/ggsearch.h") && !containsText("include/gghost.h"),
                "pattern group preview summary/header missing");
        Activity preview = current;
        runOnMainSync(preview::recreate);
        await("pattern group restore", () -> current != preview && current instanceof CppRecipeActivity);
        text("保存并编辑");
        check(containsText("条件数 4 · span 14 字节 · 首条件类型 i8"),
                "pattern group preview lost summary after recreate");
        capture("pattern-group-preview");
        click("保存并编辑");
        await("pattern group editor", () -> current instanceof CppSourceEditorActivity);
        project.reload();
        CppProject.Module module = project.modules.get(project.modules.size() - 1);
        CppPatternGroupRecipe.Params input = new CppPatternGroupRecipe.Params();
        input.pattern = pattern;
        input.includeReadOnly = true;
        input.alignment = "stride";
        input.stride = "4";
        input.maxHits = "128";
        check(module.name.equals(input.name) && module.builtAt == 0
                && CppPatternGroupRecipe.generate(input).equals(CppProject.readText(project.source(module)))
                && new File(project.includeDir, "ggsearch.h").isFile(),
                "pattern group source mismatch");
        build(project, module.id, 0);
        log.append("pattern_group typed draft, summary, recreate, save and compile PASS\n");
    }

    private android.widget.EditText field(String hint) throws Exception {
        View[] found = new View[1];
        await("field " + hint, () -> main(() -> {
            View layout = find(current.getWindow().getDecorView(), v -> v instanceof TextInputLayout
                    && ((TextInputLayout) v).getHint() != null
                    && hint.contentEquals(((TextInputLayout) v).getHint()));
            found[0] = layout == null ? null : find(layout, v -> v instanceof android.widget.EditText);
            return found[0] != null;
        }));
        return (android.widget.EditText) found[0];
    }

    private void changeField(String hint, String to) throws Exception {
        android.widget.EditText input = field(hint);
        main(() -> { input.setText(to); return true; });
    }

    private boolean containsText(String fragment) throws Exception {
        return main(() -> find(current.getWindow().getDecorView(), v ->
                v instanceof android.widget.TextView
                        && ((android.widget.TextView) v).getText().toString().contains(fragment)) != null);
    }

    private void checkAddressRecipes(CppProject project) throws Exception {
        await("project for address", () -> current instanceof CppProjectActivity);
        runOnMainSync(() -> ((androidx.recyclerview.widget.RecyclerView)
                current.findViewById(R.id.cpp_files)).scrollToPosition(0));
        SystemClock.sleep(250);
        waitForIdleSync();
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
        String expected = a.generate();
        await("address preview source", () -> main(() -> find(current.getWindow().getDecorView(),
                v -> v instanceof CodeEditor && expected.equals(((CodeEditor) v).getText().toString())) != null));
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
