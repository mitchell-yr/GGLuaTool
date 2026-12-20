package mituran.gglua.tool.VisualLuaScriptEditor.luaksh;

import mituran.gglua.tool.SheetBuilder;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.json.JSONObject;

import mituran.gglua.tool.LuaEngine;
import mituran.gglua.tool.R;

public class MainActivity extends Activity {
    private CustomActionBar customActionBar;
    private RecyclerView tabRecyclerView;
    private RecyclerView codeBlockRecyclerView;

    private TabAdapter tabAdapter;
    private CodeBlockAdapter codeBlockAdapter;

    private List<CodeTab> tabs;
    private CodeTab currentTab;
    private CodeBlock clipboardBlock;
    private boolean parsePending;

    private String projectPath;
    private boolean hasUnsavedChanges = false;
    private boolean autoSaveFailureNotified;

    // 运行错误定位
    private int errorTabIndex = -1;
    private int errorBlockIndex = -1;

    // 自动保存相关
    private boolean autoSaveEnabled = false;
    private int autoSaveIntervalSec = 60;
    private android.os.Handler autoSaveHandler;
    private Runnable autoSaveRunnable;
    private boolean autoBackupEnabled = false;
    private String runnerType = "builtin";

    private static final String PREFS_NAME = "visual_lua_editor_settings";
    private static final String KEY_AUTO_SAVE_ENABLED = "auto_save_enabled";
    private static final String KEY_AUTO_SAVE_INTERVAL = "auto_save_interval_sec";
    private static final String KEY_AUTO_BACKUP_ENABLED = "auto_backup_enabled";
    private static final String KEY_RUNNER = "runner";
    private static final String KEY_NATIVE_GG_HINT_DISMISSED = "native_gg_hint_dismissed";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.visual_lua_script_editor_activity_main);

        Bundle bundle = getIntent().getExtras();
        if (bundle != null && bundle.containsKey("path")) {
            projectPath = bundle.getString("path");
        }

        loadSettings();
        initViews();
        if (BlockStyle.current(this) == null) BlockStyle.choose(this, true, this::startEditing);
        else startEditing();
    }

    private void startEditing() {
        TextView title = findViewById(R.id.visual_title);
        if (projectPath != null) title.setText(new File(projectPath).getName());
        initData();
        setupListeners();
        applyAutoSaveState();
    }

    // ==================== 设置持久化 ====================

    private void loadSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        autoSaveEnabled = prefs.getBoolean(KEY_AUTO_SAVE_ENABLED, false);
        autoSaveIntervalSec = prefs.getInt(KEY_AUTO_SAVE_INTERVAL, 60);
        autoBackupEnabled = prefs.getBoolean(KEY_AUTO_BACKUP_ENABLED, false);
        runnerType = prefs.getString(KEY_RUNNER, "builtin");
    }

    private void saveSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_AUTO_SAVE_ENABLED, autoSaveEnabled)
                .putInt(KEY_AUTO_SAVE_INTERVAL, autoSaveIntervalSec)
                .putBoolean(KEY_AUTO_BACKUP_ENABLED, autoBackupEnabled)
                .putString(KEY_RUNNER, runnerType)
                .apply();
    }

    // ==================== 自动保存 ====================

    private void applyAutoSaveState() {
        stopAutoSave();
        if (autoSaveEnabled && !parsePending) {
            startAutoSave();
        }
    }

    private void startAutoSave() {
        if (autoSaveHandler == null) {
            autoSaveHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        }
        autoSaveRunnable = new Runnable() {
            @Override
            public void run() {
                if (!parsePending) {
                    boolean saved = saveProjectSilently();
                    if (saved) {
                        autoSaveFailureNotified = false;
                        saveProjectBackup();
                    } else if (projectPath != null && hasUnsavedChanges
                            && !autoSaveFailureNotified) {
                        autoSaveFailureNotified = true;
                        Toast.makeText(MainActivity.this,
                                "自动保存失败，修改仍未保存，请检查存储空间和权限",
                                Toast.LENGTH_LONG).show();
                    }
                }
                if (autoSaveHandler != null) {
                    autoSaveHandler.postDelayed(this, autoSaveIntervalSec * 1000L);
                }
            }
        };
        autoSaveHandler.postDelayed(autoSaveRunnable, autoSaveIntervalSec * 1000L);
    }

    private void stopAutoSave() {
        if (autoSaveHandler != null && autoSaveRunnable != null) {
            autoSaveHandler.removeCallbacks(autoSaveRunnable);
            autoSaveRunnable = null;
        }
    }

    private void saveProjectBackup() {
        if (!autoBackupEnabled || projectPath == null) {
            return;
        }
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT);
            String timestamp = sdf.format(new Date());
            File backupDir = new File(projectPath);
            File backupFile = new File(projectPath, "code_backup_" + timestamp + ".json");
            File currentFile = new File(projectPath, "code.json");
            if (!currentFile.isFile()) return;

            mituran.gglua.tool.storage.SafeFileWriter.copyAtomic(currentFile, backupFile);

            // 限制备份数量，最多保留20个
            File[] backups = backupDir.listFiles((dir, name) ->
                    name.startsWith("code_backup_") && name.endsWith(".json"));
            if (backups != null && backups.length > 20) {
                java.util.Arrays.sort(backups, (a, b) -> a.getName().compareTo(b.getName()));
                for (int i = 0; i < backups.length - 20; i++) {
                    if (!backups[i].delete()) {
                        android.util.Log.w("VisualProject", "无法删除旧备份 " + backups[i].getName());
                    }
                }
            }
        } catch (Exception error) {
            android.util.Log.e("VisualProject", "自动备份失败", error);
        }
    }

    // ==================== 初始化 ====================

    private void initViews() {
        customActionBar = findViewById(R.id.custom_action_bar);
        tabRecyclerView = findViewById(R.id.tab_recycler_view);
        codeBlockRecyclerView = findViewById(R.id.code_block_recycler_view);

        tabRecyclerView.setLayoutManager(
                new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        );

        codeBlockRecyclerView.setLayoutManager(new LinearLayoutManager(this));
    }

    private void initData() {
        if (projectPath != null && ProjectManager.projectExists(projectPath)) {
            ProjectManager.ProjectLoadResult result = ProjectManager.loadProject(projectPath);
            if (result.isSuccess()) {
                tabs = result.tabs;
                currentTab = tabs.get(0);
            } else {
                createDefaultProject();
                parsePending = true;
                showParseErrorDialog(result);
            }
        } else {
            createDefaultProject();
        }

        tabAdapter = new TabAdapter(this, tabs, new TabAdapter.OnTabClickListener() {
            @Override
            public void onTabClick(int position) {
                switchToTab(position);
            }

            @Override
            public void onTabLongClick(int position) {
                showTabOptionsDialog(position);
            }
        });
        tabRecyclerView.setAdapter(tabAdapter);

        codeBlockAdapter = new CodeBlockAdapter(currentTab.getCodeBlocks(), BlockStyle.current(this),
                new CodeBlockAdapter.Actions() {
                    @Override public void edit(int source) { editBlock(source); }
                    @Override public void more(int source) { showBlockActionDialog(source); }
                });
        codeBlockRecyclerView.setItemAnimator(null);
        codeBlockAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { updateControls(); }
        });
        codeBlockRecyclerView.setAdapter(codeBlockAdapter);
    }

    private void setupListeners() {
        findViewById(R.id.visual_back).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.block_up).setOnClickListener(v -> moveSelection(false));
        findViewById(R.id.block_down).setOnClickListener(v -> moveSelection(true));
        findViewById(R.id.block_edit).setOnClickListener(v -> editBlock(codeBlockAdapter.rows.index()));
        findViewById(R.id.block_more).setOnClickListener(v -> showBlockActionDialog(codeBlockAdapter.rows.index()));
        findViewById(R.id.block_insert).setOnClickListener(v -> {
            BlockRows rows = codeBlockAdapter.rows;
            int i = rows.index();
            if (i >= 0 && rows.folded.contains(rows.selected)) i = rows.endOf(i);
            showExpandableBlockSelector(i < 0 ? currentTab.getCodeBlocks().size() : i + 1);
        });
        updateControls();
        customActionBar.setOnRunClickListener(v -> runCode());
        customActionBar.setOnSaveClickListener(v -> saveProject());
        findViewById(R.id.btn_define_function).setOnClickListener(v -> createNewFunction());
        customActionBar.setOnEditClickListener(v -> showEditMenu());
        customActionBar.setOnSettingsClickListener(v -> showSettingsDialog());
    }

    private void updateControls() {
        boolean active = codeBlockAdapter.rows.index() >= 0;
        for (int id : new int[]{R.id.block_up, R.id.block_down, R.id.block_edit, R.id.block_more}) {
            View control = findViewById(id);
            control.setEnabled(active);
            control.setAlpha(active ? 1f : .45f);
        }
        findViewById(R.id.block_empty).setVisibility(codeBlockAdapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private void reveal(int source) {
        int position = codeBlockAdapter.rows.reveal(source);
        codeBlockAdapter.notifyDataSetChanged();
        if (position >= 0) codeBlockRecyclerView.scrollToPosition(position);
    }

    private void moveSelection(boolean down) {
        if (codeBlockAdapter.rows.move(down)) {
            markAsChanged();
            reveal(codeBlockAdapter.rows.index());
        } else Toast.makeText(this, "只能在同一层级内移动完整语句", Toast.LENGTH_SHORT).show();
    }

    private void editBlock(int i) {
        if (i < 0) return;
        CodeBlock block = codeBlockAdapter.rows.at(i);
        List<CodeBlockStructure.Part> parts = new ArrayList<>();
        List<EditText> fields = new ArrayList<>();
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(22 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad/2, pad, 0);
        for (CodeBlockStructure.Part part : block.getParts()) {
            if (part.type != CodeBlockStructure.PartType.INPUT) continue;
            TextView label = new TextView(this);
            label.setText(part.text);
            form.addView(label);
            EditText input = new EditText(this);
            input.setSingleLine();
            input.setTypeface(android.graphics.Typeface.MONOSPACE);
            input.setText(part.value);
            input.setSelectAllOnFocus(true);
            form.addView(input);
            fields.add(input);
            parts.add(part);
        }
        if (fields.isEmpty()) {
            showBlockActionDialog(i);
            return;
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        new SheetBuilder(this).setTitle(block.getType().getDisplayName()).setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("完成", (d, w) -> {
                    for (int k = 0; k < fields.size(); k++) {
                        String value = fields.get(k).getText().toString();
                        if (!value.equals(parts.get(k).value)) {
                            parts.get(k).value = value;
                            markAsChanged();
                        }
                    }
                    codeBlockAdapter.refresh();
                }).show();
    }

    // ==================== 编辑菜单 ====================

    private void showEditMenu() {
        String[] items = {"保存", "导出代码", "清空代码块", "在开头插入", "在开头粘贴", "预览代码"};
        new SheetBuilder(this)
                .setTitle("编辑")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            saveProject();
                            break;
                        case 5:
                            showCodeViewDialog(generateLuaCode().getCode());
                            break;
                        case 1:
                            exportCode();
                            break;
                        case 2:
                            clearAllBlocks();
                            break;
                        case 3:
                        case 4:
                            List<CodeBlock> blocks = currentTab.getCodeBlocks();
                            int first = !blocks.isEmpty() && blocks.get(0).getType().isSpecialStartBlock() ? 1 : 0;
                            if (which == 3) showExpandableBlockSelector(first);
                            else pasteBlock(first);
                            break;
                    }
                })
                .show();
    }

    // ==================== 设置对话框 ====================

    private void showSettingsDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 20);

        layout.addView(BlockStyle.setting(this, () -> {
            CodeBlock selected = codeBlockAdapter.rows.selected;
            codeBlockAdapter.style(BlockStyle.current(this));
            if (selected != null) reveal(currentTab.getCodeBlocks().indexOf(selected));
        }));

        // 自动保存开关
        LinearLayout autoSaveRow = new LinearLayout(this);
        autoSaveRow.setOrientation(LinearLayout.HORIZONTAL);
        autoSaveRow.setGravity(android.view.Gravity.CENTER_VERTICAL);

        TextView autoSaveLabel = new TextView(this);
        autoSaveLabel.setText("自动保存");
        autoSaveLabel.setTextSize(16);
        autoSaveLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        androidx.appcompat.widget.SwitchCompat autoSaveSwitch = new androidx.appcompat.widget.SwitchCompat(this);
        autoSaveSwitch.setChecked(autoSaveEnabled);
        autoSaveRow.addView(autoSaveLabel);
        autoSaveRow.addView(autoSaveSwitch);
        layout.addView(autoSaveRow);

        // 自动保存间隔
        LinearLayout intervalRow = new LinearLayout(this);
        intervalRow.setOrientation(LinearLayout.HORIZONTAL);
        intervalRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        intervalRow.setPadding(0, 12, 0, 0);

        TextView intervalLabel = new TextView(this);
        intervalLabel.setText("保存间隔(秒)");
        intervalLabel.setTextSize(14);

        EditText intervalInput = new EditText(this);
        intervalInput.setText(String.valueOf(autoSaveIntervalSec));
        intervalInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        intervalInput.setWidth(120);
        intervalInput.setPadding(12, 4, 12, 4);

        intervalRow.addView(intervalLabel);
        intervalRow.addView(intervalInput);
        layout.addView(intervalRow);

        intervalRow.setVisibility(autoSaveEnabled ? View.VISIBLE : View.GONE);
        intervalLabel.setVisibility(autoSaveEnabled ? View.VISIBLE : View.GONE);
        intervalInput.setVisibility(autoSaveEnabled ? View.VISIBLE : View.GONE);

        autoSaveSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            intervalRow.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            intervalLabel.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            intervalInput.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        });

        // 分隔线
        View divider = new View(this);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 2));
        divider.setBackgroundColor(0xFFE0E0E0);
        LinearLayout.LayoutParams dividerParams = (LinearLayout.LayoutParams) divider.getLayoutParams();
        dividerParams.setMargins(0, 16, 0, 16);
        divider.setLayoutParams(dividerParams);
        layout.addView(divider);

        // 自动备份开关
        LinearLayout backupRow = new LinearLayout(this);
        backupRow.setOrientation(LinearLayout.HORIZONTAL);
        backupRow.setGravity(android.view.Gravity.CENTER_VERTICAL);

        TextView backupLabel = new TextView(this);
        backupLabel.setText("自动备份");
        backupLabel.setTextSize(16);
        backupLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        androidx.appcompat.widget.SwitchCompat backupSwitch = new androidx.appcompat.widget.SwitchCompat(this);
        backupSwitch.setChecked(autoBackupEnabled);
        backupRow.addView(backupLabel);
        backupRow.addView(backupSwitch);
        layout.addView(backupRow);

        // 恢复备份按钮
        LinearLayout restoreRow = new LinearLayout(this);
        restoreRow.setOrientation(LinearLayout.HORIZONTAL);
        restoreRow.setPadding(0, 12, 0, 0);

        android.widget.Button restoreBtn = new android.widget.Button(this);
        restoreBtn.setText("恢复备份");
        restoreBtn.setTextSize(15);
        restoreBtn.setBackgroundResource(android.R.color.transparent);
        restoreBtn.setTextColor(getColor(R.color.accent_blue));
        restoreBtn.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.bp_history, 0, 0, 0);
        restoreBtn.setCompoundDrawablePadding(Math.round(10 * getResources().getDisplayMetrics().density));
        restoreBtn.setOnClickListener(v -> showRestoreBackupDialog());
        restoreRow.addView(restoreBtn);
        layout.addView(restoreRow);

        // 分隔线
        View divider2 = new View(this);
        divider2.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 2));
        divider2.setBackgroundColor(0xFFE0E0E0);
        LinearLayout.LayoutParams divider2Params = (LinearLayout.LayoutParams) divider2.getLayoutParams();
        divider2Params.setMargins(0, 16, 0, 16);
        divider2.setLayoutParams(divider2Params);
        layout.addView(divider2);

        // 运行设置
        LinearLayout runnerRow = new LinearLayout(this);
        runnerRow.setOrientation(LinearLayout.HORIZONTAL);
        runnerRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        runnerRow.setClickable(true);
        android.util.TypedValue outValue = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
        runnerRow.setBackgroundResource(outValue.resourceId);

        TextView runnerLabel = new TextView(this);
        runnerLabel.setText("运行设置");
        runnerLabel.setTextSize(16);
        runnerLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        TextView runnerValue = new TextView(this);
        String displayName = "native_gg".equals(runnerType) ? "原生GG接口" : "内置lua虚拟机";
        runnerValue.setText(displayName);
        runnerValue.setTextSize(14);
        runnerValue.setTextColor(0xFF757575);

        runnerRow.addView(runnerLabel);
        runnerRow.addView(runnerValue);
        runnerRow.setOnClickListener(v -> showRunnerSettingsDialog(runnerValue));
        layout.addView(runnerRow);

        AlertDialog.Builder builder = new SheetBuilder(this);
        int rowHeight = Math.round(50 * getResources().getDisplayMetrics().density);
        for (int i = 0; i < layout.getChildCount(); i++) {
            View row = layout.getChildAt(i);
            if (row instanceof LinearLayout) row.setMinimumHeight(rowHeight);
        }
        for (TextView text : new TextView[]{autoSaveLabel, backupLabel, runnerLabel})
            text.setTextColor(getColor(R.color.ink));
        builder.setTitle("可视化编辑器");
        ScrollView settingsScroll = new ScrollView(this);
        settingsScroll.addView(layout);
        builder.setView(settingsScroll);
        builder.setPositiveButton("保存", (dialog, which) -> {
            autoSaveEnabled = autoSaveSwitch.isChecked();
            String intervalStr = intervalInput.getText().toString().trim();
            if (!intervalStr.isEmpty()) {
                try {
                    int val = Integer.parseInt(intervalStr);
                    if (val >= 5) {
                        autoSaveIntervalSec = val;
                    } else {
                        Toast.makeText(this, "间隔不能少于5秒", Toast.LENGTH_SHORT).show();
                        autoSaveIntervalSec = 5;
                    }
                } catch (NumberFormatException e) {
                    autoSaveIntervalSec = 60;
                }
            }
            autoBackupEnabled = backupSwitch.isChecked();
            saveSettings();
            applyAutoSaveState();
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show();
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }

    private void showRunnerSettingsDialog(TextView runnerValueView) {
        String[] runnerNames = {"内置lua虚拟机", "原生GG接口"};
        String[] runnerValues = {"builtin", "native_gg"};
        int currentIndex = "native_gg".equals(runnerType) ? 1 : 0;

        new SheetBuilder(this)
                .setTitle("运行器")
                .setSingleChoiceItems(runnerNames, currentIndex, null)
                .setPositiveButton("确定", (dialog, which) -> {
                    int selected = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                    if (selected >= 0) {
                        String selectedRunner = runnerValues[selected];
                        if ("native_gg".equals(selectedRunner)) {
                            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                            boolean hintDismissed = prefs.getBoolean(KEY_NATIVE_GG_HINT_DISMISSED, false);
                            if (hintDismissed) {
                                runnerType = selectedRunner;
                                saveSettings();
                                runnerValueView.setText("原生GG接口");
                                Toast.makeText(this, "已切换为原生GG接口", Toast.LENGTH_SHORT).show();
                            } else {
                                showNativeGgHintDialog(selectedRunner, runnerValueView);
                            }
                        } else {
                            runnerType = selectedRunner;
                            saveSettings();
                            runnerValueView.setText("内置lua虚拟机");
                            Toast.makeText(this, "已切换为内置lua虚拟机", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showNativeGgHintDialog(String targetRunner, TextView runnerValueView) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 10);

        TextView tvHint = new TextView(this);
        tvHint.setText("该功能需要您已安装带本地http接口特定版本GG修改器，请确保您已安装并打开GG");
        tvHint.setTextColor(Color.BLACK);
        tvHint.setTextSize(15);
        layout.addView(tvHint);

        CheckBox cbDontShow = new CheckBox(this);
        cbDontShow.setText("不再显示");
        cbDontShow.setTextColor(Color.GRAY);
        cbDontShow.setTextSize(14);
        LinearLayout.LayoutParams cbParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cbParams.topMargin = 16;
        cbDontShow.setLayoutParams(cbParams);
        layout.addView(cbDontShow);

        new SheetBuilder(this)
                .setTitle("提示")
                .setView(layout)
                .setPositiveButton("前往安装", (dialog, which) -> {
                    SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                    if (cbDontShow.isChecked()) {
                        prefs.edit().putBoolean(KEY_NATIVE_GG_HINT_DISMISSED, true).apply();
                    }
                    runnerType = targetRunner;
                    saveSettings();
                    runnerValueView.setText("原生GG接口");
                    Intent intent = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/mitchell-yr/GameGuardian-Api/releases/"));
                    startActivity(intent);
                })
                .setNeutralButton("已安装", (dialog, which) -> {
                    SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                    if (cbDontShow.isChecked()) {
                        prefs.edit().putBoolean(KEY_NATIVE_GG_HINT_DISMISSED, true).apply();
                    }
                    runnerType = targetRunner;
                    saveSettings();
                    runnerValueView.setText("原生GG接口");
                    Toast.makeText(this, "已切换为原生GG接口", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", (dialog, which) -> {
                    // 取消时不保存
                })
                .show();
    }

    // ==================== 恢复备份 ====================

    private void showRestoreBackupDialog() {
        chooseBackup(null);
    }

    private void chooseBackup(ProjectManager.ProjectLoadResult failure) {
        if (projectPath == null) return;
        File[] backups = new File(projectPath).listFiles(file -> file.isFile()
                && file.getName().startsWith("code_backup_") && file.getName().endsWith(".json"));
        if (backups == null || backups.length == 0) {
            new SheetBuilder(this).setTitle("恢复备份")
                    .setMessage("此项目还没有可用备份。开启自动备份后，可以在此选择历史版本。")
                    .setPositiveButton("返回", null)
                    .setOnDismissListener(d -> resumeRecovery(failure)).show();
            return;
        }

        java.util.Arrays.sort(backups, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        String[] names = new String[backups.length];
        java.text.DateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd  HH:mm", java.util.Locale.ROOT);
        for (int i = 0; i < backups.length; i++) {
            File file = backups[i];
            names[i] = format.format(new java.util.Date(file.lastModified())) + "    " +
                    android.text.format.Formatter.formatShortFileSize(this, file.length()) + "\n" + file.getName();
        }
        new SheetBuilder(this).setTitle("恢复备份")
                .setItems(names, (dialog, which) -> confirmRestore(backups[which], failure))
                .setOnCancelListener(d -> resumeRecovery(failure))
                .setNegativeButton("取消", (d, i) -> resumeRecovery(failure)).show();
    }

    private void resumeRecovery(ProjectManager.ProjectLoadResult failure) {
        if (failure != null && parsePending && !isFinishing() && !isDestroyed()) showParseErrorDialog(failure);
    }

    private void confirmRestore(File backup, ProjectManager.ProjectLoadResult failure) {
        new SheetBuilder(this).setTitle("确认恢复")
                .setMessage(backup.getName() + "\n\n恢复会替换当前项目内容，未保存的修改将丢失。")
                .setPositiveButton("恢复备份", (dialog, which) -> {
                    ProjectManager.ProjectLoadResult restored = ProjectManager.loadFile(backup);
                    if (!restored.isSuccess()) {
                        new SheetBuilder(this).setTitle("备份无法读取")
                                .setMessage("没有改动当前项目。请尝试其他备份。")
                                .setPositiveButton("返回", null)
                                .setOnDismissListener(d -> chooseBackup(failure)).show();
                        return;
                    }
                    try {
                        // Validate first, then fsync and atomically replace the project file.
                        mituran.gglua.tool.storage.SafeFileWriter.copyAtomic(
                                backup, new File(projectPath, "code.json"));
                    } catch (Exception error) {
                        Toast.makeText(this, "恢复失败，请检查文件权限", Toast.LENGTH_LONG).show();
                        resumeRecovery(failure);
                        return;
                    }
                    tabs.clear();
                    tabs.addAll(restored.tabs);
                    tabAdapter.notifyDataSetChanged();
                    switchToTab(0);
                    hasUnsavedChanges = false;
                    parsePending = false;
                    applyAutoSaveState();
                    Toast.makeText(this, "备份已恢复", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("返回", (d, i) -> chooseBackup(failure))
                .setOnCancelListener(d -> chooseBackup(failure)).show();
    }

    // ==================== 标签页操作 ====================

    private void switchToTab(int position) {
        currentTab = tabs.get(position);
        codeBlockAdapter.updateCodeBlocks(currentTab.getCodeBlocks());
        tabAdapter.setSelectedPosition(position);
        tabRecyclerView.scrollToPosition(position);
        codeBlockRecyclerView.scrollToPosition(0);
    }

    private void showTabOptionsDialog(int position) {
        CodeTab tab = tabs.get(position);

        if (tab.getType() == CodeTab.TabType.MAIN) {
            Toast.makeText(this, "主程序不能删除", Toast.LENGTH_SHORT).show();
            return;
        }

        String[] options = {"重命名", "删除"};

        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("函数: " + tab.getName())
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        renameFunctionTab(position);
                    } else {
                        deleteFunctionTab(position);
                    }
                })
                .show();
    }

    private void renameFunctionTab(int position) {
        CodeTab tab = tabs.get(position);

        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("重命名函数");

        final EditText input = new EditText(this);
        input.setText(tab.getName());
        input.setHint("输入函数名称");
        builder.setView(input);

        builder.setPositiveButton("确定", (dialog, which) -> {
            String newName = input.getText().toString().trim();
            if (!newName.isEmpty()) {
                tab.setName(newName);
                tabAdapter.notifyItemChanged(position);
                markAsChanged();
            }
        });

        builder.setNegativeButton("取消", null);
        builder.show();
    }

    private void deleteFunctionTab(int position) {
        new SheetBuilder(this).destructive()
                .setTitle("确认删除")
                .setMessage("确定要删除函数 \"" + tabs.get(position).getName() + "\" 吗？")
                .setPositiveButton("删除", (dialog, which) -> {
                    tabs.remove(position);
                    tabAdapter.notifyItemRemoved(position);

                    if (position == tabAdapter.getSelectedPosition()) {
                        switchToTab(0);
                    } else {
                        tabAdapter.setSelectedPosition(tabs.indexOf(currentTab));
                    }
                    markAsChanged();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void createNewFunction() {
        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("定义新函数");

        final EditText input = new EditText(this);
        input.setHint("输入函数名称（如: myFunction）");
        builder.setView(input);

        builder.setPositiveButton("创建", (dialog, which) -> {
            String functionName = input.getText().toString().trim();
            if (!functionName.isEmpty()) {
                for (CodeTab tab : tabs) {
                    if (tab.getType() == CodeTab.TabType.FUNCTION &&
                            tab.getName().equals(functionName)) {
                        Toast.makeText(this, "函数名已存在", Toast.LENGTH_SHORT).show();
                        return;
                    }
                }

                CodeTab newTab = new CodeTab(UUID.randomUUID().toString(),
                        functionName, CodeTab.TabType.FUNCTION);
                newTab.addStartBlock();
                tabs.add(newTab);
                tabAdapter.notifyItemInserted(tabs.size() - 1);

                int newPosition = tabs.size() - 1;
                switchToTab(newPosition);

                markAsChanged();
                Toast.makeText(this, "已创建函数: " + functionName, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "函数名不能为空", Toast.LENGTH_SHORT).show();
            }
        });

        builder.setNegativeButton("取消", null);
        builder.show();
    }

    // ==================== 代码块操作 ====================

    private void showBlockActionDialog(int position) {
        CodeBlock block = currentTab.getCodeBlocks().get(position);

        if (block.getType().isSpecialStartBlock()) {
            showExpandableBlockSelector(position + 1);
            return;
        }

        String[] actions = {"在后面插入代码块", "复制此代码块",
                "剪切此代码块", "粘贴代码块", "删除此代码块"};

        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("代码块操作")
                .setItems(actions, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            showExpandableBlockSelector(position + 1);
                            break;
                        case 1:
                            copyBlock(position);
                            break;
                        case 2:
                            cutBlock(position);
                            break;
                        case 3:
                            pasteBlock(position + 1);
                            break;
                        case 4:
                            deleteBlock(position);
                            break;
                    }
                })
                .show();
    }

    private int findBlockEnd(int startPosition) {
        List<CodeBlock> blocks = currentTab.getCodeBlocks();
        int depth = 0;

        for (int i = startPosition; i < blocks.size(); i++) {
            CodeBlock block = blocks.get(i);

            if (block.getType().isBlockStart()) {
                depth++;
            } else if (block.getType().isBlockEnd()) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }

        return blocks.size() - 1;
    }

    private void showExpandableBlockSelector(int insertPosition) {
        List<CodeBlockTypeItem> categories = CodeBlockTypeItem.createAllCategories();

        CodeBlockTypeItem customFunctions = new CodeBlockTypeItem("自定义函数");
        for (CodeTab tab : tabs) {
            if (tab.getType() == CodeTab.TabType.FUNCTION) {
                customFunctions.addDynamicBlockType(
                        DynamicCodeBlockType.createFunctionCall(tab.getName())
                );
            }
        }
        if (customFunctions.getBlockTypes().size() > 0) {
            categories.add(customFunctions);
        }

        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("插入代码块");

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(0, 20, 0, 20);

        RecyclerView recyclerView = new RecyclerView(this);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));

        builder.setView(layout);
        builder.setNegativeButton("取消", null);
        AlertDialog dialog = builder.create();
        ExpandableBlockTypeAdapter adapter = new ExpandableBlockTypeAdapter(
                this, categories, (dynamicBlockType) -> {
            dialog.dismiss();
            insertCodeBlockFromDynamic(dynamicBlockType, insertPosition);
        }
        );

        View filter = getLayoutInflater().inflate(R.layout.bp_block_filter, layout, false);
        layout.addView(filter);
        EditText query = filter.findViewById(R.id.filter_blocks);
        View empty = filter.findViewById(R.id.filter_empty);
        query.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s.toString());
                empty.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
                recyclerView.scrollToPosition(0);
            }
            public void afterTextChanged(android.text.Editable s) {}
        });
        recyclerView.setAdapter(adapter);
        layout.addView(recyclerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        dialog.show();

    }

    private void insertCodeBlockFromDynamic(DynamicCodeBlockType dynamicType, int position) {
        CodeBlockType type = dynamicType.toCodeBlockType();
        String value = dynamicType.getDefaultValue();

        int indentLevel = calculateIndentLevel(position);

        List<CodeBlock> blocks = currentTab.getCodeBlocks();
        CodeBlock newBlock = new CodeBlock(type, value, indentLevel);

        if (position == -1 || position >= blocks.size()) {
            blocks.add(newBlock);
            position = blocks.size() - 1;
        } else {
            blocks.add(position, newBlock);
        }

        if (dynamicType.isBlockStart() && !dynamicType.isBlockEnd()) {
            CodeBlockType closingType = getClosingBlockType(type);
            if (closingType != null) {
                CodeBlock closingBlock = new CodeBlock(closingType, closingType.getDefaultValue(), indentLevel);
                blocks.add(position + 1, closingBlock);
            }
        }

        updateIndentLevels();
        codeBlockAdapter.rows.rebuild();
        reveal(position);
        markAsChanged();
        Toast.makeText(this, "已插入: " + dynamicType.getDisplayName(), Toast.LENGTH_SHORT).show();
    }

    private void insertCodeBlock(CodeBlockType type, int position) {
        int indentLevel = calculateIndentLevel(position);

        List<CodeBlock> blocks = currentTab.getCodeBlocks();
        CodeBlock newBlock = new CodeBlock(type, type.getDefaultValue(), indentLevel);

        if (position == -1 || position >= blocks.size()) {
            blocks.add(newBlock);
            position = blocks.size() - 1;
        } else {
            blocks.add(position, newBlock);
        }

        if (type.isBlockStart() && !type.isBlockEnd()) {
            CodeBlockType closingType = getClosingBlockType(type);
            if (closingType != null) {
                CodeBlock closingBlock = new CodeBlock(closingType, closingType.getDefaultValue(), indentLevel);
                blocks.add(position + 1, closingBlock);
            }
        }

        updateIndentLevels();
        codeBlockAdapter.rows.rebuild();
        reveal(position);
        markAsChanged();
        Toast.makeText(this, "已插入: " + type.getDisplayName(), Toast.LENGTH_SHORT).show();
    }

    private CodeBlockType getClosingBlockType(CodeBlockType openingType) {
        switch (openingType) {
            case IF:
            case FOR:
            case WHILE:
            case FUNCTION:
                return CodeBlockType.END;
            case REPEAT:
                return CodeBlockType.UNTIL;
            default:
                return null;
        }
    }

    private int calculateIndentLevel(int position) {
        List<CodeBlock> blocks = currentTab.getCodeBlocks();
        if (position <= 0 || blocks.isEmpty()) {
            return 0;
        }

        int currentLevel = 0;
        for (int i = 0; i < position && i < blocks.size(); i++) {
            CodeBlock block = blocks.get(i);
            CodeBlockType type = block.getType();

            if (type.isSpecialStartBlock()) {
                continue;
            }

            if (type.isBlockStart()) {
                currentLevel++;
            } else if (type.isBlockEnd()) {
                currentLevel--;
            }
        }

        return Math.max(0, currentLevel);
    }

    private void updateIndentLevels() {
        List<CodeBlock> blocks = currentTab.getCodeBlocks();
        int currentLevel = 0;

        for (CodeBlock block : blocks) {
            CodeBlockType type = block.getType();

            if (type.isSpecialStartBlock()) {
                block.setIndentLevel(0);
                continue;
            }

            if (type.isBlockEnd() || type.isBlockMiddle()) {
                currentLevel = Math.max(0, currentLevel - 1);
            }

            block.setIndentLevel(currentLevel);

            if (type.isBlockStart()) {
                currentLevel++;
            } else if (type.isBlockMiddle()) {
                currentLevel++;
            }
        }
    }

    private void copyBlock(int position) {
        clipboardBlock = currentTab.getCodeBlocks().get(position).copy();
        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
    }

    private void cutBlock(int position) {
        CodeBlock block = currentTab.getCodeBlocks().get(position);

        if (block.getType().isSpecialStartBlock()) {
            Toast.makeText(this, "起始块不能剪切", Toast.LENGTH_SHORT).show();
            return;
        }

        clipboardBlock = block.copy();
        currentTab.getCodeBlocks().remove(position);
        updateIndentLevels();
        codeBlockAdapter.refresh();
        markAsChanged();
        Toast.makeText(this, "已剪切", Toast.LENGTH_SHORT).show();
    }

    private void pasteBlock(int position) {
        if (clipboardBlock == null) {
            Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show();
            return;
        }

        if (clipboardBlock.getType().isSpecialStartBlock()) {
            Toast.makeText(this, "不能粘贴起始块", Toast.LENGTH_SHORT).show();
            return;
        }

        CodeBlock newBlock = clipboardBlock.copy();
        List<CodeBlock> blocks = currentTab.getCodeBlocks();

        if (position == -1 || position >= blocks.size()) {
            blocks.add(newBlock);
        } else {
            blocks.add(position, newBlock);
        }

        updateIndentLevels();
        codeBlockAdapter.rows.rebuild();
        reveal(blocks.indexOf(newBlock));
        markAsChanged();
        Toast.makeText(this, "已粘贴", Toast.LENGTH_SHORT).show();
    }

    private void deleteBlock(int position) {
        CodeBlock block = currentTab.getCodeBlocks().get(position);

        if (block.getType().isSpecialStartBlock()) {
            Toast.makeText(this, "起始块不能删除", Toast.LENGTH_SHORT).show();
            return;
        }

        currentTab.getCodeBlocks().remove(position);
        updateIndentLevels();
        codeBlockAdapter.refresh();
        markAsChanged();
        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
    }

    private void clearAllBlocks() {
        new SheetBuilder(this)
                .setTitle("确认")
                .setMessage("确定要清空当前标签页的所有代码块吗?\n（起始块将保留）")
                .setPositiveButton("确定", (dialog, which) -> {
                    List<CodeBlock> blocks = currentTab.getCodeBlocks();
                    if (blocks.size() > 1) {
                        CodeBlock startBlock = blocks.get(0);
                        blocks.clear();
                        if (startBlock.getType().isSpecialStartBlock()) {
                            blocks.add(startBlock);
                        }
                    }
                    codeBlockAdapter.refresh();
                    markAsChanged();
                    Toast.makeText(MainActivity.this, "已清空", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== 运行和导出 ====================

    private void runCode() {
        // 先保存项目以确保代码最新
        if (hasUnsavedChanges && projectPath != null) {
            saveProjectSilently();
        }

        // 生成 Lua 代码（含行号映射）
        final GeneratedLuaCode generatedCode = generateLuaCode();
        String luaCode = generatedCode.getCode();

        if (luaCode == null || luaCode.trim().isEmpty()) {
            Toast.makeText(this, "脚本内容为空", Toast.LENGTH_SHORT).show();
            return;
        }

        if ("native_gg".equals(runnerType)) {
            executeViaNativeGg(luaCode, generatedCode);
        } else {
            executeViaBuiltinLua(generatedCode, luaCode);
        }
    }

    private void executeViaBuiltinLua(GeneratedLuaCode generatedCode, String luaCode) {
        // 重置错误定位
        errorTabIndex = -1;
        errorBlockIndex = -1;

        // 每次执行时创建新的日志TextView，避免重复addView导致的崩溃
        final TextView logView = new TextView(this);
        logView.setTextSize(14);
        logView.setTextColor(getColor(R.color.ink));
        logView.setMinLines(3);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        int inset = Math.round(getResources().getDisplayMetrics().density * 20);
        logView.setPadding(inset, inset / 2, inset, inset / 2);
        logView.setTextIsSelectable(true);

        // 创建新的LuaEngine绑定到新的logView
        final LuaEngine engine = new LuaEngine(this, logView);
        engine.initialize();

        // 显示执行对话框
        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("脚本运行中...（内置Lua虚拟机）");
        builder.setCancelable(false);

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(logView, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));

        builder.setView(scrollView);
        builder.setPositiveButton("停止运行", null);
        builder.setNegativeButton("查看代码", null);

        AlertDialog dialog = builder.create();

        dialog.setOnDismissListener(d -> {
            if (errorTabIndex >= 0 && errorBlockIndex >= 0) {
                scrollToErrorBlock();
            }
        });

        dialog.show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            engine.close();
            errorTabIndex = -1;
            errorBlockIndex = -1;
            dialog.dismiss();
            Toast.makeText(this, "已停止", Toast.LENGTH_SHORT).show();
        });

        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            showCodeViewDialog(luaCode);
        });

        new Thread(() -> {
            try {
                long startTime = System.currentTimeMillis();

                engine.executeString(luaCode);

                long elapsed = System.currentTimeMillis() - startTime;
                runOnUiThread(() -> {
                    errorTabIndex = -1;
                    errorBlockIndex = -1;
                    dialog.setTitle("执行完成");
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭");
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v2 -> dialog.dismiss());
                    Toast.makeText(this, "脚本执行完成 (耗时 " + (elapsed / 1000.0) + " 秒)", Toast.LENGTH_SHORT).show();
                });

            } catch (Exception e) {
                runOnUiThread(() -> {
                    dialog.setTitle("执行错误");
                    logView.setTextColor(getColor(R.color.bp_danger));
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭并定位");
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v2 -> dialog.dismiss());
                    logView.append("[错误] " + e.getMessage() + "\n");

                    int errorLine = GeneratedLuaCode.parseErrorLine(e.getMessage());
                    if (errorLine > 0) {
                        int[] lineInfo = generatedCode.getLineInfo(errorLine);
                        if (lineInfo != null && lineInfo[1] >= 0) {
                            errorTabIndex = lineInfo[0];
                            errorBlockIndex = lineInfo[1];
                            CodeTab errorTab = tabs.get(errorTabIndex);
                            CodeBlock errorBlock = errorTab.getCodeBlocks().get(errorBlockIndex);
                            String blockName = errorBlock.getType().getDisplayName();
                            logView.append("[错误定位] 第" + errorLine + "行 → "
                                    + (errorTab.getType() == CodeTab.TabType.FUNCTION ? "函数\"" : "标签页\"")
                                    + errorTab.getName() + "\" → \"" + blockName + "\"块\n");
                        } else if (lineInfo != null && lineInfo[1] == -1) {
                            logView.append("[错误定位] 第" + errorLine + "行 → 标签页\""
                                    + tabs.get(lineInfo[0]).getName() + "\" (非块级代码，请检查函数定义或结构)\n");
                        } else {
                            logView.append("[错误定位] 第" + errorLine + "行，未能定位到对应代码块\n");
                        }
                    }

                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(
                            errorTabIndex >= 0 && errorBlockIndex >= 0 ? "定位到代码块" : "关闭");
                });
            }
        }).start();
    }

    private void executeViaNativeGg(String luaCode, GeneratedLuaCode generatedCode) {
        errorTabIndex = -1;
        errorBlockIndex = -1;

        final TextView logView = new TextView(this);
        logView.setTextSize(14);
        logView.setTextColor(getColor(R.color.ink));
        logView.setMinLines(3);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        int inset = Math.round(getResources().getDisplayMetrics().density * 20);
        logView.setPadding(inset, inset / 2, inset, inset / 2);
        logView.setTextIsSelectable(true);

        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("脚本运行中...（原生GG接口）");
        builder.setCancelable(false);

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(logView, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));

        builder.setView(scrollView);
        builder.setPositiveButton("关闭", null);
        builder.setNegativeButton("查看代码", null);

        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(d -> {
            if (errorTabIndex >= 0 && errorBlockIndex >= 0) {
                scrollToErrorBlock();
            }
        });
        dialog.show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> dialog.dismiss());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            showCodeViewDialog(luaCode);
        });

        new Thread(() -> {
            Socket socket = null;
            try {
                // 用原始Socket发HTTP/1.0请求，避免HttpURLConnection在无Content-Length响应时阻塞
                socket = new Socket();
                socket.setTcpNoDelay(true);
                socket.connect(new InetSocketAddress("127.0.0.1", 8080), 3000);
                socket.setSoTimeout(15000);

                byte[] body = luaCode.getBytes("UTF-8");

                // GG服务器把Content-Length当字符数用（不是字节数），所以用luaCode.length()
                StringBuilder request = new StringBuilder();
                request.append("POST /api/gg/runScript HTTP/1.0\r\n");
                request.append("Host: 127.0.0.1:8080\r\n");
                request.append("Content-Type: text/plain; charset=utf-8\r\n");
                request.append("Content-Length: ").append(luaCode.length()).append("\r\n");
                request.append("Connection: close\r\n");
                request.append("\r\n");

                OutputStream os = socket.getOutputStream();
                os.write(request.toString().getBytes("UTF-8"));
                os.write(body);
                os.flush();
                socket.shutdownOutput();

                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), "UTF-8"));

                String statusLine = reader.readLine();
                if (statusLine == null) {
                    throw new IOException("服务器未返回状态行");
                }

                boolean isOk = statusLine.contains("200");

                // 跳过响应头
                String headerLine;
                while ((headerLine = reader.readLine()) != null && headerLine.length() > 0) {
                    // skip headers
                }

                // 读响应body（读到EOF）
                StringBuilder responseBody = new StringBuilder();
                String bodyLine;
                while ((bodyLine = reader.readLine()) != null) {
                    responseBody.append(bodyLine);
                }
                reader.close();

                String responseStr = responseBody.toString();

                if (isOk) {
                    try {
                        JSONObject json = new JSONObject(responseStr);
                        boolean success = json.optBoolean("success", false);
                        String result = json.optString("result", "");

                        runOnUiThread(() -> {
                            if (success) {
                                logView.append("[成功] GG返回: " + result + "\n");
                            } else {
                                logView.append("[错误] GG返回失败: " + result + "\n");
                            }
                            dialog.setTitle("执行完成");
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭");
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v2 -> dialog.dismiss());
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> {
                            logView.append("[警告] JSON解析异常: " + e.getMessage() + "\n");
                            logView.append("[信息] 原始响应: " + responseStr + "\n");
                            dialog.setTitle("执行完成");
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭");
                        });
                    }
                } else {
                    String finalResp = responseStr;
                    runOnUiThread(() -> {
                        logView.append("[错误] HTTP状态异常: " + statusLine + "\n");
                        if (!finalResp.isEmpty()) {
                            logView.append("[错误] 响应: " + finalResp + "\n");
                        }
                        dialog.setTitle("执行失败");
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭");
                    });
                }

            } catch (java.net.ConnectException e) {
                runOnUiThread(() -> {
                    logView.append("[错误] 连接被拒绝: 127.0.0.1:8080\n");
                    logView.append("[错误] 请确保GG修改器已打开且HTTP服务已启动\n");
                    dialog.setTitle("执行失败");
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭");
                });
            } catch (java.net.SocketTimeoutException e) {
                runOnUiThread(() -> {
                    logView.append("[错误] 读取超时 (15s)，GG服务器可能正在执行脚本但未响应\n");
                    logView.append("[错误] 请检查GG修改器状态\n");
                    dialog.setTitle("执行失败");
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    logView.append("[错误] 网络错误: " + e.getMessage() + "\n");
                    dialog.setTitle("执行失败");
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭");
                });
            } finally {
                if (socket != null) {
                    try { socket.close(); } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    /**
     * 滚动到出错代码块并切换标签页
     */
    private void scrollToErrorBlock() {
        if (errorTabIndex < 0 || errorBlockIndex < 0) return;
        if (errorTabIndex >= tabs.size()) return;

        CodeTab targetTab = tabs.get(errorTabIndex);

        // 切换到对应标签页
        if (currentTab != targetTab) {
            int tabPosition = errorTabIndex;
            switchToTab(tabPosition);
        }

        reveal(errorBlockIndex);
        errorTabIndex = -1;
        errorBlockIndex = -1;
    }

    /**
     * 显示代码查看对话框
     */
    private void showCodeViewDialog(String luaCode) {
        AlertDialog.Builder codeBuilder = new SheetBuilder(this);
        codeBuilder.setTitle("Lua 代码预览");

        ScrollView codeScrollView = new ScrollView(this);
        TextView codeView = new TextView(this);
        codeView.setText(luaCode);
        int inset = Math.round(getResources().getDisplayMetrics().density * 20);
        codeView.setPadding(inset, inset / 2, inset, inset / 2);
        codeView.setTextColor(getColor(R.color.ink));
        codeView.setTextIsSelectable(true);
        codeView.setTextSize(14);
        codeView.setTypeface(android.graphics.Typeface.MONOSPACE);
        codeScrollView.addView(codeView);

        codeBuilder.setView(codeScrollView);
        codeBuilder.setNegativeButton("关闭", null);
        codeBuilder.setPositiveButton("复制代码", (d, i) -> {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Lua", luaCode));
        });
        codeBuilder.show();
    }

    private void exportCode() {
        String luaCode = generateLuaCode().getCode();
        Toast.makeText(this, "代码已复制到剪贴板", Toast.LENGTH_SHORT).show();

        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        android.content.ClipData clip = android.content.ClipData.newPlainText("Lua Code", luaCode);
        clipboard.setPrimaryClip(clip);
    }

    private GeneratedLuaCode generateLuaCode() {
        GeneratedLuaCode result = new GeneratedLuaCode();
        StringBuilder sb = new StringBuilder();

        // 函数标签页
        for (int tabIdx = 0; tabIdx < tabs.size(); tabIdx++) {
            CodeTab tab = tabs.get(tabIdx);
            if (tab.getType() == CodeTab.TabType.FUNCTION && !tab.getCodeBlocks().isEmpty()) {
                sb.append(tab.generateFunctionHeader()).append("\n");
                result.addLine(tabIdx, -1); // 函数头行

                for (int blockIdx = 0; blockIdx < tab.getCodeBlocks().size(); blockIdx++) {
                    CodeBlock block = tab.getCodeBlocks().get(blockIdx);
                    if (block.getType().isSpecialStartBlock()) {
                        continue;
                    }

                    String code = block.generateCode();
                    if (code != null) {
                        for (int i = 0; i < block.getIndentLevel() + 1; i++) {
                            sb.append("    ");
                        }
                        sb.append(code).append("\n");
                        result.addLine(tabIdx, blockIdx); // 块级行
                    }
                }

                sb.append("end\n\n");
                result.addLine(tabIdx, -1); // end 行
                result.addLine(tabIdx, -1); // 空行
            }
        }

        // 主程序标签页
        CodeTab mainTab = tabs.get(0);
        sb.append("-- 主程序\n");
        result.addLine(0, -1); // 注释行

        for (int blockIdx = 0; blockIdx < mainTab.getCodeBlocks().size(); blockIdx++) {
            CodeBlock block = mainTab.getCodeBlocks().get(blockIdx);
            if (block.getType().isSpecialStartBlock()) {
                continue;
            }

            String code = block.generateCode();
            if (code != null) {
                for (int i = 0; i < block.getIndentLevel(); i++) {
                    sb.append("    ");
                }
                sb.append(code).append("\n");
                result.addLine(0, blockIdx); // 块级行
            }
        }

        result.setCode(sb.toString());
        return result;
    }

    // ==================== 项目管理 ====================

    private void createDefaultProject() {
        tabs = new ArrayList<>();
        CodeTab mainTab = new CodeTab(UUID.randomUUID().toString(), "主程序", CodeTab.TabType.MAIN);
        mainTab.addStartBlock();
        tabs.add(mainTab);
        currentTab = mainTab;
    }

    private void showParseErrorDialog(ProjectManager.ProjectLoadResult result) {
        new SheetBuilder(this).setTitle("项目解析失败")
                .setMessage("无法读取 code.json\n" + result.errorMessage
                        + "\n\n已暂停自动保存，原文件保持不变。你可以查看错误详情，或选择备份恢复项目。")
                .setCancelable(false)
                .setPositiveButton("从备份恢复", (d, i) -> chooseBackup(result))
                .setNeutralButton("查看错误详情", (d, i) -> showRepairDialog(result))
                .setNegativeButton("取消并退出", (d, i) -> finish()).show();
    }

    private void showRepairDialog(ProjectManager.ProjectLoadResult result) {
        StringBuilder suggestions = new StringBuilder();
        if ("PARSE_ERROR".equals(result.errorType)) {
            String detail = result.errorDetail != null ? result.errorDetail : "";
            if (detail.contains("JSON") || detail.contains("JSONException")) {
                suggestions.append("修复建议:\n");
                suggestions.append("1. 检查JSON格式是否正确，确保所有花括号 {} 和中括号 [] 匹配\n");
                suggestions.append("2. 检查字符串值中的引号是否正确转义\n");
                suggestions.append("3. 检查每个对象成员后是否有逗号分隔\n");
                suggestions.append("4. 可使用在线JSON验证工具检查文件内容\n");
            } else if (detail.contains("无法识别") || detail.contains("IllegalArgumentException")
                    || detail.contains("valueOf") || detail.contains("enum") || detail.contains("CodeBlockType")) {
                suggestions.append("修复建议:\n");
                suggestions.append("1. 文件中包含无法识别的代码块类型名称\n");
                suggestions.append("2. 可能是旧版本编辑器创建的项目，某些代码块类型已不再支持\n");
                suggestions.append("3. 可以手动编辑 code.json，删除或修正无法识别的代码块类型\n");
                suggestions.append("4. 检查 \"type\" 字段的值是否为有效的代码块类型\n");
            } else {
                suggestions.append("修复建议:\n");
                suggestions.append("1. 备份当前的 code.json 文件后再尝试修复\n");
                suggestions.append("2. 检查文件内容是否完整，可能文件已损坏\n");
                suggestions.append("3. 如果项目由旧版本编辑器创建，尝试理解版本差异后手动修正\n");
            }
        } else if ("EMPTY_DATA".equals(result.errorType)) {
            suggestions.append("修复建议:\n");
            suggestions.append("1. 项目文件中没有有效的标签页数据\n");
            suggestions.append("2. 可以手动添加 tabs 数组和代码块数据\n");
            suggestions.append("3. 或直接选择'覆盖'创建新的空白项目\n");
        } else {
            suggestions.append("修复建议:\n");
            suggestions.append("1. 备份当前的 code.json 文件\n");
            suggestions.append("2. 尝试手动修复文件中的错误\n");
            suggestions.append("3. 如果无法修复，请选择'覆盖'重新创建项目\n");
        }

        StringBuilder info = new StringBuilder();
        info.append("【错误信息】\n");
        info.append(result.errorMessage != null ? result.errorMessage : "未知错误");
        info.append("\n\n");

        if (result.errorDetail != null && !result.errorDetail.isEmpty()) {
            info.append("【错误详情】\n");
            info.append(result.errorDetail);
            info.append("\n\n");
        }

        info.append("【版本差异】\n");
        info.append(result.getVersionDiff());
        info.append("\n\n");

        info.append("【").append(suggestions).append("】\n");

        info.append("\n【解析失败的文件内容】\n");
        String formatted = result.getFormattedContent();
        if (formatted.length() > 3000) {
            formatted = formatted.substring(0, 3000) + "\n... (内容过长，已截断，完整内容请查看 code.json)";
        }
        info.append(formatted);

        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("修复建议");

        ScrollView scrollView = new ScrollView(this);
        TextView textView = new TextView(this);
        textView.setText(info.toString());
        textView.setPadding(40, 40, 40, 40);
        textView.setTextIsSelectable(true);
        textView.setTextSize(13);
        textView.setTypeface(android.graphics.Typeface.MONOSPACE);
        textView.setLineSpacing(4, 1);
        scrollView.addView(textView);

        builder.setView(scrollView);
        builder.setCancelable(false);

        builder.setPositiveButton("覆盖原文件…", (dialog, which) ->
                new SheetBuilder(this).destructive().setTitle("确认覆盖原文件？")
                        .setMessage("覆盖后会丢失原项目内容。建议先返回尝试修复。")
                        .setCancelable(false)
                        .setNegativeButton("返回", (d, i) -> showParseErrorDialog(result))
                        .setPositiveButton("确认覆盖", (d, i) -> {
                            if (projectPath == null || !ProjectManager.saveProject(projectPath, tabs)) {
                                Toast.makeText(this, "保存失败，请检查目录权限", Toast.LENGTH_LONG).show();
                                showParseErrorDialog(result);
                                return;
                            }
                            Toast.makeText(MainActivity.this, "已覆盖并创建新项目", Toast.LENGTH_SHORT).show();
                            refreshAdapters();
                            hasUnsavedChanges = false;
                            autoSaveFailureNotified = false;
                            parsePending = false;
                            applyAutoSaveState();
                        }).show());

        builder.setNegativeButton("返回", (d, i) -> showParseErrorDialog(result));

        builder.show();
    }

    private void refreshAdapters() {
        tabAdapter.notifyDataSetChanged();
        codeBlockAdapter.updateCodeBlocks(currentTab.getCodeBlocks());
        codeBlockAdapter.notifyDataSetChanged();
    }

    // ==================== 保存 ====================

    private void saveProject() {
        if (parsePending) {
            Toast.makeText(this, "项目解析异常，已暂停保存以保护原文件", Toast.LENGTH_LONG).show();
            return;
        }
        if (projectPath == null) {
            Toast.makeText(this, "无法保存：未指定保存路径", Toast.LENGTH_SHORT).show();
            return;
        }

        boolean success = ProjectManager.saveProject(projectPath, tabs);
        if (success) {
            hasUnsavedChanges = false;
            autoSaveFailureNotified = false;
            Toast.makeText(this, "保存成功", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean saveProjectSilently() {
        if (parsePending || projectPath == null) return false;
        if (!hasUnsavedChanges) return true;
        if (ProjectManager.saveProject(projectPath, tabs)) {
            hasUnsavedChanges = false;
            return true;
        }
        return false;
    }

    private void markAsChanged() {
        hasUnsavedChanges = true;
    }

    // ==================== 退出提醒 ====================

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (hasUnsavedChanges) {
            new SheetBuilder(this)
                    .setTitle("未保存的更改")
                    .setMessage("当前项目有未保存的更改，是否保存后退出？")
                    .setPositiveButton("保存并退出", (dialog, which) -> {
                        saveProject();
                        if (!hasUnsavedChanges) finish();
                    })
                    .setNegativeButton("不保存", (dialog, which) -> {
                        hasUnsavedChanges = false;
                        finish();
                    })
                    .setNeutralButton("取消", null)
                    .show();
        } else {
            super.onBackPressed();
        }
    }

    // ==================== 生命周期 ====================

    @Override
    protected void onPause() {
        super.onPause();
        saveProjectSilently();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (autoSaveHandler != null && autoSaveRunnable != null) {
            autoSaveHandler.removeCallbacks(autoSaveRunnable);
        }
        saveProjectSilently();
    }
}
