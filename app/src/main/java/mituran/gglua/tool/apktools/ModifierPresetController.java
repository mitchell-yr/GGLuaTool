package mituran.gglua.tool.apktools;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import mituran.gglua.tool.SheetBuilder;

/** Owns preset dialogs and file import, leaving APK form state in the Activity. */
final class ModifierPresetController {

    interface OptionsProvider {
        ApkModificationOptions collect();
    }

    interface PresetApplier {
        void apply(ModifyPreset.PresetInfo preset);
    }

    private final Activity activity;
    private final OptionsProvider optionsProvider;
    private final PresetApplier presetApplier;
    private final ActivityResultLauncher<Intent> pickerLauncher;

    ModifierPresetController(Activity activity,
                             OptionsProvider optionsProvider,
                             PresetApplier presetApplier,
                             ActivityResultLauncher<Intent> pickerLauncher) {
        this.activity = activity;
        this.optionsProvider = optionsProvider;
        this.presetApplier = presetApplier;
        this.pickerLauncher = pickerLauncher;
    }

    void showSaveDialog() {
        EditText input = new EditText(activity);
        input.setHint("输入预设名称");
        input.setSingleLine(true);

        new SheetBuilder(activity)
                .setTitle("保存修改预设")
                .setMessage("将当前所有修改项保存为预设，方便下次快速加载。")
                .setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(activity, "名称不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    saveWithDuplicateCheck(name);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void saveWithDuplicateCheck(String name) {
        if (findPreset(name) != null) {
            new SheetBuilder(activity)
                    .setTitle("预设已存在")
                    .setMessage("本地已有预设\"" + name + "\"，是否覆盖？")
                    .setPositiveButton("覆盖", (dialog, which) -> save(name))
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        save(name);
    }

    private void save(String name) {
        try {
            ApkModificationOptions options = optionsProvider.collect();
            ModifyPreset.PresetInfo preset = ModifyPreset.PresetInfo.fromModifyOptions(options, name);
            ModifyPreset.save(preset);
            Toast.makeText(activity, "预设已保存: " + name, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    void showLoadDialog() {
        List<ModifyPreset.PresetInfo> presets = ModifyPreset.loadAll();
        if (presets.isEmpty()) {
            new SheetBuilder(activity)
                    .setTitle("加载预设")
                    .setMessage("暂无已保存的预设。\n\n你可以通过以下方式添加预设：\n1. 配置修改项后点击\"保存预设\"\n2. 点击\"从文件导入\"加载外部预设")
                    .setPositiveButton("从文件导入", (dialog, which) -> openImportPicker())
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        String[] names = new String[presets.size()];
        SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        for (int i = 0; i < presets.size(); i++) {
            ModifyPreset.PresetInfo preset = presets.get(i);
            names[i] = preset.name + "  (" + dateFormat.format(new Date(preset.timestamp)) + ")";
        }

        new SheetBuilder(activity)
                .setTitle("加载预设 (" + presets.size() + "个)")
                .setItems(names, (dialog, which) -> showPreview(presets.get(which)))
                .setPositiveButton("从文件导入", (dialog, which) -> openImportPicker())
                .setNegativeButton("取消", null)
                .show();
    }

    private void showPreview(ModifyPreset.PresetInfo preset) {
        StringBuilder summary = new StringBuilder();
        if (!preset.newAppName.isEmpty()) summary.append("• 应用名: ").append(preset.newAppName).append("\n");
        if (!preset.newPackageName.isEmpty()) summary.append("• 包名: ").append(preset.newPackageName).append("\n");
        if (!preset.newVersionName.isEmpty()) summary.append("• 版本: ").append(preset.newVersionName).append("\n");
        if (preset.newIconPath != null) summary.append("• 修改图标: 是\n");
        if (preset.deleteEntry) summary.append("• 删除多余启动入口: 是\n");
        if (preset.embedScript) summary.append("• 内置脚本: 是\n");
        if (preset.slimApk) summary.append("• 精简APK: 是\n");
        if (preset.addFunctions) {
            int count = preset.selectedFunctionNames != null ? preset.selectedFunctionNames.size() : 0;
            summary.append("• 函数添加: ").append(count).append("个\n");
        }
        if (preset.uiBeautify) summary.append("• UI美化: 是\n");
        if (summary.length() == 0) summary.append("（空预设 - 无配置项）\n");

        new SheetBuilder(activity)
                .setTitle("预设: " + preset.name)
                .setMessage(summary.toString())
                .setPositiveButton("应用", (dialog, which) -> presetApplier.apply(preset))
                .setNeutralButton("删除", (dialog, which) -> confirmDelete(preset))
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(ModifyPreset.PresetInfo preset) {
        new SheetBuilder(activity).destructive()
                .setTitle("删除预设")
                .setMessage("确定要删除预设\"" + preset.name + "\"吗？此操作不可撤销。")
                .setPositiveButton("删除", (dialog, which) -> {
                    ModifyPreset.delete(preset.name);
                    Toast.makeText(activity, "已删除: " + preset.name, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void openImportPicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        pickerLauncher.launch(Intent.createChooser(intent, "选择 .ggpreset 预设文件"));
    }

    void handleImport(Uri uri) {
        File cacheFile = null;
        try {
            String fileName = getFileName(uri);
            if (fileName == null || !fileName.endsWith(ModifyPreset.EXTENSION)) {
                Toast.makeText(activity, "请选择 " + ModifyPreset.EXTENSION + " 格式的预设文件", Toast.LENGTH_SHORT).show();
                return;
            }

            cacheFile = new File(activity.getCacheDir(),
                    "import_" + System.currentTimeMillis() + ModifyPreset.EXTENSION);
            try (InputStream input = activity.getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(cacheFile)) {
                if (input == null) throw new IllegalStateException("无法读取文件");
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
            }

            ModifyPreset.PresetInfo preset = ModifyPreset.importPreset(cacheFile);
            if (findPreset(preset.name) != null) {
                new SheetBuilder(activity)
                        .setTitle("预设已存在")
                        .setMessage("本地已有预设\"" + preset.name + "\"，是否覆盖？")
                        .setPositiveButton("覆盖", (dialog, which) -> saveImportedPreset(preset, true))
                        .setNegativeButton("取消", null)
                        .show();
            } else {
                saveImportedPreset(preset, false);
            }
        } catch (Exception e) {
            new SheetBuilder(activity)
                    .setTitle("导入失败")
                    .setMessage(e.getMessage() == null ? "无法读取预设文件" : e.getMessage())
                    .setPositiveButton("确定", null)
                    .show();
        } finally {
            if (cacheFile != null && cacheFile.exists()) cacheFile.delete();
        }
    }

    private void saveImportedPreset(ModifyPreset.PresetInfo preset, boolean replacing) {
        try {
            ModifyPreset.save(preset);
            String message = (replacing ? "已覆盖: " : "导入成功: ") + preset.name;
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
            showPreview(preset);
        } catch (Exception e) {
            Toast.makeText(activity, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private ModifyPreset.PresetInfo findPreset(String name) {
        for (ModifyPreset.PresetInfo preset : ModifyPreset.loadAll()) {
            if (preset.name.equals(name)) return preset;
        }
        return null;
    }

    private String getFileName(Uri uri) {
        String result = null;
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = activity.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (index >= 0) result = cursor.getString(index);
                }
            }
        }
        return result != null ? result : uri.getLastPathSegment();
    }
}
