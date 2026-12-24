package mituran.gglua.tool.cppstudio;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;
import io.github.rosemoe.sora.widget.CodeEditor;

/** Mode-A recipe form and preview. Nothing is written until the final confirmation. */
public final class CppRecipeActivity extends AppCompatActivity {
    static final String RESULT_MODULE = "moduleId";
    private static final String STATE_PARAMS = "params";
    private static final String STATE_PREVIEW = "preview";
    private static final String STATE_SOURCE = "source";
    private static final String STATE_DIRTY = "dirty";
    private static final String STATE_ADVANCED = "advanced";

    private File projectDir;
    private String overwriteId;
    private String targetVersion;
    private CppProject.Module overwrite;
    private LinearLayout content;
    private ImageButton back;
    private Button primaryAction;
    private final Map<String, TextInputLayout> fields = new HashMap<>();
    private final Map<String, TextInputEditText> inputs = new HashMap<>();
    private RadioGroup typeGroup;
    private RadioButton type32, type64;
    private CheckBox expectedEnabled;
    private LinearLayout advanced;
    private TextView advancedToggle;
    private enum Mode { BASE, SEARCH, SYMBOL, CHAIN, CONTROL }
    private final Map<Mode, CppControlRecipe.Draft> controlDrafts = new java.util.EnumMap<>(Mode.class);
    private CppControlPanel controlPanel;
    private CppOverlaySettings overlay;
    private String controlName = "悬浮窗控制";
    private String previewConfig;
    private String previewSummary = "";
    private String bindId = "";
    private int period;
    private boolean numberSource;
    private Mode mode = Mode.BASE;
    private final CppBaseOffsetRecipe.Params base = new CppBaseOffsetRecipe.Params();
    private final CppAddressRecipe symbol = new CppAddressRecipe(false);
    private final CppAddressRecipe chain = new CppAddressRecipe(true);
    private final CppValueSearchRecipe.Params search = new CppValueSearchRecipe.Params();
    private CppControlRecipe.Draft controlDraft() { return controlDrafts.get(mode); }
    private CppAddressRecipe address() {
        return mode == Mode.SYMBOL ? symbol : mode == Mode.CHAIN ? chain : null;
    }

    private CppBaseOffsetRecipe.Params active() {
        return address() == null ? base : address().data;
    }

    private String moduleName() {
        return mode == Mode.CONTROL ? controlName : mode == Mode.SEARCH ? search.name : active().name;
    }
    private String previewSource;
    private boolean previewing, dirty, expandAdvanced;
    private SaveState saveState;
    private CppAuthoring openedRecipe;
    private boolean keepRecipe, recipeEdited;
    private JSONObject previewParameters;
    private CheckBox keepRecipeChoice;

    public static final class SaveState extends ViewModel {
        final MutableLiveData<CppProject.Module> result = new MutableLiveData<>();
        final MutableLiveData<Exception> failure = new MutableLiveData<>();
        boolean saving;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String path = getIntent() == null ? null : getIntent().getStringExtra("path");
        if (path == null || path.isEmpty()) { finish(); return; }
        projectDir = new File(path);
        overwriteId = getIntent().getStringExtra("moduleId");
        try {
            CppProject project = CppProject.openExisting(projectDir);
            overlay = project.overlay.copy().normalized();
            for (Mode item : Mode.values())
                controlDrafts.put(item, new CppControlRecipe.Draft(item == Mode.CONTROL));
            if (overwriteId != null) {
                overwrite = project.byId(overwriteId);
                String current = CppRecipeFiles.targetVersion(project, overwrite);
                targetVersion = state == null ? current : state.getString("targetVersion", current);
                base.name = symbol.data.name = chain.data.name = overwrite.name;
                search.name = overwrite.name;
                controlName = overwrite.name;
                if (overwrite.authoring != null && overwrite.authoring.supported()) {
                    openedRecipe = overwrite.authoring;
                    mode = modeForRecipe(openedRecipe.recipe);
                    restoreParameters(openedRecipe.parameters);
                    keepRecipe = true;
                    refreshRecipeEdited();
                }
            }
        } catch (Exception failure) {
            Toast.makeText(this, failure.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (state != null) restore(state);
        saveState = new ViewModelProvider(this).get(SaveState.class);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(CppUi.BG);
        root.setFitsSystemWindows(true);
        LinearLayout toolbar = CppUi.row(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(CppUi.dp(this, 4), CppUi.dp(this, 6), CppUi.dp(this, 12), CppUi.dp(this, 6));
        toolbar.setBackgroundColor(CppUi.CARD);
        back = new ImageButton(this);
        back.setImageResource(R.drawable.bp_arrowleft);
        back.setContentDescription("返回");
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        back.setBackgroundResource(ripple.resourceId);
        back.setPadding(CppUi.dp(this, 12), 0, CppUi.dp(this, 12), 0);
        back.setOnClickListener(v -> navigateBack());
        toolbar.addView(back, new LinearLayout.LayoutParams(CppUi.dp(this, 52), CppUi.dp(this, 52)));
        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(CppUi.text(this, "简易模式", 18, CppUi.INK, true));
        heading.addView(CppUi.text(this, "单次执行 · 预览后生成普通 C++ 源码", 11.5f, CppUi.MUTED, false));
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(toolbar);
        View line = new View(this);
        line.setBackgroundColor(CppUi.LINE);
        root.addView(line, new LinearLayout.LayoutParams(-1, CppUi.dp(this, 1)));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { navigateBack(); }
        });
        if (previewing) showPreview();
        else showForm();
        saveState.result.observe(this, module -> {
            setResult(RESULT_OK, new Intent().putExtra(RESULT_MODULE, module.id));
            finish();
        });
        saveState.failure.observe(this, failure -> {
            if (failure == null) return;
            saveState.failure.setValue(null);
            saveState.saving = false;
            updateSaveButton();
            String message = String.valueOf(failure.getMessage());
            androidx.appcompat.app.AlertDialog.Builder failed = new SheetBuilder(this).setTitle("保存失败，已保留输入")
                    .setMessage(message)
                    .setPositiveButton("返回修改", (dialog, which) -> showForm());
            if (message.contains("更新 SDK 副本"))
                failed.setNeutralButton("更新 SDK 副本", (dialog, which) -> previewRecipeSdkUpdate());
            failed.show();
        });
    }

    /** Explicit confirmation after a recipe save reports an outdated project SDK copy. */
    private void previewRecipeSdkUpdate() {
        new Thread(() -> {
            try {
                CppMemorySdk.UpdatePlan plan = CppMemorySdk.planScriptHeaderUpdate(CppProject.openExisting(projectDir),
                        CppMemorySdk.scriptHeader(getApplicationContext()));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    new SheetBuilder(this).setTitle("更新 SDK 副本？")
                            .setMessage(plan.summary() + "\n\n仅替换 include/ggtool.h，不改源码、ggui.h 或 ggmemory.h。"
                                    + "更新不会自动保存当前配方；返回后请再次确认保存。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("备份并更新", (d, w) -> applyRecipeSdkUpdate()).show();
                });
            } catch (Exception error) {
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed())
                    Toast.makeText(this, "无法更新 SDK：" + error.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        }, "cpp-recipe-sdk-plan").start();
    }

    private void applyRecipeSdkUpdate() {
        new Thread(() -> {
            try {
                CppMemorySdk.UpdatePlan plan = CppMemorySdk.updateScriptHeader(
                        CppProject.openExisting(projectDir), CppMemorySdk.scriptHeader(getApplicationContext()));
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed())
                    Toast.makeText(this, "已更新 include/ggtool.h；备份 include/" + plan.backupName
                            + "，请再次确认保存配方", Toast.LENGTH_LONG).show(); });
            } catch (Exception error) {
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed())
                    Toast.makeText(this, "更新失败：" + error.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        }, "cpp-recipe-sdk-update").start();
    }

    private void restore(Bundle state) {
        mode = Mode.valueOf(state.getString("mode", state.getBoolean("valueSearch") ? "SEARCH" : "BASE"));
        controlName = state.getString("controlName", controlName);
        for (Mode item : controlDrafts.keySet()) {
            Bundle draft = state.getBundle("draft." + item.name());
            if (draft == null) continue;
            for (String key : controlDrafts.get(item).values.keySet())
                controlDrafts.get(item).values.put(key,
                        draft.getString(key, controlDrafts.get(item).get(key)));
        }
        previewConfig = state.getString("previewConfig");
        previewSummary = state.getString("previewSummary", "");
        bindId = state.getString("bindId", "");
        numberSource = state.getBoolean("numberSource");
        period = state.getInt("period");
        search.name = state.getString("searchName", search.name);
        search.library = state.getString("searchLibrary", search.library);
        search.value = state.getString("searchValue", search.value);
        search.newValue = state.getString("searchNew", search.newValue);
        search.neighbors = state.getString("neighbors", search.neighbors);
        search.limit = state.getString("limit", search.limit);
        restoreParams(state.getBundle(STATE_PARAMS), base);
        restoreAddress(state.getBundle("symbol"), symbol);
        restoreAddress(state.getBundle("chain"), chain);
        previewSource = state.getString(STATE_SOURCE);
        String prepared = state.getString("previewParameters");
        try {
            previewParameters = prepared == null || prepared.isEmpty() ? null : new JSONObject(prepared);
        } catch (org.json.JSONException invalid) {
            previewParameters = null;
        }
        previewing = state.getBoolean(STATE_PREVIEW) && previewSource != null;
        dirty = state.getBoolean(STATE_DIRTY, true);
        expandAdvanced = state.getBoolean(STATE_ADVANCED, false);
        keepRecipe = state.getBoolean("keepRecipe", keepRecipe);
        recipeEdited = state.getBoolean("recipeEdited", recipeEdited);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (!previewing && !inputs.isEmpty()) readForm();
        out.putString("mode", mode.name());
        out.putString("controlName", controlName);
        for (Mode item : controlDrafts.keySet()) {
            Bundle draft = new Bundle();
            for (Map.Entry<String, String> value : controlDrafts.get(item).values.entrySet())
                draft.putString(value.getKey(), value.getValue());
            out.putBundle("draft." + item.name(), draft);
        }
        out.putString("previewConfig", previewConfig);
        out.putString("previewSummary", previewSummary);
        out.putString("bindId", bindId);
        out.putBoolean("numberSource", numberSource);
        out.putInt("period", period);
        out.putString("searchName", search.name);
        out.putString("searchLibrary", search.library);
        out.putString("searchValue", search.value);
        out.putString("searchNew", search.newValue);
        out.putString("neighbors", search.neighbors);
        out.putString("limit", search.limit);
        out.putString("targetVersion", targetVersion);
        out.putBundle(STATE_PARAMS, saveParams(base));
        out.putBundle("symbol", saveAddress(symbol));
        out.putBundle("chain", saveAddress(chain));
        out.putString(STATE_SOURCE, previewSource);
        out.putBoolean(STATE_PREVIEW, previewing);
        out.putBoolean(STATE_DIRTY, dirty);
        out.putBoolean(STATE_ADVANCED, expandAdvanced);
        out.putBoolean("keepRecipe", keepRecipe);
        out.putBoolean("recipeEdited", recipeEdited);
        out.putString("previewParameters", previewParameters == null ? null : previewParameters.toString());
    }

    private Bundle saveParams(CppBaseOffsetRecipe.Params p) {
        Bundle b = new Bundle();
        b.putString("name", p.name);
        b.putString("library", p.library);
        b.putString("moduleOffset", p.moduleOffset);
        b.putString("fieldOffset", p.fieldOffset);
        b.putString("newValue", p.newValue);
        b.putString("expected", p.expectedValue);
        b.putBoolean("expectedEnabled", p.expectedEnabled);
        b.putBoolean("u64", p.type == CppBaseOffsetRecipe.Type.U64);
        return b;
    }

    private void restoreParams(Bundle b, CppBaseOffsetRecipe.Params p) {
        if (b == null) return;
        p.name = b.getString("name", p.name);
        p.library = b.getString("library", p.library);
        p.moduleOffset = b.getString("moduleOffset", p.moduleOffset);
        p.fieldOffset = b.getString("fieldOffset", p.fieldOffset);
        p.newValue = b.getString("newValue", p.newValue);
        p.expectedValue = b.getString("expected", p.expectedValue);
        p.expectedEnabled = b.getBoolean("expectedEnabled", true);
        p.type = b.getBoolean("u64") ? CppBaseOffsetRecipe.Type.U64 : CppBaseOffsetRecipe.Type.U32;
    }

    private Bundle saveAddress(CppAddressRecipe a) {
        Bundle b = saveParams(a.data);
        b.putString("symbol", a.symbol);
        b.putString("index", a.index);
        b.putString("offsets", a.offsets);
        b.putBoolean("bySymbol", a.bySymbol);
        b.putBoolean("readFirst", a.readFirst);
        b.putBoolean("write", a.write);
        return b;
    }

    private void restoreAddress(Bundle b, CppAddressRecipe a) {
        if (b == null) return;
        restoreParams(b, a.data);
        a.symbol = b.getString("symbol", a.symbol);
        a.index = b.getString("index", a.index);
        a.offsets = b.getString("offsets", a.offsets);
        a.bySymbol = b.getBoolean("bySymbol", true);
        a.readFirst = b.getBoolean("readFirst", true);
        a.write = b.getBoolean("write");
    }

    private static String recipeId(Mode value) {
        if (value == Mode.BASE) return CppAuthoring.BASE_OFFSET;
        if (value == Mode.SEARCH) return CppAuthoring.VALUE_SEARCH;
        if (value == Mode.SYMBOL) return CppAuthoring.SYMBOL;
        if (value == Mode.CHAIN) return CppAuthoring.POINTER_CHAIN;
        return CppAuthoring.CONTROL;
    }

    private static Mode modeForRecipe(String recipe) {
        if (CppAuthoring.BASE_OFFSET.equals(recipe)) return Mode.BASE;
        if (CppAuthoring.VALUE_SEARCH.equals(recipe)) return Mode.SEARCH;
        if (CppAuthoring.SYMBOL.equals(recipe)) return Mode.SYMBOL;
        if (CppAuthoring.POINTER_CHAIN.equals(recipe)) return Mode.CHAIN;
        return Mode.CONTROL;
    }

    /** Captures only the active recipe's validated form state; the JSON is bounded by CppAuthoring. */
    private JSONObject captureParameters() throws Exception {
        JSONObject value = new JSONObject();
        value.put("name", moduleName());
        JSONObject control = new JSONObject();
        for (Map.Entry<String, String> item : controlDraft().values.entrySet())
            control.put(item.getKey(), item.getValue());
        value.put("control", control);
        if (mode == Mode.CONTROL) return CppAuthoring.boundedParameters(value);
        CppBaseOffsetRecipe.Params p = active();
        value.put("library", p.library);
        value.put("type", p.type == CppBaseOffsetRecipe.Type.U64 ? "u64" : "u32");
        if (mode == Mode.SEARCH) {
            value.put("value", search.value);
            value.put("newValue", search.newValue);
            value.put("neighbors", search.neighbors);
            value.put("limit", search.limit);
        } else {
            value.put("moduleOffset", p.moduleOffset);
            value.put("fieldOffset", p.fieldOffset);
            value.put("newValue", p.newValue);
            value.put("expectedEnabled", p.expectedEnabled);
            value.put("expected", p.expectedValue);
            CppAddressRecipe a = address();
            if (a != null) {
                value.put("symbol", a.symbol);
                value.put("index", a.index);
                value.put("offsets", a.offsets);
                value.put("bySymbol", a.bySymbol);
                value.put("readFirst", a.readFirst);
                value.put("write", a.write);
            }
        }
        return CppAuthoring.boundedParameters(value);
    }

    private void restoreParameters(JSONObject value) throws Exception {
        JSONObject control = value.optJSONObject("control");
        if (control != null) {
            CppControlRecipe.Draft draft = controlDraft();
            for (String key : draft.values.keySet())
                if (control.has(key)) draft.values.put(key, control.getString(key));
        }
        if (mode == Mode.CONTROL) {
            controlName = value.optString("name", controlName);
            return;
        }
        if (mode == Mode.SEARCH) {
            search.name = value.optString("name", search.name);
            search.library = value.optString("library", search.library);
            search.value = value.getString("value");
            search.newValue = value.optString("newValue", search.newValue);
            search.neighbors = value.optString("neighbors", search.neighbors);
            search.limit = value.optString("limit", search.limit);
            return;
        }
        CppBaseOffsetRecipe.Params p = active();
        p.name = value.optString("name", p.name);
        p.library = value.optString("library", p.library);
        p.moduleOffset = value.optString("moduleOffset", p.moduleOffset);
        p.fieldOffset = value.optString("fieldOffset", p.fieldOffset);
        p.newValue = value.optString("newValue", p.newValue);
        p.expectedEnabled = value.optBoolean("expectedEnabled", p.expectedEnabled);
        p.expectedValue = value.optString("expected", p.expectedValue);
        p.type = "u64".equals(value.optString("type", "u32"))
                ? CppBaseOffsetRecipe.Type.U64 : CppBaseOffsetRecipe.Type.U32;
        CppAddressRecipe a = address();
        if (a != null) {
            a.symbol = value.optString("symbol", a.symbol);
            a.index = value.optString("index", a.index);
            a.offsets = value.optString("offsets", a.offsets);
            a.bySymbol = value.optBoolean("bySymbol", a.bySymbol);
            a.readFirst = value.optBoolean("readFirst", a.readFirst);
            a.write = value.optBoolean("write", a.write);
        }
    }

    private void refreshRecipeEdited() {
        if (openedRecipe == null || overwrite == null || overwrite.source == null) {
            recipeEdited = false;
            return;
        }
        try {
            recipeEdited = !openedRecipe.matches(CppAuthoring.sha256(
                    CppProject.readText(new File(projectDir, "src/" + overwrite.source))));
        } catch (Exception missing) {
            recipeEdited = true;
        }
    }

    private void showForm() {
        previewing = false;
        previewSource = null;
        fields.clear();
        inputs.clear();
        content.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout body = verticalBody();
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, -1));

        if (openedRecipe != null) {
            refreshRecipeEdited();
            LinearLayout saved = CppUi.card(this);
            saved.addView(CppUi.text(this, "已保存配方 · " + openedRecipe.recipe + " v"
                    + openedRecipe.recipeVersion, 14, recipeEdited ? CppUi.ERROR : CppUi.OK, true));
            String state = recipeEdited
                    ? "源码已手工修改：当前源码与上次生成摘要不同。\n重新生成前核对预览，保存会覆盖这些手改内容；如只想保留手改，请返回工作台并选择“脱离配方”。"
                    : "参数来自 cpp_project.json（schema 2），上次生成摘要与当前源码一致。\n修改参数并确认后将重新生成源码并更新摘要，不自动编译、注入或执行。";
            TextView warning = CppUi.text(this, state, 12, recipeEdited ? CppUi.ERROR : CppUi.MUTED, false);
            warning.setPadding(0, dp(6), 0, 0);
            saved.addView(warning);
            body.addView(saved, cardMargin());
        }
        boolean searching = mode == Mode.SEARCH;
        CppBaseOffsetRecipe.Params params = active();
        CppAddressRecipe address = address();
        body.addView(modeRow("基址 + 偏移", Mode.BASE, "值搜索", Mode.SEARCH), cardMargin());
        body.addView(modeRow("导出符号", Mode.SYMBOL, "指针链", Mode.CHAIN), cardMargin());
        body.addView(modeButton("悬浮窗控制", Mode.CONTROL), cardMargin());
        TextView help = CppUi.text(this,
                mode == Mode.CHAIN ? "已知固定指针路径时使用。示例来自独立测试包的指针结构，默认只读。"
                : mode == Mode.SYMBOL ? "知道库导出的数据名称时使用。默认只读自有靶场数组的第 4 项。"
                : searching ? "知道当前数值时，在指定库中搜索。仅匹配一处时才修改。示例参数仅用于自有靶场。"
                : "知道库名和偏移时，直接定位字段。只知道当前数值时，可切换到值搜索。示例参数仅用于自有靶场。",
                12.5f, CppUi.MUTED, false);
        help.setPadding(dp(6), 0, dp(6), 0);
        body.addView(help, cardMargin());

        LinearLayout form = CppUi.card(this);
        form.addView(CppUi.text(this, mode == Mode.CONTROL ? "控制模块" : searching ? "搜索与修改" : "模块与地址", 15, CppUi.INK, true));
        addField(form, CppBaseOffsetRecipe.FIELD_NAME, "模块显示名", moduleName(),
                "项目内显示，不影响 C++ 标识符");
        if (mode == Mode.CONTROL) {
            body.addView(form, cardMargin());
            addControlPanel(body);
            addRecipeChoice(body);
            addPrimaryAction(body);
            return;
        }
        addField(form, CppBaseOffsetRecipe.FIELD_LIBRARY, "库名或已加载路径", searching ? search.library : params.library,
                "库名须唯一匹配，重名时填写完整路径");
        CheckBox modify = null;
        if (searching) {
            TextView kind = CppUi.text(this, "数据类型    " + CppBaseOffsetRecipe.Type.U32.label, 14, CppUi.INK, true);
            kind.setPadding(0, dp(16), 0, dp(4));
            form.addView(kind);
            form.addView(CppUi.text(this, "目前只搜索 Dword，范围 0～4294967295。", 12, CppUi.MUTED, false));
            addField(form, CppValueSearchRecipe.FIELD_SEARCH, "搜索值", search.value,
                    "输入要查找的当前整数，支持十进制或 0x 十六进制");
            addField(form, CppBaseOffsetRecipe.FIELD_NEW_VALUE, "固定新值", search.newValue,
                    "只修改符合条件的唯一结果");
            addField(form, CppValueSearchRecipe.FIELD_NEIGHBORS, "相对位置筛选（可留空）", search.neighbors,
                    "留空只按当前值搜索。按 Dword 项数指定相对位置，例如 1=555、-2=79；最多 16 项");
        } else {
            if (address != null) addAddressFields(form, address);
            else {
                addField(form, CppBaseOffsetRecipe.FIELD_MODULE_OFFSET, "模块偏移", params.moduleOffset,
                        "十进制或 0x 十六进制，范围 0～0xFFFFFFFFFFFFFFFF");
                addField(form, CppBaseOffsetRecipe.FIELD_FIELD_OFFSET, "附加字段偏移（可留空）", params.fieldOffset,
                        "留空等于 0，与模块偏移相加不能超过 64 位范围");
            }
            addTypeChoice(form);
            if (address != null) {
                modify = checkBox("修改数值（不勾选时只读取）", address.write);
                form.addView(modify);
            }
            addField(form, CppBaseOffsetRecipe.FIELD_NEW_VALUE, "固定新值", params.newValue,
                    "按上方类型检查范围，支持十进制或 0x 十六进制");
        }
        body.addView(form, cardMargin());

        LinearLayout advancedCard = CppUi.card(this);
        advancedToggle = CppUi.text(this, "安全与运行方式  ·  展开", 13, CppUi.ACCENT, true);
        advancedToggle.setGravity(Gravity.CENTER_VERTICAL);
        advancedToggle.setMinHeight(CppUi.dp(this, 44));
        advancedToggle.setOnClickListener(v -> toggleAdvanced());
        advancedCard.addView(advancedToggle);
        advanced = new LinearLayout(this);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setVisibility(View.GONE);
        TextView fixed = CppUi.text(this,
                "启用时执行一次，使用上方固定新值。写入后始终读回核对。无需悬浮窗控件。",
                12, CppUi.MUTED, false);
        fixed.setPadding(0, 0, 0, CppUi.dp(this, 8));
        advanced.addView(fixed);
        if (searching) {
            advanced.addView(CppUi.text(this, "仅搜索指定库中可读写的区域。写入前会再次确认旧值等于搜索值。", 12, CppUi.MUTED, false));
            addField(advanced, CppValueSearchRecipe.FIELD_LIMIT, "候选上限", search.limit,
                    "2～4096。初搜达到上限即停止，避免遗漏其他匹配");
        } else {
            addExpectedField();
        }
        advancedCard.addView(advanced);
        body.addView(advancedCard, cardMargin());

        addControlPanel(body);
        TextView note = CppUi.text(this,
                "保存不会自动编译、注入或执行。是否保存配方参数由上方选项决定。",
                11.5f, CppUi.MUTED, false);
        note.setPadding(dp(8), 0, dp(8), dp(8));
        body.addView(note);
        addRecipeChoice(body);
        addPrimaryAction(body);
        if (overwrite != null) inputs.get(CppBaseOffsetRecipe.FIELD_NAME).setEnabled(false);
        if (expandAdvanced) toggleAdvanced();
        if (modify != null) {
            updateWriteFields(address.write, advancedCard);
            modify.setOnCheckedChangeListener((button, checked) -> {
                address.write = checked;
                if (controlPanel != null) controlPanel.allowNumber(checked);
                updateWriteFields(checked, advancedCard);
                markDirty();
            });
        }
    }

    /** Mode A remains the default; persisting parameters is always an explicit opt-in. */
    private void addRecipeChoice(LinearLayout body) {
        if (openedRecipe != null) {
            TextView kept = CppUi.text(this, "持久化配方（schema 2）已启用。重新保存会保留当前配方关联与参数。", 12, CppUi.OK, true);
            kept.setPadding(dp(6), dp(8), dp(6), dp(8));
            body.addView(kept);
            return;
        }
        keepRecipeChoice = checkBox("同时保存配方参数（可选，升级到 schema 2，重新打开可恢复表单）", keepRecipe);
        keepRecipeChoice.setOnCheckedChangeListener((button, checked) -> {
            keepRecipe = checked;
            markDirty();
        });
        body.addView(keepRecipeChoice);
        TextView hint = CppUi.text(this,
                "默认只保存普通源码并沿用 schema 1；勾选后会把配方标识、版本、参数与本次生成源码摘要写入 cpp_project.json，首次升级前保留原配置备份。",
                11.5f, CppUi.MUTED, false);
        hint.setPadding(dp(8), 0, dp(8), dp(8));
        body.addView(hint);
    }

    private int dp(int value) { return CppUi.dp(this, value); }

    private void addPrimaryAction(LinearLayout body) {
        primaryAction = CppUi.button(this, "预览完整源码", true);
        primaryAction.setOnClickListener(v -> validateAndPreview());
        body.addView(primaryAction, new LinearLayout.LayoutParams(-1, dp(46)));
    }

    private void addControlPanel(LinearLayout body) {
        boolean writing = address() == null || address().write;
        controlPanel = new CppControlPanel(this, overlay, controlDraft(), mode == Mode.CONTROL,
                overwrite == null, mode != Mode.SEARCH, writing, () -> {
                    markDirty();
                    CppAddressRecipe current = address();
                    refreshWriteField(current == null || current.write);
                });
        body.addView(controlPanel.card, cardMargin());
        refreshWriteField(writing);
    }

    private void refreshWriteField(boolean writing) {
        TextInputLayout value = fields.get(CppBaseOffsetRecipe.FIELD_NEW_VALUE);
        if (value == null) return;
        CppControlRecipe.Draft draft = controlDraft();
        boolean fixed = draft == null || !draft.active()
                || draft.get(CppControlRecipe.NUMBER).isEmpty();
        value.setVisibility(writing && fixed ? View.VISIBLE : View.GONE);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == CppControlPanel.EDIT_OVERLAY && result == RESULT_OK && !previewing) {
            readForm();
            try {
                CppProject project = CppProject.openExisting(projectDir);
                overlay = project.overlay.copy().normalized();
                previewConfig = CppProject.sha256(new File(projectDir, CppProject.CONFIG));
            } catch (Exception error) {
                Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
            }
            showForm();
        }
    }

    private void updateWriteFields(boolean write, LinearLayout advancedCard) {
        refreshWriteField(write);
        advancedCard.setVisibility(write ? View.VISIBLE : View.GONE);
    }

    private CheckBox checkBox(String label, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(label);
        box.setTextColor(CppUi.INK);
        box.setMinHeight(dp(44));
        box.setChecked(checked);
        return box;
    }

    private void addAddressFields(LinearLayout form, CppAddressRecipe a) {
        CheckBox fromSymbol = checkBox("从导出符号开始（取消后用模块偏移）", a.bySymbol);
        if (a.chain) form.addView(fromSymbol);
        addField(form, CppAddressRecipe.SYMBOL, "导出符号名", a.symbol,
                "填写库中公开的数据名称，区分大小写。找不到时停止");
        if (!a.chain) {
            addField(form, CppAddressRecipe.INDEX, "数组下标", a.index,
                    "从 0 开始，留空表示第 1 项。每项大小由下方数据类型决定");
            addField(form, CppBaseOffsetRecipe.FIELD_FIELD_OFFSET, "附加字段偏移（字节）", a.data.fieldOffset,
                    "在已选数组项上再加的字节数，留空等于 0");
            return;
        }
        addField(form, CppBaseOffsetRecipe.FIELD_MODULE_OFFSET, "起点模块偏移", a.data.moduleOffset,
                "填写相对于库基址的字节数，支持 0x 十六进制");
        showOrigin(a.bySymbol);
        fromSymbol.setOnCheckedChangeListener((button, checked) -> {
            a.bySymbol = checked;
            showOrigin(checked);
            markDirty();
        });
        CheckBox first = checkBox("在起点先读取一次指针", a.readFirst);
        first.setOnCheckedChangeListener((button, checked) -> {
            a.readFirst = checked;
            markDirty();
        });
        form.addView(first);
        addField(form, CppAddressRecipe.OFFSETS, "偏移链（字节）", a.offsets,
                "最多 16 项，用逗号分隔。除最后一项外，每加一个偏移就读取一次指针，最后一项定位字段");
    }

    private void showOrigin(boolean bySymbol) {
        fields.get(CppAddressRecipe.SYMBOL).setVisibility(bySymbol ? View.VISIBLE : View.GONE);
        fields.get(CppBaseOffsetRecipe.FIELD_MODULE_OFFSET).setVisibility(bySymbol ? View.GONE : View.VISIBLE);
    }

    private LinearLayout modeRow(String left, Mode first, String right, Mode second) {
        LinearLayout row = CppUi.row(this);
        row.addView(modeButton(left, first), new LinearLayout.LayoutParams(0, dp(44), 1));
        row.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        row.addView(modeButton(right, second), new LinearLayout.LayoutParams(0, dp(44), 1));
        return row;
    }

    private Button modeButton(String label, Mode choice) {
        Button button = CppUi.button(this, label, mode == choice);
        button.setSelected(mode == choice);
        button.setOnClickListener(v -> {
            if (mode == choice || saveState.saving) return;
            if (openedRecipe != null && choice != mode) {
                Toast.makeText(this, "重新生成保留原配方类型；要更换配方请新建模块并明确选择。", Toast.LENGTH_LONG).show();
                return;
            }
            readForm();
            mode = choice;
            showForm();
        });
        return button;
    }

    private void addTypeChoice(LinearLayout form) {
        CppBaseOffsetRecipe.Params params = active();
        TextView typeLabel = CppUi.text(this, "数据类型", 13, CppUi.MUTED, true);
        typeLabel.setPadding(0, dp(14), 0, dp(3));
        form.addView(typeLabel);
        typeGroup = new RadioGroup(this);
        typeGroup.setOrientation(RadioGroup.VERTICAL);
        type32 = radio(CppBaseOffsetRecipe.Type.U32.label, CppBaseOffsetRecipe.Type.U32 == params.type);
        type64 = radio(CppBaseOffsetRecipe.Type.U64.label, CppBaseOffsetRecipe.Type.U64 == params.type);
        typeGroup.addView(type32);
        typeGroup.addView(type64);
        form.addView(typeGroup);
        TextView range = CppUi.text(this, rangeText(), 12, CppUi.MUTED, false);
        form.addView(range);
        typeGroup.setOnCheckedChangeListener((group, checked) -> {
            range.setText(rangeText());
            fields.get(CppBaseOffsetRecipe.FIELD_NEW_VALUE).setError(null);
            fields.get(CppBaseOffsetRecipe.FIELD_EXPECTED).setError(null);
            markDirty();
        });
    }

    private String rangeText() {
        return "仅支持非负整数，范围 0～" + (type64.isChecked()
                ? CppBaseOffsetRecipe.Type.U64 : CppBaseOffsetRecipe.Type.U32).maximum;
    }

    private void addExpectedField() {
        CppBaseOffsetRecipe.Params params = active();
        expectedEnabled = checkBox("启用旧值保护（推荐）", params.expectedEnabled);
        TextView risk = CppUi.text(this,
                "风险：已关闭旧值保护。当前值可能已被其他操作改变，写入会直接覆盖它；仅保留写后读回，不能证明覆盖的是预期旧值。",
                12, CppUi.ERROR, false);
        risk.setPadding(0, dp(4), 0, dp(8));
        risk.setVisibility(params.expectedEnabled ? View.GONE : View.VISIBLE);
        expectedEnabled.setOnCheckedChangeListener((button, checked) -> {
            setExpectedEnabled(checked);
            risk.setVisibility(checked ? View.GONE : View.VISIBLE);
            markDirty();
        });
        advanced.addView(expectedEnabled);
        advanced.addView(risk);
        addField(advanced, CppBaseOffsetRecipe.FIELD_EXPECTED, "期望旧值", params.expectedValue,
                "旧值不符时拒绝写入；仅启用保护时生效");
        setExpectedEnabled(params.expectedEnabled);
    }

    private RadioButton radio(String label, boolean checked) {
        RadioButton value = new RadioButton(this);
        value.setText(label);
        value.setTextSize(14);
        value.setMinHeight(dp(44));
        value.setTextColor(CppUi.INK);
        value.setChecked(checked);
        return value;
    }

    private void addField(LinearLayout parent, String key, String label, String value, String helper) {
        TextInputLayout layout = new TextInputLayout(this);
        layout.setHint(label);
        layout.setHelperText(helper);
        layout.setHelperTextColor(android.content.res.ColorStateList.valueOf(CppUi.MUTED));
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(value);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                layout.setError(null);
                markDirty();
            }
        });
        layout.addView(input, new LinearLayout.LayoutParams(-1, -2));
        parent.addView(layout, CppUi.marginParams(-1, -2, 0, CppUi.dp(this, 10), 0, 0));
        fields.put(key, layout);
        inputs.put(key, input);
    }

    private void readForm() {
        if (mode == Mode.CONTROL) {
            controlName = text(CppBaseOffsetRecipe.FIELD_NAME);
            return;
        }
        if (mode == Mode.SEARCH) {
            search.name = text(CppBaseOffsetRecipe.FIELD_NAME);
            search.library = text(CppBaseOffsetRecipe.FIELD_LIBRARY);
            search.value = text(CppValueSearchRecipe.FIELD_SEARCH);
            search.newValue = text(CppBaseOffsetRecipe.FIELD_NEW_VALUE);
            search.neighbors = text(CppValueSearchRecipe.FIELD_NEIGHBORS);
            search.limit = text(CppValueSearchRecipe.FIELD_LIMIT);
            return;
        }
        CppBaseOffsetRecipe.Params value = active();
        CppAddressRecipe a = address();
        if (a != null) {
            a.symbol = text(CppAddressRecipe.SYMBOL);
            if (a.chain) a.offsets = text(CppAddressRecipe.OFFSETS);
            else a.index = text(CppAddressRecipe.INDEX);
        }
        value.name = text(CppBaseOffsetRecipe.FIELD_NAME);
        value.library = text(CppBaseOffsetRecipe.FIELD_LIBRARY);
        value.moduleOffset = text(CppBaseOffsetRecipe.FIELD_MODULE_OFFSET);
        value.fieldOffset = text(CppBaseOffsetRecipe.FIELD_FIELD_OFFSET);
        value.newValue = text(CppBaseOffsetRecipe.FIELD_NEW_VALUE);
        value.expectedValue = text(CppBaseOffsetRecipe.FIELD_EXPECTED);
        if (expectedEnabled != null) value.expectedEnabled = expectedEnabled.isChecked();
        value.type = type64.isChecked() ? CppBaseOffsetRecipe.Type.U64 : CppBaseOffsetRecipe.Type.U32;
    }

    private String text(String key) {
        TextInputEditText input = inputs.get(key);
        return input == null || input.getText() == null ? "" : input.getText().toString();
    }

    private void validateAndPreview() {
        if (saveState.saving) return;
        for (TextInputLayout field : fields.values()) field.setError(null);
        try {
            readForm();
            CppControlRecipe.Plan plan = controlDraft() == null ? null : CppControlRecipe.resolve(
                    controlDraft(), overlay, overwriteId, mode == Mode.CONTROL,
                    address() == null || address().write);
            previewSource = mode == Mode.SEARCH ? CppValueSearchRecipe.generate(search, plan)
                    : mode == Mode.CONTROL ? CppControlRecipe.generate(controlName, plan)
                    : mode == Mode.BASE ? CppBaseOffsetRecipe.generate(base, plan) : address().generate(plan);
            previewConfig = plan == null ? null : CppProject.sha256(new File(projectDir, CppProject.CONFIG));
            previewSummary = plan == null ? "" : plan.summary;
            bindId = plan == null ? "" : plan.bindId;
            numberSource = plan != null && plan.fromControl;
            period = plan == null ? 0 : plan.intervalMs;
            previewParameters = keepRecipe ? captureParameters() : null;
            showPreview();
        } catch (CppBaseOffsetRecipe.ValidationException error) {
            TextInputLayout field = fields.get(error.field);
            if (field == null) {
                if (controlPanel == null || !controlPanel.error(error.field, error.getMessage(), true))
                    Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            field.setError(error.getMessage());
            if (advanced != null && (CppBaseOffsetRecipe.FIELD_EXPECTED.equals(error.field) || CppValueSearchRecipe.FIELD_LIMIT.equals(error.field))
                    && advanced != null && advanced.getVisibility() != View.VISIBLE) toggleAdvanced();
            TextInputEditText input = inputs.get(error.field);
            if (input != null) {
                input.requestFocus();
                input.setSelection(input.length());
            }
        } catch (java.io.IOException error) {
            Toast.makeText(this, "无法预览项目配置：" + error.getMessage(), Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            Toast.makeText(this, "无法保存配方参数预览：" + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String orZero(String raw) { return raw.trim().isEmpty() ? "0" : raw.trim(); }

    private void showPreview() {
        previewing = true;
        fields.clear();
        inputs.clear();
        content.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = verticalBody();
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, -1));

        LinearLayout changes = CppUi.card(this);
        changes.addView(CppUi.text(this,
                overwrite == null ? "确认将新增一个普通源码模块" : "确认覆盖「" + overwrite.name + "」", 16, CppUi.INK, true));
        StringBuilder files = new StringBuilder();
        if (overwrite == null) {
            files.append("新增 src/<模块 ID>.cpp（保存时分配）\n更新 cpp_project.json，")
                    .append(keepRecipe ? "升级到 schema 2 并保存持久化配方" : "继续使用 schema 1");
        } else {
            files.append("将替换 src/").append(overwrite.source)
                    .append(" 的全部内容，原有手写修改会丢失。\n保留原模块 ID、SO 和项目配置。修改后请重新编译。");
            files.append(keepRecipe
                    ? "\n同步更新配方关联、参数和生成源码摘要（schema 2）。"
                    : "\n不保存配方参数；原模块关联不会被保留。");
        }
        if (keepRecipe) {
            files.append("\n\n持久化配方：").append(recipeId(mode)).append(" v").append(CppAuthoring.RECIPE_VERSION)
                    .append("\n可重新打开修改参数；重新生成前会检查源码是否被手工修改。");
            if (openedRecipe == null) files.append("\n首次升级若尚未备份，会保留 cpp_project.schema1.bak。");
        }
        if (recipeEdited) {
            files.append("\n\n⚠ 源码已手工修改：当前源码与上次生成摘要不同。\n确认保存会用本次生成源码覆盖这些手改内容；如只保留手改请返回并脱离配方。");
        }
        File sdk = new File(projectDir, "include/" + CppMemorySdk.SCRIPT);
        int requiredSdk = mode == Mode.SEARCH ? 2 : 1;
        files.append(sdk.isFile() ? "\n保留现有 include/ggtool.h，不覆盖用户修改"
                : "\n新增共享头 include/ggtool.h（API v" + requiredSdk + "），已有模块可能需要重编");
        CppBaseOffsetRecipe.Params params = active();
        boolean searching = mode == Mode.SEARCH;
        CppAddressRecipe a = address();
        if (searching) {
            files.append("\n\n值搜索 · ").append(CppBaseOffsetRecipe.Type.U32.label)
                    .append("\n搜索 ").append(search.value.trim()).append(" → ")
                    .append(numberSource ? "新值来源 · 悬浮窗数值控件" : "固定新值 · " + search.newValue.trim())
                    .append("\n相对位置：").append(search.neighbors.trim().isEmpty() ? "不限" : search.neighbors.trim())
                    .append("\n初搜达到 ").append(search.limit.trim()).append(" 个或筛选结果不唯一时停止。");
        } else if (a != null) {
            files.append(a.chain ? "\n\n指针链 · " : "\n\n导出符号 · ").append(params.type.label)
                    .append("\n").append(params.library.trim()).append(" · ")
                    .append(a.bySymbol ? a.symbol.trim() : "模块偏移 " + params.moduleOffset.trim());
            if (a.chain) {
                files.append(a.readFirst ? "\n先读取起点指针" : "\n直接使用起点")
                        .append(" · 偏移链（字节） ").append(a.offsets.trim());
            } else {
                files.append("\n数组下标 ").append(orZero(a.index))
                        .append(" · 附加偏移 ").append(orZero(params.fieldOffset)).append(" 字节");
            }
        } else if (mode == Mode.CONTROL) files.append("\n\n悬浮窗控制 · 校验安全开关与事件，只回显控件值");
        else files.append("\n\n基址 + 偏移 · ").append(params.type.label);
        if (!previewSummary.isEmpty()) files.append("\n").append(previewSummary);
        if (a != null && !a.write) files.append("\n只读 · 单次执行 · 仅输出当前值");
        else if (mode != Mode.CONTROL) {
            if (!(a != null && !a.write) && !searching)
                files.append(numberSource ? "\n新值来源 · 悬浮窗数值控件"
                        : "\n固定新值 · " + params.newValue.trim());
            files.append("\n写后读回开启\n旧值保护：")
                    .append(searching ? "开启，写入前复核搜索值" : numberSource
                            ? "不适用于悬浮窗数值来源（按本次控件值写入并读回）" : params.expectedEnabled
                            ? "开启，期望 " + params.expectedValue.trim() + "，不符拒绝写入"
                            : "关闭（当前值可能已变，将被直接覆盖；仅保留写后读回）");
        }
        files.append("\n不会自动编译、注入或执行。");
        TextView fileList = CppUi.text(this, files.toString(), 12, CppUi.MUTED, false);
        fileList.setPadding(0, CppUi.dp(this, 8), 0, 0);
        changes.addView(fileList);
        body.addView(changes, cardMargin());

        LinearLayout sourceCard = CppUi.card(this);
        sourceCard.addView(CppUi.text(this, "完整源码 · 可修改参数集中在 recipe 参数区", 13, CppUi.INK, true));
        try {
            // Read-only Sora with the same TextMate grammar/theme/settings as the
            // editable C++ studio, rather than an approximation using spans.
            CodeEditor preview = new CodeEditor(this);
            preview.setEditable(false);
            CppEditorSettings.configureCppPreview(this, preview);
            preview.setText(previewSource);
            preview.setPadding(0, CppUi.dp(this, 8), 0, CppUi.dp(this, 4));
            sourceCard.addView(preview, new LinearLayout.LayoutParams(-1, CppUi.dp(this, 380)));
        } catch (Throwable failure) {
            Log.e("CppRecipePreview", "TextMate preview unavailable; using plain text", failure);
            TextView source = CppUi.text(this, previewSource, 11.5f, CppUi.INK, false);
            SpannableString highlighted = new SpannableString(previewSource);
            int start = previewSource.indexOf("namespace recipe {");
            int end = previewSource.indexOf("} // namespace recipe");
            if (start >= 0 && end > start) {
                highlighted.setSpan(new ForegroundColorSpan(CppUi.ACCENT), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                source.setText(highlighted);
            }
            source.setTypeface(Typeface.MONOSPACE);
            source.setTextIsSelectable(true);
            source.setGravity(Gravity.TOP);
            source.setPadding(0, CppUi.dp(this, 10), 0, CppUi.dp(this, 4));
            sourceCard.addView(source);
        }
        body.addView(sourceCard, cardMargin());

        LinearLayout actions = CppUi.row(this);
        Button edit = CppUi.button(this, "返回修改", false);
        edit.setOnClickListener(v -> navigateBack());
        actions.addView(edit, new LinearLayout.LayoutParams(0, CppUi.dp(this, 46), 1));
        View gap = new View(this);
        actions.addView(gap, new LinearLayout.LayoutParams(CppUi.dp(this, 10), 1));
        primaryAction = CppUi.button(this, overwrite == null ? "保存并编辑" : "确认覆盖并编辑", true);
        primaryAction.setOnClickListener(v -> save());
        updateSaveButton();
        actions.addView(primaryAction, new LinearLayout.LayoutParams(0, CppUi.dp(this, 46), 1));
        body.addView(actions);
    }

    private void updateSaveButton() {
        primaryAction.setEnabled(!saveState.saving);
        primaryAction.setText(saveState.saving ? "正在保存…"
                : recipeEdited ? "确认覆盖手工修改并保存"
                : overwrite == null ? "保存并编辑" : "确认覆盖并编辑");
    }

    private void save() {
        if (saveState.saving) return;
        saveState.saving = true;
        updateSaveButton();
        SaveState task = saveState;
        new Thread(() -> {
            try {
                CppProject fresh = CppProject.openExisting(projectDir);
                CppAuthoring next = keepRecipe
                        ? CppAuthoring.recipe(recipeId(mode), previewParameters, previewSource) : null;
                task.result.postValue(CppRecipeFiles.save(fresh, moduleName(), previewSource,
                        overwriteId, targetVersion, CppMemorySdk.scriptHeader(getApplicationContext()),
                        period, bindId, previewConfig, next));
            } catch (Exception failure) {
                task.failure.postValue(failure);
            }
        }, "cpp-recipe-save").start();
    }

    private void navigateBack() {
        if (saveState.saving) return;
        if (previewing) {
            try { overlay = CppProject.openExisting(projectDir).overlay.copy().normalized(); }
            catch (Exception ignored) { }
            showForm();
            return;
        }
        if (!dirty) { finish(); return; }
        new SheetBuilder(this).setTitle("放弃未保存的参数？")
                .setMessage("尚未生成模块。继续编辑可保留当前输入；放弃不会修改项目、源码或 SDK 头。")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("放弃", (dialog, which) -> finish()).show();
    }

    private void toggleAdvanced() {
        boolean show = advanced.getVisibility() != View.VISIBLE;
        expandAdvanced = show;
        advanced.setVisibility(show ? View.VISIBLE : View.GONE);
        advancedToggle.setText(show ? "安全与运行方式  ·  收起" : "安全与运行方式  ·  展开");
    }

    private void setExpectedEnabled(boolean enabled) {
        TextInputLayout field = fields.get(CppBaseOffsetRecipe.FIELD_EXPECTED);
        TextInputEditText input = inputs.get(CppBaseOffsetRecipe.FIELD_EXPECTED);
        if (field != null) {
            if (!enabled) field.setError(null);
            field.setEnabled(enabled);
            field.setAlpha(enabled ? 1f : 0.55f);
        }
        if (input != null) input.setEnabled(enabled);
    }

    private LinearLayout verticalBody() {
        LinearLayout body = new LinearLayout(this);
        body.setBackgroundColor(CppUi.BG);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(CppUi.dp(this, 14), CppUi.dp(this, 14), CppUi.dp(this, 14), CppUi.dp(this, 24));
        return body;
    }

    private LinearLayout.LayoutParams cardMargin() {
        return CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 10));
    }

    private void markDirty() { dirty = true; }
}
