package mituran.gglua.tool;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;

/** 本机方案只保存选项 ID，不保存脚本、项目路径、文件名或加密总开关。 */
final class ExportProfiles {
    private static final String LAST = "last";
    private static final String PROFILE = "profile.";
    private final SharedPreferences prefs;

    ExportProfiles(Context context) {
        prefs = context.getSharedPreferences("lua_export_options", Context.MODE_PRIVATE);
    }

    EnumSet<EncryptionOption> lastUsed() {
        return ExportOptions.restore(prefs.getStringSet(LAST, null));
    }

    void remember(Set<EncryptionOption> selected) {
        // VM 需要本次主动选择，也可以显式保存为命名方案。
        if (selected.contains(EncryptionOption.LOCAL_VM)) return;
        prefs.edit().putStringSet(LAST, ExportOptions.ids(selected)).apply();
    }

    void show(Context context, Set<EncryptionOption> selected, Consumer<EnumSet<EncryptionOption>> apply) {
        String[] actions = {"使用已存方案", "另存当前方案", "复制配置文本", "导入配置文本", "删除方案"};
        new SheetBuilder(context).setTitle("加密方案").setItems(actions, (dialog, index) -> {
            switch (index) {
                case 0 -> choose(context, false, apply);
                case 1 -> {
                    if (selected.isEmpty()) toast(context, "请先选择加密项");
                    else prompt(context, false, name -> save(context, name, selected));
                }
                case 2 -> {
                    try {
                        String text = ExportOptions.encode(selected);
                        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
                        clipboard.setPrimaryClip(ClipData.newPlainText("加密选项", text));
                        toast(context, "配置已复制，仅含选项标识");
                    } catch (IllegalArgumentException invalid) {
                        toast(context, invalid.getMessage());
                    }
                }
                case 3 -> prompt(context, true, text -> {
                    EnumSet<EncryptionOption> options = ExportOptions.decode(text);
                    new SheetBuilder(context).setTitle("确认导入 " + options.size() + " 项")
                            .setMessage(describe(options)).setNegativeButton("取消", null)
                            .setPositiveButton("替换当前选择", (d, i) -> apply.accept(options)).show();
                });
                case 4 -> choose(context, true, apply);
            }
        }).show();
    }

    private void choose(Context context, boolean delete, Consumer<EnumSet<EncryptionOption>> apply) {
        List<String> names = new ArrayList<>();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(PROFILE)) names.add(key.substring(PROFILE.length()));
        }
        if (names.isEmpty()) {
            toast(context, "还没有方案，可先另存当前选择");
            return;
        }
        Collections.sort(names);
        new SheetBuilder(context).setTitle(delete ? "选择要删除的方案" : "选择方案")
                .setItems(names.toArray(new String[0]), (dialog, index) -> {
                    String name = names.get(index);
                    String key = PROFILE + name;
                    Set<String> ids = prefs.getStringSet(key, Collections.emptySet());
                    EnumSet<EncryptionOption> options = ExportOptions.restore(ids);
                    if (delete) {
                        new SheetBuilder(context).setTitle("删除「" + name + "」？")
                                .setMessage("当前选择不会改变。").setNegativeButton("取消", null)
                                .setPositiveButton("删除", (d, i) -> prefs.edit().remove(key).apply()).show();
                    } else if (options.isEmpty()) {
                        toast(context, "方案中已无可用选项，当前选择未变");
                    } else {
                        int missing = ids.size() - options.size();
                        String warning = missing == 0 ? "" : "有 " + missing + " 项已下线，仅使用以下选项。\n\n";
                        new SheetBuilder(context).setTitle(name).setMessage(warning + describe(options))
                                .setNegativeButton("取消", null)
                                .setPositiveButton("使用方案", (d, i) -> apply.accept(options)).show();
                    }
                }).show();
    }

    private String describe(Set<EncryptionOption> options) {
        StringBuilder message = new StringBuilder();
        for (EncryptionOption option : options) {
            if (message.length() > 0) message.append("\n");
            message.append("• ").append(option.getName());
        }
        return message.toString();
    }

    private void save(Context context, String name, Set<EncryptionOption> selected) {
        if (name.isEmpty() || name.length() > 32 || name.matches("(?s).*\\p{Cntrl}.*"))
            throw new IllegalArgumentException("请输入 1 到 32 个字符的方案名");
        String key = PROFILE + name;
        Runnable write = () -> {
            prefs.edit().putStringSet(key, ExportOptions.ids(selected)).apply();
            toast(context, "已保存「" + name + "」");
        };
        if (!prefs.contains(key)) write.run();
        else new SheetBuilder(context).setTitle("覆盖「" + name + "」？")
                .setMessage("原方案将替换为当前选择。").setNegativeButton("取消", null)
                .setPositiveButton("覆盖", (d, i) -> write.run()).show();
    }

    private void prompt(Context context, boolean importing, Consumer<String> accept) {
        EditText input = new EditText(context);
        input.setHint(importing ? "粘贴配置文本，仅支持选项标识" : "输入方案名称");
        input.setInputType(InputType.TYPE_CLASS_TEXT | (importing
                ? InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS : 0));
        input.setMaxLines(importing ? 4 : 1);
        input.setTextSize(16);
        int gap = SheetBuilder.px(context, 20);
        input.setPadding(gap, gap, gap, gap);
        AlertDialog dialog = new SheetBuilder(context)
                .setTitle(importing ? "导入配置文本" : "另存当前方案")
                .setView(input).setNegativeButton("取消", null)
                .setPositiveButton(importing ? "预览" : "保存", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String text = input.getText().toString();
                accept.accept(importing ? text : text.trim());
                dialog.dismiss();
            } catch (IllegalArgumentException invalid) {
                input.setError(invalid.getMessage());
            }
        });
    }

    private void toast(Context context, String text) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }
}
