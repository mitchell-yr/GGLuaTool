package com.ggtool.inject;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Overlay document copied from the injecting project's cpp_project.json into
 * the target APK. The bridge has no dependency on GGtool and never trusts the
 * asset: every size, id, enum and numeric range is normalised on load.
 */
final class OverlayOptions {
    static final String TYPE_TEXT = "text";
    static final String TYPE_MODULES = "modules";
    static final String TYPE_BUTTON = "button";
    static final String TYPE_TOGGLE = "toggle";
    static final String TYPE_CHECKBOX = "checkbox";
    static final String TYPE_INPUT = "input";
    static final String TYPE_SLIDER = "slider";
    static final String TYPE_RADIO = "radio";

    static final class Option {
        final String label, value;
        Option(String label, String value) { this.label = label; this.value = value; }
    }

    static final class Widget {
        String id = "", type = TYPE_TEXT, label = "", text = "", hint = "", value = "";
        String style = "body", inputType = "text", unit = "", target = "auto", eventName = "change";
        int min = 0, max = 100, step = 1;
        final List<Option> options = new ArrayList<>();

        boolean interactive() {
            return TYPE_BUTTON.equals(type) || TYPE_TOGGLE.equals(type) || TYPE_CHECKBOX.equals(type)
                    || TYPE_INPUT.equals(type) || TYPE_SLIDER.equals(type) || TYPE_RADIO.equals(type);
        }
    }

    static final class Page {
        String id = "page_main", title = "主页";
        final List<Widget> widgets = new ArrayList<>();
    }

    final String palette;
    final int opacity;
    final String icon;
    final String iconImage;
    final boolean stateDot;
    final String width;
    final String fontSize;
    final String anchor;
    final String title;
    final String detail;
    final boolean summary;
    final List<Page> pages = new ArrayList<>();
    final int controlCount;

    private OverlayOptions(String palette, int opacity, String icon, String iconImage,
                           boolean stateDot, String width, String fontSize, String anchor,
                           String title, String detail, boolean summary, List<Page> pages) {
        this.palette = palette;
        this.opacity = opacity;
        this.icon = icon;
        this.iconImage = iconImage;
        this.stateDot = stateDot;
        this.width = width;
        this.fontSize = fontSize;
        this.anchor = anchor;
        this.title = title;
        this.detail = detail;
        this.summary = summary;
        this.pages.addAll(pages);
        int controls = 0;
        for (Page page : pages) for (Widget widget : page.widgets) if (widget.interactive()) controls++;
        this.controlCount = controls;
    }

    static OverlayOptions from(JSONObject value) {
        if (value == null) value = new JSONObject();
        String palette = oneOf(string(value, "palette", "amber"),
                "amber", "amber", "aurora", "contrast", "daylight");
        int opacity = Math.max(85, Math.min(100, value.optInt("opacity", 100)));
        String icon = normalizeIcon(string(value, "icon", "G"));
        String iconImage = string(value, "iconImage", "").trim();
        if (iconImage.length() > 180000 || iconImage.length() % 4 != 0
                || !iconImage.matches("[A-Za-z0-9+/]+={0,2}")) iconImage = "";
        boolean stateDot = value.optBoolean("stateDot", true);
        String width = oneOf(string(value, "width", "standard"),
                "standard", "compact", "standard", "wide");
        String fontSize = oneOf(string(value, "fontSize", "standard"),
                "standard", "small", "standard", "large");
        String anchor = oneOf(string(value, "anchor", "topLeft"),
                "topLeft", "topLeft", "topRight", "bottomLeft", "bottomRight");
        String title = normalizeTitle(string(value, "title", "GGTool 调试窗"));
        if (title.isEmpty()) title = "GGTool 调试窗";
        String detail = oneOf(string(value, "detail", "standard"),
                "standard", "standard", "concise");
        boolean summary = value.optBoolean("summary", true);
        List<Page> pages = readPages(value.optJSONArray("pages"));
        return new OverlayOptions(palette, opacity, icon, iconImage, stateDot, width, fontSize,
                anchor, title, detail, summary, pages);
    }

    private static List<Page> readPages(JSONArray array) {
        List<Page> pages = new ArrayList<>();
        Set<String> pageIds = new LinkedHashSet<>();
        Set<String> widgetIds = new LinkedHashSet<>();
        boolean modulesSeen = false;
        if (array != null) {
            for (int i = 0; i < array.length() && pages.size() < 8; i++) {
                JSONObject raw = array.optJSONObject(i);
                if (raw == null) continue;
                Page page = new Page();
                page.id = uniqueKey(key(string(raw, "id", ""), "page_" + (pages.size() + 1)),
                        "page_" + (pages.size() + 1), pageIds);
                page.title = line(string(raw, "title", ""), 16, "页面 " + (pages.size() + 1));
                JSONArray widgets = raw.optJSONArray("widgets");
                if (widgets != null) {
                    for (int j = 0; j < widgets.length() && page.widgets.size() < 24; j++) {
                        JSONObject item = widgets.optJSONObject(j);
                        if (item == null) continue;
                        Widget widget = readWidget(item, page.widgets.size() + 1, widgetIds);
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
        if (pages.isEmpty()) {
            Page page = new Page();
            Widget modules = new Widget();
            modules.id = "modules";
            modules.type = TYPE_MODULES;
            page.widgets.add(modules);
            pages.add(page);
        }
        return pages;
    }

    private static Widget readWidget(JSONObject raw, int ordinal, Set<String> usedIds) {
        Widget out = new Widget();
        String requestedType = string(raw, "type", TYPE_TEXT);
        out.type = isType(requestedType) ? requestedType : TYPE_TEXT;
        String fallback = TYPE_MODULES.equals(out.type) ? "modules" : out.type + "_" + ordinal;
        if (TYPE_MODULES.equals(out.type)) {
            out.id = uniqueKey("modules", "modules", usedIds);
            out.eventName = "";
            return out;
        }
        out.id = uniqueKey(key(string(raw, "id", ""), fallback), fallback, usedIds);
        if (TYPE_TEXT.equals(out.type)) {
            out.text = multiline(string(raw, "text", ""), 600);
            if (out.text.isEmpty()) out.text = "说明文字";
            out.style = oneOf(string(raw, "style", "body"), "body", "body", "caption", "section");
            out.eventName = "";
            return out;
        }
        out.label = line(string(raw, "label", ""), 48, "控件");
        String requestedEvent = string(raw, "eventName", TYPE_BUTTON.equals(out.type) ? "click" : "change");
        out.eventName = key(requestedEvent, TYPE_BUTTON.equals(out.type) ? "click" : "change");
        String target = string(raw, "target", "auto");
        out.target = "auto".equals(target) ? "auto" : key(target, "auto");
        if (TYPE_BUTTON.equals(out.type)) {
            out.style = oneOf(string(raw, "style", "primary"), "primary", "primary", "secondary");
        } else if (TYPE_TOGGLE.equals(out.type) || TYPE_CHECKBOX.equals(out.type)) {
            out.value = Boolean.toString(raw.optBoolean("value", TYPE_TOGGLE.equals(out.type)));
        } else if (TYPE_INPUT.equals(out.type)) {
            out.hint = line(string(raw, "hint", ""), 80, "输入内容");
            out.inputType = oneOf(string(raw, "inputType", "text"), "text", "text", "number", "password");
            out.value = inputValue(string(raw, "value", ""), 256);
        } else if (TYPE_SLIDER.equals(out.type)) {
            out.min = clamp(raw.optInt("min", 0), -1000000, 1000000);
            out.max = clamp(raw.optInt("max", 100), -1000000, 1000000);
            if (out.max <= out.min) { out.min = 0; out.max = 100; }
            if (out.max - out.min > 1000000) out.max = out.min + 1000000;
            out.step = clamp(raw.optInt("step", 1), 1, out.max - out.min);
            out.unit = line(string(raw, "unit", ""), 8, "");
            out.value = Integer.toString(sliderValue(out, string(raw, "value", Integer.toString(out.min))));
        } else if (TYPE_RADIO.equals(out.type)) {
            JSONArray options = raw.optJSONArray("options");
            Set<String> seen = new LinkedHashSet<>();
            if (options != null) {
                for (int i = 0; i < options.length() && out.options.size() < 12; i++) {
                    JSONObject option = options.optJSONObject(i);
                    if (option == null) continue;
                    String optionValue = choice(string(option, "value", ""), "v" + (out.options.size() + 1));
                    while (!seen.add(optionValue)) optionValue = optionValue + "_";
                    out.options.add(new Option(line(string(option, "label", ""), 32, optionValue), optionValue));
                }
            }
            if (out.options.isEmpty()) {
                out.options.add(new Option("快速", "fast"));
                out.options.add(new Option("稳定", "stable"));
            }
            String wanted = string(raw, "value", out.options.get(0).value);
            String chosen = out.options.get(0).value;
            for (Option option : out.options) if (option.value.equals(wanted)) { chosen = wanted; break; }
            out.value = chosen;
        }
        return out;
    }

    static int sliderValue(Widget widget, String raw) {
        int min = widget.min;
        int span = Math.max(1, widget.max - widget.min);
        int step = Math.max(1, Math.min(widget.step, span));
        double number;
        try {
            number = Double.parseDouble(raw == null ? "" : raw.trim());
            if (!Double.isFinite(number)) number = min;
        } catch (Exception ignored) { number = min; }
        long index = Math.round((number - min) / step);
        long maxIndex = (widget.max - min) / step;
        index = Math.max(0, Math.min(maxIndex, index));
        return (int) (min + index * step);
    }

    private static boolean isType(String type) {
        return TYPE_TEXT.equals(type) || TYPE_MODULES.equals(type) || TYPE_BUTTON.equals(type)
                || TYPE_TOGGLE.equals(type) || TYPE_CHECKBOX.equals(type) || TYPE_INPUT.equals(type)
                || TYPE_SLIDER.equals(type) || TYPE_RADIO.equals(type);
    }

    private static String string(JSONObject value, String key, String fallback) {
        Object raw = value.opt(key);
        return raw instanceof String ? (String) raw : fallback;
    }

    private static String oneOf(String value, String fallback, String... allowed) {
        for (String candidate : allowed) if (candidate.equals(value)) return value;
        return fallback;
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    static String normalizeIcon(String value) {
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
            } else break;
        }
        return out.length() == 0 ? "G" : out.toString();
    }

    static String normalizeTitle(String value) {
        if (value == null) return "";
        String text = value.replaceAll("[\\p{Cntrl}]", " ").trim().replaceAll("\\s+", " ");
        if (text.codePointCount(0, text.length()) <= 12) return text;
        return text.substring(0, text.offsetByCodePoints(0, 12));
    }

    private static String line(String value, int max, String fallback) {
        if (value == null) return fallback;
        String text = value.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        if (text.codePointCount(0, text.length()) > max)
            text = text.substring(0, text.offsetByCodePoints(0, max));
        return text.isEmpty() ? fallback : text;
    }

    private static String multiline(String value, int max) {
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
        if (text.codePointCount(0, text.length()) > max)
            text = text.substring(0, text.offsetByCodePoints(0, max)).trim();
        return text;
    }

    private static String key(String value, String fallback) {
        if (value == null) return fallback;
        String key = value.trim().replaceAll("[^A-Za-z0-9_]", "_");
        if (key.isEmpty()) key = fallback;
        if (key.startsWith("_")) key = "k" + key;
        else if (Character.isDigit(key.charAt(0))) key = "k_" + key;
        if (key.length() > 24) key = key.substring(0, 24);
        return key;
    }

    private static String uniqueKey(String value, String fallback, Set<String> used) {
        String candidate = value.isEmpty() ? fallback : value;
        int suffix = 2;
        while (!used.add(candidate)) {
            String tail = "_" + suffix++;
            candidate = (value.length() + tail.length() > 24
                    ? value.substring(0, 24 - tail.length()) : value) + tail;
        }
        return candidate;
    }

    private static String inputValue(String value, int max) {
        if (value == null) return "";
        String text = value.replaceAll("[\\r\\n\\t]+", " ").replaceAll("[\\p{Cntrl}]", " ").trim();
        if (text.codePointCount(0, text.length()) > max)
            text = text.substring(0, text.offsetByCodePoints(0, max));
        return text;
    }

    private static String choice(String value, String fallback) {
        if (value == null) return fallback;
        String text = value.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (text.codePointCount(0, text.length()) > 64)
            text = text.substring(0, text.offsetByCodePoints(0, 64));
        return text.isEmpty() ? fallback : text;
    }

    boolean leftAnchored() { return "topLeft".equals(anchor) || "bottomLeft".equals(anchor); }
    boolean topAnchored() { return "topLeft".equals(anchor) || "topRight".equals(anchor); }
    boolean hasImageIcon() { return !iconImage.isEmpty(); }

    int panelWidthDp() {
        if ("compact".equals(width)) return 276;
        if ("wide".equals(width)) return 360;
        return 312;
    }

    float fontScale() {
        if ("small".equals(fontSize)) return 0.90f;
        if ("large".equals(fontSize)) return 1.18f;
        return 1f;
    }

    int cardColor() { return color(palette, 0xFF121C2B, 0xFF10282B, 0xFF000000, 0xFFF8FAFC); }
    int accentColor() { return color(palette, 0xFFFFB454, 0xFF5EEAD4, 0xFFFFD400, 0xFF0B5FFF); }
    int onAccentColor() { return color(palette, 0xFF17212B, 0xFF10282B, 0xFF000000, 0xFFFFFFFF); }
    int textColor() { return color(palette, 0xFFE8F0FA, 0xFFE7FFFB, 0xFFFFFFFF, 0xFF0F172A); }
    int mutedColor() { return color(palette, 0xFF94A3B8, 0xFF9BC8C2, 0xFFE0E0E0, 0xFF475569); }
    int okColor() { return color(palette, 0xFF6EE7B7, 0xFF86EFAC, 0xFF5CFF9D, 0xFF047857); }
    int errorColor() { return color(palette, 0xFFF87171, 0xFFFB7185, 0xFFFF6B6B, 0xFFB91C1C); }
    int trackColor() { return color(palette, 0xFF3C4E63, 0xFF31575A, 0xFF555555, 0xFFC4D3E3); }

    private int color(String palette, int amber, int aurora, int contrast, int daylight) {
        if ("aurora".equals(palette)) return aurora;
        if ("contrast".equals(palette)) return contrast;
        if ("daylight".equals(palette)) return daylight;
        return amber;
    }

    int cardWithOpacity() {
        int alpha = Math.round(opacity * 255f / 100f);
        return (alpha << 24) | (cardColor() & 0x00FFFFFF);
    }

    /** A faint control fill blended over the panel card. */
    int controlFillColor() {
        int base = cardColor();
        int accent = accentColor();
        int r = (int) (((base >> 16) & 255) * 0.82f + ((accent >> 16) & 255) * 0.18f);
        int g = (int) (((base >> 8) & 255) * 0.82f + ((accent >> 8) & 255) * 0.18f);
        int b = (int) ((base & 255) * 0.82f + (accent & 255) * 0.18f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    boolean concise() { return "concise".equals(detail); }

    String logSummary() {
        return "palette=" + palette + " opacity=" + opacity + " icon=" + icon
                + " imageIcon=" + hasImageIcon() + " stateDot=" + stateDot + " width=" + width
                + " fontSize=" + fontSize + " anchor=" + anchor + " detail=" + detail
                + " summary=" + summary + " title=" + title + " pages=" + pages.size()
                + " controls=" + controlCount;
    }
}
