package mituran.gglua.tool.cppstudio;

import java.util.LinkedHashMap;
import java.util.Map;

import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;
import static mituran.gglua.tool.cppstudio.CppOverlaySettings.*;

/** Resolve the current project controls before emitting any user action. */
final class CppControlRecipe {
    static final String TIMING = "timing", TRIGGER = "trigger", ARM = "arm", NUMBER = "number";
    static final String LOW = "low", HIGH = "high", BIND = "bind";
    static final String IDLE = "idle", REFUSED = "refused", DONE = "done", ERROR = "error";
    static final String EVENT = "event", ONCE = "once";
    static final String HISTORY = "重新打开会恢复上次的开关状态。";
    static final String ENABLED_ERROR = "安全开关的初始值必须为关，请修改悬浮窗方案或选择其他开关。";
    static final String[] PERIODS = {"500", "1000", "2000"};

    static final class Draft {
        final Map<String, String> values = new LinkedHashMap<>();
        Draft(boolean standalone) {
            values.put(TIMING, standalone ? EVENT : "");
            values.put(TRIGGER, "");
            values.put(ARM, "");
            values.put(NUMBER, "");
            values.put(LOW, "0");
            values.put(HIGH, "100");
            values.put(BIND, "");
            values.put(IDLE, "等待触发");
            values.put(REFUSED, "请先打开安全开关");
            values.put(DONE, "已接收");
            values.put(ERROR, "数值无效");
        }
        String get(String key) { return values.get(key); }
        boolean active() { return !get(TIMING).isEmpty(); }
    }

    static boolean supports(String field, Widget w) {
        if (ARM.equals(field)) return TYPE_TOGGLE.equals(w.type) || TYPE_CHECKBOX.equals(w.type);
        if (NUMBER.equals(field)) return TYPE_SLIDER.equals(w.type)
                || TYPE_INPUT.equals(w.type) && INPUT_NUMBER.equals(w.inputType);
        return TRIGGER.equals(field) && w.interactive()
                && !(TYPE_INPUT.equals(w.type) && INPUT_PASSWORD.equals(w.inputType));
    }

    static Widget find(CppOverlaySettings overlay, String id) {
        for (Page page : overlay.pages)
            for (Widget w : page.widgets) if (w.id.equals(id)) return w;
        return null;
    }

    private static Widget require(CppOverlaySettings overlay, Draft d, String key, String label)
            throws ValidationException {
        Widget w = find(overlay, d.get(key));
        if (w == null || !supports(key, w))
            throw new ValidationException(key, "请选择有效的" + label + "，缺少控件时请先编辑悬浮窗方案。");
        return w;
    }

    static final class Plan {
        final String constants, guard, summary, bindId;
        final boolean fromControl;
        final int intervalMs, numberMinimum, numberMaximum;
        Plan(String constants, String guard, String summary, String bindId, boolean fromControl,
             int intervalMs, int numberMinimum, int numberMaximum) {
            this.constants = constants;
            this.guard = guard;
            this.summary = summary;
            this.bindId = bindId;
            this.fromControl = fromControl;
            this.intervalMs = intervalMs;
            this.numberMinimum = numberMinimum;
            this.numberMaximum = numberMaximum;
        }
    }

    private static String literal(String value) {
        return "\"" + quote(value) + "\"";
    }

    private static String message(Draft d, String field, String label) throws ValidationException {
        return literal(requiredText(d.get(field), field, label, 48));
    }

    static boolean isPeriod(String timing) {
        for (String period : PERIODS) if (period.equals(timing)) return true;
        return false;
    }

    static Plan resolve(Draft d, CppOverlaySettings overlay, String overwriteId, boolean standalone,
                        boolean allowNumber) throws ValidationException {
        if (!standalone && !d.active()) return null;
        String timing = d.get(TIMING);
        boolean event = EVENT.equals(timing);
        if (!event && !ONCE.equals(timing) && !isPeriod(timing))
            throw new ValidationException(TIMING, "请选择触发方式");
        int period = isPeriod(timing) ? Integer.parseInt(timing) : 0;
        if (period > 0 && overwriteId != null)
            throw new ValidationException(TIMING, "周期执行请新建模块，覆盖时保留原模块的运行方式。");
        StringBuilder summary = new StringBuilder();
        StringBuilder constants = new StringBuilder();
        StringBuilder guard = new StringBuilder();
        String bindId = "";
        Widget trigger = null;
        if (event) {
            trigger = require(overlay, d, TRIGGER, "触发控件");
            if (!"auto".equals(trigger.target) && !trigger.target.equals(overwriteId))
                throw new ValidationException(TRIGGER, "该控件已指定其他模块，请先调整接收模块。");
            if (trigger.eventName.trim().isEmpty())
                throw new ValidationException(TRIGGER, "请为触发控件设置事件名。");
            summary.append("控件事件 · ").append(trigger.id).append(" / ").append(trigger.eventName);
            if (!"auto".equals(trigger.target)) summary.append("\n接收模块 · ").append(trigger.target);
            else if (overwriteId == null && trigger.id.equals(d.get(BIND))) {
                bindId = trigger.id;
                summary.append("\n将更新悬浮窗方案，把此控件的接收模块从自动改为新模块。");
            } else summary.append("\n接收模块 · 自动，事件可能发给其他已启用模块。");
            constants.append("constexpr const char* kTrigger = ").append(literal(trigger.id)).append(";\n")
                    .append("constexpr const char* kEvent = ").append(literal(trigger.eventName)).append(";\n");
            guard.append("    if (!ctx.on(recipe::kTrigger, recipe::kEvent)) return gg::ok(recipe::kIdle);\n");
        } else {
            summary.append(period == 0 ? "启用时执行一次" : "启用时执行，之后每 " + period + " ms 重复");
            guard.append("    if (!ctx.isTick()) return gg::ok(recipe::kIdle);\n");
        }
        Widget arm = require(overlay, d, ARM, "安全开关");
        if (!"false".equals(arm.value)) throw new ValidationException(ARM, ENABLED_ERROR);
        if (trigger != null && trigger.id.equals(arm.id))
            throw new ValidationException(ARM, "安全开关不能同时用作触发控件。");
        summary.append("\n安全开关 · ").append(arm.id).append("，初始关闭。").append(HISTORY);
        constants.append("constexpr const char* kArm = ").append(literal(arm.id)).append(";\n")
                .append("constexpr const char* kIdle = ").append(message(d, IDLE, "等待提示")).append(";\n")
                .append("constexpr const char* kRefused = ").append(message(d, REFUSED, "拒绝提示")).append(";\n");
        guard.append("    if (!ctx.boolean(recipe::kArm, false)) return gg::fail(gg::Code::Refused, recipe::kRefused);\n");
        boolean number = allowNumber && !d.get(NUMBER).isEmpty();
        int numberMinimum = 0, numberMaximum = 0;
        if (number) {
            Widget input = require(overlay, d, NUMBER, "数值控件");
            int low = integer(d.get(LOW), LOW, "最小值");
            int high = integer(d.get(HIGH), HIGH, "最大值");
            if (low > high) throw new ValidationException(HIGH, "最大值不能小于最小值");
            numberMinimum = low;
            numberMaximum = high;
            if (TYPE_SLIDER.equals(input.type)) {
                if (low < input.min) throw new ValidationException(LOW, "不能低于滑块下限 " + input.min);
                if (high > input.max) throw new ValidationException(HIGH, "不能超过滑块上限 " + input.max);
            }
            summary.append("\n数值来源 · ").append(input.id).append("，允许 ").append(low).append("～").append(high);
            constants.append("constexpr const char* kNumber = ").append(literal(input.id)).append(";\n")
                    .append("constexpr int kMin = ").append(low).append(", kMax = ").append(high).append(";\n")
                    .append("constexpr const char* kError = ").append(message(d, ERROR, "数值错误提示")).append(";\n");
            guard.append("    auto input = ctx.requireInt(recipe::kNumber, recipe::kMin, recipe::kMax);\n")
                    .append("    if (!input) return gg::fail(input.error().code, std::string(recipe::kError) + \" · \" + input.error().message);\n")
                    .append("    const auto selected = input.value();\n");
        }
        if (standalone)
            constants.append("constexpr const char* kDone = ").append(message(d, DONE, "成功提示")).append(";\n");
        return new Plan(constants.toString(), guard.toString(), summary.toString(), bindId,
                number, period, numberMinimum, numberMaximum);
    }

    private static int integer(String raw, String field, String label) throws ValidationException {
        try {
            return Integer.parseInt(raw == null ? "" : raw.trim());
        } catch (NumberFormatException error) {
            throw new ValidationException(field, label + "请输入 -2147483648～2147483647 的整数");
        }
    }

    static String generate(String name, Plan plan) throws ValidationException {
        requiredText(name, FIELD_NAME, "模块名称", 80);
        if (plan == null) throw new ValidationException(TIMING, "请选择触发方式");
        return "#include \"ggtool.h\"\n\nnamespace gg = ggtool::script;\n\n"
                + "namespace recipe {\n" + plan.constants + "} // namespace recipe\n\n"
                + "gg::Result run(gg::Context& ctx) {\n" + plan.guard
                + "    // 在这里处理已通过验证的控件事件或定时调用。\n"
                + (plan.fromControl
                    ? "    return gg::ok(std::string(recipe::kDone) + \" · \" + std::to_string(selected));\n"
                    : "    return gg::ok(recipe::kDone);\n")
                + "}\n\nGG_MODULE(run)\n";
    }
}
