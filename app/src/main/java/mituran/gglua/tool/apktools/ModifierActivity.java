package mituran.gglua.tool.apktools;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;
import mituran.gglua.tool.apktools.apksign.SignatureConfig;
import mituran.gglua.tool.util.LoadingDialog;
public class ModifierActivity extends AppCompatActivity {

    // ==================== UI控件 ====================
    private Button btnChangeIcon;
    private TextInputEditText etAppName;
    private TextInputEditText etPackageName;
    private TextInputEditText etVersionName;

    private MaterialCheckBox cbDeleteEntry;
    private RadioGroup rgEntryType;
    private RadioButton rbHwAccel;
    private RadioButton rbSwAccel;

    private MaterialCheckBox cbScript;
    private Button btnSelectScript;
    private MaterialCheckBox cbSlim;
    private LinearLayout layoutSlimOptions;
    private CheckBox cbSlimArsc, cbSlimRes, cbSlimDex;

    private MaterialCheckBox cbAddFunctions;
    private LinearLayout layoutFunctionList;
    private Button btnAddFunction;
    private TextView tvSelectedFunctionsTitle;
    private TextView tvNoFunctionsHint;
    private LinearLayout layoutSelectedFunctions;

    private MaterialCheckBox cbUiBeautify;
    private LinearLayout layoutUiBeautifyList;

    private Button btnSavePreset;
    private Button btnLoadPreset;

    private ExtendedFloatingActionButton fabStart;

    // ==================== 数据变量 ====================
    private LoadingDialog loadingDialog;

    // ==================== 函数管理数据 ====================

    /** Backward-compatible alias for callers that used the Activity-owned type. */
    @Deprecated
    public static class FunctionItem extends ApkFunctionItem {
        public FunctionItem(String name, String description, boolean isBuiltin) {
            super(name, description, isBuiltin);
        }
    }

    // ==================== 文件选择器 ====================
    private ActivityResultLauncher<Intent> apkPickerLauncher;
    private ActivityResultLauncher<Intent> iconPickerLauncher;
    private ActivityResultLauncher<Intent> scriptPickerLauncher;
    private ActivityResultLauncher<Intent> installPermissionLauncher;
    private ActivityResultLauncher<Intent> funcPackPickerLauncher;
    private ActivityResultLauncher<Intent> presetPickerLauncher;
    private ModifierPresetController presetController;
    private ModifierSignatureController signatureController;
    private ModifierResultController resultController;
    private ModifierFunctionController functionController;
    private ModifierSourceController sourceController;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gg_apk_modify);

        initViews();
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            findViewById(tabs[i]).setOnClickListener(v -> showStep(index));
        }
        findViewById(R.id.modify_next).setOnClickListener(v -> showStep(step + 1));
        findViewById(R.id.modify_back).setOnClickListener(v -> showStep(step - 1));
        showStep(0);
        findViewById(R.id.apk_change).setOnClickListener(v -> showSourceSelectionDialog());
        initLaunchers();
        sourceController = new ModifierSourceController(
                this, apkPickerLauncher, iconPickerLauncher, scriptPickerLauncher);
        functionController = new ModifierFunctionController(this, btnAddFunction,
                tvSelectedFunctionsTitle, tvNoFunctionsHint, layoutSelectedFunctions,
                funcPackPickerLauncher);
        functionController.initialize();
        presetController = new ModifierPresetController(
                this, this::collectModifyOptions, this::applyPreset, presetPickerLauncher);
        signatureController = new ModifierSignatureController(this,
                new ModifierSignatureController.ProgressHost() {
                    @Override
                    public void show(String message) {
                        showProgressDialog(message);
                    }

                    @Override
                    public void dismiss() {
                        dismissProgressDialog();
                    }
                });
        resultController = new ModifierResultController(this, installPermissionLauncher);
        setupListeners();

        showSourceSelectionDialog();
    }

    private int step;
    private final int[] tabs = {R.id.modify_tab0, R.id.modify_tab1, R.id.modify_tab2};
    private final int[] pages = {R.id.modify_step0, R.id.modify_step1, R.id.modify_step2};

    private void showStep(int index) {
        if (index < 0 || index >= tabs.length) return;
        step = index;
        for (int i = 0; i < tabs.length; i++) {
            TextView tab = findViewById(tabs[i]);
            tab.setSelected(i == index);
            tab.setBackgroundResource(i == index ? R.drawable.bp_tab : R.color.white);
            tab.setTextColor(getColor(i == index ? R.color.accent_blue : R.color.muted));
            findViewById(pages[i]).setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        findViewById(R.id.modify_back).setVisibility(index == 0 ? View.GONE : View.VISIBLE);
        findViewById(R.id.modify_next).setVisibility(index == 2 ? View.GONE : View.VISIBLE);
        fabStart.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        findViewById(R.id.modify_content).scrollTo(0, 0);
    }

    private void initViews() {
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setDisplayShowHomeEnabled(true);
        }

        btnChangeIcon = findViewById(R.id.btn_change_icon);
        etAppName = findViewById(R.id.et_app_name);
        etPackageName = findViewById(R.id.et_package_name);
        etVersionName = findViewById(R.id.et_version_name);

        cbDeleteEntry = findViewById(R.id.cb_delete_entry);
        rgEntryType = findViewById(R.id.rg_entry_type);
        rbHwAccel = findViewById(R.id.rb_hw_accel);
        rbSwAccel = findViewById(R.id.rb_sw_accel);

        cbScript = findViewById(R.id.cb_script);
        btnSelectScript = findViewById(R.id.btn_select_script);
        cbSlim = findViewById(R.id.cb_slim);
        layoutSlimOptions = findViewById(R.id.layout_slim_options);
        cbSlimArsc = findViewById(R.id.cb_slim_arsc);
        cbSlimRes = findViewById(R.id.cb_slim_res);
        cbSlimDex = findViewById(R.id.cb_slim_dex);

        cbAddFunctions = findViewById(R.id.cb_add_functions);
        layoutFunctionList = findViewById(R.id.layout_function_list);
        btnAddFunction = findViewById(R.id.btn_add_function);
        tvSelectedFunctionsTitle = findViewById(R.id.tv_selected_functions_title);
        tvNoFunctionsHint = findViewById(R.id.tv_no_functions_hint);
        layoutSelectedFunctions = findViewById(R.id.layout_selected_functions);

        cbUiBeautify = findViewById(R.id.cb_ui_beautify);
        layoutUiBeautifyList = findViewById(R.id.layout_uiBeautify_list);

        btnSavePreset = findViewById(R.id.btn_save_preset);
        btnLoadPreset = findViewById(R.id.btn_load_preset);

        fabStart = findViewById(R.id.fab_start);
        fabStart.setCornerRadius(Math.round(getResources().getDisplayMetrics().density * 5));
    }

    private void initLaunchers() {
        apkPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            handleApkSelected(uri);
                        }
                    } else {
                        showSourceSelectionDialog();
                    }
                }
        );

        iconPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            handleIconSelected(uri);
                        }
                    }
                }
        );

        scriptPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            handleScriptSelected(uri);
                        }
                    }
                }
        );

        installPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (resultController != null) resultController.onInstallPermissionResult();
                }
        );
        funcPackPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) handleFuncPackImport(uri);
                    }
                }
        );

        presetPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) handlePresetImport(uri);
                    }
                }
        );
    }

    private void setupListeners() {
        Toolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        btnChangeIcon.setOnClickListener(v -> sourceController.selectIcon());

        cbDeleteEntry.setOnCheckedChangeListener((buttonView, isChecked) -> {
            // 只有同时存在 HW 和 SW 两种入口时才显示选择面板
            sourceController.updateEntrySelectionVisibility(isChecked);
        });

        cbScript.setOnCheckedChangeListener((buttonView, isChecked) -> {
            btnSelectScript.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            if (!isChecked) {
                sourceController.clearScriptSelection();
            }
        });

        btnSelectScript.setOnClickListener(v -> sourceController.selectScript());

        cbSlim.setOnCheckedChangeListener((buttonView, isChecked) -> {
            layoutSlimOptions.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        });

        // ★ 函数添加 - 勾选展开/收起
        cbAddFunctions.setOnCheckedChangeListener((buttonView, isChecked) -> {
            layoutFunctionList.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            if (!isChecked) {
                functionController.clearSelection();
            }
        });

        // ★ 添加按钮 - 弹出函数选择弹窗
        cbUiBeautify.setOnCheckedChangeListener((buttonView, isChecked) -> {
            layoutUiBeautifyList.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        });

        fabStart.setOnClickListener(v -> startModification());

        btnSavePreset.setOnClickListener(v -> showSavePresetDialog());
        btnLoadPreset.setOnClickListener(v -> showLoadPresetDialog());
    }

    private void handleFuncPackImport(Uri uri) {
        functionController.handleFunctionPackImport(uri);
    }

    /** Kept as the Activity entry point used by the existing UI regression test. */
    private void showFunctionPickerDialog() {
        functionController.showPicker();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (functionController != null) functionController.onResume();
    }
    private void showSourceSelectionDialog() {
        sourceController.showSourceSelectionDialog();
    }

    public void onInstalledAppSelected(String packageName) {
        sourceController.onInstalledAppSelected(packageName);
    }

    private void handleApkSelected(Uri uri) {
        sourceController.handleApkSelected(uri);
    }

    private void handleIconSelected(Uri uri) {
        sourceController.handleIconSelected(uri);
    }

    private void handleScriptSelected(Uri uri) {
        sourceController.handleScriptSelected(uri);
    }

    /** Kept for the existing UI regression suite and reflection-based callers. */
    private void showSignatureSelectionDialog(ApkModifier.SignatureSelectionCallback callback) {
        signatureController.showSelection(callback);
    }

    // ==================== 预设管理 ====================

    private void showSavePresetDialog() {
        presetController.showSaveDialog();
    }

    private void showLoadPresetDialog() {
        presetController.showLoadDialog();
    }
    /** 将预设数据应用到 UI 控件 */
    private void applyPreset(ModifyPreset.PresetInfo preset) {
        // 基础信息
        etAppName.setText(preset.newAppName);
        etPackageName.setText(preset.newPackageName);
        etVersionName.setText(preset.newVersionName);
        sourceController.applyIconPath(preset.newIconPath);

        // 启动入口
        cbDeleteEntry.setChecked(preset.deleteEntry);
        if (preset.deleteEntry) {
            if (preset.keepHwAccel) {
                rbHwAccel.setChecked(true);
            } else if (preset.keepSwAccel) {
                rbSwAccel.setChecked(true);
            }
        }

        // 内置脚本
        cbScript.setChecked(preset.embedScript);
        if (preset.embedScript && preset.scriptPath != null) {
            sourceController.applyScriptPath(preset.scriptPath);
        }

        // 精简
        cbSlim.setChecked(preset.slimApk);
        if (preset.slimApk) {
            cbSlimArsc.setChecked(preset.slimArsc);
            cbSlimRes.setChecked(preset.slimRes);
            cbSlimDex.setChecked(preset.slimDex);
        }

        // 函数添加
        cbAddFunctions.setChecked(preset.addFunctions);
        if (preset.addFunctions && preset.selectedFunctionNames != null) {
            functionController.applySelectedNames(preset.selectedFunctionNames);
        }

        // UI美化
        cbUiBeautify.setChecked(preset.uiBeautify);

        Toast.makeText(this, "预设已应用: " + preset.name, Toast.LENGTH_SHORT).show();
    }

    private void handlePresetImport(Uri uri) {
        presetController.handleImport(uri);
    }
    // ==================== 开始修改 ====================

    private void startModification() {
        String selectedApkPath = sourceController.getApkPath();
        if (selectedApkPath == null || selectedApkPath.isEmpty()) {
            Toast.makeText(this, "请先选择APK文件", Toast.LENGTH_SHORT).show();
            showSourceSelectionDialog();
            return;
        }

        File apkFile = new File(selectedApkPath);
        if (!apkFile.exists()) {
            Toast.makeText(this, "APK文件不存在", Toast.LENGTH_SHORT).show();
            showSourceSelectionDialog();
            return;
        }

        ApkModificationOptions options = collectModifyOptions();
        showConfirmDialog(options);
    }

    private ApkModificationOptions collectModifyOptions() {



        ApkModificationOptions options = new ApkModificationOptions();

        options.functionEntries = functionController.buildFunctionEntries();

        options.apkPath = sourceController.getApkPath();

        options.newAppName = getText(etAppName);
        options.newPackageName = getText(etPackageName);
        options.newVersionName = getText(etVersionName);
        options.newIconPath = sourceController.getIconPath();

        options.deleteEntry = cbDeleteEntry.isChecked();
        if (options.deleteEntry) {
            options.keepHwAccel = rbHwAccel.isChecked();
            options.keepSwAccel = rbSwAccel.isChecked();
            options.hwActivityName = sourceController.getHardwareLauncherActivityName();
            options.swActivityName = sourceController.getSoftwareLauncherActivityName();
        }

        options.embedScript = cbScript.isChecked();
        options.scriptPath = sourceController.getScriptPath();

        options.slimApk = cbSlim.isChecked();
        if (options.slimApk) {
            options.slimArsc = cbSlimArsc.isChecked();
            options.slimRes = cbSlimRes.isChecked();
            options.slimDex = cbSlimDex.isChecked();
        }

        options.addFunctions = cbAddFunctions.isChecked();
        if (options.addFunctions) {
            options.selectedFunctionNames = new ArrayList<>();
            options.functionEntries = functionController.buildFunctionEntries();
            options.selectedFunctionNames = functionController.getSelectedNames();
        }

        options.uiBeautify = cbUiBeautify.isChecked();

        return options;
    }
    private String getText(TextInputEditText editText) {
        return editText.getText() != null ? editText.getText().toString().trim() : "";
    }

    private void showConfirmDialog(ApkModificationOptions options) {
        StringBuilder summary = new StringBuilder();
        summary.append("APK路径: ").append(options.apkPath).append("\n\n");

        if (!options.newAppName.isEmpty()) {
            summary.append("• 新应用名: ").append(options.newAppName).append("\n");
        }
        if (!options.newPackageName.isEmpty()) {
            summary.append("• 新包名: ").append(options.newPackageName).append("\n");
        }
        if (!options.newVersionName.isEmpty()) {
            summary.append("• 新版本: ").append(options.newVersionName).append("\n");
        }
        if (options.newIconPath != null) {
            summary.append("• 修改图标: 是\n");
        }
        if (options.deleteEntry) {
            summary.append("• 删除多余启动入口: 是\n");
            if (options.keepHwAccel) {
                summary.append("    保留: 硬件加速入口 (").append(options.hwActivityName).append(")\n");
                if (options.swActivityName != null) {
                    summary.append("    删除: 软件加速入口 (").append(options.swActivityName).append(")\n");
                }
            } else if (options.keepSwAccel) {
                summary.append("    保留: 软件加速入口 (").append(options.swActivityName).append(")\n");
                if (options.hwActivityName != null) {
                    summary.append("    删除: 硬件加速入口 (").append(options.hwActivityName).append(")\n");
                }
            }
        }
        if (options.embedScript) {
            summary.append("• 内置脚本: 是\n");
        }
        if (options.slimApk) {
            summary.append("• 精简APK: 是\n");
        }
        if (options.addFunctions) {
            List<String> selectedNames = options.selectedFunctionNames != null
                    ? options.selectedFunctionNames : new ArrayList<>();
            summary.append("• 函数添加: 是 (").append(selectedNames.size()).append("个)\n");
            for (String name : selectedNames) {
                summary.append("    - ").append(name).append("\n");
            }
        }
        if (options.uiBeautify) {
            summary.append("• UI美化: 是\n");
        }

        new SheetBuilder(this)
                .setTitle("确认修改")
                .setMessage(summary.toString())
                .setPositiveButton("开始修改", (dialog, which) -> {
                    performModification(options);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @RequiresApi(api = Build.VERSION_CODES.KITKAT)
    private void performModification(ApkModificationOptions options) {
        showProgressDialog("正在修改APK...");

        SignatureConfig.initDefaultKeystore(this);

        new Thread(() -> {
            ApkModifier modifier = new ApkModifier(this);
            modifier.modify(options, new ApkModifier.ModifyCallback() {
                @Override
                public void onProgress(String message) {
                    runOnUiThread(() -> updateProgressDialog(message));
                }

                @Override
                public void onSuccess(String outputPath) {
                    runOnUiThread(() -> {
                        dismissProgressDialog();
                        showSuccessDialog(outputPath);
                    });
                }

                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        dismissProgressDialog();
                        showErrorDialog(error);
                    });
                }

                @Override
                public void onSignatureRequired(ApkModifier.SignatureSelectionCallback callback) {
                    runOnUiThread(() -> {
                        updateProgressDialog("等待选择签名方式...");
                        signatureController.showSelection(callback);
                    });
                }
            });
        }).start();
    }

    // ==================== 进度对话框 ====================

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void showProgressDialog(String message) {
        if (loadingDialog == null) {
            loadingDialog = new LoadingDialog(this);
        }
        loadingDialog.setMessage(message);
        loadingDialog.show();
    }

    private void updateProgressDialog(String message) {
        if (loadingDialog != null && loadingDialog.isShowing()) {
            loadingDialog.setMessage(message);
        }
    }

    private void dismissProgressDialog() {
        if (loadingDialog != null && loadingDialog.isShowing()) {
            loadingDialog.dismiss();
        }
    }

    private void showSuccessDialog(String outputPath) {
        resultController.showSuccess(outputPath);
    }

    private void showErrorDialog(String error) {
        resultController.showError(error);
    }
    /** Backward-compatible alias for callers that used the Activity-owned model. */
    @Deprecated
    public static class ModifyOptions extends ApkModificationOptions {
    }
    // ==================== 生命周期 ====================

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        dismissProgressDialog();
    }

    private void cleanTempFiles() {
        try {
            File cacheDir = getCacheDir();
            deleteRecursive(new File(cacheDir, "apk_temp"));
            deleteRecursive(new File(cacheDir, "icon_temp"));
            deleteRecursive(new File(cacheDir, "script_temp"));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        file.delete();
    }
}
