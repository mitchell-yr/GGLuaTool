package mituran.gglua.tool;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Environment;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import io.github.rosemoe.sora.event.ContentChangeEvent;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Conversion;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Function;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.ParseFailure;

final class LuaCppConversionSheet {
    private final CodeEditorLua activity;
    private final CodeEditor editor;
    private final LuaDiagnostics navigation;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private int revision, snapshot;
    private boolean busy;

    LuaCppConversionSheet(CodeEditorLua activity, CodeEditor editor, LuaDiagnostics navigation) {
        this.activity = activity;
        this.editor = editor;
        this.navigation = navigation;
        editor.subscribeAlways(ContentChangeEvent.class, event -> revision++);
    }

    void close() { worker.shutdown(); }

    void show() {
        if (busy) return;
        snapshot = revision;
        var cursor = editor.getCursor();
        String source;
        if (cursor.isSelected()) {
            // Allow a complete function to be selected even while the rest is being edited.
            StringBuilder part = new StringBuilder();
            for (int i = 0; i < cursor.getLeftLine(); i++) part.append('\n');
            source = part.append(editor.getText().subSequence(cursor.getLeft(), cursor.getRight())).toString();
        } else {
            source = editor.getText().toString();
        }
        submit(() -> GgLuaCppConverter.findFunctions(source), this::choose, false);
    }

    private void choose(List<Function> functions) {
        if (functions.isEmpty()) {
            toast("未找到顶层函数，请选中完整的函数定义或取消选区后重试");
            return;
        }
        String[] choices = new String[functions.size()];
        for (int i = 0; i < functions.size(); i++) choices[i] = functions.get(i).toString();
        new SheetBuilder(activity).setTitle("选择要转换的 Lua 函数")
                .setItems(choices, (dialog, which) -> submit(
                        () -> GgLuaCppConverter.convert(functions.get(which)),
                        result -> preview(functions, result), false))
                .setNegativeButton("取消", null).show();
    }

    private void preview(List<Function> functions, Conversion result) {
        if (result.canRedirectToast()) {
            new SheetBuilder(activity).setTitle("将提示改为模块输出？")
                    .setMessage(result.function() + "\n函数末尾的 gg.toast 需要界面。转换后只返回提示文字，不显示弹窗。")
                    .setNegativeButton("重选函数", (d, i) -> choose(functions))
                    .setPositiveButton("改为输出并预览", (d, i) -> submit(result::redirectToast,
                            redirected -> preview(functions, redirected), false))
                    .show();
            return;
        }
        if (!result.runnable()) {
            String[] issues = new String[result.diagnostics().size()];
            for (int i = 0; i < issues.length; i++) issues[i] = result.diagnostics().get(i).toString();
            new SheetBuilder(activity).setTitle(result.function().name() + " 无法转换 · 点击定位")
                    .setItems(issues, (d, i) -> {
                        if (current()) navigation.jump(result.diagnostics().get(i).line());
                    })
                    .setNegativeButton("重选函数", (d, i) -> choose(functions))
                    .setPositiveButton("复制诊断", (d, i) -> copy("转换诊断", result.report()))
                    .show();
            return;
        }
        TextView code = new TextView(activity);
        int pad = SheetBuilder.px(activity, 18);
        code.setPadding(pad, pad, pad, pad);
        code.setTextColor(activity.getColor(R.color.ink));
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextSize(14);
        code.setTextIsSelectable(true);
        code.setText(result.report() + "\n\n" + result.cppSource());
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(code);
        new SheetBuilder(activity).fullScreen().setTitle("C++ 源码预览")
                .setView(scroll)
                .setNegativeButton("重选函数", (d, i) -> choose(functions))
                .setNeutralButton("复制源码", (d, i) -> copy("C++ 源码", result.cppSource()))
                .setPositiveButton("新建项目并打开", (d, i) -> save(result))
                .show();
    }

    private void copy(String label, String text) {
        if (!current()) return;
        try {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
            toast("已复制" + label);
        } catch (RuntimeException failure) {
            toast("无法复制，请检查剪贴板权限或文本大小");
        }
    }

    private void save(Conversion result) {
        ProjectStore store = new ProjectStore(new File(Environment.getExternalStorageDirectory(), "GGtool"));
        String origin = activity.projectDir().getName();
        submit(() -> LuaCppProject.save(store, activity, origin, result), file -> {
            toast("已创建 " + file.getName());
            ProjectFragment.open(activity, file.getAbsolutePath(), "标准cpp项目");
        }, true);
    }

    private boolean current() {
        if (revision == snapshot) return true;
        toast("脚本已更改，请重新选择函数");
        return false;
    }

    private <T> void submit(Callable<T> action, Consumer<T> done, boolean saving) {
        if (busy || !current()) return;
        busy = true;
        worker.execute(() -> {
            try {
                T result = action.call();
                post(() -> {
                    if (current()) done.accept(result);
                    else if (saving) toast("预览版本已另存至项目列表");
                });
            } catch (ParseFailure failure) {
                post(() -> {
                    if (!current()) return;
                    new SheetBuilder(activity).setTitle("无法分析第 " + failure.line() + " 行")
                            .setMessage(failure.getMessage() + "。也可以单独选中完整函数再转换。")
                            .setNegativeButton("关闭", null)
                            .setPositiveButton("定位", (d, i) -> navigation.jump(failure.line())).show();
                });
            } catch (Exception failure) {
                post(() -> toast((saving ? "保存失败，" : "分析失败，") + failure.getMessage()));
            }
        });
    }

    private void post(Runnable action) {
        editor.postInLifecycle(() -> {
            busy = false;
            if (!activity.isFinishing() && !activity.isDestroyed()) action.run();
        });
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }
}
