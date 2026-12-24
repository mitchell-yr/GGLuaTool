package mituran.gglua.tool.cppstudio;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Advisory checks only. Clang remains the authority for compilation and behavior. */
final class CppUiConsistency {
    static final class Issue {
        final String message;
        Issue(String message) { this.message = message; }
    }
    private static final Pattern CALL = Pattern.compile(
            "\\bui\\s*\\.\\s*(text|boolean|integer|number|has|triggered|changed)\\s*\\(\\s*\"([^\"\\r\\n]{1,128})\"");

    private CppUiConsistency() {}

    static List<Issue> check(String source, CppOverlaySettings overlay, String moduleId) {
        List<Issue> issues = new ArrayList<>();
        if (source == null || overlay == null) return issues;
        Map<String, CppOverlaySettings.Widget> widgets = new HashMap<>();
        Set<String> events = new HashSet<>();
        for (CppOverlaySettings.Page page : overlay.normalized().pages)
            for (CppOverlaySettings.Widget widget : page.widgets) if (widget.interactive()) {
                widgets.put(widget.id, widget);
                if (!widget.eventName.isEmpty()) events.add(widget.eventName);
            }
        Matcher matcher = CALL.matcher(source);
        Set<String> emitted = new HashSet<>();
        while (matcher.find()) {
            String method = matcher.group(1), key = matcher.group(2);
            if ("triggered".equals(method)) {
                if (!events.contains(key)) add(issues, emitted, "事件名「" + key + "」未出现在当前悬浮窗方案中");
                continue;
            }
            CppOverlaySettings.Widget widget = widgets.get(key);
            if (widget == null) {
                add(issues, emitted, "控件 ID「" + key + "」未出现在当前悬浮窗方案中");
                continue;
            }
            if (("integer".equals(method) || "number".equals(method))
                    && CppOverlaySettings.TYPE_INPUT.equals(widget.type)
                    && !CppOverlaySettings.INPUT_NUMBER.equals(widget.inputType))
                add(issues, emitted, "输入控件「" + key + "」不是数字输入类型，数值读取可能失败");
            if (moduleId != null && !"auto".equals(widget.target) && !moduleId.equals(widget.target))
                add(issues, emitted, "控件「" + key + "」的事件目标不是当前模块");
        }
        return issues;
    }

    static List<String> affectedModules(CppProject project, String id, String event) {
        List<String> affected = new ArrayList<>();
        if (project == null) return affected;
        for (CppProject.Module module : project.modules) {
            if (!module.hasSource()) continue;
            try {
                File sourceFile = project.source(module);
                if (!sourceFile.isFile()) continue;
                String source = CppProject.readText(sourceFile);
                if (references(source, "text|boolean|integer|number|has|changed", id)
                        || references(source, "triggered", event))
                    affected.add(module.name + "  ·  src/" + module.source);
            } catch (Exception ignored) { /* An unreadable file is not opened or guessed. */ }
        }
        return affected;
    }

    private static boolean references(String source, String methods, String key) {
        if (key == null || key.isEmpty()) return false;
        String escaped = Pattern.quote(key);
        return Pattern.compile("\\bui\\s*\\.\\s*(?:" + methods + ")\\s*\\(\\s*\"" + escaped + "\"")
                .matcher(source).find();
    }

    private static void add(List<Issue> issues, Set<String> emitted, String message) {
        if (emitted.add(message)) issues.add(new Issue(message));
    }
}
