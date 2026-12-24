package mituran.gglua.tool.cppstudio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * M4A optional simulation. The native library is loaded only when a user runs
 * a simulation. It links the M1 review examples and their isolated
 * review::Library test double; no production Backend is registered or called.
 */
final class CppSimulation {
    private static boolean loadAttempted;
    private static boolean loaded;
    private static String loadFailure = "";

    private CppSimulation() {}

    static final class Scenario {
        final String id;
        final String label;
        final String description;
        final List<Fault> faults;

        private Scenario(String id, String label, String description, Fault... faults) {
            this.id = id;
            this.label = label;
            this.description = description;
            this.faults = Collections.unmodifiableList(Arrays.asList(faults));
        }

        @Override public String toString() { return label; }
    }

    static final class Fault {
        final String id;
        final String label;
        final String description;

        private Fault(String id, String label, String description) {
            this.id = id;
            this.label = label;
            this.description = description;
        }

        @Override public String toString() { return label; }
    }

    static final Fault NONE = new Fault("none", "无故障 · 正常路径",
            "只跑该示例的正常路径。");
    static final Fault OLD_VALUE = new Fault("old_value", "旧值不符",
            "模拟数据里 T3 已是 111，期望的 888 不匹配，必须在写入前拒绝。");
    static final Fault READ = new Fault("read", "读取失败",
            "第一次读取就失败，不应发生任何写入。");
    static final Fault WRITE = new Fault("write", "写入被拒",
            "读取成功但写入返回失败，不应宣称值已变化。");
    static final Fault RESTORE = new Fault("restore", "恢复失败 · 值可能已变",
            "测试替身已写入新值，但随后报告 restore failed; value may have changed。");
    static final Fault VERIFY = new Fault("verify", "写后读回失败",
            "写入可能已经发生，但读回失败；这不是自动回滚，也不能当作没有修改。");
    static final Fault MISMATCH = new Fault("mismatch", "写后读回不一致",
            "写入可能已经发生，但读回值不同；结果是验证失败，不是成功。");
    static final Fault NEIGHBOR = new Fault("neighbor", "邻值读取失败",
            "唯一候选后读取相邻字段失败，不能被静默当成普通不匹配。");
    static final Fault SCAN = new Fault("scan", "扫描失败",
            "初搜扫描本身失败，应返回读取错误而不是零命中。");
    static final Fault NO_CANDIDATE = new Fault("no_candidate", "没有候选",
            "初始值 1121 已不在模拟数据里，应返回零命中且不写入。");
    static final Fault MULTIPLE = new Fault("multiple", "多个候选",
            "模拟数据里出现两个满足 1121 + 邻值 555、79 的候选，应拒绝选择第一个。");
    static final Fault TRUNCATED = new Fault("truncated", "达到候选上限",
            "初搜达到上限 2，结果不确定，不能误报唯一。");

    // Declared after Fault so the static initializers above are already set.
    static final Scenario UI = new Scenario("ui", "悬浮窗受保护写入",
            "读取按钮事件或 tick 快照；检查安全开关 arm 与 speed 后写测试数组。",
            NONE, READ, WRITE, RESTORE, VERIFY, MISMATCH);
    static final Scenario BASE_OFFSET = new Scenario("base_offset", "基址 + 偏移写入",
            "定位测试模块偏移 0x3B0C，核对旧值 888 后写入 900 并读回。",
            NONE, OLD_VALUE, READ, WRITE, RESTORE, VERIFY, MISMATCH);
    static final Scenario UNIQUE = new Scenario("unique", "搜索 + 唯一写入",
            "搜索 1121 并用邻值 555、79 唯一过滤，确认恰好一个候选后写入 1200。",
            NONE, READ, WRITE, RESTORE, VERIFY, MISMATCH,
            NEIGHBOR, SCAN, NO_CANDIDATE, MULTIPLE, TRUNCATED);
    static final List<Scenario> SCENARIOS = Collections.unmodifiableList(
            Arrays.asList(UI, BASE_OFFSET, UNIQUE));

    enum MessageKind {
        BUTTON("按钮事件", "点击控件：event + id 标识一次控件事件。"),
        TICK("tick（无事件快照）", "只有快照，没有 id/event，不应触发按钮动作。"),
        LEGACY("旧式 overlay-on", "没有 ggui=2 的旧输入，不应误判为损坏报文。"),
        MALFORMED("损坏 JSON", "无法解析的报文，必须返回输入错误且不调用业务函数。");

        final String label;
        final String description;

        MessageKind(String label, String description) {
            this.label = label;
            this.description = description;
        }

        @Override public String toString() { return label; }
    }

    enum ArmState {
        TRUE("开（true）", "true"),
        FALSE("关（false）", "false"),
        MISSING("缺失", null),
        INVALID("无效（1）", "1");

        final String label;
        final String jsonValue;

        ArmState(String label, String jsonValue) {
            this.label = label;
            this.jsonValue = jsonValue;
        }

        @Override public String toString() { return label; }
    }

    /** The true result of a simulation request. 'ok' only means the request was valid. */
    static final class Result {
        final boolean ok;
        final String error;
        final int rc;
        final String output;
        final String stage;
        final int calls;
        final int reads;
        final int writes;
        final int verifications;
        final int[] before;
        final int[] after;

        private Result(boolean ok, String error, int rc, String output, String stage,
                       int calls, int reads, int writes, int verifications,
                       int[] before, int[] after) {
            this.ok = ok;
            this.error = error == null ? "" : error;
            this.rc = rc;
            this.output = output == null ? "" : output;
            this.stage = stage == null ? "" : stage;
            this.calls = calls;
            this.reads = reads;
            this.writes = writes;
            this.verifications = verifications;
            this.before = before == null ? new int[0] : before;
            this.after = after == null ? new int[0] : after;
        }

        static Result failure(String message) {
            return new Result(false, message, 0, "", "", 0, 0, 0, 0, null, null);
        }

        boolean success() { return ok && rc == 0; }

        String stageLabel() { return CppSimulation.stageLabel(stage); }

        String dataChanges() {
            if (!ok || before.length != after.length) return "";
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < before.length; i++) {
                if (before[i] == after[i]) continue;
                if (out.length() > 0) out.append(" · ");
                out.append("word[").append(i).append("]: ")
                        .append(before[i]).append(" → ").append(after[i]);
            }
            return out.length() == 0 ? "本次调用内模拟数组没有变化" : out.toString();
        }
    }

    static List<Fault> faultsFor(Scenario scenario) {
        return scenario == null ? Collections.<Fault>emptyList() : scenario.faults;
    }

    static boolean isFaultAllowed(Scenario scenario, Fault fault) {
        return scenario != null && fault != null && scenario.faults.contains(fault);
    }

    static String jsonString(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.append('"').toString();
    }

    /**
     * Builds the same ggui=2 message shapes used by the M1 refusal and tutorial
     * snapshot tests. Non-UI review examples only accept the legacy input.
     */
    static String buildMessage(Scenario scenario, MessageKind kind, String id, String event,
                               ArmState arm, String speed, boolean includeSpeed) {
        if (scenario != UI) return "overlay-on";
        return buildUiMessage(kind, id, event, arm, speed, includeSpeed);
    }

    static String buildUiMessage(MessageKind kind, String id, String event,
                                 ArmState arm, String speed, boolean includeSpeed) {
        if (kind == MessageKind.LEGACY) return "overlay-on";
        if (kind == MessageKind.MALFORMED) return "{";
        StringBuilder values = new StringBuilder("{");
        if (arm != null && arm.jsonValue != null) {
            values.append("\"arm\":").append(jsonString(arm.jsonValue));
        }
        if (includeSpeed) {
            if (values.length() > 1) values.append(',');
            values.append("\"speed\":").append(jsonString(speed == null ? "" : speed));
        }
        values.append('}');
        if (kind == MessageKind.TICK) {
            return "{\"ggui\":2,\"values\":" + values + "}";
        }
        return "{\"ggui\":2,\"event\":" + jsonString(event == null ? "" : event)
                + ",\"id\":" + jsonString(id == null ? "" : id)
                + ",\"values\":" + values + "}";
    }

    static String stageLabel(String stage) {
        if (stage == null) return "未知";
        switch (stage) {
            case "none": return "无（成功）";
            case "input": return "输入（input）";
            case "parameter": return "参数（parameter）";
            case "locate": return "定位（locate）";
            case "read": return "读取（read）";
            case "write": return "写入（write）";
            case "verify": return "验证（verify）";
            case "refused": return "用户动作拒绝（refused）";
            case "internal": return "内部（internal）";
            default: return stage;
        }
    }

    static synchronized boolean available() {
        if (!loadAttempted) {
            loadAttempted = true;
            try {
                System.loadLibrary("ggtool_sim");
                loaded = true;
            } catch (Throwable failure) {
                loadFailure = failure.getClass().getSimpleName();
            }
        }
        return loaded;
    }

    static String availabilityMessage() {
        if (available()) return "";
        return "当前设备或安装未提供模拟引擎（仅打包 arm64-v8a 模拟库"
                + (loadFailure.isEmpty() ? "" : "，" + loadFailure) + "）。"
                + "仍可正常编译、注入和导出，不受影响。";
    }

    static Result run(Scenario scenario, String message, Fault fault) {
        if (scenario == null || fault == null) return Result.failure("请选择测试对象和故障场景");
        if (!isFaultAllowed(scenario, fault)) return Result.failure("该示例未覆盖所选故障场景");
        if (!available()) return Result.failure(availabilityMessage());
        try {
            return parse(nativeRun(scenario.id, message == null ? "" : message, fault.id));
        } catch (Throwable failure) {
            return Result.failure("模拟引擎调用失败：" + failure.getClass().getSimpleName());
        }
    }

    static Result parse(String json) {
        try {
            JSONObject root = new JSONObject(json);
            if (!root.optBoolean("ok", false)) {
                return Result.failure(root.optString("error", "模拟请求无效"));
            }
            int[] before = ints(root.optJSONArray("before"));
            int[] after = ints(root.optJSONArray("after"));
            return new Result(true, "", root.getInt("rc"), root.getString("output"),
                    root.getString("stage"), root.getInt("calls"), root.getInt("reads"),
                    root.getInt("writes"), root.getInt("verifications"), before, after);
        } catch (Exception failure) {
            return Result.failure("模拟引擎返回了无效结果");
        }
    }

    private static int[] ints(JSONArray array) {
        if (array == null) return new int[0];
        int[] values = new int[array.length()];
        for (int i = 0; i < values.length; i++) values[i] = array.optInt(i);
        return values;
    }

    private static native String nativeRun(String scenario, String message, String fault);
}
