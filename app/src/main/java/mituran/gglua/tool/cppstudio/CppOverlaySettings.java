package mituran.gglua.tool.cppstudio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Per-project design of the injected overlay: appearance, pages and controls.
 *
 * <p>Version 2 keeps the original ten appearance fields and adds a bounded,
 * serialisable page/widget document. The injected runtime reads the same JSON
 * from assets, so the editor preview, injected package and C++ side agree on
 * ids and values. Values inside controls are defaults; runtime changes never
 * write back into the project preset.</p>
 */
public final class CppOverlaySettings {
    public static final String AMBER = "amber";
    public static final String AURORA = "aurora";
    public static final String CONTRAST = "contrast";
    public static final String DAYLIGHT = "daylight";

    public static final String COMPACT = "compact";
    public static final String STANDARD = "standard";
    public static final String WIDE = "wide";

    public static final String SMALL = "small";
    public static final String LARGE = "large";

    public static final String TOP_LEFT = "topLeft";
    public static final String TOP_RIGHT = "topRight";
    public static final String BOTTOM_LEFT = "bottomLeft";
    public static final String BOTTOM_RIGHT = "bottomRight";

    public static final String DETAIL_STANDARD = "standard";
    public static final String DETAIL_CONCISE = "concise";

    public static final String TYPE_TEXT = "text";
    public static final String TYPE_MODULES = "modules";
    public static final String TYPE_BUTTON = "button";
    public static final String TYPE_TOGGLE = "toggle";
    public static final String TYPE_CHECKBOX = "checkbox";
    public static final String TYPE_INPUT = "input";
    public static final String TYPE_SLIDER = "slider";
    public static final String TYPE_RADIO = "radio";

    public static final String STYLE_BODY = "body";
    public static final String STYLE_CAPTION = "caption";
    public static final String STYLE_SECTION = "section";
    public static final String STYLE_PRIMARY = "primary";
    public static final String STYLE_SECONDARY = "secondary";

    public static final String INPUT_TEXT = "text";
    public static final String INPUT_NUMBER = "number";
    public static final String INPUT_PASSWORD = "password";

    public static final int MIN_OPACITY = 85;
    public static final int MAX_OPACITY = 100;
    public static final int MAX_TITLE = 12;
    public static final int MAX_PAGES = 8;
    public static final int MAX_WIDGETS = 24;
    public static final int MAX_OPTIONS = 12;
    public static final int MAX_IMAGE_BASE64 = 180000;
    public static final int MAX_SLIDER_SPAN = 1000000;

    public String palette = AMBER;
    /** Panel background only. Text, icons and controls stay opaque, 85..100. */
    public int opacity = MAX_OPACITY;
    /** Character fallback; an uploaded image takes precedence at runtime. */
    public String icon = "G";
    /** Base64 PNG bytes. Empty means use the character badge. */
    public String iconImage = "";
    public boolean stateDot = true;
    public String width = STANDARD;
    public String fontSize = STANDARD;
    public String anchor = TOP_LEFT;
    /** Empty means "use the project name"; always blank in the saved project preset. */
    public String title = "";
    public String detail = DETAIL_STANDARD;
    public boolean summary = true;
    public List<Page> pages = defaultPages();

    /** A horizontal menu page. */
    public static final class Page {
        public String id = "";
        public String title = "";
        public List<Widget> widgets = new ArrayList<>();

        public Page copy() {
            Page value = new Page();
            value.id = id;
            value.title = title;
            for (Widget widget : widgets) if (widget != null) value.widgets.add(widget.copy());
            return value;
        }
    }

    /** One choice of a radio control. The label is shown, the value goes to C++. */
    public static final class Option {
        public String label = "";
        public String value = "";

        public Option() {}

        public Option(String label, String value) {
            this.label = label;
            this.value = value;
        }

        public Option copy() {
            return new Option(label, value);
        }
    }

    /** One typed item on a page. Defaults live in {@link #value}. */
    public static final class Widget {
        public String id = "";
        public String type = TYPE_TEXT;
        public String label = "";
        public String text = "";
        public String hint = "";
        public String value = "";
        public String style = STYLE_BODY;
        public String inputType = INPUT_TEXT;
        public String unit = "";
        public int min = 0;
        public int max = 100;
        public int step = 1;
        /** Target module id, or "auto". */
        public String target = "auto";
        /** Event name delivered to C++ for button taps and value commits. */
        public String eventName = "change";
        public List<Option> options = new ArrayList<>();

        public Widget copy() {
            Widget value = new Widget();
            value.id = id;
            value.type = type;
            value.label = label;
            value.text = text;
            value.hint = hint;
            value.value = this.value;
            value.style = style;
            value.inputType = inputType;
            value.unit = unit;
            value.min = min;
            value.max = max;
            value.step = step;
            value.target = target;
            value.eventName = eventName;
            for (Option option : options) if (option != null) value.options.add(option.copy());
            return value;
        }

        public boolean interactive() {
            return isInteractive(type);
        }
    }

    public static boolean isInteractive(String type) {
        return TYPE_BUTTON.equals(type) || TYPE_TOGGLE.equals(type)
                || TYPE_CHECKBOX.equals(type) || TYPE_INPUT.equals(type)
                || TYPE_SLIDER.equals(type) || TYPE_RADIO.equals(type);
    }

    public static String typeLabel(String type) {
        if (TYPE_TEXT.equals(type)) return "文字";
        if (TYPE_MODULES.equals(type)) return "模块列表";
        if (TYPE_BUTTON.equals(type)) return "按钮";
        if (TYPE_TOGGLE.equals(type)) return "开关";
        if (TYPE_CHECKBOX.equals(type)) return "复选框";
        if (TYPE_INPUT.equals(type)) return "输入框";
        if (TYPE_SLIDER.equals(type)) return "滑杆";
        if (TYPE_RADIO.equals(type)) return "单选项";
        return "控件";
    }

    public static String typeDescription(String type) {
        if (TYPE_TEXT.equals(type)) return "在页面上显示一段说明或小标题，不发送事件。";
        if (TYPE_MODULES.equals(type)) return "显示每个模块的开关、执行状态和完整错误。整个方案只需要一个。";
        if (TYPE_BUTTON.equals(type)) return "点按发送一次事件，可单独触发指定的 C++ 模块。";
        if (TYPE_TOGGLE.equals(type)) return "开关状态变化时发送事件，默认值为 true 或 false。";
        if (TYPE_CHECKBOX.equals(type)) return "独立复选项，适合叠加多个选项；状态变化时发送事件。";
        if (TYPE_INPUT.equals(type)) return "在悬浮窗内输入文字或数字；键盘完成后发送最新值。";
        if (TYPE_SLIDER.equals(type)) return "拖动选择范围内的整数，松手时发送事件，拖动中实时更新预览值。";
        if (TYPE_RADIO.equals(type)) return "从若干互斥选项中选择一个，选中时发送该选项的值。";
        return "";
    }

    /** Factory for a clean, valid control of the selected type. */
    public static Widget newWidget(String type, String key) {
        Widget widget = new Widget();
        widget.type = isType(type) ? type : TYPE_TEXT;
        widget.id = normalizeKey(key, "control");
        if (TYPE_MODULES.equals(widget.type)) widget.id = "modules";
        if (TYPE_TEXT.equals(widget.type)) {
            widget.text = "说明文字";
            widget.style = STYLE_BODY;
        } else if (TYPE_BUTTON.equals(widget.type)) {
            widget.label = "执行";
            widget.style = STYLE_PRIMARY;
            widget.eventName = "click";
        } else if (TYPE_TOGGLE.equals(widget.type)) {
            widget.label = "启用选项";
            widget.value = "true";
            widget.eventName = "change";
        } else if (TYPE_CHECKBOX.equals(widget.type)) {
            widget.label = "复选项";
            widget.value = "false";
            widget.eventName = "change";
        } else if (TYPE_INPUT.equals(widget.type)) {
            widget.label = "输入";
            widget.hint = "输入内容";
            widget.inputType = INPUT_TEXT;
            widget.eventName = "change";
        } else if (TYPE_SLIDER.equals(widget.type)) {
            widget.label = "数值";
            widget.min = 0;
            widget.max = 100;
            widget.step = 5;
            widget.value = "50";
            widget.eventName = "change";
        } else if (TYPE_RADIO.equals(widget.type)) {
            widget.label = "模式";
            widget.options.add(new Option("快速", "fast"));
            widget.options.add(new Option("稳定", "stable"));
            widget.value = "fast";
            widget.eventName = "change";
        }
        return widget;
    }

    private static boolean isType(String type) {
        return TYPE_TEXT.equals(type) || TYPE_MODULES.equals(type) || TYPE_BUTTON.equals(type)
                || TYPE_TOGGLE.equals(type) || TYPE_CHECKBOX.equals(type) || TYPE_INPUT.equals(type)
                || TYPE_SLIDER.equals(type) || TYPE_RADIO.equals(type);
    }

    public CppOverlaySettings copy() {
        return normalized();
    }

    /** Returns a safe, canonical copy. Unknown fields fall back independently. */
    public CppOverlaySettings normalized() {
        CppOverlaySettings value = new CppOverlaySettings();
        value.palette = oneOf(palette, AMBER, AMBER, AURORA, CONTRAST, DAYLIGHT);
        value.opacity = Math.max(MIN_OPACITY, Math.min(MAX_OPACITY, opacity));
        value.icon = normalizeIcon(icon);
        value.iconImage = normalizeIconImage(iconImage);
        value.stateDot = stateDot;
        value.width = oneOf(width, STANDARD, COMPACT, STANDARD, WIDE);
        value.fontSize = oneOf(fontSize, STANDARD, SMALL, STANDARD, LARGE);
        value.anchor = oneOf(anchor, TOP_LEFT, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT);
        value.title = normalizeTitle(title);
        value.detail = oneOf(detail, DETAIL_STANDARD, DETAIL_STANDARD, DETAIL_CONCISE);
        value.summary = summary;
        value.pages = normalizePages(pages);
        return value;
    }

    private static List<Page> defaultPages() {
        List<Page> pages = new ArrayList<>();
        Page page = new Page();
        page.id = "page_main";
        page.title = "主页";
        page.widgets.add(newWidget(TYPE_MODULES, "modules"));
        pages.add(page);
        return pages;
    }

    private static List<Page> normalizePages(List<Page> source) {
        List<Page> pages = new ArrayList<>();
        Set<String> pageIds = new HashSet<>();
        Set<String> widgetIds = new HashSet<>();
        boolean modulesSeen = false;
        if (source != null) {
            for (Page input : source) {
                if (input == null) continue;
                if (pages.size() >= MAX_PAGES) break;
                Page page = new Page();
                page.id = uniqueKey(normalizeKey(input.id, "page_" + (pages.size() + 1)),
                        "page_" + (pages.size() + 1), pageIds);
                page.title = normalizeLine(input.title, 16, "页面 " + (pages.size() + 1));
                int count = 0;
                if (input.widgets != null) {
                    for (Widget raw : input.widgets) {
                        if (raw == null || count >= MAX_WIDGETS) continue;
                        Widget widget = normalizeWidget(raw, ++count, widgetIds);
                        if (TYPE_MODULES.equals(widget.type)) {
                            if (modulesSeen) continue;
                            modulesSeen = true;
                        }
                        page.widgets.add(widget);
                    }
                }
                pages.add(page);
            }
        }
        if (pages.isEmpty()) return defaultPages();
        return pages;
    }

    private static Widget normalizeWidget(Widget raw, int ordinal, Set<String> usedIds) {
        Widget out = new Widget();
        out.type = isType(raw.type) ? raw.type : TYPE_TEXT;
        String fallback = TYPE_MODULES.equals(out.type) ? "modules" : out.type + "_" + ordinal;
        out.id = uniqueKey(normalizeKey(raw.id, fallback), fallback, usedIds);
        out.target = "auto".equals(raw.target) || "auto".equals(normalizeKey(raw.target, "auto"))
                ? "auto" : normalizeKey(raw.target, "auto");
        if (TYPE_TEXT.equals(out.type)) {
            out.text = normalizeMultiline(raw.text, 600);
            if (out.text.isEmpty()) out.text = "说明文字";
            out.style = oneOf(raw.style, STYLE_BODY, STYLE_BODY, STYLE_CAPTION, STYLE_SECTION);
            out.target = "auto";
            out.eventName = "";
            return out;
        }
        if (TYPE_MODULES.equals(out.type)) {
            out.style = "";
            out.target = "auto";
            out.eventName = "";
            return out;
        }
        out.label = normalizeLine(raw.label, 48, typeLabel(out.type));
        out.eventName = normalizeKey(raw.eventName, TYPE_BUTTON.equals(out.type) ? "click" : "change");
        if (TYPE_BUTTON.equals(out.type)) {
            out.style = oneOf(raw.style, STYLE_PRIMARY, STYLE_PRIMARY, STYLE_SECONDARY);
        } else if (TYPE_TOGGLE.equals(out.type) || TYPE_CHECKBOX.equals(out.type)) {
            boolean checked = parseBoolean(raw.value, TYPE_TOGGLE.equals(out.type));
            out.value = Boolean.toString(checked);
        } else if (TYPE_INPUT.equals(out.type)) {
            out.hint = normalizeLine(raw.hint, 80, "输入内容");
            out.inputType = oneOf(raw.inputType, INPUT_TEXT, INPUT_TEXT, INPUT_NUMBER, INPUT_PASSWORD);
            out.value = normalizeInputValue(raw.value, 256);
        } else if (TYPE_SLIDER.equals(out.type)) {
            out.min = clampInt(raw.min, -MAX_SLIDER_SPAN, MAX_SLIDER_SPAN);
            out.max = clampInt(raw.max, -MAX_SLIDER_SPAN, MAX_SLIDER_SPAN);
            if (out.max <= out.min) {
                out.min = 0;
                out.max = 100;
            }
            if (out.max - out.min > MAX_SLIDER_SPAN) out.max = out.min + MAX_SLIDER_SPAN;
            out.step = clampInt(raw.step, 1, out.max - out.min);
            out.unit = normalizeLine(raw.unit, 8, "");
            out.value = Integer.toString(sliderValue(out, raw.value));
        } else if (TYPE_RADIO.equals(out.type)) {
            Set<String> seen = new HashSet<>();
            if (raw.options != null) {
                for (Option option : raw.options) {
                    if (option == null || out.options.size() >= MAX_OPTIONS) continue;
                    String value = normalizeChoice(option.value, "v" + (out.options.size() + 1));
                    if (!seen.add(value)) value = uniqueChoice(value, seen);
                    seen.add(value);
                    out.options.add(new Option(normalizeLine(option.label, 32, value), value));
                }
            }
            if (out.options.isEmpty()) {
                out.options.add(new Option("快速", "fast"));
                out.options.add(new Option("稳定", "stable"));
            }
            String wanted = raw.value == null ? "" : raw.value;
            String chosen = out.options.get(0).value;
            for (Option option : out.options) if (option.value.equals(wanted)) { chosen = wanted; break; }
            out.value = chosen;
        }
        return out;
    }

    private static String uniqueChoice(String value, Set<String> seen) {
        String candidate = value + "_2";
        for (int i = 3; seen.contains(candidate); i++) candidate = value + "_" + i;
        return candidate;
    }

    public static String normalizeChoice(String value, String fallback) {
        if (value == null) return fallback;
        String text = value.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (text.codePointCount(0, text.length()) > 64)
            text = text.substring(0, text.offsetByCodePoints(0, 64));
        return text.isEmpty() ? fallback : text;
    }

    /** Mirrors the runtime's integer, step-aligned slider semantics. */
    public static int sliderValue(Widget widget, String raw) {
        int min = widget.min;
        int span = Math.max(1, widget.max - widget.min);
        int step = Math.max(1, Math.min(widget.step, span));
        double number;
        try {
            number = Double.parseDouble(raw == null ? "" : raw.trim());
            if (!Double.isFinite(number)) number = min;
        } catch (Exception ignored) { number = min; }
        double offset = (number - min) / step;
        long index = Math.round(offset);
        long maxIndex = (widget.max - min) / step;
        index = Math.max(0, Math.min(maxIndex, index));
        return (int) (min + index * step);
    }

    public static String normalizeIconImage(String value) {
        if (value == null) return "";
        String text = value.trim();
        if (text.startsWith("data:image/") && text.contains(";base64,"))
            text = text.substring(text.indexOf(";base64,") + 8);
        text = text.replaceAll("\\s+", "");
        if (text.length() < 8 || text.length() > MAX_IMAGE_BASE64 || text.length() % 4 != 0) return "";
        if (!text.matches("[A-Za-z0-9+/]+={0,2}")) return "";
        return text;
    }

    public static String normalizeInputValue(String value, int max) {
        if (value == null) return "";
        String text = value.replaceAll("[\\r\\n\\t]+", " ").replaceAll("[\\p{Cntrl}]", " ").trim();
        if (text.codePointCount(0, text.length()) > max)
            text = text.substring(0, text.offsetByCodePoints(0, max));
        return text;
    }

    private static int clampInt(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    private static boolean parseBoolean(String raw, boolean fallback) {
        if ("true".equalsIgnoreCase(raw)) return true;
        if ("false".equalsIgnoreCase(raw)) return false;
        return fallback;
    }

    /** CJK/emoji/Strings are accepted; whitespace and controls become a single space. */
    public static String normalizeLine(String value, int maxCodePoints, String fallback) {
        if (value == null) return fallback;
        String text = value.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        int count = text.codePointCount(0, text.length());
        if (count > maxCodePoints) text = text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
        return text.isEmpty() ? fallback : text;
    }

    public static String normalizeMultiline(String value, int maxCodePoints) {
        if (value == null) return "";
        String text = value.replace("\r\n", "\n").replace('\r', '\n').replace("\t", " ");
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n') clean.append('\n');
            else if (!Character.isISOControl(cp)) clean.appendCodePoint(cp);
        }
        text = clean.toString().replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n").trim();
        if (text.codePointCount(0, text.length()) > maxCodePoints)
            text = text.substring(0, text.offsetByCodePoints(0, maxCodePoints)).trim();
        return text;
    }

    public int pageCount() {
        return normalized().pages.size();
    }

    public int controlCount() {
        int count = 0;
        for (Page page : normalized().pages)
            for (Widget widget : page.widgets) if (widget.interactive()) count++;
        return count;
    }

    public boolean hasImageIcon() {
        return !normalizeIconImage(iconImage).isEmpty();
    }

    public static CppOverlaySettings fromJson(JSONObject value) {
        if (value == null) return new CppOverlaySettings().normalized();
        CppOverlaySettings settings = new CppOverlaySettings();
        settings.palette = string(value, "palette", settings.palette);
        Object opacity = value.opt("opacity");
        if (opacity instanceof Number) settings.opacity = ((Number) opacity).intValue();
        settings.icon = string(value, "icon", settings.icon);
        settings.iconImage = string(value, "iconImage", "");
        settings.stateDot = bool(value, "stateDot", settings.stateDot);
        settings.width = string(value, "width", settings.width);
        settings.fontSize = string(value, "fontSize", settings.fontSize);
        settings.anchor = string(value, "anchor", settings.anchor);
        settings.title = string(value, "title", settings.title);
        settings.detail = string(value, "detail", settings.detail);
        settings.summary = bool(value, "summary", settings.summary);
        if (value.has("pages")) settings.pages = pagesFromJson(value.optJSONArray("pages"));
        return settings.normalized();
    }

    private static List<Page> pagesFromJson(JSONArray array) {
        List<Page> pages = new ArrayList<>();
        if (array == null) return pages;
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.optJSONObject(i);
            if (object == null) continue;
            Page page = new Page();
            page.id = string(object, "id", "");
            page.title = string(object, "title", "");
            JSONArray widgets = object.optJSONArray("widgets");
            if (widgets != null) {
                for (int j = 0; j < widgets.length(); j++) {
                    JSONObject raw = widgets.optJSONObject(j);
                    if (raw == null) continue;
                    Widget widget = new Widget();
                    widget.id = string(raw, "id", "");
                    widget.type = string(raw, "type", TYPE_TEXT);
                    widget.label = string(raw, "label", "");
                    widget.text = string(raw, "text", "");
                    widget.hint = string(raw, "hint", "");
                    widget.value = string(raw, "value", "");
                    widget.style = string(raw, "style", STYLE_BODY);
                    widget.inputType = string(raw, "inputType", INPUT_TEXT);
                    widget.unit = string(raw, "unit", "");
                    widget.min = number(raw, "min", 0);
                    widget.max = number(raw, "max", 100);
                    widget.step = number(raw, "step", 1);
                    widget.target = string(raw, "target", "auto");
                    widget.eventName = string(raw, "eventName", "");
                    JSONArray options = raw.optJSONArray("options");
                    if (options != null) {
                        for (int k = 0; k < options.length(); k++) {
                            Object option = options.opt(k);
                            if (option instanceof JSONObject) {
                                JSONObject value = (JSONObject) option;
                                widget.options.add(new Option(string(value, "label", ""),
                                        string(value, "value", "")));
                            } else if (option instanceof String) {
                                widget.options.add(new Option((String) option, (String) option));
                            }
                        }
                    }
                    page.widgets.add(widget);
                }
            }
            pages.add(page);
        }
        return pages;
    }

    private static int number(JSONObject value, String key, int fallback) {
        Object raw = value.opt(key);
        return raw instanceof Number ? ((Number) raw).intValue() : fallback;
    }

    private static String string(JSONObject value, String key, String fallback) {
        Object raw = value.opt(key);
        return raw instanceof String ? (String) raw : fallback;
    }

    private static boolean bool(JSONObject value, String key, boolean fallback) {
        Object raw = value.opt(key);
        return raw instanceof Boolean ? (Boolean) raw : fallback;
    }

    /** Project-file representation: title stays empty when the project name should be used. */
    public JSONObject toJson() throws org.json.JSONException {
        CppOverlaySettings value = normalized();
        JSONObject result = new JSONObject()
                .put("version", 2)
                .put("palette", value.palette)
                .put("opacity", value.opacity)
                .put("icon", value.icon)
                .put("stateDot", value.stateDot)
                .put("width", value.width)
                .put("fontSize", value.fontSize)
                .put("anchor", value.anchor)
                .put("title", value.title)
                .put("detail", value.detail)
                .put("summary", value.summary)
                .put("pages", pagesToJson(value.pages));
        if (!value.iconImage.isEmpty()) result.put("iconImage", value.iconImage);
        return result;
    }

    private static JSONArray pagesToJson(List<Page> pages) throws org.json.JSONException {
        JSONArray array = new JSONArray();
        for (Page page : pages) {
            JSONObject item = new JSONObject().put("id", page.id).put("title", page.title);
            JSONArray widgets = new JSONArray();
            for (Widget widget : page.widgets) widgets.put(widgetToJson(widget));
            item.put("widgets", widgets);
            array.put(item);
        }
        return array;
    }

    private static JSONObject widgetToJson(Widget widget) throws org.json.JSONException {
        JSONObject value = new JSONObject().put("id", widget.id).put("type", widget.type);
        if (TYPE_TEXT.equals(widget.type)) {
            return value.put("text", widget.text).put("style", widget.style);
        }
        if (TYPE_MODULES.equals(widget.type)) return value;
        value.put("label", widget.label).put("eventName", widget.eventName).put("target", widget.target);
        if (TYPE_BUTTON.equals(widget.type)) return value.put("style", widget.style);
        if (TYPE_TOGGLE.equals(widget.type) || TYPE_CHECKBOX.equals(widget.type))
            return value.put("value", widget.value);
        if (TYPE_INPUT.equals(widget.type))
            return value.put("hint", widget.hint).put("inputType", widget.inputType).put("value", widget.value);
        if (TYPE_SLIDER.equals(widget.type))
            return value.put("min", widget.min).put("max", widget.max).put("step", widget.step)
                    .put("unit", widget.unit).put("value", widget.value);
        JSONArray options = new JSONArray();
        for (Option option : widget.options)
            options.put(new JSONObject().put("label", option.label).put("value", option.value));
        return value.put("options", options).put("value", widget.value);
    }

    /**
     * Injected config is self-contained. The overlay has no knowledge of the
     * GGtool project directory, so the title fallback is resolved here.
     */
    public JSONObject toInjectedJson(String projectName) throws org.json.JSONException {
        return toJson().put("title", resolvedTitle(projectName));
    }

    public String resolvedTitle(String projectName) {
        String custom = normalizeTitle(title);
        if (!custom.isEmpty()) return custom;
        String fallback = normalizeTitle(projectName);
        return fallback.isEmpty() ? "GGTool 调试窗" : fallback;
    }

    public static String normalizeTitle(String value) {
        if (value == null) return "";
        String text = value.replaceAll("[\\p{Cntrl}]", " ").trim().replaceAll("\\s+", " ");
        int count = text.codePointCount(0, text.length());
        if (count <= MAX_TITLE) return text;
        int end = text.offsetByCodePoints(0, MAX_TITLE);
        return text.substring(0, end);
    }

    /**
     * One wide glyph or up to two ASCII characters fit a 48dp badge. Whitespace
     * and controls are removed; an empty field means the recommended "G".
     */
    public static String normalizeIcon(String value) {
        if (value == null) return "G";
        StringBuilder out = new StringBuilder();
        boolean firstAscii = false;
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isISOControl(cp) || cp == 0x200B) continue;
            if (out.length() == 0) {
                out.appendCodePoint(cp);
                firstAscii = cp <= 0x7F;
                if (!firstAscii) break;
            } else if (firstAscii && cp <= 0x7F) {
                out.appendCodePoint(cp);
                break;
            } else {
                break;
            }
        }
        return out.length() == 0 ? "G" : out.toString();
    }

    /** C++ keys and page ids are portable ASCII identifiers, max 24 characters. */
    public static String normalizeKey(String value, String fallback) {
        if (value == null) return fallback;
        String key = value.trim().replaceAll("[^A-Za-z0-9_]", "_");
        if (key.startsWith("_") || key.isEmpty()) key = "k" + key;
        if (Character.isDigit(key.charAt(0))) key = "k_" + key;
        if (key.length() > 24) key = key.substring(0, 24);
        return key;
    }

    private static String uniqueKey(String key, String fallback, Set<String> used) {
        if (key.isEmpty() || key.equals("k")) key = fallback;
        if (key.length() > 24) key = key.substring(0, 24);
        String candidate = key;
        int suffix = 2;
        while (used.contains(candidate)) {
            String tail = "_" + suffix++;
            candidate = (key.length() + tail.length() > 24
                    ? key.substring(0, 24 - tail.length()) : key) + tail;
        }
        used.add(candidate);
        return candidate;
    }

    private static String oneOf(String value, String fallback, String... allowed) {
        for (String candidate : allowed) if (candidate.equals(value)) return value;
        return fallback;
    }

    public static String paletteLabel(String value) {
        if (AURORA.equals(value)) return "极光青";
        if (CONTRAST.equals(value)) return "高对比黑";
        if (DAYLIGHT.equals(value)) return "晴空浅色";
        return "琥珀工程";
    }

    public static String widthLabel(String value) {
        if (COMPACT.equals(value)) return "紧凑";
        if (WIDE.equals(value)) return "宽屏";
        return "标准";
    }

    public static String fontLabel(String value) {
        if (SMALL.equals(value)) return "小号";
        if (LARGE.equals(value)) return "大号";
        return "标准";
    }

    public static String anchorLabel(String value) {
        if (TOP_RIGHT.equals(value)) return "右上";
        if (BOTTOM_LEFT.equals(value)) return "左下";
        if (BOTTOM_RIGHT.equals(value)) return "右下";
        return "左上";
    }

    public static String detailLabel(String value) {
        return DETAIL_CONCISE.equals(value) ? "简洁" : "标准";
    }

    public static String inputTypeLabel(String value) {
        if (INPUT_NUMBER.equals(value)) return "数字";
        if (INPUT_PASSWORD.equals(value)) return "密码";
        return "文本";
    }

    public int panelWidthDp() {
        if (COMPACT.equals(width)) return 276;
        if (WIDE.equals(width)) return 360;
        return 312;
    }

    public float fontScale() {
        if (SMALL.equals(fontSize)) return 0.90f;
        if (LARGE.equals(fontSize)) return 1.18f;
        return 1f;
    }

    /** Compact text for the project workbench entry. Preserves the v1 wording. */
    public String shortSummary() {
        CppOverlaySettings value = normalized();
        return paletteLabel(value.palette) + " · " + widthLabel(value.width)
                + " · " + anchorLabel(value.anchor);
    }

    /** Richer one-line status for the reworked tools tab. */
    public String workbenchSummary(int moduleCount) {
        CppOverlaySettings value = normalized();
        return value.shortSummary() + " · " + value.pages.size() + " 页\n"
                + value.controlCount() + " 个交互控件 · " + moduleCount + " 个模块";
    }

    @Override public String toString() {
        return String.format(Locale.ROOT, "CppOverlaySettings{%s, pages=%d, controls=%d}",
                shortSummary(), pages.size(), controlCount());
    }
}
