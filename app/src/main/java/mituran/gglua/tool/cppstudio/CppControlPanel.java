package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.LinkedHashMap;
import java.util.Map;

import static mituran.gglua.tool.cppstudio.CppControlRecipe.*;
import static mituran.gglua.tool.cppstudio.CppOverlaySettings.*;

/** Edits one recipe's own draft. Opening the overlay editor is a separate explicit action. */
final class CppControlPanel {
    static final int EDIT_OVERLAY = 613;
    private final Activity activity;
    private final CppOverlaySettings overlay;
    private final Draft draft;
    private final boolean standalone, creating, allowPeriod;
    private final Runnable changed;
    private final Map<String, TextView> errors = new LinkedHashMap<>();
    private final Map<String, TextInputLayout> edits = new LinkedHashMap<>();
    final LinearLayout card;
    private boolean allowNumber;

    CppControlPanel(Activity activity, CppOverlaySettings overlay, Draft draft, boolean standalone,
                    boolean creating, boolean allowPeriod, boolean allowNumber, Runnable changed) {
        this.activity = activity;
        this.overlay = overlay;
        this.draft = draft;
        this.standalone = standalone;
        this.creating = creating;
        this.allowPeriod = allowPeriod;
        this.allowNumber = allowNumber;
        this.changed = changed;
        card = CppUi.card(activity);
        render();
    }

    void allowNumber(boolean allow) {
        if (allowNumber == allow) return;
        allowNumber = allow;
        render();
    }

    private int dp(int value) { return CppUi.dp(activity, value); }

    private void note(String message, int color) {
        TextView text = CppUi.text(activity, message, 12, color, false);
        text.setPadding(0, dp(6), 0, 0);
        card.addView(text);
    }

    private void render() {
        card.removeAllViews();
        errors.clear();
        edits.clear();
        card.addView(CppUi.text(activity, "触发方式与控件", 15, CppUi.INK, true));
        Map<String, String> options = new LinkedHashMap<>();
        if (!standalone) options.put("", "启用一次 · 不使用控件");
        options.put(EVENT, "按钮点击或控件提交");
        options.put(ONCE, "启用一次 · 检查开关");
        if (creating && allowPeriod) for (String period : PERIODS) options.put(period, "每 " + period + " ms · 检查开关");
        choice(TIMING, "触发方式", options);
        if (!draft.active()) return;

        if (EVENT.equals(draft.get(TIMING))) {
            choice(TRIGGER, "触发控件", controls(TRIGGER));
            Widget trigger = find(overlay, draft.get(TRIGGER));
            if (trigger != null) {
                note("匹配 " + trigger.id + " / " + trigger.eventName + "。其他事件和定时调用会跳过。", CppUi.MUTED);
                if ("auto".equals(trigger.target)) {
                    if (creating) {
                        CheckBox bind = new CheckBox(activity);
                        bind.setText("保存时将此控件绑定到新模块");
                        bind.setTextColor(CppUi.INK);
                        bind.setChecked(trigger.id.equals(draft.get(BIND)));
                        bind.setOnCheckedChangeListener((v, checked) -> {
                            draft.values.put(BIND, checked ? trigger.id : "");
                            changed.run();
                        });
                        card.addView(bind);
                    }
                    note("自动分配时，事件优先发给首个已启用的模块。", CppUi.WARN);
                } else note("指定接收模块 · " + trigger.target, CppUi.MUTED);
            }
        } else if (isPeriod(draft.get(TIMING))) {
            note("启用时先执行一次。每次执行结束后再计时，控件事件不会触发本次操作。", CppUi.MUTED);
        }
        choice(ARM, "安全开关", controls(ARM));
        Widget arm = find(overlay, draft.get(ARM));
        if (arm != null && !"false".equals(arm.value)) error(ARM, ENABLED_ERROR, false);
        note("请选择初始关闭的开关或复选框。" + HISTORY, CppUi.WARN);
        boolean number = allowNumber && !draft.get(NUMBER).isEmpty();
        if (allowNumber) {
            choice(NUMBER, standalone ? "读取数值" : "新值来源", controls(NUMBER));
            if (number) {
                note("接受 32 位有符号十进制整数，超出下方范围会停止。", CppUi.MUTED);
                field(LOW, "最小值", true);
                field(HIGH, "最大值", true);
            }
        }
        Intent edit = new Intent(activity, CppOverlaySettingsActivity.class)
                .putExtra("path", activity.getIntent().getStringExtra("path"));
        if (activity.getPackageManager().resolveActivity(edit, 0) != null) {
            Button open = CppUi.button(activity, "编辑悬浮窗方案", false);
            open.setOnClickListener(v -> activity.startActivityForResult(edit, EDIT_OVERLAY));
            card.addView(open, CppUi.marginParams(-1, -2, 0, dp(12), 0, 0));
            note("方案单独保存。返回后会刷新可选控件。", CppUi.MUTED);
        }
        if (standalone) {
            field(IDLE, "等待提示", false);
            field(REFUSED, "拒绝提示", false);
            field(DONE, "成功提示", false);
            if (number) field(ERROR, "数值错误提示", false);
        }
    }

    private Map<String, String> controls(String key) {
        Map<String, String> items = new LinkedHashMap<>();
        if (NUMBER.equals(key)) items.put("", standalone ? "不读取数值" : "使用固定新值");
        for (Page page : overlay.pages) for (Widget w : page.widgets) if (supports(key, w)) {
            String detail = TRIGGER.equals(key) ? " / " + w.eventName
                    : ARM.equals(key) ? ("true".equals(w.value) ? " · 初始开" : " · 初始关")
                    : TYPE_SLIDER.equals(w.type) ? " · " + w.min + "～" + w.max : " · 数字输入";
            items.put(w.id, page.title + " › " + w.label + "  (" + w.id + ")" + detail);
        }
        return items;
    }

    private void choice(String key, String title, Map<String, String> items) {
        note(title, CppUi.MUTED);
        String id = draft.get(key);
        String label = items.get(id);
        if (label == null) label = id.isEmpty() ? "请选择" : "控件已失效 · " + id;
        Button pick = CppUi.button(activity, label + "  ▾", false);
        pick.setMinHeight(dp(46));
        card.addView(pick, CppUi.marginParams(-1, -2, 0, dp(4), 0, 0));
        TextView message = CppUi.text(activity, "", 12, CppUi.ERROR, false);
        message.setVisibility(View.GONE);
        card.addView(message);
        errors.put(key, message);
        if (items.isEmpty()) {
            pick.setEnabled(false);
            pick.setText("暂无可用控件，请在方案中添加");
            return;
        }
        String[] keys = items.keySet().toArray(new String[0]);
        String[] labels = items.values().toArray(new String[0]);
        pick.setOnClickListener(v -> new AlertDialog.Builder(activity).setTitle(title)
                .setItems(labels, (dialog, which) -> {
                    String next = keys[which];
                    if (next.equals(id)) return;
                    draft.values.put(key, next);
                    if (TRIGGER.equals(key)) draft.values.put(BIND, "");
                    if (NUMBER.equals(key)) {
                        Widget w = find(overlay, next);
                        boolean slider = w != null && TYPE_SLIDER.equals(w.type);
                        draft.values.put(LOW, slider ? Integer.toString(Math.max(0, w.min)) : "0");
                        draft.values.put(HIGH, slider ? Integer.toString(Math.max(0, w.max)) : "100");
                    }
                    changed.run();
                    render();
                }).show());
    }

    private void field(String key, String title, boolean numeric) {
        TextInputLayout box = new TextInputLayout(activity);
        box.setHint(title);
        TextInputEditText input = new TextInputEditText(box.getContext());
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (numeric) input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        input.setText(draft.get(key));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                box.setError(null);
                draft.values.put(key, s.toString());
                changed.run();
            }
        });
        box.addView(input, new LinearLayout.LayoutParams(-1, -2));
        card.addView(box, CppUi.marginParams(-1, -2, 0, dp(10), 0, 0));
        edits.put(key, box);
    }

    boolean error(String field, String message, boolean scroll) {
        TextInputLayout edit = edits.get(field);
        if (edit != null) {
            edit.setError(message);
            edit.getEditText().requestFocus();
            return true;
        }
        TextView view = errors.get(field);
        if (view == null) return false;
        view.setText(message);
        view.setVisibility(View.VISIBLE);
        if (scroll) view.post(() -> view.requestRectangleOnScreen(
                new Rect(0, -dp(54), view.getWidth(), view.getHeight() + dp(10)), true));
        return true;
    }
}
