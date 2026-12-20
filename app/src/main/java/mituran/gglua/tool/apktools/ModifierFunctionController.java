package mituran.gglua.tool.apktools;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AlertDialog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;

/** Owns APK function selection, function-pack import, and selected-list rendering. */
final class ModifierFunctionController {

    private final Activity activity;
    private final Button addFunctionButton;
    private final TextView selectedTitle;
    private final TextView emptyHint;
    private final LinearLayout selectedFunctionsLayout;
    private final ActivityResultLauncher<Intent> functionPackPicker;

    private final List<ApkFunctionItem> builtinFunctions = new ArrayList<>();
    private final List<ApkFunctionItem> customFunctions = new ArrayList<>();
    private final Set<ApkFunctionItem> selectedFunctions = new LinkedHashSet<>();

    ModifierFunctionController(Activity activity,
                               Button addFunctionButton,
                               TextView selectedTitle,
                               TextView emptyHint,
                               LinearLayout selectedFunctionsLayout,
                               ActivityResultLauncher<Intent> functionPackPicker) {
        this.activity = activity;
        this.addFunctionButton = addFunctionButton;
        this.selectedTitle = selectedTitle;
        this.emptyHint = emptyHint;
        this.selectedFunctionsLayout = selectedFunctionsLayout;
        this.functionPackPicker = functionPackPicker;
        builtinFunctions.add(new ApkFunctionItem("test", "测试", true));
    }

    void initialize() {
        loadCustomFunctions();
        addFunctionButton.setOnClickListener(v -> showPicker());
        refreshSelectedList();
    }

    void clearSelection() {
        selectedFunctions.clear();
        refreshSelectedList();
    }

    void onResume() {
        loadCustomFunctions();
        cleanupDeletedSelections();
    }

    void showPicker() {
        View dialogView = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_gg_add_function_picker, null);
        LinearLayout layoutBuiltin = dialogView.findViewById(R.id.layout_builtin_functions);
        LinearLayout layoutCustom = dialogView.findViewById(R.id.layout_custom_functions);
        Button manageButton = dialogView.findViewById(R.id.btn_manage_function);
        TextView noCustomHint = dialogView.findViewById(R.id.tv_no_custom_hint);
        manageButton.setText("管理");

        Set<ApkFunctionItem> temporarySelection = new LinkedHashSet<>(selectedFunctions);
        for (ApkFunctionItem item : builtinFunctions) {
            layoutBuiltin.addView(createPickerCheckBox(item, temporarySelection));
        }

        if (customFunctions.isEmpty()) {
            noCustomHint.setVisibility(View.VISIBLE);
        } else {
            noCustomHint.setVisibility(View.GONE);
            for (ApkFunctionItem item : customFunctions) {
                layoutCustom.addView(createPickerCheckBox(item, temporarySelection));
            }
        }

        AlertDialog[] dialogRef = {null};
        manageButton.setOnClickListener(v -> {
            if (dialogRef[0] != null) dialogRef[0].dismiss();
            showFunctionManager();
        });

        AlertDialog dialog = new SheetBuilder(activity)
                .setTitle("选择要添加的函数")
                .setView(dialogView)
                .setPositiveButton("确定", (d, which) -> {
                    selectedFunctions.clear();
                    selectedFunctions.addAll(temporarySelection);
                    refreshSelectedList();
                })
                .setNegativeButton("取消", null)
                .create();
        dialogRef[0] = dialog;
        dialog.show();
    }

    private CheckBox createPickerCheckBox(ApkFunctionItem item,
                                          Set<ApkFunctionItem> temporarySelection) {
        CheckBox checkBox = createCheckBox(item, temporarySelection.contains(item));
        checkBox.setOnCheckedChangeListener((buttonView, checked) -> {
            if (checked) temporarySelection.add(item);
            else temporarySelection.remove(item);
        });
        return checkBox;
    }

    private CheckBox createCheckBox(ApkFunctionItem item, boolean checked) {
        CheckBox checkBox = new CheckBox(activity);
        String label = item.name;
        if (item.description != null && !item.description.isEmpty()) {
            label += "  (" + item.description + ")";
        }
        checkBox.setText(label);
        checkBox.setChecked(checked);
        checkBox.setButtonTintList(activity.getResources()
                .getColorStateList(R.color.purple_700, activity.getTheme()));
        checkBox.setTextSize(16);
        checkBox.setTextColor(activity.getColor(R.color.ink));
        checkBox.setPadding(4, 4, 4, 4);
        return checkBox;
    }

    private void showFunctionManager() {
        activity.startActivity(new Intent(activity, FunctionManagerActivity.class));
    }

    void openFunctionPackPicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        functionPackPicker.launch(Intent.createChooser(intent, "选择 .ggfunc 函数包"));
    }

    void handleFunctionPackImport(Uri uri) {
        File cacheFile = null;
        try {
            String fileName = getFileName(uri);
            if (fileName == null || !fileName.endsWith(CustomFunctionPackage.EXTENSION)) {
                Toast.makeText(activity,
                        "请选择 " + CustomFunctionPackage.EXTENSION + " 格式的函数包",
                        Toast.LENGTH_SHORT).show();
                return;
            }

            cacheFile = new File(activity.getCacheDir(),
                    "import_" + System.currentTimeMillis() + CustomFunctionPackage.EXTENSION);
            try (InputStream input = activity.getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(cacheFile)) {
                if (input == null) throw new IllegalStateException("无法读取文件");
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
            }

            CustomFunctionPackage.PackageInfo info = CustomFunctionPackage.importPackage(cacheFile);
            if (findCustomFunction(info.name) != null) {
                new SheetBuilder(activity)
                        .setTitle("函数包已存在")
                        .setMessage("本地已有函数 " + info.name + "，是否覆盖？")
                        .setPositiveButton("覆盖", (dialog, which) -> saveFunctionPack(info))
                        .setNegativeButton("取消", null)
                        .show();
            } else {
                saveFunctionPack(info);
            }
        } catch (Exception e) {
            new SheetBuilder(activity)
                    .setTitle("导入失败")
                    .setMessage(e.getMessage() == null ? "无法读取函数包" : e.getMessage())
                    .setPositiveButton("确定", null)
                    .show();
        } finally {
            if (cacheFile != null) cacheFile.delete();
        }
    }

    private void saveFunctionPack(CustomFunctionPackage.PackageInfo info) {
        try {
            CustomFunctionPackage.saveLocally(info);
            loadCustomFunctions();
            Toast.makeText(activity, "导入成功：" + info.name, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void loadCustomFunctions() {
        customFunctions.clear();
        for (CustomFunctionPackage.PackageInfo info : CustomFunctionPackage.loadAllLocal()) {
            customFunctions.add(new ApkFunctionItem(info.name, info.description, false));
        }
    }

    private void cleanupDeletedSelections() {
        selectedFunctions.removeIf(item -> !item.isBuiltin && findCustomFunction(item.name) == null);
        refreshSelectedList();
    }

    void applySelectedNames(List<String> functionNames) {
        selectedFunctions.clear();
        for (String functionName : functionNames) {
            boolean isBuiltin = functionName.startsWith("[内置]");
            String pureName = functionName.replaceFirst("^\\[(内置|自定义)\\]\\s*", "");
            ApkFunctionItem item = new ApkFunctionItem(pureName, "", isBuiltin);
            ApkFunctionItem existing = findFunction(pureName, isBuiltin);
            if (existing != null) item = existing;
            selectedFunctions.add(item);
        }
        refreshSelectedList();
    }

    List<String> getSelectedNames() {
        List<String> names = new ArrayList<>();
        for (ApkFunctionItem item : selectedFunctions) {
            names.add((item.isBuiltin ? "[内置]" : "[自定义]") + " " + item.name);
        }
        return names;
    }

    List<GgFunctionAdder.FunctionEntry> buildFunctionEntries() {
        List<GgFunctionAdder.FunctionEntry> entries = new ArrayList<>();
        List<CustomFunctionPackage.PackageInfo> packages = CustomFunctionPackage.loadAllLocal();
        for (ApkFunctionItem item : selectedFunctions) {
            if (item.isBuiltin) {
                entries.add(new GgFunctionAdder.FunctionEntry(item.name));
                continue;
            }
            for (CustomFunctionPackage.PackageInfo info : packages) {
                if (info.name.equals(item.name)) {
                    entries.add(info.toFunctionEntry());
                    break;
                }
            }
        }
        return entries;
    }

    private ApkFunctionItem findFunction(String name, boolean builtin) {
        List<ApkFunctionItem> source = builtin ? builtinFunctions : customFunctions;
        for (ApkFunctionItem item : source) {
            if (item.name.equals(name)) return item;
        }
        return null;
    }

    private ApkFunctionItem findCustomFunction(String name) {
        return findFunction(name, false);
    }

    private void refreshSelectedList() {
        selectedFunctionsLayout.removeAllViews();
        if (selectedFunctions.isEmpty()) {
            emptyHint.setVisibility(View.VISIBLE);
            selectedTitle.setVisibility(View.GONE);
            return;
        }

        emptyHint.setVisibility(View.GONE);
        selectedTitle.setVisibility(View.VISIBLE);
        selectedTitle.setText("已选择的函数 (" + selectedFunctions.size() + ")");
        for (ApkFunctionItem item : selectedFunctions) {
            View itemView = LayoutInflater.from(activity)
                    .inflate(R.layout.item_gg_selected_function, selectedFunctionsLayout, false);
            TextView badge = itemView.findViewById(R.id.tv_function_type_badge);
            TextView name = itemView.findViewById(R.id.tv_function_name);
            ImageButton remove = itemView.findViewById(R.id.btn_remove_function);
            badge.setText(item.isBuiltin ? "内置" : "自定义");
            badge.setBackgroundResource(R.color.blue_wash);
            badge.setTextColor(activity.getColor(R.color.accent_blue));
            String displayName = item.name;
            if (item.description != null && !item.description.isEmpty()) {
                displayName += " - " + item.description;
            }
            name.setText(displayName);
            remove.setOnClickListener(v -> {
                selectedFunctions.remove(item);
                refreshSelectedList();
            });
            selectedFunctionsLayout.addView(itemView);
        }
    }

    private String getFileName(Uri uri) {
        String result = null;
        if ("content".equals(uri.getScheme())) {
            try (android.database.Cursor cursor = activity.getContentResolver()
                    .query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (index >= 0) result = cursor.getString(index);
                }
            }
        }
        return result != null ? result : uri.getLastPathSegment();
    }
}
