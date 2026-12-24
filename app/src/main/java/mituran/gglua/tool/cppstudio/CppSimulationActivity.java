package mituran.gglua.tool.cppstudio;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import mituran.gglua.tool.R;

/**
 * M4A optional simulation page. It is a separate, project-less screen: it
 * never opens a project, builds a ZIP, compiles a module, injects, or exports.
 * Every result is labelled as a simulation from the M1 test double.
 */
public final class CppSimulationActivity extends AppCompatActivity {
    private static final int BANNER_FILL = Color.rgb(255, 247, 230);
    private static final int BANNER_LINE = Color.rgb(245, 158, 11);
    private static final int BANNER_INK = Color.rgb(120, 53, 15);
    private static final int CODE_BG = Color.rgb(240, 244, 249);

    // Package-visible state makes the page straightforward to assert with
    // ActivityScenario in the device regression test.
    CppSimulation.Scenario scenario = CppSimulation.UI;
    CppSimulation.MessageKind messageKind = CppSimulation.MessageKind.BUTTON;
    CppSimulation.ArmState armState = CppSimulation.ArmState.TRUE;
    CppSimulation.Fault fault = CppSimulation.NONE;
    boolean includeSpeed = true;
    String idText = "apply";
    String eventText = "click";
    String speedText = "75";
    CppSimulation.Result lastResult;
    String lastMessage = "";

    RadioGroup scenarioGroup, messageGroup, armGroup;
    LinearLayout messageCard, identityBox, snapshotBox, resultDetails;
    TextInputEditText idInput, eventInput, speedInput;
    CheckBox speedIncluded;
    Spinner faultSpinner;
    TextView messagePreview, messageKindDescription, faultDescription;
    TextView resultEmpty, resultRc, resultOutput, resultStage, resultCalls, resultData, resultMessage;
    TextView bannerTitle;
    Button runButton;

    private final Map<Integer, CppSimulation.Scenario> scenarioIds = new HashMap<>();
    private final Map<CppSimulation.Scenario, Integer> scenarioViews = new HashMap<>();
    private final Map<Integer, CppSimulation.MessageKind> messageIds = new HashMap<>();
    private final Map<CppSimulation.MessageKind, Integer> messageViews = new HashMap<>();
    private final Map<Integer, CppSimulation.ArmState> armIds = new HashMap<>();
    private final Map<CppSimulation.ArmState, Integer> armViews = new HashMap<>();
    private final List<RadioButton> armButtons = new ArrayList<>();
    private List<CppSimulation.Fault> currentFaults = new ArrayList<>();
    private boolean updating;
    private boolean updatingFaults;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) restore(state);
        buildUi();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("scenario", scenario.id);
        state.putString("messageKind", messageKind.name());
        state.putString("armState", armState.name());
        state.putString("fault", fault.id);
        state.putBoolean("includeSpeed", includeSpeed);
        state.putString("idText", idInput == null ? idText : idInput.getText().toString());
        state.putString("eventText", eventInput == null ? eventText : eventInput.getText().toString());
        state.putString("speedText", speedInput == null ? speedText : speedInput.getText().toString());
    }

    private void restore(Bundle state) {
        String savedScenario = state.getString("scenario", CppSimulation.UI.id);
        for (CppSimulation.Scenario item : CppSimulation.SCENARIOS)
            if (item.id.equals(savedScenario)) scenario = item;
        try {
            messageKind = CppSimulation.MessageKind.valueOf(
                    state.getString("messageKind", messageKind.name()));
        } catch (IllegalArgumentException ignored) { messageKind = CppSimulation.MessageKind.BUTTON; }
        try {
            armState = CppSimulation.ArmState.valueOf(state.getString("armState", armState.name()));
        } catch (IllegalArgumentException ignored) { armState = CppSimulation.ArmState.TRUE; }
        String savedFault = state.getString("fault", CppSimulation.NONE.id);
        fault = CppSimulation.NONE;
        for (CppSimulation.Fault item : scenario.faults)
            if (item.id.equals(savedFault)) fault = item;
        includeSpeed = state.getBoolean("includeSpeed", true);
        idText = state.getString("idText", idText);
        eventText = state.getString("eventText", eventText);
        speedText = state.getString("speedText", speedText);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(CppUi.BG);
        root.setFitsSystemWindows(true);

        LinearLayout toolbar = CppUi.row(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(CppUi.dp(this, 4), CppUi.dp(this, 6), CppUi.dp(this, 12), CppUi.dp(this, 6));
        toolbar.setBackgroundColor(CppUi.CARD);
        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.bp_arrowleft);
        back.setContentDescription("返回");
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        back.setBackgroundResource(ripple.resourceId);
        back.setPadding(CppUi.dp(this, 8), 0, CppUi.dp(this, 8), 0);
        back.setOnClickListener(v -> finish());
        toolbar.addView(back, new LinearLayout.LayoutParams(CppUi.dp(this, 52), CppUi.dp(this, 52)));
        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(CppUi.text(this, "模拟测试", 18, CppUi.INK, true));
        heading.addView(CppUi.text(this, "内置测试替身 · 不接触真实进程", 11.5f, CppUi.MUTED, false));
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(toolbar);
        View line = new View(this);
        line.setBackgroundColor(CppUi.LINE);
        root.addView(line, new LinearLayout.LayoutParams(-1, CppUi.dp(this, 1)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(CppUi.dp(this, 14), CppUi.dp(this, 12),
                CppUi.dp(this, 14), CppUi.dp(this, 28));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(CppUi.dp(this, 14), CppUi.dp(this, 12),
                CppUi.dp(this, 14), CppUi.dp(this, 12));
        banner.setBackground(CppUi.rounded(BANNER_FILL, CppUi.dp(this, 16), BANNER_LINE, 1));
        banner.setContentDescription("模拟测试，不是真机执行结果");
        bannerTitle = CppUi.text(this, "模拟测试 · 不是真机执行结果", 14.5f, CppUi.WARN, true);
        banner.addView(bannerTitle);
        TextView bannerBody = CppUi.text(this,
                "只运行内置评审示例和隔离测试替身，用于预览分支、返回码和错误阶段。"
                        + "不会编译、注入、加载 SO，也不会读取或写入任何真实进程内存。",
                12.5f, BANNER_INK, false);
        bannerBody.setPadding(0, CppUi.dp(this, 4), 0, 0);
        banner.addView(bannerBody);
        content.addView(banner, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 10)));

        if (!CppSimulation.available()) {
            TextView unavailable = CppUi.text(this, CppSimulation.availabilityMessage(),
                    12, CppUi.ERROR, false);
            unavailable.setPadding(CppUi.dp(this, 4), 0, CppUi.dp(this, 4), CppUi.dp(this, 8));
            content.addView(unavailable);
        }

        buildScenarioCard(content);
        buildMessageCard(content);
        buildFaultCard(content);

        runButton = CppUi.button(this, "运行模拟（不会执行真实模块）", true);
        runButton.setContentDescription("运行模拟，不会执行真实模块");
        runButton.setOnClickListener(v -> runSimulation());
        content.addView(runButton, CppUi.marginParams(-1, CppUi.dp(this, 48), 0,
                CppUi.dp(this, 2), 0, CppUi.dp(this, 10)));

        buildResultCard(content);
        attachListeners();
        refreshFaults();
        updateControls();
        updatePreview();
        setContentView(root);
    }

    private TextView sectionTitle(LinearLayout parent, String value) {
        TextView title = CppUi.text(this, value, 14.5f, CppUi.INK, true);
        title.setPadding(0, 0, 0, CppUi.dp(this, 6));
        parent.addView(title);
        return title;
    }

    private void buildScenarioCard(LinearLayout content) {
        LinearLayout card = CppUi.card(this);
        sectionTitle(card, "1 · 选择测试对象");
        scenarioGroup = new RadioGroup(this);
        scenarioGroup.setOrientation(RadioGroup.VERTICAL);
        for (CppSimulation.Scenario item : CppSimulation.SCENARIOS) {
            RadioButton button = radioButton(item.label + "\n" + item.description, 13.5f);
            button.setId(View.generateViewId());
            scenarioIds.put(button.getId(), item);
            scenarioViews.put(item, button.getId());
            button.setTag(item.id);
            scenarioGroup.addView(button);
            if (item == scenario) button.setChecked(true);
        }
        card.addView(scenarioGroup);
        content.addView(card, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 10)));
    }

    private RadioButton radioButton(String text, float size) {
        RadioButton button = new RadioButton(this);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        button.setTextColor(CppUi.INK);
        button.setLineSpacing(0, 1.12f);
        button.setPadding(0, CppUi.dp(this, 2), 0, CppUi.dp(this, 2));
        button.setMinHeight(CppUi.dp(this, 38));
        return button;
    }

    private void buildMessageCard(LinearLayout content) {
        messageCard = CppUi.card(this);
        sectionTitle(messageCard, "2 · 构造 UI 报文与快照");
        TextView kindLabel = label("报文类型");
        messageCard.addView(kindLabel);
        messageGroup = new RadioGroup(this);
        messageGroup.setOrientation(RadioGroup.VERTICAL);
        for (CppSimulation.MessageKind item : CppSimulation.MessageKind.values()) {
            RadioButton button = radioButton(item.label, 13.5f);
            button.setId(View.generateViewId());
            messageIds.put(button.getId(), item);
            messageViews.put(item, button.getId());
            messageGroup.addView(button);
            if (item == messageKind) button.setChecked(true);
        }
        messageCard.addView(messageGroup);
        messageKindDescription = CppUi.text(this, "", 11.5f, CppUi.MUTED, false);
        messageKindDescription.setPadding(0, CppUi.dp(this, 3), 0, CppUi.dp(this, 6));
        messageCard.addView(messageKindDescription);

        identityBox = new LinearLayout(this);
        identityBox.setOrientation(LinearLayout.VERTICAL);
        idInput = addField(identityBox, "控件 ID（id）", idText);
        eventInput = addField(identityBox, "事件名（event）", eventText);
        messageCard.addView(identityBox);

        snapshotBox = new LinearLayout(this);
        snapshotBox.setOrientation(LinearLayout.VERTICAL);
        TextView armLabel = label("安全开关 arm（快照值）");
        snapshotBox.addView(armLabel, CppUi.marginParams(-1, -2, 0, CppUi.dp(this, 4), 0, 0));
        armGroup = new RadioGroup(this);
        armGroup.setOrientation(RadioGroup.HORIZONTAL);
        for (CppSimulation.ArmState item : CppSimulation.ArmState.values()) {
            RadioButton button = radioButton(item.label, 12.5f);
            button.setId(View.generateViewId());
            armIds.put(button.getId(), item);
            armViews.put(item, button.getId());
            armButtons.add(button);
            armGroup.addView(button);
            if (item == armState) button.setChecked(true);
        }
        snapshotBox.addView(armGroup);
        speedInput = addField(snapshotBox, "数值 speed（字符串）", speedText);
        speedIncluded = new CheckBox(this);
        speedIncluded.setText("快照包含 speed 字段（取消可模拟缺参）");
        speedIncluded.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        speedIncluded.setTextColor(CppUi.INK);
        speedIncluded.setChecked(includeSpeed);
        speedIncluded.setPadding(0, CppUi.dp(this, 2), 0, 0);
        speedIncluded.setMinHeight(CppUi.dp(this, 38));
        snapshotBox.addView(speedIncluded);
        speedInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        messageCard.addView(snapshotBox);

        TextView previewLabel = label("模拟报文（只交给内置解析器）");
        previewLabel.setPadding(0, CppUi.dp(this, 8), 0, CppUi.dp(this, 4));
        messageCard.addView(previewLabel);
        messagePreview = CppUi.text(this, "", 11.5f, CppUi.INK, false);
        messagePreview.setTypeface(Typeface.MONOSPACE);
        messagePreview.setTextIsSelectable(true);
        messagePreview.setPadding(CppUi.dp(this, 10), CppUi.dp(this, 8),
                CppUi.dp(this, 10), CppUi.dp(this, 8));
        messagePreview.setBackground(CppUi.rounded(CODE_BG, CppUi.dp(this, 10), CppUi.LINE, 1));
        messageCard.addView(messagePreview);
        content.addView(messageCard, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 10)));
    }

    private TextView label(String value) {
        return CppUi.text(this, value, 12.5f, CppUi.INK, true);
    }

    private TextInputEditText addField(LinearLayout parent, String hint, String value) {
        TextInputLayout layout = new TextInputLayout(this);
        layout.setHint(hint);
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(value);
        layout.addView(input, new LinearLayout.LayoutParams(-1, -2));
        parent.addView(layout, CppUi.marginParams(-1, -2, 0, CppUi.dp(this, 8), 0, 0));
        return input;
    }

    private void buildFaultCard(LinearLayout content) {
        LinearLayout card = CppUi.card(this);
        sectionTitle(card, "3 · 选择故障或前置条件");
        TextView note = CppUi.text(this,
                "只列出该示例在 M1 主机测试中覆盖的分支。故障只作用于本次内存里的测试替身。",
                12, CppUi.MUTED, false);
        note.setPadding(0, 0, 0, CppUi.dp(this, 4));
        card.addView(note);
        faultSpinner = new Spinner(this);
        faultSpinner.setMinimumHeight(CppUi.dp(this, 46));
        faultSpinner.setContentDescription("选择故障场景");
        faultDescription = CppUi.text(this, "", 12, CppUi.MUTED, false);
        faultDescription.setPadding(CppUi.dp(this, 2), CppUi.dp(this, 6),
                CppUi.dp(this, 2), 0);
        faultDescription.setLineSpacing(0, 1.12f);
        card.addView(faultSpinner, new LinearLayout.LayoutParams(-1, -2));
        card.addView(faultDescription);
        content.addView(card, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 10)));
    }

    private void buildResultCard(LinearLayout content) {
        LinearLayout card = CppUi.card(this);
        LinearLayout head = CppUi.row(this);
        TextView title = CppUi.text(this, "4 · 模拟结果", 14.5f, CppUi.INK, true);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView badge = CppUi.text(this, "仅模拟 · 非真机", 10.5f, CppUi.WARN, true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(CppUi.dp(this, 8), CppUi.dp(this, 3),
                CppUi.dp(this, 8), CppUi.dp(this, 3));
        badge.setBackground(CppUi.chip(this, CppUi.WARN));
        head.addView(badge);
        card.addView(head);

        resultEmpty = CppUi.text(this, "尚未运行。点击上方按钮查看模拟返回值、输出文本和错误阶段。",
                12.5f, CppUi.MUTED, false);
        resultEmpty.setPadding(0, CppUi.dp(this, 8), 0, 0);
        resultEmpty.setLineSpacing(0, 1.12f);
        card.addView(resultEmpty);

        resultDetails = new LinearLayout(this);
        resultDetails.setOrientation(LinearLayout.VERTICAL);
        resultDetails.setVisibility(View.GONE);
        resultRc = CppUi.text(this, "", 19, CppUi.OK, true);
        resultRc.setPadding(0, CppUi.dp(this, 8), 0, CppUi.dp(this, 2));
        resultDetails.addView(resultRc);
        resultOutput = resultRow("输出文本", true);
        resultDetails.addView(smallLabel("错误阶段"));
        resultStage = CppUi.text(this, "", 13, CppUi.INK, true);
        resultStage.setPadding(0, 0, 0, CppUi.dp(this, 4));
        resultDetails.addView(resultStage);
        resultDetails.addView(smallLabel("本次模拟报文"));
        resultMessage = CppUi.text(this, "", 11.5f, CppUi.INK, false);
        resultMessage.setTypeface(Typeface.MONOSPACE);
        resultMessage.setTextIsSelectable(true);
        resultMessage.setPadding(CppUi.dp(this, 9), CppUi.dp(this, 7),
                CppUi.dp(this, 9), CppUi.dp(this, 7));
        resultMessage.setBackground(CppUi.rounded(CODE_BG, CppUi.dp(this, 9), CppUi.LINE, 1));
        resultDetails.addView(resultMessage, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 6)));
        resultDetails.addView(smallLabel("测试替身调用与读写次数"));
        resultCalls = CppUi.text(this, "", 12.5f, CppUi.INK, false);
        resultCalls.setPadding(0, 0, 0, CppUi.dp(this, 6));
        resultDetails.addView(resultCalls);
        resultDetails.addView(smallLabel("本次调用内的模拟数组变化"));
        resultData = CppUi.text(this, "", 12.5f, CppUi.INK, false);
        resultData.setPadding(0, 0, 0, CppUi.dp(this, 6));
        resultDetails.addView(resultData);
        TextView footer = CppUi.text(this,
                "以上结果全部由隔离测试替身计算。没有编译、注入、加载 SO，也没有访问真实进程内存；"
                        + "需要真机结果时请走编译与注入流程。",
                11.5f, CppUi.WARN, false);
        footer.setLineSpacing(0, 1.12f);
        footer.setPadding(CppUi.dp(this, 10), CppUi.dp(this, 8),
                CppUi.dp(this, 10), CppUi.dp(this, 8));
        footer.setBackground(CppUi.rounded(BANNER_FILL, CppUi.dp(this, 12), BANNER_LINE, 1));
        resultDetails.addView(footer, CppUi.marginParams(-1, -2, 0, CppUi.dp(this, 5), 0, 0));
        card.addView(resultDetails);
        content.addView(card, CppUi.marginParams(-1, -2, 0, 0, 0, CppUi.dp(this, 8)));
    }

    private TextView smallLabel(String value) {
        TextView label = CppUi.text(this, value, 11, CppUi.MUTED, true);
        label.setPadding(0, CppUi.dp(this, 4), 0, CppUi.dp(this, 2));
        return label;
    }

    private TextView resultRow(String label, boolean mono) {
        resultDetails.addView(smallLabel(label));
        TextView value = CppUi.text(this, "", 14, CppUi.INK, true);
        if (mono) value.setTypeface(Typeface.MONOSPACE);
        value.setTextIsSelectable(true);
        value.setPadding(0, 0, 0, CppUi.dp(this, 3));
        resultDetails.addView(value);
        return value;
    }

    private void attachListeners() {
        scenarioGroup.setOnCheckedChangeListener((group, checkedId) -> {
            CppSimulation.Scenario picked = scenarioIds.get(checkedId);
            if (picked == null || picked == scenario) return;
            scenario = picked;
            if (!CppSimulation.isFaultAllowed(scenario, fault)) fault = CppSimulation.NONE;
            refreshFaults();
            updateControls();
            updatePreview();
            clearResult("输入已变化，点击“运行模拟”刷新结果。");
        });
        messageGroup.setOnCheckedChangeListener((group, checkedId) -> {
            CppSimulation.MessageKind picked = messageIds.get(checkedId);
            if (picked == null || picked == messageKind) return;
            messageKind = picked;
            updateControls();
            updatePreview();
            clearResult("输入已变化，点击“运行模拟”刷新结果。");
        });
        armGroup.setOnCheckedChangeListener((group, checkedId) -> {
            CppSimulation.ArmState picked = armIds.get(checkedId);
            if (picked == null || picked == armState) return;
            armState = picked;
            updatePreview();
            clearResult("输入已变化，点击“运行模拟”刷新结果。");
        });
        speedIncluded.setOnCheckedChangeListener((button, checked) -> {
            includeSpeed = checked;
            updateControls();
            updatePreview();
            clearResult("输入已变化，点击“运行模拟”刷新结果。");
        });
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (updating) return;
                readText();
                updatePreview();
                clearResult("输入已变化，点击“运行模拟”刷新结果。");
            }
        };
        idInput.addTextChangedListener(watcher);
        eventInput.addTextChangedListener(watcher);
        speedInput.addTextChangedListener(watcher);
        faultSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (updatingFaults || position < 0 || position >= currentFaults.size()) return;
                CppSimulation.Fault picked = currentFaults.get(position);
                if (picked == fault) return;
                fault = picked;
                faultDescription.setText(fault.description);
                clearResult("输入已变化，点击“运行模拟”刷新结果。");
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void readText() {
        idText = idInput.getText() == null ? "" : idInput.getText().toString();
        eventText = eventInput.getText() == null ? "" : eventInput.getText().toString();
        speedText = speedInput.getText() == null ? "" : speedInput.getText().toString();
    }

    private void refreshFaults() {
        currentFaults = new ArrayList<>(scenario.faults);
        List<String> labels = new ArrayList<>();
        for (CppSimulation.Fault item : currentFaults) labels.add(item.label);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        int index = currentFaults.indexOf(fault);
        if (index < 0) { index = 0; fault = currentFaults.get(0); }
        updatingFaults = true;
        faultSpinner.setAdapter(adapter);
        faultSpinner.setSelection(index, false);
        updatingFaults = false;
        faultDescription.setText(fault.description);
    }

    private void updateControls() {
        boolean ui = scenario == CppSimulation.UI;
        messageCard.setVisibility(ui ? View.VISIBLE : View.GONE);
        if (!ui) {
            messageKindDescription.setText("");
            return;
        }
        messageKindDescription.setText(messageKind.description);
        boolean button = messageKind == CppSimulation.MessageKind.BUTTON;
        boolean snapshot = button || messageKind == CppSimulation.MessageKind.TICK;
        identityBox.setVisibility(button ? View.VISIBLE : View.GONE);
        snapshotBox.setVisibility(snapshot ? View.VISIBLE : View.GONE);
        idInput.setEnabled(button);
        eventInput.setEnabled(button);
        for (RadioButton item : armButtons) item.setEnabled(snapshot);
        speedIncluded.setEnabled(snapshot);
        speedInput.setEnabled(snapshot && includeSpeed);
    }

    private String currentMessage() {
        return CppSimulation.buildMessage(scenario, messageKind, idText, eventText,
                armState, speedText, includeSpeed);
    }

    private void updatePreview() {
        if (messagePreview == null) return;
        messagePreview.setText(currentMessage());
    }

    private void clearResult(String message) {
        if (resultDetails == null) return;
        lastResult = null;
        lastMessage = "";
        resultDetails.setVisibility(View.GONE);
        resultEmpty.setVisibility(View.VISIBLE);
        resultEmpty.setTextColor(CppUi.MUTED);
        resultEmpty.setText(message);
    }

    private void runSimulation() {
        readText();
        final String message = currentMessage();
        final CppSimulation.Result result = CppSimulation.run(scenario, message, fault);
        if (result == null || !result.ok) {
            lastResult = null;
            lastMessage = "";
            resultDetails.setVisibility(View.GONE);
            resultEmpty.setVisibility(View.VISIBLE);
            resultEmpty.setTextColor(CppUi.ERROR);
            resultEmpty.setText(result == null ? "模拟引擎不可用" : result.error);
            return;
        }
        lastResult = result;
        lastMessage = message;
        resultEmpty.setVisibility(View.GONE);
        resultDetails.setVisibility(View.VISIBLE);
        resultRc.setText("rc=" + result.rc + (result.success() ? " · 成功" : " · 失败"));
        resultRc.setTextColor(result.success() ? CppUi.OK : CppUi.ERROR);
        resultOutput.setText(result.output);
        resultStage.setText(result.stageLabel());
        resultMessage.setText(message);
        resultCalls.setText("业务函数调用 " + result.calls + " 次 · 读取 " + result.reads
                + " 次 · 写入 " + result.writes + " 次 · 校验 " + result.verifications + " 次");
        resultData.setText(result.dataChanges());
    }
}
