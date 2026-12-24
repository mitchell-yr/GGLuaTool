package mituran.gglua.tool.cppstudio;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** Version 2 overlay design: pages, typed controls, images and protocol keys. */
public class CppOverlayDesignTest {
    private static CppOverlaySettings.Widget widget(String type, String id) {
        return CppOverlaySettings.newWidget(type, id);
    }

    private static CppOverlaySettings rich() {
        CppOverlaySettings s = new CppOverlaySettings();
        s.palette = CppOverlaySettings.AURORA;
        s.opacity = 91;
        s.icon = "M";
        s.iconImage = "aGVsbG8="; // valid base64 shape; runtime BitmapFactory is device-tested
        s.anchor = CppOverlaySettings.BOTTOM_RIGHT;
        CppOverlaySettings.Page home = s.pages.get(0);
        home.id = "home";
        home.title = "调试台";
        home.widgets.add(widget(CppOverlaySettings.TYPE_TEXT, "intro"));
        home.widgets.get(1).text = "说明\n第二行";
        home.widgets.get(1).style = CppOverlaySettings.STYLE_CAPTION;
        home.widgets.add(widget(CppOverlaySettings.TYPE_BUTTON, "apply"));
        home.widgets.get(2).label = "立即执行";
        home.widgets.get(2).eventName = "apply";
        CppOverlaySettings.Page more = new CppOverlaySettings.Page();
        more.id = "tuning";
        more.title = "调参";
        more.widgets.add(widget(CppOverlaySettings.TYPE_TOGGLE, "arm"));
        more.widgets.add(widget(CppOverlaySettings.TYPE_CHECKBOX, "verbose"));
        CppOverlaySettings.Widget input = widget(CppOverlaySettings.TYPE_INPUT, "title");
        input.label = "目标文本";
        input.hint = "输入文字";
        input.inputType = CppOverlaySettings.INPUT_TEXT;
        input.value = "中文 & \"quotes\"";
        more.widgets.add(input);
        CppOverlaySettings.Widget slider = widget(CppOverlaySettings.TYPE_SLIDER, "speed");
        slider.min = -10; slider.max = 90; slider.step = 5; slider.unit = "ms"; slider.value = "42";
        more.widgets.add(slider);
        CppOverlaySettings.Widget radio = widget(CppOverlaySettings.TYPE_RADIO, "mode");
        radio.options = new ArrayList<>(Arrays.asList(
                new CppOverlaySettings.Option("快速", "fast"),
                new CppOverlaySettings.Option("稳定", "stable")));
        radio.value = "stable";
        more.widgets.add(radio);
        s.pages.add(more);
        s.title = "界面验收";
        return s;
    }

    @Test public void defaultIsOneModulePageAndRichDesignRoundTrips() throws Exception {
        CppOverlaySettings defaults = new CppOverlaySettings().normalized();
        assertEquals(1, defaults.pages.size());
        assertEquals("page_main", defaults.pages.get(0).id);
        assertEquals(1, defaults.pages.get(0).widgets.size());
        assertEquals(CppOverlaySettings.TYPE_MODULES, defaults.pages.get(0).widgets.get(0).type);
        assertEquals(0, defaults.controlCount());

        CppOverlaySettings source = rich().normalized();
        JSONObject json = source.toJson();
        assertEquals(2, json.getInt("version"));
        assertEquals(2, json.getJSONArray("pages").length());
        assertEquals("aGVsbG8=", json.getString("iconImage"));
        CppOverlaySettings loaded = CppOverlaySettings.fromJson(new JSONObject(json.toString()));
        assertEquals(json.toString(), loaded.toJson().toString());
        assertEquals(2, loaded.pages.size());
        assertEquals("调试台", loaded.pages.get(0).title);
        assertEquals(CppOverlaySettings.TYPE_BUTTON, loaded.pages.get(0).widgets.get(2).type);
        assertEquals("apply", loaded.pages.get(0).widgets.get(2).eventName);
        assertEquals(CppOverlaySettings.TYPE_CHECKBOX, loaded.pages.get(1).widgets.get(1).type);
        assertEquals("中文 & \"quotes\"", loaded.pages.get(1).widgets.get(2).value);
        assertEquals(40, CppOverlaySettings.sliderValue(loaded.pages.get(1).widgets.get(3),
                loaded.pages.get(1).widgets.get(3).value));
        assertEquals("ms", loaded.pages.get(1).widgets.get(3).unit);
        assertEquals("stable", loaded.pages.get(1).widgets.get(4).value);
        assertEquals(6, loaded.controlCount());
        assertTrue(loaded.workbenchSummary(3).contains("2 页"));
        assertTrue(loaded.workbenchSummary(3).contains("6 个交互控件"));
        assertTrue(loaded.workbenchSummary(3).contains("3 个模块"));
        assertTrue(loaded.workbenchSummary(3).contains("\n"));

        CppOverlaySettings copy = loaded.copy();
        copy.pages.get(0).widgets.get(2).eventName = "changed";
        assertEquals("apply", loaded.pages.get(0).widgets.get(2).eventName);
    }

    @Test public void invalidControlFieldsAreNormalizedWithoutBreakingOtherPages() {
        CppOverlaySettings s = new CppOverlaySettings();
        CppOverlaySettings.Widget bad = new CppOverlaySettings.Widget();
        bad.type = "video";
        bad.id = "9 bad key that is much longer than twenty four";
        bad.text = "第一行\r\n\r\n\r\n第二行\u0007\t结束";
        bad.style = "huge";
        CppOverlaySettings.Widget slider = widget(CppOverlaySettings.TYPE_SLIDER, "slider");
        slider.min = 50; slider.max = 10; slider.step = 0; slider.value = "not-a-number"; slider.unit = "a unit way too long";
        CppOverlaySettings.Widget radio = widget(CppOverlaySettings.TYPE_RADIO, "mode");
        radio.options = new ArrayList<>(Arrays.asList(
                new CppOverlaySettings.Option("A", "same"), new CppOverlaySettings.Option("", "same"),
                new CppOverlaySettings.Option("B", "other")));
        radio.value = "missing";
        CppOverlaySettings.Widget input = widget(CppOverlaySettings.TYPE_INPUT, "text");
        input.inputType = "video"; input.value = "a\nb\tc";
        s.pages.get(0).widgets.add(bad);
        s.pages.get(0).widgets.add(slider);
        s.pages.get(0).widgets.add(radio);
        s.pages.get(0).widgets.add(input);

        CppOverlaySettings clean = s.normalized();
        List<CppOverlaySettings.Widget> list = clean.pages.get(0).widgets;
        assertEquals(CppOverlaySettings.TYPE_TEXT, list.get(1).type);
        assertTrue(list.get(1).id.matches("[A-Za-z_][A-Za-z0-9_]{0,23}"));
        assertEquals(CppOverlaySettings.STYLE_BODY, list.get(1).style);
        assertTrue(list.get(1).text.contains("\n"));
        assertFalse(list.get(1).text.contains("\r"));
        assertEquals("第一行\n\n第二行 结束", list.get(1).text);
        assertEquals(0, list.get(2).min); assertEquals(100, list.get(2).max);
        assertEquals(1, list.get(2).step); assertEquals("0", list.get(2).value);
        assertTrue(list.get(2).unit.length() <= 8);
        assertEquals("same", list.get(3).options.get(0).value);
        assertNotEquals("same", list.get(3).options.get(1).value);
        assertEquals("same", list.get(3).value);
        assertEquals(CppOverlaySettings.INPUT_TEXT, list.get(4).inputType);
        assertEquals("a b c", list.get(4).value);
    }

    @Test public void idsStayUniqueAndOnlyOneModulesWidgetSurvives() {
        CppOverlaySettings s = new CppOverlaySettings();
        CppOverlaySettings.Page second = new CppOverlaySettings.Page();
        second.id = "page_main"; second.title = "  很长\n页面标题 with enough characters  ";
        for (int i = 0; i < 3; i++) second.widgets.add(widget(CppOverlaySettings.TYPE_MODULES, "modules"));
        for (int i = 0; i < 3; i++) second.widgets.add(widget(CppOverlaySettings.TYPE_TOGGLE, "arm"));
        s.pages.add(second);
        CppOverlaySettings clean = s.normalized();
        assertEquals(2, clean.pages.size());
        assertNotEquals(clean.pages.get(0).id, clean.pages.get(1).id);
        int modules = 0, arms = 0;
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (CppOverlaySettings.Page page : clean.pages) {
            assertFalse(page.title.contains("\n"));
            assertTrue(page.title.codePointCount(0, page.title.length()) <= 16);
            for (CppOverlaySettings.Widget w : page.widgets) {
                assertTrue("duplicate " + w.id, ids.add(w.id));
                if (CppOverlaySettings.TYPE_MODULES.equals(w.type)) modules++;
                if (w.id.startsWith("arm")) arms++;
            }
        }
        assertEquals(1, modules);
        assertEquals(3, arms);
        assertEquals("k_9_speed_x", CppOverlaySettings.normalizeKey("9 speed-x", "fallback"));
        assertEquals("k__a", CppOverlaySettings.normalizeKey("__a", "fallback"));
    }

    @Test public void limitsProtectInjectionConfigSize() {
        CppOverlaySettings s = new CppOverlaySettings();
        for (int p = 0; p < 12; p++) {
            CppOverlaySettings.Page page = new CppOverlaySettings.Page();
            page.id = "p" + p; page.title = "P" + p;
            for (int w = 0; w < 30; w++) page.widgets.add(widget(CppOverlaySettings.TYPE_TOGGLE, "w" + w));
            s.pages.add(page);
        }
        CppOverlaySettings.Widget text = widget(CppOverlaySettings.TYPE_TEXT, "long");
        text.text = "字".repeat(900);
        s.pages.get(0).widgets.add(0, text);
        CppOverlaySettings clean = s.normalized();
        assertEquals(CppOverlaySettings.MAX_PAGES, clean.pages.size());
        for (CppOverlaySettings.Page p : clean.pages) assertTrue(p.widgets.size() <= CppOverlaySettings.MAX_WIDGETS);
        CppOverlaySettings.Widget longText = clean.pages.get(0).widgets.get(0);
        assertEquals(CppOverlaySettings.TYPE_TEXT, longText.type);
        assertEquals(600, longText.text.codePointCount(0, longText.text.length()));
        assertFalse(clean.hasImageIcon());
        assertEquals("", CppOverlaySettings.normalizeIconImage("not base64!!"));
        assertEquals("", CppOverlaySettings.normalizeIconImage("abc"));
    }

    @Test public void sliderIsClampedStepAlignedAndHandlesNegativeRanges() {
        CppOverlaySettings.Widget w = widget(CppOverlaySettings.TYPE_SLIDER, "level");
        w.min = -10; w.max = 10; w.step = 3;
        assertEquals(-10, CppOverlaySettings.sliderValue(w, "-999"));
        assertEquals(-10, CppOverlaySettings.sliderValue(w, "-9"));
        assertEquals(-4, CppOverlaySettings.sliderValue(w, "-3"));
        assertEquals(2, CppOverlaySettings.sliderValue(w, "1"));
        assertEquals(8, CppOverlaySettings.sliderValue(w, "8.4"));
        assertEquals(8, CppOverlaySettings.sliderValue(w, "999"));
        assertEquals(-10, CppOverlaySettings.sliderValue(w, "NaN"));
    }

    @Test public void oldV1JsonMigratesToDefaultPageWithoutLosingAppearance() throws Exception {
        JSONObject v1 = new JSONObject("{\"version\":1,\"palette\":\"daylight\",\"opacity\":88,"
                + "\"icon\":\"Z\",\"stateDot\":false,\"width\":\"wide\",\"fontSize\":\"large\","
                + "\"anchor\":\"bottomLeft\",\"title\":\"旧方案\",\"detail\":\"concise\",\"summary\":false}");
        CppOverlaySettings loaded = CppOverlaySettings.fromJson(v1);
        assertEquals(CppOverlaySettings.DAYLIGHT, loaded.palette);
        assertEquals("Z", loaded.icon);
        assertEquals(false, loaded.stateDot);
        assertEquals(CppOverlaySettings.BOTTOM_LEFT, loaded.anchor);
        assertEquals(1, loaded.pages.size());
        assertEquals(CppOverlaySettings.TYPE_MODULES, loaded.pages.get(0).widgets.get(0).type);
    }
}
