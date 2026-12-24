package mituran.gglua.tool.cppstudio;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;

/** C++ project workbench: modules, artifacts, compilation, exports and in-app injection. */
public final class CppProjectActivity extends AppCompatActivity {
    private static final int REQ_IMPORT_SO = 701;
    private static final int REQ_TARGET_APK = 702;
    private static final int REQ_SOURCE_EDITOR = 703;
    private static final int REQ_RECIPE = 704;
    private static final int MAX_SO = 64 * 1024 * 1024;
    private static final long MAX_APK = 768L * 1024 * 1024;

    private File projectDir;
    private CppProject project;
    private TextView environment;
    private Button examples, recipeButton, inject;
    private LinearLayout overlayStyle;
    private TextView overlaySummary;
    private CppFileList files;
    private RecyclerView list;
    private View tools, title, exportButton;
    private TabLayout tabs;
    private EditText search;
    private ImageButton searchButton;
    private CppConsole console;
    private boolean building, injecting, exporting, installingSdk;
    private String buildingId, revealKey;
    private final Parcelable[] positions = new Parcelable[2];

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String path = getIntent() == null ? null : getIntent().getStringExtra("path");
        if (path == null || path.isEmpty()) { finish(); return; }
        projectDir = new File(path);
        try {
            project = CppProject.open(projectDir);
        } catch (Exception failure) {
            Toast.makeText(this, "无法打开 C++ 项目：" + failure.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_cpp_project);
        title = findViewById(R.id.cpp_environment);
        environment = findViewById(R.id.cpp_environment_label);
        ((TextView) findViewById(R.id.cpp_project_name)).setText(projectDir.getName());
        title.setOnClickListener(v -> showEnvironment());
        findViewById(R.id.cpp_back).setOnClickListener(v -> {
            if (searching()) closeSearch();
            else getOnBackPressedDispatcher().onBackPressed();
        });
        console = new CppConsole(this, state);
        list = findViewById(R.id.cpp_files);
        list.setLayoutManager(new LinearLayoutManager(this));
        files = new CppFileList(this, project);
        list.setAdapter(files);
        tools = findViewById(R.id.cpp_tools);
        buildTools();
        tabs = findViewById(R.id.cpp_tabs);
        for (String label : new String[]{"工程文件", "构建产物", "工具"})
            tabs.addTab(tabs.newTab().setText(label));
        search = findViewById(R.id.cpp_search_text);
        searchButton = findViewById(R.id.cpp_search);
        searchButton.setOnClickListener(v -> {
            if (!searching()) openSearch("");
            else if (search.length() > 0) search.setText("");
            else closeSearch();
        });
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable value) {
                if (searching()) {
                    files.filter(false, true, value.toString());
                    list.scrollToPosition(0);
                    searchButton.setContentDescription(value.length() > 0 ? "清空搜索" : "关闭搜索");
                }
            }
        });
        search.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard();
            return true;
        });
        exportButton = findViewById(R.id.cpp_export);
        exportButton.setOnClickListener(v -> showExportOptions());
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabUnselected(TabLayout.Tab tab) { remember(tab.getPosition()); }
            @Override public void onTabSelected(TabLayout.Tab tab) { showTab(tab.getPosition()); }
            @Override public void onTabReselected(TabLayout.Tab tab) {
                if (tab.getPosition() == 2) tools.scrollTo(0, 0);
                else list.smoothScrollToPosition(0);
            }
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (searching()) closeSearch();
                else if (!console.collapse() && !busy()) finish();
            }
        });
        if (state != null) {
            int selected = state.getInt("tab");
            if (selected != 0) tabs.selectTab(tabs.getTabAt(selected));
            if (state.containsKey("query")) openSearch(state.getString("query", ""));
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if (console != null) console.resize();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (tabs == null) return;
        out.putInt("tab", tabs.getSelectedTabPosition());
        if (searching()) out.putString("query", search.getText().toString());
        console.save(out);
    }

    @Override protected void onResume() {
        super.onResume();
        if (project == null || building || exporting || injecting || installingSdk) return;
        try {
            project.reload();
            CppMemorySdk.ensureHeader(this, project);
        } catch (Exception failure) { toast("刷新项目失败：" + failure.getMessage()); }
        renderModules();
        if (revealKey != null) {
            int position = files.reveal(revealKey);
            if (position >= 0) list.scrollToPosition(position);
            revealKey = null;
        }
    }

    private void remember(int tab) {
        if (tab < 2) positions[tab] = list.getLayoutManager().onSaveInstanceState();
    }

    private void showTab(int tab) {
        tools.setVisibility(tab == 2 ? View.VISIBLE : View.GONE);
        list.setVisibility(tab == 2 ? View.GONE : View.VISIBLE);
        if (tab == 2) return;
        files.filter(tab == 1, false, "");
        if (positions[tab] == null) list.scrollToPosition(0);
        else list.getLayoutManager().onRestoreInstanceState(positions[tab]);
    }

    private boolean searching() { return search.getVisibility() == View.VISIBLE; }

    private void openSearch(String query) {
        console.collapse();
        remember(tabs.getSelectedTabPosition());
        tools.setVisibility(View.GONE);
        tabs.setVisibility(View.GONE);
        title.setVisibility(View.GONE);
        exportButton.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);
        search.setVisibility(View.VISIBLE);
        searchButton.setImageResource(R.drawable.bp_x);
        search.setText(query);
        search.setSelection(query.length());
        search.requestFocus();
        search.post(() -> getSystemService(InputMethodManager.class)
                .showSoftInput(search, InputMethodManager.SHOW_IMPLICIT));
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    private void closeSearch() {
        hideKeyboard();
        search.setVisibility(View.GONE);
        title.setVisibility(View.VISIBLE);
        tabs.setVisibility(View.VISIBLE);
        exportButton.setVisibility(View.VISIBLE);
        searchButton.setImageResource(R.drawable.bp_search);
        searchButton.setContentDescription(getString(R.string.cpp_ui_search));
        showTab(tabs.getSelectedTabPosition());
    }

    private void showEnvironment() {
        int plugin = CppBuilder.pluginState(this);
        String detail = plugin == 2 ? "编译插件已就绪。每个源码模块会独立生成一个 .so 文件。"
                : plugin == 1 ? "插件版本过旧或签名不匹配。请安装与 GGtool 同签名的 0.5.0 或更新版本。"
                : "未安装编译插件。请安装与 GGtool 同签名的 0.5.0 或更新版本并打开一次。仍可编辑源码和导入 SO。";
        boolean installed = new File(project.includeDir, CppMemorySdk.SCRIPT).isFile();
        String sdk = installed ? "项目已有 ggtool.h。可新建控件回显示例，查看按钮事件、开关和数值校验。"
                : "添加 ggtool.h 后可使用简易入口、控件事件和参数校验。现有模块可能需要重新编译。";
        sdk += "\n控件快照、类型化读写和搜索入口都在 ggtool.h；需要搜索时再安装 ggsearch.h / gghost.h。";
        AlertDialog.Builder dialog = new SheetBuilder(this).setTitle("编译环境")
                .setMessage("GGTool Clang  ·  C++17  ·  arm64-v8a\n" + CppBuilder.MODULE_ABI + "\n\n" + detail
                        + "\n\n脚本 SDK\n" + sdk);
        if (installed) dialog.setNegativeButton("关闭", null).setNeutralButton("更新 SDK 副本", (d, w) -> previewSdkUpdate())
                .setPositiveButton("创建回显示例", (d, w) -> addScriptPreview());
        else dialog.setNegativeButton("取消", null)
                .setPositiveButton("添加 ggtool.h", (d, w) -> installScriptSdk());
        dialog.show();
    }

    private void addScriptPreview() {
        nameSheet("新建控件回显示例", "模块名称", "控件回显", "创建并编辑", value -> {
            CppProject.Module module = CppMemorySdk.addPreview(this, project, value);
            revealKey = module.id;
            editModule(module);
        });
    }

    private void installScriptSdk() {
        if (busy()) return;
        installingSdk = true;
        renderModules();
        new Thread(() -> {
            try {
                String result = CppMemorySdk.installScriptHeader(getApplicationContext(), project)
                        ? "已添加 include/ggtool.h" : "已保留项目原有的 ggtool.h";
                runOnUiThread(() -> finishScriptSdk(result, true));
            } catch (Exception failure) {
                runOnUiThread(() -> finishScriptSdk("添加脚本 SDK 失败：" + failure.getMessage(), false));
            }
        }, "cpp-script-sdk").start();
    }

    private void previewSdkUpdate() {
        if (busy()) return;
        installingSdk = true;
        renderModules();
        new Thread(() -> {
            try {
                CppMemorySdk.UpdatePlan plan = CppMemorySdk.planScriptHeaderUpdate(project,
                        CppMemorySdk.scriptHeader(getApplicationContext()));
                runOnUiThread(() -> {
                    installingSdk = false;
                    renderModules();
                    if (isFinishing() || isDestroyed()) return;
                    new SheetBuilder(this).setTitle("更新 SDK 副本？")
                            .setMessage(plan.summary() + "\n\n仅替换 include/ggtool.h，不改源码或其他已安装头文件。"
                                    + "更新后已有模块可能需要重新编译；不会自动编译、注入或运行。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("备份并更新", (d, w) -> applySdkUpdate()).show();
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    installingSdk = false; renderModules();
                    if (!isFinishing() && !isDestroyed()) toast("无法更新：" + failure.getMessage());
                });
            }
        }, "cpp-script-sdk-plan").start();
    }

    private void applySdkUpdate() {
        if (busy()) return;
        installingSdk = true;
        renderModules();
        new Thread(() -> {
            try {
                CppMemorySdk.UpdatePlan plan = CppMemorySdk.updateScriptHeader(project,
                        CppMemorySdk.scriptHeader(getApplicationContext()));
                runOnUiThread(() -> {
                    installingSdk = false; renderModules();
                    if (!isFinishing() && !isDestroyed()) {
                        toast("已更新 include/ggtool.h；已备份 include/" + plan.backupName + "，请重新编译受影响的模块");
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    installingSdk = false; renderModules();
                    if (!isFinishing() && !isDestroyed()) toast("更新失败：" + failure.getMessage());
                });
            }
        }, "cpp-script-sdk-update").start();
    }

    private void finishScriptSdk(String result, boolean success) {
        installingSdk = false;
        if (isFinishing() || isDestroyed()) return;
        renderModules();
        if (!success || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            toast(result);
            return;
        }
        new SheetBuilder(this).setTitle(result)
                .setMessage("可新建一个独立的控件回显模块。示例只显示输入值，已有源码保持不变。")
                .setNegativeButton("完成", null)
                .setPositiveButton("创建回显示例", (d, w) -> addScriptPreview()).show();
    }

    private void showExportOptions() {
        if (busy()) return;
        new SheetBuilder(this).icons(R.drawable.bp_filecode, R.drawable.bp_box)
                .setTitle("导出工程")
                .setItems(new String[]{"全部源码和头文件  ·  ZIP", "全部 SO  ·  ZIP"}, (d, i) -> {
                    if (i == 1 && !hasAnyArtifact()) { toast("暂无可导出的 SO"); return; }
                    export(i == 0);
                }).setNegativeButton("取消", null).show();
    }

    private void buildTools() {
        LinearLayout content = findViewById(R.id.cpp_tools_content);
        // A quiet utility index: two sibling cards, one clear action each, and
        // the overlay preset presented as a tappable summary rather than a
        // third full-width button in a wall of buttons.
        LinearLayout examplesCard = CppUi.card(this);
        LinearLayout examplesHead = CppUi.row(this);
        examplesHead.addView(CppUi.text(this, "内存修改模板", 15, CppUi.INK, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView exampleBadge = CppUi.text(this, "2 个模板", 10.5f, CppUi.OK, true);
        exampleBadge.setGravity(android.view.Gravity.CENTER);
        exampleBadge.setPadding(CppUi.dp(this, 9), CppUi.dp(this, 3), CppUi.dp(this, 9), CppUi.dp(this, 3));
        exampleBadge.setBackground(CppUi.chip(this, CppUi.OK));
        examplesHead.addView(exampleBadge);
        examplesCard.addView(examplesHead);
        TextView examplesHint = CppUi.text(this,
                "两个可编辑的实战骨架：搜索→改善搜索→修改，以及按模块基址+偏移定位后修改。默认参数可对本机靶场直接编译验证。",
                12, CppUi.MUTED, false);
        examplesHint.setLineSpacing(0, 1.12f);
        examplesHint.setPadding(0, CppUi.dp(this, 5), 0, CppUi.dp(this, 10));
        examplesCard.addView(examplesHint);
        examples = CppUi.button(this, "载入模板", false);
        examples.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        examples.setContentDescription("载入内存修改模板（2 个模板）");
        examples.setOnClickListener(v -> addMemoryTemplates());
        recipeButton = CppUi.button(this, "新建功能模块", true);
        recipeButton.setContentDescription("新建功能模块，选择简易配方");
        recipeButton.setOnClickListener(v -> openRecipe(null));
        examplesCard.addView(recipeButton, new LinearLayout.LayoutParams(-1, CppUi.dp(this, 42)));
        TextView recipeHint = CppUi.text(this, "按基址偏移、值搜索、导出符号或指针链生成源码。预览后再保存。", 11, CppUi.MUTED, false);
        recipeHint.setPadding(0, CppUi.dp(this, 5), 0, CppUi.dp(this, 8));
        examplesCard.addView(recipeHint);
        examplesCard.addView(examples, new LinearLayout.LayoutParams(CppUi.dp(this, 116), CppUi.dp(this, 42)));
        TextView headerLine = CppUi.text(this, "内置 ggtool.h、ggsearch.h 与 gghost.h", 11, CppUi.MUTED, false);
        headerLine.setPadding(0, CppUi.dp(this, 10), 0, 0);
        examplesCard.addView(headerLine);
        content.addView(examplesCard, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 10)));

        LinearLayout injectionCard = CppUi.card(this);
        LinearLayout injectionTop = CppUi.row(this);
        injectionTop.addView(CppUi.text(this, "悬浮窗与注入", 15, CppUi.INK, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView local = CppUi.text(this, "设备内完成", 10.5f, CppUi.ACCENT, true);
        local.setGravity(android.view.Gravity.CENTER);
        local.setPadding(CppUi.dp(this, 9), CppUi.dp(this, 3), CppUi.dp(this, 9), CppUi.dp(this, 3));
        local.setBackground(CppUi.chip(this, CppUi.ACCENT));
        injectionTop.addView(local);
        injectionCard.addView(injectionTop);
        TextView injectionHint = CppUi.text(this,
                "选择目标 APK 和要注入的模块，在手机内打包、签名。运行后先显示一个可替换的图标，展开即是分页调试台。",
                12, CppUi.MUTED, false);
        injectionHint.setLineSpacing(0, 1.12f);
        injectionHint.setPadding(0, CppUi.dp(this, 5), 0, CppUi.dp(this, 10));
        injectionCard.addView(injectionHint);

        overlayStyle = new LinearLayout(this);
        overlayStyle.setOrientation(LinearLayout.HORIZONTAL);
        overlayStyle.setGravity(android.view.Gravity.CENTER_VERTICAL);
        overlayStyle.setMinimumHeight(CppUi.dp(this, 68));
        overlayStyle.setPadding(CppUi.dp(this, 12), CppUi.dp(this, 9), CppUi.dp(this, 8), CppUi.dp(this, 9));
        GradientDrawable block = CppUi.rounded(Color.rgb(245, 248, 255), CppUi.dp(this, 13),
                Color.rgb(209, 220, 248), CppUi.dp(this, 1));
        overlayStyle.setBackground(new RippleDrawable(ColorStateList.valueOf(0x18073FFD), block, null));
        overlayStyle.setClickable(true);
        overlayStyle.setContentDescription("自定义悬浮窗样式");
        LinearLayout presetText = new LinearLayout(this);
        presetText.setOrientation(LinearLayout.VERTICAL);
        presetText.addView(CppUi.text(this, "悬浮窗方案 · 点击自定义", 11, CppUi.ACCENT, true));
        overlaySummary = CppUi.text(this, "", 12, CppUi.INK, true);
        overlaySummary.setPadding(0, CppUi.dp(this, 3), 0, CppUi.dp(this, 2));
        overlaySummary.setLineSpacing(0, 1.08f);
        presetText.addView(overlaySummary);
        presetText.addView(CppUi.text(this, "页面 · 控件 · 图标 · 配色 · 实时预览", 11, CppUi.MUTED, false));
        overlayStyle.addView(presetText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageButton styleMore = new ImageButton(this);
        styleMore.setImageResource(R.drawable.bp_chevronright);
        styleMore.setColorFilter(CppUi.ACCENT);
        styleMore.setBackground(null);
        styleMore.setPadding(CppUi.dp(this, 8), CppUi.dp(this, 8), CppUi.dp(this, 8), CppUi.dp(this, 8));
        styleMore.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        overlayStyle.addView(styleMore, new LinearLayout.LayoutParams(CppUi.dp(this, 36), CppUi.dp(this, 44)));
        overlayStyle.setOnClickListener(v -> {
            if (busy()) return;
            startActivity(new Intent(this, CppOverlaySettingsActivity.class)
                    .putExtra("path", projectDir.getAbsolutePath()));
        });
        injectionCard.addView(overlayStyle, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 11)));

        inject = CppUi.button(this, "选择目标 APK 并自动注入", true);
        injectionCard.addView(inject, new LinearLayout.LayoutParams(-1, CppUi.dp(this, 44)));
        inject.setOnClickListener(v -> pickFile(REQ_TARGET_APK, "*/*"));
        TextView limits = CppUi.text(this,
                "仅支持独立 APK、arm64-v8a。重签名后不能覆盖安装异签名原应用；需先卸载原应用（会丢数据）。",
                11, CppUi.WARN, false);
        limits.setLineSpacing(0, 1.08f);
        limits.setPadding(CppUi.dp(this, 2), CppUi.dp(this, 9), CppUi.dp(this, 2), 0);
        injectionCard.addView(limits);
        content.addView(injectionCard, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 8)));

        LinearLayout simulationCard = CppUi.card(this);
        LinearLayout simulationTop = CppUi.row(this);
        simulationTop.addView(CppUi.text(this, "模拟测试", 15, CppUi.INK, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView simulationBadge = CppUi.text(this, "不接触真实进程", 10.5f, CppUi.WARN, true);
        simulationBadge.setGravity(android.view.Gravity.CENTER);
        simulationBadge.setPadding(CppUi.dp(this, 9), CppUi.dp(this, 3),
                CppUi.dp(this, 9), CppUi.dp(this, 3));
        simulationBadge.setBackground(CppUi.chip(this, CppUi.WARN));
        simulationTop.addView(simulationBadge);
        simulationCard.addView(simulationTop);
        TextView simulationHint = CppUi.text(this,
                "用内置评审示例和隔离测试替身预览 UI 报文、tick、快照与故障分支。"
                        + "只显示模拟返回值、输出文本和错误阶段，不会编译、注入或导出。",
                12, CppUi.MUTED, false);
        simulationHint.setLineSpacing(0, 1.12f);
        simulationHint.setPadding(0, CppUi.dp(this, 5), 0, CppUi.dp(this, 10));
        simulationCard.addView(simulationHint);
        Button simulationButton = CppUi.button(this, "打开模拟页面（非真机结果）", false);
        simulationButton.setContentDescription("打开模拟测试页面，不接触真实进程");
        simulationButton.setOnClickListener(v ->
                startActivity(new Intent(this, CppSimulationActivity.class)));
        simulationCard.addView(simulationButton, new LinearLayout.LayoutParams(-1, CppUi.dp(this, 42)));
        content.addView(simulationCard, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 8)));
    }

    private void renderModules() {
        int plugin = CppBuilder.pluginState(this);
        environment.setText(plugin == 2 ? "Clang 已就绪  ·  C++17" : plugin == 1 ? "Clang 需更新" : "未安装 Clang");
        environment.setTextColor(plugin == 2 ? CppUi.MUTED : CppUi.WARN);
        CppFileList.dot(environment, plugin == 2 ? CppUi.OK : CppUi.WARN);
        boolean idle = !building && !injecting && !exporting && !installingSdk;
        CppFileList.enable(examples, idle);
        CppFileList.enable(recipeButton, idle);
        CppFileList.enable(exportButton, idle);
        CppFileList.enable(inject, idle && hasAnyArtifact());
        CppFileList.enable(overlayStyle, idle);
        String summary = project.overlay.workbenchSummary(project.modules.size());
        overlaySummary.setText(summary);
        overlayStyle.setContentDescription("自定义悬浮窗样式 · " + summary);
        files.refresh(building ? buildingId : null, !idle, plugin);
    }

    private boolean hasAnyArtifact() {
        for (CppProject.Module m : project.modules) if (project.artifact(m).length() > 0) return true;
        return false;
    }

    void importLibrary() { pickFile(REQ_IMPORT_SO, "*/*"); }

    void moduleAction(CppProject.Module module) {
        if (building && module.id.equals(buildingId)) { console.expand(true); return; }
        if (busy()) return;
        if (module.source == null) chooseSourceForImportOnly(module);
        else if (CppBuilder.pluginState(this) != 2) showEnvironment();
        else compile(module);
    }

    void showDetails(CppProject.Module module) {
        File so = project.artifact(module);
        String origin = "built".equals(module.origin) ? "插件编译" : "导入文件";
        StringBuilder message = new StringBuilder(module.state(project));
        if (module.source != null) message.append("\n源码  src/").append(module.source);
        if (so.length() > 0) {
            message.append("\n\n").append(module.artifactName()).append("\n").append(origin)
                    .append("  ·  ").append(human(so.length())).append("  ·  arm64-v8a");
            if (module.builtAt > 0) message.append("\n").append(new SimpleDateFormat(
                    "yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(module.builtAt)));
            if (!module.sha256.isEmpty()) message.append("\n\nSHA-256\n").append(module.sha256);
        }
        if (!module.buildError.isEmpty()) {
            message.append(so.length() > 0 ? "\n\n已保留上次产物\n" : "\n\n").append(module.buildError);
        }
        if (module.authoring != null) {
            CppAuthoring linked = module.authoring;
            message.append("\n\n持久化配方 · ").append(linked.recipe).append(" v").append(linked.recipeVersion);
            if (linked.detached) message.append("\n已脱离配方；保留当前普通源码、头文件和产物。");
            else if (!linked.supported()) message.append("\n此配方版本当前无法重新生成；仅可编辑源码或导出，不会静默改写参数。");
            else if (module.source != null && project.source(module).isFile()
                    && linked.matches(CppProject.sha256OrEmpty(project.source(module))))
                message.append("\nschema 2 · 源码与上次生成摘要一致");
            else message.append("\nschema 2 · 源码已手工修改（与上次生成摘要不同）");
        }
        AlertDialog.Builder sheet = new SheetBuilder(this).setTitle(module.name)
                .setMessage(message).setNegativeButton("关闭", null);
        if (module.hasSource()) {
            sheet.setPositiveButton("编辑源码", (d, w) -> editModule(module));
            if (module.authoring != null && module.authoring.supported())
                sheet.setNeutralButton("配方选项", (d, w) -> showRecipeOptions(module));
            else sheet.setNeutralButton("用简易配方覆盖", (d, w) -> openRecipe(module));
        }
        AlertDialog dialog = sheet.show();
        TextView detail = dialog.findViewById(android.R.id.message);
        if (detail != null) detail.setTextIsSelectable(true);
    }

    private void showRecipeOptions(CppProject.Module module) {
        if (busy()) return;
        boolean edited = !module.authoring.matches(CppProject.sha256OrEmpty(project.source(module)));
        String state = edited
                ? "源码已手工修改：当前源码与上次生成摘要不同。重新生成会覆盖这些修改，请先预览；如只保留手改，可脱离配方。"
                : "当前源码与上次生成摘要一致。可修改已保存的参数重新生成，或脱离配方保留当前普通源码。";
        new SheetBuilder(this).setTitle("持久化配方 · " + module.name).setMessage(state)
                .setNegativeButton("取消", null)
                .setNeutralButton("编辑配方参数", (dialog, which) -> openRecipe(module))
                .setPositiveButton("脱离配方", (dialog, which) -> confirmDetach(module.id, module.name)).show();
    }

    private void confirmDetach(String moduleId, String name) {
        new SheetBuilder(this).setTitle("脱离配方？").setMessage("「" + name
                + "」将不再是可重新生成的配方模块。\n\n保留当前源码、项目头文件和已编译产物；不会自动编译、注入或删除文件。项目继续使用 schema 2，历史配方记录只留在配置中作标识，不再用于覆盖源码。")
                .setNegativeButton("取消", null)
                .setPositiveButton("脱离配方", (dialog, which) -> detachRecipe(moduleId)).show();
    }

    private void detachRecipe(String moduleId) {
        if (busy()) return;
        try {
            CppProject.Module module = project.byId(moduleId);
            if (module == null || module.authoring == null) throw new IOException("模块或配方关联已不存在");
            project.detachRecipe(module);
            revealKey = module.id;
            renderModules();
            toast("已脱离配方，源码和产物保持不变");
        } catch (Exception failure) {
            toast("无法脱离配方：" + failure.getMessage());
            renderModules();
        }
    }

    private interface NameAction { void apply(String value) throws Exception; }

    private void nameSheet(String label, String hint, String initial, String confirm, NameAction save) {
        if (busy()) return;
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint(hint);
        input.setText(initial);
        input.setSelectAllOnFocus(true);
        AlertDialog dialog = new SheetBuilder(this).setTitle(label).setView(wrapDialogView(input))
                .setNegativeButton("取消", null).setPositiveButton(confirm, null).show();
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        positive.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (value.isEmpty()) { input.setError("请输入名称"); return; }
            try {
                save.apply(value);
                dialog.dismiss();
            } catch (Exception e) { input.setError(e.getMessage()); }
        });
        input.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            positive.performClick();
            return true;
        });
        input.requestFocus();
        input.post(() -> getSystemService(InputMethodManager.class)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT));
    }

    void addSourceModule() {
        if (busy()) return;
        new SheetBuilder(this).setTitle("新建源码模块 · 选择起点")
                .setItems(new String[]{
                        "简易模式 · 选择功能配方",
                        "脚本模式 · ggtool.h 最小业务函数",
                        "专业模式 · 手写原始入口"}, (dialog, which) -> {
                    if (which == 0) openRecipe(null);
                    else if (which == 1) addMinimalScriptModule();
                    else addProfessionalModule();
                }).setNegativeButton("取消", null).show();
    }

    private void addProfessionalModule() {
        nameSheet("专业模式 · 新建源码模块", "模块名称", "模块 " + (project.modules.size() + 1), "创建并编辑", value -> {
            CppProject.Module module = project.addSourceModule(value);
            revealKey = module.id;
            editModule(module);
        });
    }

    private void addMinimalScriptModule() {
        boolean addHeader = !new File(project.includeDir, CppMemorySdk.SCRIPT).isFile();
        nameSheet(addHeader ? "脚本模式 · 同时添加共享头 ggtool.h" : "脚本模式 · 最小示例",
                "模块名称", "脚本模块 " + (project.modules.size() + 1), "创建并编辑", value -> {
            installingSdk = true;
            renderModules();
            new Thread(() -> {
                try {
                    CppProject.Module module = CppMemorySdk.addMinimal(getApplicationContext(), project, value);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        installingSdk = false;
                        renderModules();
                        revealKey = module.id;
                        editModule(module);
                    });
                } catch (Exception failure) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        installingSdk = false;
                        renderModules();
                        toast("创建脚本模块失败：" + failure.getMessage());
                    });
                }
            }, "cpp-minimal-script").start();
        });
    }

    private void openRecipe(CppProject.Module target) {
        if (busy()) return;
        Intent intent = new Intent(this, CppRecipeActivity.class)
                .putExtra("path", projectDir.getAbsolutePath());
        if (target != null) intent.putExtra("moduleId", target.id);
        startActivityForResult(intent, REQ_RECIPE);
    }

    private void addMemoryTemplates() {
        if (busy()) return;
        new AlertDialog.Builder(this).setTitle("载入内存修改模板")
                .setMessage("添加两个可编辑的 C++17 源码模板：\n\n"
                        + "模板1 · 普通搜索 → 改善搜索 → 修改：按当前值初筛，再用相邻值过滤候选，唯一命中后写入并校验。\n"
                        + "模板2 · 基址 + 偏移修改：findModule 得到加载基址，加 ELF 符号偏移后直接读写固定字段。\n\n"
                        + "默认参数针对本机已安装的 libvmpfixture.so，可直接编译验证；用于其他目标时先改源码顶部参数区，并保留唯一命中/范围检查。")
                .setNegativeButton("取消", null)
                .setPositiveButton("载入模板", (d, w) -> {
                    try {
                        CppMemorySdk.addTemplates(this, project);
                        renderModules();
                        toast("已载入两个模板，按注释修改参数后点击编译");
                    } catch (Exception e) { toast("添加失败：" + e.getMessage()); }
                }).show();
    }

    private View wrapDialogView(View child) {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setPadding(CppUi.dp(this, 22), CppUi.dp(this, 4), CppUi.dp(this, 22), 0);
        wrapper.addView(child, new LinearLayout.LayoutParams(-1, -2));
        return wrapper;
    }

    void moduleActions(CppProject.Module module) {
        if (busy()) return;
        List<String> actions = new ArrayList<>();
        actions.add("模块详情");
        actions.add("重命名");
        actions.add("运行方式：" + runModeLabel(module.intervalMs));
        if (module.source == null && "imported".equals(module.origin)) actions.add("关联到项目源码");
        if (module.source != null && "imported".equals(module.origin)) actions.add("取消源码关联");
        actions.add("移除模块");
        new SheetBuilder(this).icons(R.drawable.bp_info, R.drawable.bp_pencil, R.drawable.bp_clock,
                actions.size() == 4 ? R.drawable.bp_trash2 : R.drawable.bp_filecode, R.drawable.bp_trash2)
                .setTitle(module.name).setItems(actions.toArray(new String[0]), (d, which) -> {
            String action = actions.get(which);
            if (action.equals("模块详情")) showDetails(module);
            else if (action.equals("重命名")) renameModule(module);
            else if (action.startsWith("运行方式：")) chooseRunMode(module);
            else if (action.equals("关联到项目源码")) chooseSourceForImportOnly(module);
            else if (action.equals("取消源码关联")) {
                try { project.unlinkSource(module); renderModules(); toast("已取消关联，导入的 SO 仍保留"); }
                catch (Exception e) { toast(e.getMessage()); }
            } else removeModule(module);
        }).show();
    }

    private static String runModeLabel(long intervalMs) {
        if (intervalMs <= 0) return "启用时执行一次";
        return "每 " + intervalMs + " ms 重复执行";
    }

    private void chooseRunMode(CppProject.Module module) {
        final long[] options = {0, 500, 1000, 2000};
        String[] labels = {"启用时执行一次", "每 500 ms 重复", "每 1000 ms 重复", "每 2000 ms 重复"};
        int checked = 0;
        for (int i = 0; i < options.length; i++) if (options[i] == module.intervalMs) checked = i;
        new AlertDialog.Builder(this).setTitle("「" + module.name + "」运行方式")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    module.intervalMs = options[which];
                    try { project.save(); } catch (Exception e) { toast("保存失败：" + e.getMessage()); }
                    renderModules();
                    d.dismiss();
                }).setNegativeButton("取消", null).show();
    }

    private void renameModule(CppProject.Module module) {
        nameSheet("重命名模块", "模块名称", module.name, "保存", name -> {
            project.rename(module, name);
            renderModules();
        });
    }

    private void chooseSourceForImportOnly(CppProject.Module module) {
        List<CppProject.Module> choices = new ArrayList<>();
        for (CppProject.Module m : project.modules) if (m.source != null && m != module) choices.add(m);
        if (choices.isEmpty()) { toast("请先新建一个源码模块"); return; }
        String[] labels = new String[choices.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = choices.get(i).name + "  ·  src/" + choices.get(i).source;
        new SheetBuilder(this).setTitle("关联到哪个 .cpp？（仅记录来源，不验证一致性）")
                .setItems(labels, (d, which) -> {
                    try { project.linkExistingSource(module, choices.get(which), false); renderModules(); }
                    catch (Exception e) { toast(e.getMessage()); }
                }).setNegativeButton("取消", null).show();
    }

    private void removeModule(CppProject.Module module) {
        new SheetBuilder(this).destructive().setTitle("移除模块？")
                .setMessage("将移除「" + module.name + "」及其项目内 SO。源码文件会保留在 src/，可用于重新创建模块。")
                .setNegativeButton("取消", null).setPositiveButton("移除", (d, w) -> {
                    try { project.removeModule(module); renderModules(); }
                    catch (Exception e) { toast(e.getMessage()); }
                }).show();
    }

    void editModule(CppProject.Module module) {
        if (!busy()) openEditor("src/" + module.source, module.name, module.id);
    }

    void editHeader(String path) {
        if (!busy()) openEditor("include/" + path, new File(path).getName(), null);
    }

    private void openEditor(String relative, String title, String moduleId) {
        openEditor(relative, title, moduleId, 0);
    }

    private void openEditor(String relative, String title, String moduleId, int line) {
        openEditor(relative, title, moduleId, line, 0);
    }

    private void openEditor(String relative, String title, String moduleId, int line, int column) {
        Intent intent = new Intent(this, CppSourceEditorActivity.class)
                .putExtra("diagnosticLine", line)
                .putExtra("diagnosticColumn", column)
                .putExtra("project", projectDir.getAbsolutePath())
                .putExtra("relative", relative)
                .putExtra("title", title)
                .putExtra("compileModule", moduleId);
        startActivityForResult(intent, REQ_SOURCE_EDITOR);
    }

    void createHeader() {
        nameSheet("新建头文件", "common.h 或 utils/color.hpp", "", "创建并编辑", value -> {
            File created = project.createHeader(value);
            String path = project.includeDir.toPath().relativize(created.toPath()).toString()
                    .replace(File.separatorChar, '/');
            revealKey = "include/" + path;
            editHeader(path);
        });
    }

    private void showDiagnostic(String moduleId, String output) {
        CppProject.Module module = project.byId(moduleId);
        List<CppDiagnostic> diagnostics = CppDiagnostic.all(output, project, module);
        if (diagnostics.isEmpty()) return;
        Runnable[] open = new Runnable[diagnostics.size()];
        String[] labels = new String[diagnostics.size()];
        for (int i = 0; i < diagnostics.size(); i++) {
            CppDiagnostic diagnostic = diagnostics.get(i);
            String path = diagnostic.path;
            labels[i] = path + "  ·  " + diagnostic.line + ":" + diagnostic.column;
            open[i] = () -> {
                if (busy()) return;
                if (diagnostic.header == null) {
                    CppProject.Module current = project.byId(moduleId);
                    if (current != null && path.equals(current.source)) {
                        openEditor("src/" + path, current.name, moduleId, diagnostic.line, diagnostic.column);
                        return;
                    }
                } else {
                    try {
                        File candidate = new File(project.includeDir, path).getCanonicalFile();
                        if (candidate.isFile() && candidate.getPath().startsWith(project.includeDir.getCanonicalPath() + File.separator)) {
                            openEditor("include/" + path, candidate.getName(), null, diagnostic.line, diagnostic.column);
                            return;
                        }
                    } catch (IOException failure) { toast(failure.getMessage()); return; }
                }
                toast("报错文件已移动或不存在");
            };
        }
        console.diagnostic("定位错误（" + diagnostics.size() + "）  ·  " + labels[0], v -> {
            if (diagnostics.size() == 1) open[0].run();
            else new SheetBuilder(this).setTitle("编译错误").setItems(labels, (d, which) -> open[which].run())
                    .setNegativeButton("关闭", null).show();
        });
    }

    private void compile(CppProject.Module module) {
        if (busy()) return;
        if (module.source == null || !project.source(module).isFile()) { toast("此模块没有可编译的源码"); return; }
        if (CppBuilder.pluginState(this) != 2) { toast("需要兼容的 GGTool Clang 0.5.0+ 插件"); renderModules(); return; }
        if (searching()) hideKeyboard();
        buildingId = module.id;
        building = true;
        console.collapse();
        console.start("准备编译「" + module.name + "」\n");
        renderModules();
        console.status("正在编译 · " + module.name, CppUi.ACCENT);
        final String moduleId = module.id;
        Thread worker = new Thread(() -> {
            final CppBuildInputs inputs;
            try {
                inputs = CppBuildInputs.pack(project, module);
                runOnUiThread(() -> console.append("编译包 · " + inputs.zip.length + " bytes\n"));
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    building = false;
                    if (isFinishing() || isDestroyed()) return;
                    console.append("读取源码失败：" + failure.getMessage() + "\n");
                    console.status("准备编译失败", CppUi.ERROR);
                    console.expand(true);
                    renderModules();
                });
                return;
            }
            try {
                CppBuilder.Output output = CppBuilder.compile(getApplicationContext(), inputs.zip,
                        text -> runOnUiThread(() -> console.append(text + "\n")));
                File folder = new File(getCacheDir(), "cpp-build");
                if (!folder.isDirectory()) folder.mkdirs();
                File so = new File(folder, moduleId + ".so");
                try (FileOutputStream out = new FileOutputStream(so)) { out.write(output.library); }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) { building = false; return; }
                    try {
                        CppProject.Module current = project.byId(moduleId);
                        if (current == null) throw new IOException("模块已被移除");
                        project.built(current, so, inputs.digest);
                        console.status("编译成功 · " + output.totalMs + " ms", CppUi.OK);
                        console.append("编译成功 · " + output.library.length + " bytes · " + output.totalMs + " ms\n"
                                + "SHA-256 " + current.sha256 + "\n"
                                + CppRunNotices.afterCompile(current.name));
                    } catch (Exception e) {
                        console.append("保存产物失败：" + e.getMessage() + "\n");
                        console.status("保存产物失败", CppUi.ERROR);
                        console.expand(true);
                        toast("保存产物失败：" + e.getMessage());
                    } finally { building = false; renderModules(); }
                });
            } catch (Throwable failure) {
                android.util.Log.e("CppStudio", "compile worker failed", failure);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    try {
                        CppProject.Module current = project.byId(moduleId);
                        if (current != null) project.buildFailed(current, crop(String.valueOf(failure), 1800));
                    } catch (Exception ignored) { }
                    console.append("编译失败：" + failure + "\n");
                    building = false;
                    renderModules();
                    showDiagnostic(moduleId, failure.toString());
                    console.status("编译失败 · " + module.name, CppUi.ERROR);
                    console.expand(true);
                });
            }
        }, "cpp-module-compile");
        worker.setDaemon(true);
        worker.start();
    }

    private void export(boolean sources) {
        if (busy()) return;
        exporting = true;
        renderModules();
        console.start(sources ? "正在导出全部源码…\n" : "正在导出全部 SO…\n");
        Thread worker = new Thread(() -> {
            try {
                File file = sources ? CppExporter.exportSources(project) : CppExporter.exportLibraries(project);
                runOnUiThread(() -> {
                    console.append("导出完成\n" + file.getAbsolutePath() + "\n" + human(file.length()) + "\n");
                    exporting = false;
                    if (isFinishing() || isDestroyed()) return;
                    console.status("导出完成", CppUi.OK);
                    renderModules();
                    showExportResult(file);
                });
            } catch (Throwable e) {
                android.util.Log.e("CppStudio", "export worker failed", e);
                runOnUiThread(() -> {
                    exporting = false;
                    if (isFinishing() || isDestroyed()) return;
                    renderModules();
                    console.append("导出失败：" + e.getMessage() + "\n");
                    console.status("导出失败", CppUi.ERROR);
                    console.expand(true);
                });
            }
        }, "cpp-export");
        worker.setDaemon(true);
        worker.start();
    }

    private void showExportResult(File file) {
        new SheetBuilder(this).setTitle("导出完成").setMessage(file.getAbsolutePath()
                        + "\n\n" + human(file.length()))
                .setNegativeButton("关闭", null)
                .setPositiveButton("分享 ZIP", (d, w) -> shareFile(file, "application/zip"))
                .show();
    }

    private void shareFile(File file, String mime) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent share = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "分享"));
        } catch (Exception e) { toast("无法分享：" + e.getMessage()); }
    }

    private void pickFile(int request, String mime) {
        if (busy()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, request);
        } catch (Exception e) { toast("没有可用的文件选择器"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQ_RECIPE) {
            if (result != RESULT_OK || data == null) return;
            String moduleId = data.getStringExtra(CppRecipeActivity.RESULT_MODULE);
            if (moduleId == null) return;
            try {
                project.reload();
                CppProject.Module module = project.byId(moduleId);
                if (module != null) {
                    revealKey = module.id;
                    renderModules();
                    editModule(module);
                }
            } catch (Exception failure) { toast("读取生成模块失败：" + failure.getMessage()); }
            return;
        }
        if (request == REQ_SOURCE_EDITOR) {
            if (result != RESULT_OK || data == null || project == null) return;
            String moduleId = data.getStringExtra("compileModule");
            if (moduleId == null) return;
            try {
                project.reload();
                CppProject.Module module = project.byId(moduleId);
                if (module != null) {
                    if (searching()) closeSearch();
                    if (tabs.getSelectedTabPosition() != 0) tabs.selectTab(tabs.getTabAt(0));
                    revealKey = null;
                    int position = files.reveal(moduleId);
                    if (position >= 0) list.scrollToPosition(position);
                    compile(module);
                }
            } catch (Exception failure) {
                toast("重新读取项目失败：" + failure.getMessage());
            }
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request != REQ_IMPORT_SO && request != REQ_TARGET_APK) return;
        try {
            String name = displayName(uri);
            boolean so = request == REQ_IMPORT_SO;
            File dir = new File(getCacheDir(), "cpp-incoming");
            if (!dir.isDirectory()) dir.mkdirs();
            File copied = new File(dir, String.format(Locale.ROOT, "%s-%d%s", so ? "import" : "target",
                    System.currentTimeMillis(), so ? ".so" : ".apk"));
            copyUri(uri, copied, so ? MAX_SO : MAX_APK);
            if (so) handleImportedSo(copied, name);
            else confirmInjection(copied, name);
        } catch (Exception e) {
            toast("读取文件失败：" + e.getMessage());
        }
    }

    private String displayName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String value = c.getString(0);
                if (value != null && !value.isEmpty()) return value;
            }
        } catch (Exception ignored) { }
        String value = uri.getLastPathSegment();
        return value == null ? "未命名" : new File(value).getName();
    }

    private void copyUri(Uri uri, File dest, long max) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new Exception("无法打开文件");
            byte[] buffer = new byte[65536];
            long total = 0;
            for (int n; (n = in.read(buffer)) != -1; ) {
                total += n;
                if (total > max) throw new Exception("文件超过大小限制");
                out.write(buffer, 0, n);
            }
        }
    }

    private void handleImportedSo(File copied, String originalName) {
        if (busy()) return;
        String problem;
        try { problem = CppElfVerifier.check(copied); }
        catch (Exception e) { problem = e.getMessage(); }
        if (problem != null) {
            //noinspection ResultOfMethodCallIgnored
            copied.delete();
            toast("无法导入：" + problem);
            return;
        }
        List<CppProject.Module> candidates = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        labels.add("仅导入为独立模块");
        for (CppProject.Module m : project.modules) {
            if (m.source != null) {
                candidates.add(m);
                labels.add("关联到：" + m.name + "（替换其当前产物）");
            }
        }
        new SheetBuilder(this).setTitle("导入 " + originalName + "（请只使用可信来源）")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    try {
                        if (which == 0) {
                            String base = originalName.replaceFirst("(?i)\\.so$", "");
                            CppProject.Module module = project.addImportModule(base);
                            project.installImportedArtifact(module, copied, false);
                        } else {
                            CppProject.Module target = candidates.get(which - 1);
                            project.installImportedArtifact(target, copied, true);
                        }
                        //noinspection ResultOfMethodCallIgnored
                        copied.delete();
                        renderModules();
                        toast("已导入，产物保存在项目 artifacts/");
                    } catch (Exception e) { toast("导入失败：" + e.getMessage()); }
                }).setNegativeButton("取消", (d, w) -> copied.delete()).show();
    }

    // ---- In-app injection. -->

    private void confirmInjection(File targetApk, String displayName) {
        List<CppProject.Module> ready = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<Boolean> selected = new ArrayList<>();
        for (CppProject.Module m : project.modules) {
            File so = project.artifact(m);
            if (!so.isFile() || so.length() == 0) continue;
            try { if (CppElfVerifier.check(so) != null) continue; }
            catch (Exception invalid) { continue; }
            ready.add(m);
            labels.add(m.name + "  ·  " + m.state(project) + "  ·  " + m.artifactName());
            selected.add(true);
        }
        if (ready.isEmpty()) { toast("项目里没有可注入的模块 .so"); return; }
        boolean[] checked = new boolean[selected.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = selected.get(i);
        new AlertDialog.Builder(this).setTitle("选择要注入的模块 · " + displayName)
                .setMultiChoiceItems(labels.toArray(new String[0]), checked, (d, i, value) -> checked[i] = value)
                .setNegativeButton("取消", null)
                .setPositiveButton("注入", (d, w) -> {
                    List<CppProject.Module> chosen = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) chosen.add(ready.get(i));
                    if (chosen.isEmpty()) { toast("请至少选择一个模块"); return; }
                    runInjection(targetApk, chosen);
                }).show();
    }

    private void runInjection(File targetApk, List<CppProject.Module> chosen) {
        if (busy()) return;
        injecting = true;
        console.start("开始自动注入 · " + chosen.size() + " 个模块\n");
        renderModules();
        final String pendingId = projectDir.getName();
        Thread worker = new Thread(() -> {
            File pending = null;
            try {
                File folder = CppExporter.exportDirectory();
                if (!folder.isDirectory() && !folder.mkdirs()) throw new Exception("无法创建导出目录");
                String time = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
                File output = new File(folder, projectDir.getName().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                        + "_injected_" + time + ".apk");
                for (int i = 1; output.exists(); i++) output = new File(folder,
                        projectDir.getName().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                                + "_injected_" + time + "_" + i + ".apk");
                pending = new File(output.getParentFile(), output.getName() + ".pending");
                final File[] progress = new File[1];
                CppInjector.Result result = CppInjector.inject(getApplicationContext(), project, chosen,
                        targetApk, pending, text -> runOnUiThread(() -> console.append(text + "\n")));
                CppProject.moveReplace(pending, output);
                pending = null;
                final File finalOutput = output;
                runOnUiThread(() -> {
                    injecting = false;
                    console.append("注入完成\n" + finalOutput.getAbsolutePath() + "\n"
                            + finalOutput.length() + " bytes\nSHA-256 " + result.sha256 + "\n"
                            + CppRunNotices.afterInjection() + "\n");
                    renderModules();
                    console.status("注入完成", CppUi.OK);
                    injectionResult(finalOutput);
                });
            } catch (Throwable failure) {
                android.util.Log.e("CppStudio", "inject worker failed", failure);
                if (pending != null) pending.delete();
                runOnUiThread(() -> {
                    injecting = false;
                    console.append("注入失败：" + failure + "\n");
                    console.status("注入失败", CppUi.ERROR);
                    toast("注入失败：" + failure);
                    renderModules();
                });
            }
        }, "cpp-inject");
        worker.setDaemon(true);
        worker.start();
    }

    private void injectionResult(File apk) {
        new AlertDialog.Builder(this).setTitle("注入包已生成")
                .setMessage(apk.getAbsolutePath() + "\n\n"
                        + "安装提醒：目标若使用不同签名，必须先卸载原应用（会清除数据）。\n"
                        + "安装后请为目标应用开启“显示在其他应用上层”权限，启动目标即可看到运行器。\n\n"
                        + CppRunNotices.afterInjection())
                .setNegativeButton("关闭", null)
                .setNeutralButton("分享 APK", (d, w) -> shareFile(apk, "application/vnd.android.package-archive"))
                .setPositiveButton("安装", (d, w) -> installApk(apk))
                .show();
    }

    private void installApk(File apk) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apk),
                            "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) { toast("无法打开安装器：" + e.getMessage()); }
    }

    private boolean busy() {
        if (building || injecting || exporting || installingSdk) { toast("当前有任务正在执行，请稍候"); return true; }
        return false;
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    static String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.2f MiB", bytes / (1024.0 * 1024.0));
    }

    private static String crop(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
