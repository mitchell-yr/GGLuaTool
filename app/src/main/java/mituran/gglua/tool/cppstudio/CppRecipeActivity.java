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
    private enum Mode { BASE, SEARCH, SYMBOL, CHAIN, CONTROL, UNKNOWN, BYTE_PATTERN, PATTERN_GROUP }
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
    private final CppMemorySearchRecipe.Params memory = new CppMemorySearchRecipe.Params();
    private boolean legacySearch;
    private RadioGroup searchTypeGroup, searchCompareGroup, searchAlignmentGroup;
    private CheckBox searchIncludeReadOnly, searchWrite;
    private final CppUnknownSearchRecipe.Params unknown = new CppUnknownSearchRecipe.Params();
    private RadioGroup unknownTypeGroup, unknownChangeGroup, unknownAlignmentGroup;
    private CheckBox unknownIncludeReadOnly;
    private final CppBytePatternRecipe.Params bytePattern = new CppBytePatternRecipe.Params();
    private RadioGroup byteInputModeGroup, byteAlignmentGroup;
    private CheckBox bytePatternIncludeReadOnly;
    private final CppPatternGroupRecipe.Params patternGroup = new CppPatternGroupRecipe.Params();
    private RadioGroup groupAlignmentGroup;
    private CheckBox patternGroupIncludeReadOnly;
    private CppControlRecipe.Draft controlDraft() { return controlDrafts.get(mode); }
    private CppAddressRecipe address() {
        return mode == Mode.SYMBOL ? symbol : mode == Mode.CHAIN ? chain : null;
    }

    private CppBaseOffsetRecipe.Params active() {
        return address() == null ? base : address().data;
    }

    private String moduleName() {
        return mode == Mode.CONTROL ? controlName
                : mode == Mode.SEARCH ? (legacySearch ? search.name : memory.name)
                : mode == Mode.BYTE_PATTERN ? bytePattern.name
                : mode == Mode.PATTERN_GROUP ? patternGroup.name
                : mode == Mode.UNKNOWN ? unknown.name : active().name;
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
                memory.name = overwrite.name;
                unknown.name = overwrite.name;
                bytePattern.name = overwrite.name;
                patternGroup.name = overwrite.name;
                controlName = overwrite.name;
                if (overwrite.authoring != null && overwrite.authoring.supported()) {
                    openedRecipe = overwrite.authoring;
                    legacySearch = CppAuthoring.VALUE_SEARCH.equals(openedRecipe.recipe);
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
            if (message.contains("更新 SDK 副本") || message.contains("ggsearch.h")
                    || message.contains("gghost.h") || message.contains("搜索 SDK")
                    || message.contains("主机"))
                failed.setNeutralButton("更新 SDK 副本", (dialog, which) -> previewRecipeSdkUpdate());
            failed.show();
        });
    }

    /** Explicit confirmation after a recipe save reports an outdated project SDK copy. */
    private void previewRecipeSdkUpdate() {
        new Thread(() -> {
            try {
                CppMemorySdk.SdkUpdatePlan plan = CppMemorySdk.planHeaderUpdates(CppProject.openExisting(projectDir),
                        CppMemorySdk.scriptHeader(getApplicationContext()), recipeSearchSdk(), recipeHostSdk());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (plan.isEmpty()) {
                        Toast.makeText(this, "项目 SDK 副本已是最新内置版本", Toast.LENGTH_LONG).show();
                        return;
                    }
                    new SheetBuilder(this).setTitle("更新 SDK 副本？")
                            .setMessage(plan.summary() + "\n\n仅更新上述 include/ 头文件，不改源码、ggui.h 或 ggmemory.h。"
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
                CppMemorySdk.updateHeaders(
                        CppProject.openExisting(projectDir), CppMemorySdk.scriptHeader(getApplicationContext()),
                        recipeSearchSdk(), recipeHostSdk());
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed())
                    Toast.makeText(this, "已更新 SDK 头文件，请再次确认保存配方", Toast.LENGTH_LONG).show(); });
            } catch (Exception error) {
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed())
                    Toast.makeText(this, "更新失败：" + error.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        }, "cpp-recipe-sdk-update").start();
    }

    private byte[] recipeSearchSdk() throws Exception {
        return (mode == Mode.SEARCH && !legacySearch) || mode == Mode.UNKNOWN
                || mode == Mode.BYTE_PATTERN || mode == Mode.PATTERN_GROUP
                ? CppMemorySdk.searchHeader(getApplicationContext()) : null;
    }

    private byte[] recipeHostSdk() throws Exception {
        return mode == Mode.UNKNOWN ? CppMemorySdk.hostHeader(getApplicationContext()) : null;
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
        memory.name = state.getString("memoryName", memory.name);
        memory.library = state.getString("memoryLibrary", memory.library);
        memory.type = state.getString("memoryType", memory.type);
        memory.compare = state.getString("memoryCompare", memory.compare);
        memory.value = state.getString("memoryValue", memory.value);
        memory.low = state.getString("memoryLow", memory.low);
        memory.high = state.getString("memoryHigh", memory.high);
        memory.includeReadOnly = state.getBoolean("memoryIncludeReadOnly", memory.includeReadOnly);
        memory.alignment = state.getString("memoryAlignment", memory.alignment);
        memory.stride = state.getString("memoryStride", memory.stride);
        memory.maxHits = state.getString("memoryMaxHits", memory.maxHits);
        memory.maxBytes = state.getString("memoryMaxBytes", memory.maxBytes);
        memory.deadlineMs = state.getString("memoryDeadlineMs", memory.deadlineMs);
        memory.write = state.getBoolean("memoryWrite", memory.write);
        memory.newValue = state.getString("memoryNewValue", memory.newValue);
        unknown.name = state.getString("unknownName", unknown.name);
        unknown.library = state.getString("unknownLibrary", unknown.library);
        unknown.type = state.getString("unknownType", unknown.type);
        unknown.change = state.getString("unknownChange", unknown.change);
        unknown.deltaLow = state.getString("unknownDeltaLow", unknown.deltaLow);
        unknown.deltaHigh = state.getString("unknownDeltaHigh", unknown.deltaHigh);
        unknown.includeReadOnly = state.getBoolean("unknownIncludeReadOnly", unknown.includeReadOnly);
        unknown.alignment = state.getString("unknownAlignment", unknown.alignment);
        unknown.maxHits = state.getString("unknownMaxHits", unknown.maxHits);
        unknown.maxBytes = state.getString("unknownMaxBytes", unknown.maxBytes);
        unknown.deadlineMs = state.getString("unknownDeadlineMs", unknown.deadlineMs);
        bytePattern.name = state.getString("bytePatternName", bytePattern.name);
        bytePattern.library = state.getString("bytePatternLibrary", bytePattern.library);
        bytePattern.inputMode = state.getString("bytePatternInputMode", bytePattern.inputMode);
        bytePattern.pattern = state.getString("bytePatternPattern", bytePattern.pattern);
        bytePattern.includeReadOnly = state.getBoolean("bytePatternIncludeReadOnly", bytePattern.includeReadOnly);
        bytePattern.alignment = state.getString("bytePatternAlignment", bytePattern.alignment);
        bytePattern.stride = state.getString("bytePatternStride", bytePattern.stride);
        bytePattern.maxHits = state.getString("bytePatternMaxHits", bytePattern.maxHits);
        bytePattern.maxBytes = state.getString("bytePatternMaxBytes", bytePattern.maxBytes);
        bytePattern.deadlineMs = state.getString("bytePatternDeadlineMs", bytePattern.deadlineMs);
        patternGroup.name = state.getString("patternGroupName", patternGroup.name);
        patternGroup.library = state.getString("patternGroupLibrary", patternGroup.library);
        patternGroup.pattern = state.getString("patternGroupPattern", patternGroup.pattern);
        patternGroup.includeReadOnly = state.getBoolean("patternGroupIncludeReadOnly", patternGroup.includeReadOnly);
        patternGroup.alignment = state.getString("patternGroupAlignment", patternGroup.alignment);
        patternGroup.stride = state.getString("patternGroupStride", patternGroup.stride);
        patternGroup.maxHits = state.getString("patternGroupMaxHits", patternGroup.maxHits);
        patternGroup.maxBytes = state.getString("patternGroupMaxBytes", patternGroup.maxBytes);
        patternGroup.deadlineMs = state.getString("patternGroupDeadlineMs", patternGroup.deadlineMs);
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
        out.putString("memoryName", memory.name);
        out.putString("memoryLibrary", memory.library);
        out.putString("memoryType", memory.type);
        out.putString("memoryCompare", memory.compare);
        out.putString("memoryValue", memory.value);
        out.putString("memoryLow", memory.low);
        out.putString("memoryHigh", memory.high);
        out.putBoolean("memoryIncludeReadOnly", memory.includeReadOnly);
        out.putString("memoryAlignment", memory.alignment);
        out.putString("memoryStride", memory.stride);
        out.putString("memoryMaxHits", memory.maxHits);
        out.putString("memoryMaxBytes", memory.maxBytes);
        out.putString("memoryDeadlineMs", memory.deadlineMs);
        out.putBoolean("memoryWrite", memory.write);
        out.putString("memoryNewValue", memory.newValue);
        out.putString("unknownName", unknown.name);
        out.putString("unknownLibrary", unknown.library);
        out.putString("unknownType", unknown.type);
        out.putString("unknownChange", unknown.change);
        out.putString("unknownDeltaLow", unknown.deltaLow);
        out.putString("unknownDeltaHigh", unknown.deltaHigh);
        out.putBoolean("unknownIncludeReadOnly", unknown.includeReadOnly);
        out.putString("unknownAlignment", unknown.alignment);
        out.putString("unknownMaxHits", unknown.maxHits);
        out.putString("unknownMaxBytes", unknown.maxBytes);
        out.putString("unknownDeadlineMs", unknown.deadlineMs);
        out.putString("bytePatternName", bytePattern.name);
        out.putString("bytePatternLibrary", bytePattern.library);
        out.putString("bytePatternInputMode", bytePattern.inputMode);
        out.putString("bytePatternPattern", bytePattern.pattern);
        out.putBoolean("bytePatternIncludeReadOnly", bytePattern.includeReadOnly);
        out.putString("bytePatternAlignment", bytePattern.alignment);
        out.putString("bytePatternStride", bytePattern.stride);
        out.putString("bytePatternMaxHits", bytePattern.maxHits);
        out.putString("bytePatternMaxBytes", bytePattern.maxBytes);
        out.putString("bytePatternDeadlineMs", bytePattern.deadlineMs);
        out.putString("patternGroupName", patternGroup.name);
        out.putString("patternGroupLibrary", patternGroup.library);
        out.putString("patternGroupPattern", patternGroup.pattern);
        out.putBoolean("patternGroupIncludeReadOnly", patternGroup.includeReadOnly);
        out.putString("patternGroupAlignment", patternGroup.alignment);
        out.putString("patternGroupStride", patternGroup.stride);
        out.putString("patternGroupMaxHits", patternGroup.maxHits);
        out.putString("patternGroupMaxBytes", patternGroup.maxBytes);
        out.putString("patternGroupDeadlineMs", patternGroup.deadlineMs);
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

    private String recipeId(Mode value) {
        if (value == Mode.BASE) return CppAuthoring.BASE_OFFSET;
        if (value == Mode.SEARCH) return legacySearchId();
        if (value == Mode.UNKNOWN) return CppAuthoring.UNKNOWN_SEARCH;
        if (value == Mode.BYTE_PATTERN) return CppAuthoring.BYTE_PATTERN;
        if (value == Mode.PATTERN_GROUP) return CppAuthoring.PATTERN_GROUP;
        if (value == Mode.SYMBOL) return CppAuthoring.SYMBOL;
        if (value == Mode.CHAIN) return CppAuthoring.POINTER_CHAIN;
        return CppAuthoring.CONTROL;
    }

    private String legacySearchId() {
        return legacySearch ? CppAuthoring.VALUE_SEARCH : CppAuthoring.VALUE_SEARCH_V2;
    }

    private static Mode modeForRecipe(String recipe) {
        if (CppAuthoring.BASE_OFFSET.equals(recipe)) return Mode.BASE;
        if (CppAuthoring.VALUE_SEARCH.equals(recipe)) return Mode.SEARCH;
        if (CppAuthoring.VALUE_SEARCH_V2.equals(recipe)) return Mode.SEARCH;
        if (CppAuthoring.UNKNOWN_SEARCH.equals(recipe)) return Mode.UNKNOWN;
        if (CppAuthoring.BYTE_PATTERN.equals(recipe)) return Mode.BYTE_PATTERN;
        if (CppAuthoring.PATTERN_GROUP.equals(recipe)) return Mode.PATTERN_GROUP;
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
        if (mode == Mode.SEARCH && !legacySearch) {
            value.put("library", memory.library);
            value.put("type", memory.type);
            value.put("compare", memory.compare);
            value.put("value", memory.value);
            value.put("low", memory.low);
            value.put("high", memory.high);
            value.put("includeReadOnly", memory.includeReadOnly);
            value.put("alignment", memory.alignment);
            value.put("stride", memory.stride);
            value.put("maxHits", memory.maxHits);
            value.put("maxBytes", memory.maxBytes);
            value.put("deadlineMs", memory.deadlineMs);
            value.put("write", memory.write);
            value.put("newValue", memory.newValue);
            return CppAuthoring.boundedParameters(value);
        }
        if (mode == Mode.UNKNOWN) {
            value.put("library", unknown.library);
            value.put("type", unknown.type);
            value.put("change", unknown.change);
            value.put("deltaLow", unknown.deltaLow);
            value.put("deltaHigh", unknown.deltaHigh);
            value.put("includeReadOnly", unknown.includeReadOnly);
            value.put("alignment", unknown.alignment);
            value.put("maxHits", unknown.maxHits);
            value.put("maxBytes", unknown.maxBytes);
            value.put("deadlineMs", unknown.deadlineMs);
            return CppAuthoring.boundedParameters(value);
        }
        if (mode == Mode.BYTE_PATTERN) {
            value.put("inputMode", bytePattern.inputMode);
            value.put("pattern", bytePattern.pattern);
            value.put("includeReadOnly", bytePattern.includeReadOnly);
            value.put("alignment", bytePattern.alignment);
            value.put("stride", bytePattern.stride);
            value.put("maxHits", bytePattern.maxHits);
            value.put("maxBytes", bytePattern.maxBytes);
            value.put("deadlineMs", bytePattern.deadlineMs);
            return CppAuthoring.boundedBytePatternParameters(value);
        }
        if (mode == Mode.PATTERN_GROUP) {
            value.put("pattern", patternGroup.pattern);
            value.put("includeReadOnly", patternGroup.includeReadOnly);
            value.put("alignment", patternGroup.alignment);
            value.put("stride", patternGroup.stride);
            value.put("maxHits", patternGroup.maxHits);
            value.put("maxBytes", patternGroup.maxBytes);
            value.put("deadlineMs", patternGroup.deadlineMs);
            return CppAuthoring.boundedParameters(value);
        }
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
        if (mode == Mode.UNKNOWN) {
            unknown.name = value.optString("name", unknown.name);
            unknown.library = value.optString("library", unknown.library);
            unknown.type = value.optString("type", unknown.type);
            unknown.change = value.optString("change", unknown.change);
            unknown.deltaLow = value.optString("deltaLow", unknown.deltaLow);
            unknown.deltaHigh = value.optString("deltaHigh", unknown.deltaHigh);
            unknown.includeReadOnly = value.optBoolean("includeReadOnly", unknown.includeReadOnly);
            unknown.alignment = value.optString("alignment", unknown.alignment);
            unknown.maxHits = value.optString("maxHits", unknown.maxHits);
            unknown.maxBytes = value.optString("maxBytes", unknown.maxBytes);
            unknown.deadlineMs = value.optString("deadlineMs", unknown.deadlineMs);
            return;
        }
        if (mode == Mode.BYTE_PATTERN) {
            bytePattern.name = value.optString("name", bytePattern.name);
            bytePattern.library = value.optString("library", bytePattern.library);
            bytePattern.inputMode = value.optString("inputMode", bytePattern.inputMode);
            bytePattern.pattern = value.optString("pattern", bytePattern.pattern);
            bytePattern.includeReadOnly = value.optBoolean("includeReadOnly", bytePattern.includeReadOnly);
            bytePattern.alignment = value.optString("alignment", bytePattern.alignment);
            bytePattern.stride = value.optString("stride", bytePattern.stride);
            bytePattern.maxHits = value.optString("maxHits", bytePattern.maxHits);
            bytePattern.maxBytes = value.optString("maxBytes", bytePattern.maxBytes);
            bytePattern.deadlineMs = value.optString("deadlineMs", bytePattern.deadlineMs);
            return;
        }
        if (mode == Mode.PATTERN_GROUP) {
            patternGroup.name = value.optString("name", patternGroup.name);
            patternGroup.library = value.optString("library", patternGroup.library);
            patternGroup.pattern = value.optString("pattern", patternGroup.pattern);
            patternGroup.includeReadOnly = value.optBoolean("includeReadOnly", patternGroup.includeReadOnly);
            patternGroup.alignment = value.optString("alignment", patternGroup.alignment);
            patternGroup.stride = value.optString("stride", patternGroup.stride);
            patternGroup.maxHits = value.optString("maxHits", patternGroup.maxHits);
            patternGroup.maxBytes = value.optString("maxBytes", patternGroup.maxBytes);
            patternGroup.deadlineMs = value.optString("deadlineMs", patternGroup.deadlineMs);
            return;
        }
        if (mode == Mode.SEARCH) {
            if (!legacySearch) {
                memory.name = value.optString("name", memory.name);
                memory.library = value.optString("library", memory.library);
                memory.type = value.optString("type", memory.type);
                memory.compare = value.optString("compare", memory.compare);
                memory.value = value.optString("value", memory.value);
                memory.low = value.optString("low", memory.low);
                memory.high = value.optString("high", memory.high);
                memory.includeReadOnly = value.optBoolean("includeReadOnly", memory.includeReadOnly);
                memory.alignment = value.optString("alignment", memory.alignment);
                memory.stride = value.optString("stride", memory.stride);
                memory.maxHits = value.optString("maxHits", memory.maxHits);
                memory.maxBytes = value.optString("maxBytes", memory.maxBytes);
                memory.deadlineMs = value.optString("deadlineMs", memory.deadlineMs);
                memory.write = value.optBoolean("write", memory.write);
                memory.newValue = value.optString("newValue", memory.newValue);
                return;
            }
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
        boolean unknownMode = mode == Mode.UNKNOWN;
        boolean bytePatternMode = mode == Mode.BYTE_PATTERN;
        boolean patternGroupMode = mode == Mode.PATTERN_GROUP;
        CppBaseOffsetRecipe.Params params = active();
        CppAddressRecipe address = address();
        body.addView(modeRow("基址 + 偏移", Mode.BASE, "值搜索", Mode.SEARCH), cardMargin());
        body.addView(modeRow("导出符号", Mode.SYMBOL, "指针链", Mode.CHAIN), cardMargin());
        body.addView(modeButton("悬浮窗控制", Mode.CONTROL), cardMargin());
        body.addView(modeButton("未知值搜索", Mode.UNKNOWN), cardMargin());
        body.addView(modeButton("字节模式", Mode.BYTE_PATTERN), cardMargin());
        body.addView(modeButton("值组模式", Mode.PATTERN_GROUP), cardMargin());
        TextView help = CppUi.text(this,
                mode == Mode.CHAIN ? "已知固定指针路径时使用。示例来自独立测试包的指针结构，默认只读。"
                : mode == Mode.SYMBOL ? "知道库导出的数据名称时使用。默认只读自有靶场数组的第 4 项。"
                : searching ? (legacySearch
                    ? "知道当前数值时，在指定库中搜索。仅匹配一处时才修改。示例参数仅用于自有靶场。"
                    : "选择类型与条件，在指定库中搜索。只有完整、唯一且可写的结果才会修改；Partial 永不写入。")
                : unknownMode ? "第一次匹配时排队未知值基线；之后每次调用只轮询或提交一次变化筛选。只读报告，不写入；Partial 基线不会继续筛选。"
                : bytePatternMode ? "按十六进制字节/通配符或 UTF8/UTF16LE 文本搜索指定库，只读报告候选数；本配方不修改目标内存。"
                : patternGroupMode ? "在指定库中同时匹配多个不同类型的值条件，例如结构体字段。类型与条件在作者层解析，生成 C++ 只含强类型常量；一次窗口扫描，只读报告。"
                : "知道库名和偏移时，直接定位字段。只知道当前数值时，可切换到值搜索。示例参数仅用于自有靶场。",
                12.5f, CppUi.MUTED, false);
        help.setPadding(dp(6), 0, dp(6), 0);
        body.addView(help, cardMargin());

        LinearLayout form = CppUi.card(this);
        form.addView(CppUi.text(this, mode == Mode.CONTROL ? "控制模块" : searching ? "搜索与修改"
                : unknownMode ? "未知值搜索" : bytePatternMode ? "字节模式"
                : patternGroupMode ? "值组模式" : "模块与地址", 15, CppUi.INK, true));
        addField(form, CppBaseOffsetRecipe.FIELD_NAME, "模块显示名", moduleName(),
                "项目内显示，不影响 C++ 标识符");
        if (mode == Mode.CONTROL) {
            body.addView(form, cardMargin());
            addControlPanel(body);
            addRecipeChoice(body);
            addPrimaryAction(body);
            return;
        }
        addField(form, CppBaseOffsetRecipe.FIELD_LIBRARY, "库名或已加载路径",
                searching ? (legacySearch ? search.library : memory.library)
                        : unknownMode ? unknown.library
                        : bytePatternMode ? bytePattern.library
                        : patternGroupMode ? patternGroup.library : params.library,
                "库名须唯一匹配，重名时填写完整路径");
        CheckBox modify = null;
        if (searching) {
            if (legacySearch) {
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
                addMemorySearchFields(form);
            }
        } else if (unknownMode) {
            addUnknownSearchFields(form);
        } else if (bytePatternMode) {
            addBytePatternFields(form);
        } else if (patternGroupMode) {
            addPatternGroupFields(form);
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
                searching && !legacySearch
                        ? "搜索按上方触发方式执行一次，不使用悬浮窗数值控件。Partial 结果只显示候选数，绝不写入。"
                        : unknownMode
                        ? "未知值搜索按上方触发方式执行一次，不使用悬浮窗数值控件。只读报告，永不写入。"
                        : bytePatternMode
                        ? "字节模式按上方触发方式执行一次，不使用悬浮窗数值控件。只读报告，永不写入。"
                        : patternGroupMode
                        ? "值组模式按上方触发方式执行一次，不使用悬浮窗数值控件。只读报告，永不写入。"
                        : "启用时执行一次，使用上方固定新值。写入后始终读回核对。无需悬浮窗控件。",
                12, CppUi.MUTED, false);
        fixed.setPadding(0, 0, 0, CppUi.dp(this, 8));
        advanced.addView(fixed);
        if (searching) {
            if (legacySearch) {
                advanced.addView(CppUi.text(this, "仅搜索指定库中可读写的区域。写入前会再次确认旧值等于搜索值。", 12, CppUi.MUTED, false));
                addField(advanced, CppValueSearchRecipe.FIELD_LIMIT, "候选上限", search.limit,
                        "2～4096。初搜达到上限即停止，避免遗漏其他匹配");
            } else {
                addMemorySearchAdvanced(advanced);
            }
        } else if (unknownMode) {
            addUnknownSearchAdvanced(advanced);
        } else if (bytePatternMode) {
            addBytePatternAdvanced(advanced);
        } else if (patternGroupMode) {
            addPatternGroupAdvanced(advanced);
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

    private void addMemorySearchFields(LinearLayout form) {
        CppMemorySearchRecipe.Type[] types = CppMemorySearchRecipe.Type.values();
        String[] typeKeys = new String[types.length], typeLabels = new String[types.length];
        for (int i = 0; i < types.length; ++i) {
            typeKeys[i] = types[i].key;
            typeLabels[i] = typeLabel(types[i]);
        }
        searchTypeGroup = addSearchRadioGroup(form, "数据类型", typeKeys, typeLabels, memory.type);
        searchTypeGroup.setOnCheckedChangeListener((group, checked) -> {
            memory.type = selectedSearchKey(group, memory.type);
            markDirty();
            updateMemorySearchVisibility();
        });
        CppMemorySearchRecipe.Compare[] compares = CppMemorySearchRecipe.Compare.values();
        String[] compareKeys = new String[compares.length], compareLabels = new String[compares.length];
        for (int i = 0; i < compares.length; ++i) {
            compareKeys[i] = compares[i].key;
            compareLabels[i] = compareLabel(compares[i]);
        }
        searchCompareGroup = addSearchRadioGroup(form, "比较条件", compareKeys, compareLabels, memory.compare);
        searchCompareGroup.setOnCheckedChangeListener((group, checked) -> {
            memory.compare = selectedSearchKey(group, memory.compare);
            markDirty();
            updateMemorySearchVisibility();
        });
        addField(form, CppMemorySearchRecipe.FIELD_VALUE, "搜索值", memory.value,
                "单值比较使用；整数支持十进制或 0x 十六进制，十六进制按类型位模式解析");
        addField(form, CppMemorySearchRecipe.FIELD_LOW, "区间下界", memory.low,
                "InRange / OutOfRange 的闭区间下界，类型与上方一致");
        addField(form, CppMemorySearchRecipe.FIELD_HIGH, "区间上界", memory.high,
                "闭区间上界，不能小于下界");
        searchIncludeReadOnly = checkBox("包含只读映射（只读报告，不写入）", memory.includeReadOnly);
        searchIncludeReadOnly.setOnCheckedChangeListener((button, checked) -> {
            memory.includeReadOnly = checked;
            markDirty();
            updateMemorySearchVisibility();
        });
        form.addView(searchIncludeReadOnly);
        addField(form, CppBaseOffsetRecipe.FIELD_NEW_VALUE, "固定新值", memory.newValue,
                "仅整数 Eq、仅可写映射、完整且唯一命中时写入；类型随上方数据类型");
        searchWrite = checkBox("完整且唯一时修改数值", memory.write);
        searchWrite.setOnCheckedChangeListener((button, checked) -> {
            memory.write = checked;
            markDirty();
            refreshWriteField(writeEnabled());
        });
        form.addView(searchWrite);
        TextView hint = CppUi.text(this, "Partial（覆盖不完整）只显示候选数，绝不写入。", 12, CppUi.MUTED, false);
        hint.setPadding(0, dp(4), 0, 0);
        form.addView(hint);
        updateMemorySearchVisibility();
    }

    private void addMemorySearchAdvanced(LinearLayout advanced) {
        advanced.addView(CppUi.text(this,
                "指定库默认只搜可读写映射；包含只读映射时只生成只读报告。实际扫描区域、字节数与完整性由运行时 Summary 报告。",
                12, CppUi.MUTED, false));
        CppMemorySearchRecipe.Alignment[] alignments = CppMemorySearchRecipe.Alignment.values();
        String[] keys = new String[alignments.length], labels = new String[alignments.length];
        for (int i = 0; i < alignments.length; ++i) {
            keys[i] = alignments[i].key;
            labels[i] = alignmentLabel(alignments[i]);
        }
        searchAlignmentGroup = addSearchRadioGroup(advanced, "对齐方式", keys, labels, memory.alignment);
        searchAlignmentGroup.setOnCheckedChangeListener((group, checked) -> {
            memory.alignment = selectedSearchKey(group, memory.alignment);
            markDirty();
            updateMemorySearchVisibility();
        });
        addField(advanced, CppMemorySearchRecipe.FIELD_STRIDE, "对齐步长（字节）", memory.stride,
                "仅 Stride 对齐生效，1～4294967295");
        addField(advanced, CppMemorySearchRecipe.FIELD_MAX_HITS, "候选上限", memory.maxHits,
                "1～" + CppMemorySearchRecipe.HARD_MAX_HITS + "；完整覆盖还要求 MoreMatches::No");
        addField(advanced, CppMemorySearchRecipe.FIELD_MAX_BYTES, "最大读取字节", memory.maxBytes,
                "0 表示内置默认；上限 " + CppMemorySearchRecipe.HARD_MAX_BYTES);
        addField(advanced, CppMemorySearchRecipe.FIELD_DEADLINE_MS, "截止时间（毫秒）", memory.deadlineMs,
                "0 表示内置默认；上限 " + CppMemorySearchRecipe.HARD_MAX_DEADLINE_MS + " 毫秒");
        updateMemorySearchVisibility();
    }

    private RadioGroup addSearchRadioGroup(LinearLayout parent, String title, String[] keys,
                                           String[] labels, String selected) {
        TextView heading = CppUi.text(this, title, 13, CppUi.MUTED, true);
        heading.setPadding(0, dp(14), 0, dp(3));
        parent.addView(heading);
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.VERTICAL);
        int initiallyChecked = View.NO_ID;
        for (int i = 0; i < keys.length; ++i) {
            // A RadioGroup only tracks selection once check() runs after the
            // button has an id and is attached. Setting checked=true before
            // addView can leave the initial button checked while the group
            // later selects a second one as well.
            RadioButton button = radio(labels[i], false);
            button.setTag(keys[i]);
            group.addView(button);
            if (keys[i].equalsIgnoreCase(selected)) initiallyChecked = button.getId();
        }
        parent.addView(group);
        if (initiallyChecked != View.NO_ID) group.check(initiallyChecked);
        group.setOnCheckedChangeListener((ignored, checked) -> markDirty());
        return group;
    }

    private static String selectedSearchKey(RadioGroup group, String fallback) {
        if (group == null) return fallback;
        int id = group.getCheckedRadioButtonId();
        if (id < 0) return fallback;
        View selected = group.findViewById(id);
        Object tag = selected == null ? null : selected.getTag();
        return tag instanceof String ? (String) tag : fallback;
    }

    /** Keeps range/value fields, write eligibility and stride visibility aligned with the chosen enums. */
    private void updateMemorySearchVisibility() {
        if (fields.get(CppMemorySearchRecipe.FIELD_VALUE) == null) return;
        CppMemorySearchRecipe.Type type = null;
        CppMemorySearchRecipe.Compare compare = null;
        CppMemorySearchRecipe.Alignment alignment = null;
        try {
            type = CppMemorySearchRecipe.Type.parse(memory.type, CppMemorySearchRecipe.FIELD_TYPE);
            compare = CppMemorySearchRecipe.Compare.parse(memory.compare, CppMemorySearchRecipe.FIELD_COMPARE);
            alignment = CppMemorySearchRecipe.Alignment.parse(memory.alignment, CppMemorySearchRecipe.FIELD_ALIGNMENT);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        boolean range = compare != null && compare.range;
        setFieldVisible(CppMemorySearchRecipe.FIELD_VALUE, !range);
        setFieldVisible(CppMemorySearchRecipe.FIELD_LOW, range);
        setFieldVisible(CppMemorySearchRecipe.FIELD_HIGH, range);
        boolean eligible = type != null && !type.floating && compare == CppMemorySearchRecipe.Compare.EQ
                && !memory.includeReadOnly;
        if (searchWrite != null) {
            searchWrite.setEnabled(eligible);
            memory.write = eligible && searchWrite.isChecked();
        }
        setFieldVisible(CppMemorySearchRecipe.FIELD_STRIDE,
                alignment == CppMemorySearchRecipe.Alignment.STRIDE);
        refreshWriteField(writeEnabled());
    }

    private boolean memoryWriteEligible() {
        try {
            CppMemorySearchRecipe.Type type = CppMemorySearchRecipe.Type.parse(
                    memory.type, CppMemorySearchRecipe.FIELD_TYPE);
            CppMemorySearchRecipe.Compare compare = CppMemorySearchRecipe.Compare.parse(
                    memory.compare, CppMemorySearchRecipe.FIELD_COMPARE);
            return !type.floating && compare == CppMemorySearchRecipe.Compare.EQ && !memory.includeReadOnly;
        } catch (CppBaseOffsetRecipe.ValidationException invalid) {
            return false;
        }
    }

    private void setFieldVisible(String key, boolean visible) {
        TextInputLayout field = fields.get(key);
        if (field != null) field.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private static String typeLabel(CppMemorySearchRecipe.Type type) {
        switch (type) {
            case I8: return "I8 · 1 字节有符号整数";
            case U8: return "U8 · 1 字节无符号整数";
            case I16: return "I16 · 2 字节有符号整数";
            case U16: return "U16 · 2 字节无符号整数";
            case I32: return "I32 · 4 字节有符号整数";
            case U32: return "U32 · 4 字节无符号整数";
            case I64: return "I64 · 8 字节有符号整数";
            case U64: return "U64 · 8 字节无符号整数";
            case F32: return "F32 · 4 字节浮点数";
            default: return "F64 · 8 字节浮点数";
        }
    }

    private static String compareLabel(CppMemorySearchRecipe.Compare compare) {
        switch (compare) {
            case EQ: return "等于 (Eq)";
            case NE: return "不等于 (Ne)";
            case LT: return "小于 (Lt)";
            case LE: return "小于等于 (Le)";
            case GT: return "大于 (Gt)";
            case GE: return "大于等于 (Ge)";
            case IN_RANGE: return "闭区间 (InRange)";
            case OUT_OF_RANGE: return "区间外 (OutOfRange)";
            case BIT_EQUAL: return "位相等 (BitEqual)";
            default: return "位不等 (BitNotEqual)";
        }
    }

    private static String alignmentLabel(CppMemorySearchRecipe.Alignment alignment) {
        switch (alignment) {
            case NATURAL: return "自然对齐 (Natural)";
            case BYTE: return "逐字节 (Byte)";
            default: return "固定步长 (Stride)";
        }
    }

    /** Exact workbench preview of the v2 query; execution still reports live regions/counts in Summary. */
    private String memorySearchPreview() {
        CppMemorySearchRecipe.Type type = null;
        CppMemorySearchRecipe.Compare compare = null;
        CppMemorySearchRecipe.Alignment alignment = null;
        try {
            type = CppMemorySearchRecipe.Type.parse(memory.type, CppMemorySearchRecipe.FIELD_TYPE);
            compare = CppMemorySearchRecipe.Compare.parse(memory.compare, CppMemorySearchRecipe.FIELD_COMPARE);
            alignment = CppMemorySearchRecipe.Alignment.parse(memory.alignment, CppMemorySearchRecipe.FIELD_ALIGNMENT);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        StringBuilder out = new StringBuilder("\n\n值搜索 v2 · ggsearch.h");
        out.append(" · ").append(type == null ? memory.type.trim() : typeLabel(type));
        out.append("\n条件：").append(compare == null ? memory.compare.trim() : compareLabel(compare));
        if (compare != null && compare.range)
            out.append(" [").append(memory.low.trim()).append(", ").append(memory.high.trim()).append("]");
        else out.append(" · ").append(memory.value.trim());
        out.append("\n搜索空间：").append(memory.library.trim())
                .append(memory.includeReadOnly ? " · 包含只读映射（只读报告）" : " · 仅可读写映射");
        out.append("\n对齐：").append(alignment == null ? memory.alignment.trim() : alignmentLabel(alignment));
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            out.append(" · 步长 ").append(memory.stride.trim()).append(" 字节");
        out.append("\n限额：候选上限 ").append(memory.maxHits.trim())
                .append(" · 最大读取 ").append(memory.maxBytes.trim()).append(" 字节")
                .append(" · 截止 ").append(memory.deadlineMs.trim()).append(" ms（0 = 内置默认）");
        if (memory.write) {
            out.append("\n写入：仅 Complete + MoreMatches::No + 候选数 1（整数 Eq、仅可写映射）")
                    .append("\n固定新值 ").append(memory.newValue.trim())
                    .append(" · 写后读回并复核命中值");
        } else {
            out.append("\n只读报告：不写入");
        }
        out.append("\nPartial（覆盖不完整）只显示候选数，绝不写入。");
        return out.toString();
    }

    private void addUnknownSearchFields(LinearLayout form) {
        CppMemorySearchRecipe.Type[] types = CppMemorySearchRecipe.Type.values();
        String[] typeKeys = new String[types.length], typeLabels = new String[types.length];
        for (int i = 0; i < types.length; ++i) {
            typeKeys[i] = types[i].key;
            typeLabels[i] = typeLabel(types[i]);
        }
        unknownTypeGroup = addSearchRadioGroup(form, "数据类型", typeKeys, typeLabels, unknown.type);
        unknownTypeGroup.setOnCheckedChangeListener((group, checked) -> {
            unknown.type = selectedSearchKey(group, unknown.type);
            markDirty();
            updateUnknownSearchVisibility();
        });
        CppUnknownSearchRecipe.ChangeKind[] changes = CppUnknownSearchRecipe.ChangeKind.values();
        String[] changeKeys = new String[changes.length], changeLabels = new String[changes.length];
        for (int i = 0; i < changes.length; ++i) {
            changeKeys[i] = changes[i].key;
            changeLabels[i] = changeLabel(changes[i]);
        }
        unknownChangeGroup = addSearchRadioGroup(form, "变化条件", changeKeys, changeLabels, unknown.change);
        unknownChangeGroup.setOnCheckedChangeListener((group, checked) -> {
            unknown.change = selectedSearchKey(group, unknown.change);
            markDirty();
            updateUnknownSearchVisibility();
        });
        addField(form, CppUnknownSearchRecipe.FIELD_DELTA_LOW, "变化量下界", unknown.deltaLow,
                "仅 DeltaInRange / DeltaOutsideRange 使用；类型与上方数据类型一致");
        addField(form, CppUnknownSearchRecipe.FIELD_DELTA_HIGH, "变化量上界", unknown.deltaHigh,
                "变化量闭区间上界，不能小于下界");
        unknownIncludeReadOnly = checkBox("包含只读映射（只读报告）", unknown.includeReadOnly);
        unknownIncludeReadOnly.setOnCheckedChangeListener((button, checked) -> {
            unknown.includeReadOnly = checked;
            markDirty();
        });
        form.addView(unknownIncludeReadOnly);
        TextView hint = CppUi.text(this,
                "只读报告：生成模块不会写入内存。Partial 基线不会继续筛选，也不会声称唯一。",
                12, CppUi.MUTED, false);
        hint.setPadding(0, dp(4), 0, 0);
        form.addView(hint);
        updateUnknownSearchVisibility();
    }

    private void addUnknownSearchAdvanced(LinearLayout advanced) {
        advanced.addView(CppUi.text(this,
                "第一次匹配的调用排队未知值基线；之后只轮询宿主 Handle。完整基线 Ready 后下一次调用提交一次 refineChange。句柄只在当前目标进程内有效。",
                12, CppUi.MUTED, false));
        String[] keys = {CppMemorySearchRecipe.Alignment.NATURAL.key, CppMemorySearchRecipe.Alignment.BYTE.key};
        String[] labels = {alignmentLabel(CppMemorySearchRecipe.Alignment.NATURAL),
                alignmentLabel(CppMemorySearchRecipe.Alignment.BYTE)};
        unknownAlignmentGroup = addSearchRadioGroup(advanced, "对齐方式", keys, labels, unknown.alignment);
        unknownAlignmentGroup.setOnCheckedChangeListener((group, checked) -> {
            unknown.alignment = selectedSearchKey(group, unknown.alignment);
            markDirty();
        });
        addField(advanced, CppUnknownSearchRecipe.FIELD_MAX_HITS, "候选上限", unknown.maxHits,
                "1～" + CppUnknownSearchRecipe.HARD_MAX_HITS
                        + "；未知值基线候选很多，达到预算会得到 Partial，之后不会继续筛选");
        addField(advanced, CppUnknownSearchRecipe.FIELD_MAX_BYTES, "最大读取字节", unknown.maxBytes,
                "0 表示内置默认；上限 " + CppUnknownSearchRecipe.HARD_MAX_BYTES);
        addField(advanced, CppUnknownSearchRecipe.FIELD_DEADLINE_MS, "截止时间（毫秒）", unknown.deadlineMs,
                "0 表示内置默认；上限 " + CppUnknownSearchRecipe.HARD_MAX_DEADLINE_MS + " 毫秒");
        updateUnknownSearchVisibility();
    }

    private void updateUnknownSearchVisibility() {
        if (fields.get(CppUnknownSearchRecipe.FIELD_DELTA_LOW) == null) return;
        CppUnknownSearchRecipe.ChangeKind change = null;
        try {
            change = CppUnknownSearchRecipe.ChangeKind.parse(unknown.change, CppUnknownSearchRecipe.FIELD_CHANGE);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        boolean delta = change != null && change.delta;
        setFieldVisible(CppUnknownSearchRecipe.FIELD_DELTA_LOW, delta);
        setFieldVisible(CppUnknownSearchRecipe.FIELD_DELTA_HIGH, delta);
    }

    private static String changeLabel(CppUnknownSearchRecipe.ChangeKind change) {
        switch (change) {
            case UNCHANGED: return "未变 (Unchanged)";
            case CHANGED: return "已改变 (Changed)";
            case INCREASED: return "变大 (Increased)";
            case DECREASED: return "变小 (Decreased)";
            case DELTA_IN_RANGE: return "变化量区间内 (DeltaInRange)";
            default: return "变化量区间外 (DeltaOutsideRange)";
        }
    }

    private String unknownSearchPreview() {
        CppMemorySearchRecipe.Type type = null;
        CppUnknownSearchRecipe.ChangeKind change = null;
        CppMemorySearchRecipe.Alignment alignment = null;
        try {
            type = CppMemorySearchRecipe.Type.parse(unknown.type, CppUnknownSearchRecipe.FIELD_TYPE);
            change = CppUnknownSearchRecipe.ChangeKind.parse(unknown.change, CppUnknownSearchRecipe.FIELD_CHANGE);
            alignment = CppMemorySearchRecipe.Alignment.parse(unknown.alignment, CppUnknownSearchRecipe.FIELD_ALIGNMENT);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        StringBuilder out = new StringBuilder("\n\n未知值搜索 · gghost.h 异步宿主 Handle");
        out.append(" · ").append(type == null ? unknown.type.trim() : typeLabel(type));
        out.append("\n变化条件：").append(change == null ? unknown.change.trim() : changeLabel(change));
        if (change != null && change.delta)
            out.append(" [").append(unknown.deltaLow.trim()).append(", ").append(unknown.deltaHigh.trim()).append("]");
        out.append("\n搜索空间：").append(unknown.library.trim())
                .append(unknown.includeReadOnly ? " · 包含只读映射（只读报告）" : " · 仅可读写映射");
        out.append("\n对齐：").append(alignment == null ? unknown.alignment.trim() : alignmentLabel(alignment));
        out.append("\n限额：候选上限 ").append(unknown.maxHits.trim())
                .append(" · 最大读取 ").append(unknown.maxBytes.trim()).append(" 字节")
                .append(" · 截止 ").append(unknown.deadlineMs.trim()).append(" ms（0 = 内置默认）");
        out.append("\n流程：首次匹配调用排队未知值基线，后续调用轮询宿主 Handle；完整基线 Ready（generation 1）后，"
                + "下一次调用入队一次 refineChange 并报告候选数。");
        out.append("\n只读报告：全程不写入目标内存；Partial 基线不会继续筛选，也不会声称唯一。");
        return out.toString();
    }

    private void addBytePatternFields(LinearLayout form) {
        CppBytePatternRecipe.InputMode[] modes = CppBytePatternRecipe.InputMode.values();
        String[] modeKeys = new String[modes.length], modeLabels = new String[modes.length];
        for (int i = 0; i < modes.length; ++i) {
            modeKeys[i] = modes[i].key;
            modeLabels[i] = byteInputModeLabel(modes[i], false);
        }
        byteInputModeGroup = addSearchRadioGroup(form, "输入方式", modeKeys, modeLabels, bytePattern.inputMode);
        byteInputModeGroup.setOnCheckedChangeListener((group, checked) -> {
            bytePattern.inputMode = selectedSearchKey(group, bytePattern.inputMode);
            markDirty();
            refreshBytePatternHelper();
        });
        String helper = bytePatternHelper(CppBytePatternRecipe.InputMode.HEX);
        try {
            helper = bytePatternHelper(CppBytePatternRecipe.InputMode.parse(
                    bytePattern.inputMode, CppBytePatternRecipe.FIELD_INPUT_MODE));
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        addField(form, CppBytePatternRecipe.FIELD_PATTERN, "字节模式内容",
                bytePattern.pattern, helper, true);
        bytePatternIncludeReadOnly = checkBox("包含只读映射（只读报告）", bytePattern.includeReadOnly);
        bytePatternIncludeReadOnly.setOnCheckedChangeListener((button, checked) -> {
            bytePattern.includeReadOnly = checked;
            markDirty();
        });
        form.addView(bytePatternIncludeReadOnly);
        TextView hint = CppUi.text(this,
                "十六进制输入支持整字节 ??/? 与半字节 A?/?F 通配；转换为字节/掩码后才写入生成源码。\n"
                        + "InputMode/输入文本只在工作台解析，生成 C++ 不解析文本。只读报告，不修改目标内存。",
                12, CppUi.MUTED, false);
        hint.setPadding(0, dp(4), 0, 0);
        form.addView(hint);
        updateBytePatternVisibility();
    }

    private void addBytePatternAdvanced(LinearLayout advanced) {
        advanced.addView(CppUi.text(this,
                "指定库默认只搜可读写映射；包含只读映射时只生成只读报告。beginBytes 同步返回候选 Summary，命中类型固定为 U8。",
                12, CppUi.MUTED, false));
        CppMemorySearchRecipe.Alignment[] alignments = CppMemorySearchRecipe.Alignment.values();
        String[] keys = new String[alignments.length], labels = new String[alignments.length];
        for (int i = 0; i < alignments.length; ++i) {
            keys[i] = alignments[i].key;
            labels[i] = alignmentLabel(alignments[i]);
        }
        byteAlignmentGroup = addSearchRadioGroup(advanced, "对齐方式", keys, labels, bytePattern.alignment);
        byteAlignmentGroup.setOnCheckedChangeListener((group, checked) -> {
            bytePattern.alignment = selectedSearchKey(group, bytePattern.alignment);
            markDirty();
            updateBytePatternVisibility();
        });
        addField(advanced, CppBytePatternRecipe.FIELD_STRIDE, "对齐步长（字节）", bytePattern.stride,
                "仅 Stride 对齐生效，1～4294967295；步长为 2 时每隔一个字节选取候选起点");
        addField(advanced, CppBytePatternRecipe.FIELD_MAX_HITS, "候选上限", bytePattern.maxHits,
                "1～" + CppBytePatternRecipe.HARD_MAX_HITS + "；达到上限只报告 Partial，不写入");
        addField(advanced, CppBytePatternRecipe.FIELD_MAX_BYTES, "最大读取字节", bytePattern.maxBytes,
                "0 表示内置默认；上限 " + CppBytePatternRecipe.HARD_MAX_BYTES);
        addField(advanced, CppBytePatternRecipe.FIELD_DEADLINE_MS, "截止时间（毫秒）", bytePattern.deadlineMs,
                "0 表示内置默认；上限 " + CppBytePatternRecipe.HARD_MAX_DEADLINE_MS + " 毫秒");
        updateBytePatternVisibility();
    }

    private void updateBytePatternVisibility() {
        if (fields.get(CppBytePatternRecipe.FIELD_STRIDE) == null) return;
        CppMemorySearchRecipe.Alignment alignment = null;
        try {
            alignment = CppMemorySearchRecipe.Alignment.parse(
                    bytePattern.alignment, CppBytePatternRecipe.FIELD_ALIGNMENT);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        setFieldVisible(CppBytePatternRecipe.FIELD_STRIDE,
                alignment == CppMemorySearchRecipe.Alignment.STRIDE);
    }

    private void refreshBytePatternHelper() {
        TextInputLayout patternField = fields.get(CppBytePatternRecipe.FIELD_PATTERN);
        if (patternField == null) return;
        try {
            patternField.setHelperText(bytePatternHelper(CppBytePatternRecipe.InputMode.parse(
                    bytePattern.inputMode, CppBytePatternRecipe.FIELD_INPUT_MODE)));
        } catch (CppBaseOffsetRecipe.ValidationException ignored) {
            patternField.setHelperText(bytePatternHelper(CppBytePatternRecipe.InputMode.HEX));
        }
    }

    private static String bytePatternHelper(CppBytePatternRecipe.InputMode mode) {
        if (mode == CppBytePatternRecipe.InputMode.HEX)
            return "空白分隔，可换行；?? 或 ? 为整字节通配，A? / ?F 为半字节通配，如 DE A? ?? EF";
        if (mode == CppBytePatternRecipe.InputMode.UTF8)
            return "按 UTF-8 转为精确字节（掩码全 FF），无通配";
        return "按 UTF-16LE 转为精确字节（掩码全 FF），无通配；文本最多 65536 字节";
    }

    private static String byteInputModeLabel(CppBytePatternRecipe.InputMode mode, boolean shortLabel) {
        if (mode == CppBytePatternRecipe.InputMode.HEX)
            return shortLabel ? "HEX / AOB" : "HEX / AOB 字节（支持 ? 通配，可换行）";
        if (mode == CppBytePatternRecipe.InputMode.UTF8) return "UTF8 文本（精确字节）";
        return "UTF16LE 文本（精确字节）";
    }

    private String bytePatternPreview() {
        CppBytePatternRecipe.InputMode inputMode = null;
        CppMemorySearchRecipe.Alignment alignment = null;
        CppBytePatternRecipe.PatternStats stats = null;
        try {
            inputMode = CppBytePatternRecipe.InputMode.parse(
                    bytePattern.inputMode, CppBytePatternRecipe.FIELD_INPUT_MODE);
            alignment = CppMemorySearchRecipe.Alignment.parse(
                    bytePattern.alignment, CppBytePatternRecipe.FIELD_ALIGNMENT);
            stats = CppBytePatternRecipe.patternStats(bytePattern);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        StringBuilder out = new StringBuilder("\n\n字节模式 · ggsearch.h · Session::beginBytes（只读报告）");
        out.append("\n输入：").append(inputMode == null ? bytePattern.inputMode.trim()
                : byteInputModeLabel(inputMode, true));
        if (stats != null) {
            out.append("\n字节数 ").append(stats.bytes)
                    .append(" · 通配字节 ").append(stats.wildcardBytes)
                    .append("（?? ").append(stats.fullWildcardBytes)
                    .append(" · 半字节 ").append(stats.nibbleWildcardBytes)
                    .append("）· 通配半字节 ").append(stats.wildcardNibbles)
                    .append(" · 精确字节 ").append(stats.exactBytes);
        }
        out.append("\n搜索空间：").append(bytePattern.library.trim())
                .append(bytePattern.includeReadOnly ? " · 包含只读映射（只读报告）" : " · 仅可读写映射");
        out.append("\n对齐：").append(alignment == null ? bytePattern.alignment.trim() : alignmentLabel(alignment));
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            out.append(" · 步长 ").append(bytePattern.stride.trim()).append(" 字节");
        out.append("\n限额：候选上限 ").append(bytePattern.maxHits.trim())
                .append(" · 最大读取 ").append(bytePattern.maxBytes.trim()).append(" 字节")
                .append(" · 截止 ").append(bytePattern.deadlineMs.trim()).append(" ms（0 = 内置默认）");
        out.append("\n流程：Session::beginBytes 同步返回候选 Summary；命中类型固定 U8，不使用字段值条件。");
        out.append("\n只读报告：不写入、不修改目标内存；Partial 只报告候选数，不继续筛选。");
        return out.toString();
    }

    private void addPatternGroupFields(LinearLayout form) {
        addField(form, CppPatternGroupRecipe.FIELD_PATTERN, "类型化值组条件",
                patternGroup.pattern,
                "每行：偏移:类型 比较 值 [第二值]。例如 0:U32 = 1121；行首 # 或 // 可写注释",
                true);
        patternGroupIncludeReadOnly = checkBox("包含只读映射（只读报告）", patternGroup.includeReadOnly);
        patternGroupIncludeReadOnly.setOnCheckedChangeListener((button, checked) -> {
            patternGroup.includeReadOnly = checked;
            markDirty();
        });
        form.addView(patternGroupIncludeReadOnly);
        TextView hint = CppUi.text(this,
                "类型：i8/u8/i16/u16/i32/u32/i64/u64/f32/f64。"
                        + "比较：= == != <> < <= > >= in out bit_eq bit_ne。"
                        + "整数支持十进制或 0x；浮点支持十进制、0x 十六进制浮点、inf、-inf、nan。\n"
                        + "最多 64 项，偏移严格递增且不得重叠，首项偏移必须为 0；span 自动取最后一项末尾，最多 65536 字节。\n"
                        + "这是独立于字节通配的强类型语法；工作台生成 C++ 强类型常量，生成代码不解析这段文本。"
                        + "同一次窗口扫描匹配全部条件，只读报告，不写入目标内存。",
                12, CppUi.MUTED, false);
        hint.setPadding(0, dp(4), 0, 0);
        form.addView(hint);
        updatePatternGroupVisibility();
    }

    private void addPatternGroupAdvanced(LinearLayout advanced) {
        advanced.addView(CppUi.text(this,
                "指定库默认只搜可读写映射；包含只读映射时只生成只读报告。beginPattern 同步返回候选 Summary，命中类型取首个条件的类型。",
                12, CppUi.MUTED, false));
        CppMemorySearchRecipe.Alignment[] alignments = CppMemorySearchRecipe.Alignment.values();
        String[] keys = new String[alignments.length], labels = new String[alignments.length];
        for (int i = 0; i < alignments.length; ++i) {
            keys[i] = alignments[i].key;
            labels[i] = alignmentLabel(alignments[i]);
        }
        groupAlignmentGroup = addSearchRadioGroup(advanced, "对齐方式", keys, labels, patternGroup.alignment);
        groupAlignmentGroup.setOnCheckedChangeListener((group, checked) -> {
            patternGroup.alignment = selectedSearchKey(group, patternGroup.alignment);
            markDirty();
            updatePatternGroupVisibility();
        });
        addField(advanced, CppPatternGroupRecipe.FIELD_STRIDE, "对齐步长（字节）", patternGroup.stride,
                "仅 Stride 对齐生效，1～4294967295；显式步长重载只检查符合步长的候选起点");
        addField(advanced, CppPatternGroupRecipe.FIELD_MAX_HITS, "候选上限", patternGroup.maxHits,
                "1～" + CppPatternGroupRecipe.HARD_MAX_HITS + "；达到上限只报告 Partial，不写入");
        addField(advanced, CppPatternGroupRecipe.FIELD_MAX_BYTES, "最大读取字节", patternGroup.maxBytes,
                "0 表示内置默认；上限 " + CppPatternGroupRecipe.HARD_MAX_BYTES);
        addField(advanced, CppPatternGroupRecipe.FIELD_DEADLINE_MS, "截止时间（毫秒）", patternGroup.deadlineMs,
                "0 表示内置默认；上限 " + CppPatternGroupRecipe.HARD_MAX_DEADLINE_MS + " 毫秒");
        updatePatternGroupVisibility();
    }

    private void updatePatternGroupVisibility() {
        if (fields.get(CppPatternGroupRecipe.FIELD_STRIDE) == null) return;
        CppMemorySearchRecipe.Alignment alignment = null;
        try {
            alignment = CppMemorySearchRecipe.Alignment.parse(
                    patternGroup.alignment, CppPatternGroupRecipe.FIELD_ALIGNMENT);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        setFieldVisible(CppPatternGroupRecipe.FIELD_STRIDE,
                alignment == CppMemorySearchRecipe.Alignment.STRIDE);
    }

    private String patternGroupPreview() {
        CppMemorySearchRecipe.Alignment alignment = null;
        CppPatternGroupRecipe.Summary summary = null;
        try {
            alignment = CppMemorySearchRecipe.Alignment.parse(
                    patternGroup.alignment, CppPatternGroupRecipe.FIELD_ALIGNMENT);
            summary = CppPatternGroupRecipe.summarize(patternGroup);
        } catch (CppBaseOffsetRecipe.ValidationException ignored) { }
        StringBuilder out = new StringBuilder("\n\n值组模式 · ggsearch.h · Session::beginPattern（一次窗口扫描，只读报告）");
        if (summary != null) {
            out.append("\n条件数 ").append(summary.tokens)
                    .append(" · span ").append(summary.spanBytes)
                    .append(" 字节 · 首条件类型 ").append(summary.firstType)
                    .append("（命中值类型取首条件）");
        }
        out.append("\n搜索空间：").append(patternGroup.library.trim())
                .append(patternGroup.includeReadOnly ? " · 包含只读映射（只读报告）" : " · 仅可读写映射");
        out.append("\n对齐：").append(alignment == null ? patternGroup.alignment.trim() : alignmentLabel(alignment));
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            out.append(" · 步长 ").append(patternGroup.stride.trim()).append(" 字节");
        out.append("\n限额：候选上限 ").append(patternGroup.maxHits.trim())
                .append(" · 最大读取 ").append(patternGroup.maxBytes.trim()).append(" 字节")
                .append(" · 截止 ").append(patternGroup.deadlineMs.trim()).append(" ms（0 = 内置默认）");
        out.append("\n流程：一次 beginPattern 对每个窗口同时验证全部类型化 token，不按 token 重复全盘扫描。");
        out.append("\n只读报告：不写入、不修改目标内存；Partial 只报告候选数，不继续筛选。");
        return out.toString();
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
        boolean writing = writeEnabled();
        boolean allowNumber = controlAllowsNumber();
        controlPanel = new CppControlPanel(this, overlay, controlDraft(), mode == Mode.CONTROL,
                overwrite == null, mode != Mode.SEARCH && mode != Mode.UNKNOWN
                && mode != Mode.BYTE_PATTERN && mode != Mode.PATTERN_GROUP, allowNumber, () -> {
                    markDirty();
                    refreshWriteField(writeEnabled());
                });
        body.addView(controlPanel.card, cardMargin());
        refreshWriteField(writing);
    }

    /** Whether the active form would actually emit a write; v2 report-only recipes hide kNewValue. */
    private boolean writeEnabled() {
        CppAddressRecipe current = address();
        if (current != null) return current.write;
        if (mode == Mode.SEARCH && !legacySearch) return memory.write;
        if (mode == Mode.UNKNOWN) return false;
        if (mode == Mode.BYTE_PATTERN) return false;
        if (mode == Mode.PATTERN_GROUP) return false;
        return true;
    }

    private boolean controlAllowsNumber() {
        CppAddressRecipe current = address();
        if (current != null) return current.write;
        return mode != Mode.UNKNOWN && mode != Mode.BYTE_PATTERN && mode != Mode.PATTERN_GROUP
                && !(mode == Mode.SEARCH && !legacySearch);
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
        addField(parent, key, label, value, helper, false);
    }

    private void addField(LinearLayout parent, String key, String label, String value,
                          String helper, boolean multiline) {
        TextInputLayout layout = new TextInputLayout(this);
        layout.setHint(label);
        layout.setHelperText(helper);
        layout.setHelperTextColor(android.content.res.ColorStateList.valueOf(CppUi.MUTED));
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setSingleLine(!multiline);
        input.setTextSize(14);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0)
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (multiline) {
            input.setMinLines(3);
            input.setMaxLines(8);
            input.setGravity(Gravity.TOP | Gravity.START);
        }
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
        if (mode == Mode.UNKNOWN) {
            unknown.name = text(CppBaseOffsetRecipe.FIELD_NAME);
            unknown.library = text(CppBaseOffsetRecipe.FIELD_LIBRARY);
            unknown.type = selectedSearchKey(unknownTypeGroup, unknown.type);
            unknown.change = selectedSearchKey(unknownChangeGroup, unknown.change);
            unknown.deltaLow = text(CppUnknownSearchRecipe.FIELD_DELTA_LOW);
            unknown.deltaHigh = text(CppUnknownSearchRecipe.FIELD_DELTA_HIGH);
            unknown.includeReadOnly = unknownIncludeReadOnly != null && unknownIncludeReadOnly.isChecked();
            unknown.alignment = selectedSearchKey(unknownAlignmentGroup, unknown.alignment);
            unknown.maxHits = text(CppUnknownSearchRecipe.FIELD_MAX_HITS);
            unknown.maxBytes = text(CppUnknownSearchRecipe.FIELD_MAX_BYTES);
            unknown.deadlineMs = text(CppUnknownSearchRecipe.FIELD_DEADLINE_MS);
            return;
        }
        if (mode == Mode.BYTE_PATTERN) {
            bytePattern.name = text(CppBaseOffsetRecipe.FIELD_NAME);
            bytePattern.library = text(CppBaseOffsetRecipe.FIELD_LIBRARY);
            bytePattern.inputMode = selectedSearchKey(byteInputModeGroup, bytePattern.inputMode);
            bytePattern.pattern = text(CppBytePatternRecipe.FIELD_PATTERN);
            bytePattern.includeReadOnly = bytePatternIncludeReadOnly != null
                    && bytePatternIncludeReadOnly.isChecked();
            bytePattern.alignment = selectedSearchKey(byteAlignmentGroup, bytePattern.alignment);
            bytePattern.stride = text(CppBytePatternRecipe.FIELD_STRIDE);
            bytePattern.maxHits = text(CppBytePatternRecipe.FIELD_MAX_HITS);
            bytePattern.maxBytes = text(CppBytePatternRecipe.FIELD_MAX_BYTES);
            bytePattern.deadlineMs = text(CppBytePatternRecipe.FIELD_DEADLINE_MS);
            return;
        }
        if (mode == Mode.PATTERN_GROUP) {
            patternGroup.name = text(CppBaseOffsetRecipe.FIELD_NAME);
            patternGroup.library = text(CppBaseOffsetRecipe.FIELD_LIBRARY);
            patternGroup.pattern = text(CppPatternGroupRecipe.FIELD_PATTERN);
            patternGroup.includeReadOnly = patternGroupIncludeReadOnly != null
                    && patternGroupIncludeReadOnly.isChecked();
            patternGroup.alignment = selectedSearchKey(groupAlignmentGroup, patternGroup.alignment);
            patternGroup.stride = text(CppPatternGroupRecipe.FIELD_STRIDE);
            patternGroup.maxHits = text(CppPatternGroupRecipe.FIELD_MAX_HITS);
            patternGroup.maxBytes = text(CppPatternGroupRecipe.FIELD_MAX_BYTES);
            patternGroup.deadlineMs = text(CppPatternGroupRecipe.FIELD_DEADLINE_MS);
            return;
        }
        if (mode == Mode.SEARCH) {
            if (!legacySearch) {
                memory.name = text(CppBaseOffsetRecipe.FIELD_NAME);
                memory.library = text(CppBaseOffsetRecipe.FIELD_LIBRARY);
                memory.type = selectedSearchKey(searchTypeGroup, memory.type);
                memory.compare = selectedSearchKey(searchCompareGroup, memory.compare);
                memory.value = text(CppMemorySearchRecipe.FIELD_VALUE);
                memory.low = text(CppMemorySearchRecipe.FIELD_LOW);
                memory.high = text(CppMemorySearchRecipe.FIELD_HIGH);
                memory.includeReadOnly = searchIncludeReadOnly != null && searchIncludeReadOnly.isChecked();
                memory.alignment = selectedSearchKey(searchAlignmentGroup, memory.alignment);
                memory.stride = text(CppMemorySearchRecipe.FIELD_STRIDE);
                memory.maxHits = text(CppMemorySearchRecipe.FIELD_MAX_HITS);
                memory.maxBytes = text(CppMemorySearchRecipe.FIELD_MAX_BYTES);
                memory.deadlineMs = text(CppMemorySearchRecipe.FIELD_DEADLINE_MS);
                memory.write = searchWrite != null && searchWrite.isChecked() && memoryWriteEligible();
                memory.newValue = text(CppBaseOffsetRecipe.FIELD_NEW_VALUE);
                return;
            }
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
            boolean allowNumber = controlAllowsNumber();
            CppControlRecipe.Plan plan = controlDraft() == null ? null : CppControlRecipe.resolve(
                    controlDraft(), overlay, overwriteId, mode == Mode.CONTROL,
                    allowNumber);
            previewSource = mode == Mode.SEARCH
                    ? (legacySearch ? CppValueSearchRecipe.generate(search, plan)
                        : CppMemorySearchRecipe.generate(memory, plan))
                    : mode == Mode.UNKNOWN ? CppUnknownSearchRecipe.generate(unknown, plan)
                    : mode == Mode.BYTE_PATTERN ? CppBytePatternRecipe.generate(bytePattern, plan)
                    : mode == Mode.PATTERN_GROUP ? CppPatternGroupRecipe.generate(patternGroup, plan)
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
            if (advanced != null && advancedSearchField(error.field)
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

    private static boolean advancedSearchField(String field) {
        return CppBaseOffsetRecipe.FIELD_EXPECTED.equals(field)
                || CppValueSearchRecipe.FIELD_LIMIT.equals(field)
                || CppMemorySearchRecipe.FIELD_MAX_HITS.equals(field)
                || CppMemorySearchRecipe.FIELD_MAX_BYTES.equals(field)
                || CppMemorySearchRecipe.FIELD_DEADLINE_MS.equals(field)
                || CppMemorySearchRecipe.FIELD_STRIDE.equals(field);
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
        int requiredSdk = mode == Mode.SEARCH || mode == Mode.UNKNOWN
                || mode == Mode.BYTE_PATTERN || mode == Mode.PATTERN_GROUP ? 2 : 1;
        files.append(sdk.isFile() ? "\n保留现有 include/ggtool.h，不覆盖用户修改"
                : "\n新增共享头 include/ggtool.h（API v" + requiredSdk + "），已有模块可能需要重编");
        if ((mode == Mode.SEARCH && !legacySearch) || mode == Mode.UNKNOWN
                || mode == Mode.BYTE_PATTERN || mode == Mode.PATTERN_GROUP) {
            File searchSdk = new File(projectDir, "include/" + CppMemorySdk.SEARCH_SCRIPT);
            files.append(searchSdk.isFile()
                    ? "\n保留现有 include/ggsearch.h，不覆盖用户修改（需要搜索 API v1）"
                    : "\n新增共享头 include/ggsearch.h（搜索 API v1），已有模块可能需要重编");
        }
        if (mode == Mode.UNKNOWN) {
            File hostSdk = new File(projectDir, "include/" + CppMemorySdk.HOST_SCRIPT);
            files.append(hostSdk.isFile()
                    ? "\n保留现有 include/gghost.h，不覆盖用户修改（需要宿主 API v1）"
                    : "\n新增共享头 include/gghost.h（宿主 API v1），已有模块可能需要重编");
        }
        CppBaseOffsetRecipe.Params params = active();
        boolean searching = mode == Mode.SEARCH;
        CppAddressRecipe a = address();
        if (searching) {
            if (legacySearch) {
                files.append("\n\n值搜索 · ").append(CppBaseOffsetRecipe.Type.U32.label)
                        .append("\n搜索 ").append(search.value.trim()).append(" → ")
                        .append(numberSource ? "新值来源 · 悬浮窗数值控件" : "固定新值 · " + search.newValue.trim())
                        .append("\n相对位置：").append(search.neighbors.trim().isEmpty() ? "不限" : search.neighbors.trim())
                        .append("\n初搜达到 ").append(search.limit.trim()).append(" 个或筛选结果不唯一时停止。");
            } else {
                files.append(memorySearchPreview());
            }
        } else if (mode == Mode.UNKNOWN) {
            files.append(unknownSearchPreview());
        } else if (mode == Mode.BYTE_PATTERN) {
            files.append(bytePatternPreview());
        } else if (mode == Mode.PATTERN_GROUP) {
            files.append(patternGroupPreview());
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
        else if (mode == Mode.SEARCH && !legacySearch) {
            if (memory.write)
                files.append("\n写后读回开启\n旧值保护：开启，写入前复核命中时读到的值");
        } else if (mode == Mode.UNKNOWN) {
            files.append("\n只读报告 · 永不写入 · 基线 Partial 不继续筛选");
        } else if (mode == Mode.BYTE_PATTERN) {
            files.append("\n只读报告 · 永不写入 · beginBytes 候选计数（Partial 不继续筛选）");
        } else if (mode == Mode.PATTERN_GROUP) {
            files.append("\n只读报告 · 永不写入 · beginPattern 候选计数（Partial 不继续筛选）");
        } else if (mode != Mode.CONTROL) {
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
                        recipeSearchSdk(), recipeHostSdk(), period, bindId, previewConfig, next));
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
