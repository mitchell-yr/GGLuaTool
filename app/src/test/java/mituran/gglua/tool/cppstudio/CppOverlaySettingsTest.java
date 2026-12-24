package mituran.gglua.tool.cppstudio;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class CppOverlaySettingsTest {
    private File temp() throws Exception {
        File folder = Files.createTempDirectory("cpp-overlay-test").toFile();
        folder.deleteOnExit();
        return folder;
    }

    @Test public void oldProjectUsesDefaultsAndPresetRoundTripsInProjectJson() throws Exception {
        File dir = temp();
        CppProject project = CppProject.open(dir);
        CppOverlaySettings defaults = project.overlay.normalized();
        assertEquals("amber", defaults.palette);
        assertEquals(100, defaults.opacity);
        assertEquals("G", defaults.icon);
        assertTrue(defaults.stateDot);
        assertEquals("standard", defaults.width);
        assertEquals("standard", defaults.fontSize);
        assertEquals("topLeft", defaults.anchor);
        assertEquals("standard", defaults.detail);
        assertTrue(defaults.summary);
        assertEquals("", defaults.title);

        CppOverlaySettings chosen = new CppOverlaySettings();
        chosen.palette = CppOverlaySettings.AURORA;
        chosen.opacity = 88;
        chosen.icon = "调";
        chosen.stateDot = false;
        chosen.width = CppOverlaySettings.COMPACT;
        chosen.fontSize = CppOverlaySettings.LARGE;
        chosen.anchor = CppOverlaySettings.BOTTOM_RIGHT;
        chosen.title = "内存调试";
        chosen.detail = CppOverlaySettings.DETAIL_CONCISE;
        chosen.summary = false;
        project.overlay = chosen;
        project.save();

        JSONObject raw = new JSONObject(CppProject.readText(new File(dir, CppProject.CONFIG)));
        JSONObject saved = raw.getJSONObject("overlay");
        assertEquals("aurora", saved.getString("palette"));
        assertEquals(88, saved.getInt("opacity"));
        assertEquals("调", saved.getString("icon"));
        assertEquals("bottomRight", saved.getString("anchor"));

        CppProject reopened = CppProject.open(dir);
        CppOverlaySettings loaded = reopened.overlay;
        assertEquals(CppOverlaySettings.AURORA, loaded.palette);
        assertEquals(88, loaded.opacity);
        assertEquals("调", loaded.icon);
        assertFalse(loaded.stateDot);
        assertEquals(CppOverlaySettings.COMPACT, loaded.width);
        assertEquals(CppOverlaySettings.LARGE, loaded.fontSize);
        assertEquals(CppOverlaySettings.BOTTOM_RIGHT, loaded.anchor);
        assertEquals("内存调试", loaded.title);
        assertEquals(CppOverlaySettings.DETAIL_CONCISE, loaded.detail);
        assertFalse(loaded.summary);

        // A pre-feature cpp_project.json has no overlay object and still opens.
        raw.remove("overlay");
        CppProject.writeText(new File(dir, CppProject.CONFIG), raw.toString(2));
        CppProject legacy = CppProject.open(dir);
        assertEquals("amber", legacy.overlay.palette);
        assertEquals(100, legacy.overlay.opacity);
        assertEquals("G", legacy.overlay.icon);
    }

    @Test public void normalizesEveryFieldIndependently() throws Exception {
        CppOverlaySettings bad = new CppOverlaySettings();
        bad.palette = "neon";
        bad.opacity = 1;
        bad.icon = "  \n ";
        bad.width = "huge";
        bad.fontSize = "giant";
        bad.anchor = "center";
        bad.title = "  第一行\n第二行 " + "12345678901234567890";
        bad.detail = "everything";
        CppOverlaySettings clean = bad.normalized();
        assertEquals(CppOverlaySettings.AMBER, clean.palette);
        assertEquals(CppOverlaySettings.MIN_OPACITY, clean.opacity);
        assertEquals("G", clean.icon);
        assertEquals(CppOverlaySettings.STANDARD, clean.width);
        assertEquals(CppOverlaySettings.STANDARD, clean.fontSize);
        assertEquals(CppOverlaySettings.TOP_LEFT, clean.anchor);
        assertEquals(CppOverlaySettings.DETAIL_STANDARD, clean.detail);
        assertFalse(clean.title.contains("\n"));
        assertFalse(clean.title.contains("\r"));
        assertTrue(clean.title.codePointCount(0, clean.title.length()) <= CppOverlaySettings.MAX_TITLE);

        bad.opacity = 999;
        assertEquals(100, bad.normalized().opacity);
        bad.opacity = 86;
        assertEquals(86, bad.normalized().opacity);
    }

    @Test public void iconFitsOneWideGlyphOrTwoAsciiCharacters() {
        assertEquals("血", CppOverlaySettings.normalizeIcon("血"));
        assertEquals("血", CppOverlaySettings.normalizeIcon("血金"));
        assertEquals("AB", CppOverlaySettings.normalizeIcon("A B"));
        assertEquals("A", CppOverlaySettings.normalizeIcon("A血"));
        assertEquals("G", CppOverlaySettings.normalizeIcon(null));
        assertEquals("AB", CppOverlaySettings.normalizeIcon("A\nB"));
    }

    @Test public void jsonFallbackAndInjectedTitleAreStable() throws Exception {
        JSONObject damaged = new JSONObject("{\"palette\":3,\"opacity\":\"96\",\"icon\":12,"
                + "\"stateDot\":\"no\",\"width\":false,\"fontSize\":[],\"anchor\":{},\"title\":0,"
                + "\"detail\":8,\"summary\":\"yes\"}");
        CppOverlaySettings safe = CppOverlaySettings.fromJson(damaged);
        assertEquals("amber", safe.palette);
        assertEquals(100, safe.opacity);
        assertEquals("G", safe.icon);
        assertTrue(safe.stateDot);
        assertEquals("standard", safe.width);
        assertEquals("topLeft", safe.anchor);
        assertEquals("", safe.title);
        assertTrue(safe.summary);

        CppOverlaySettings settings = new CppOverlaySettings();
        assertEquals("MyProject", settings.resolvedTitle("MyProject"));
        assertEquals("MyProject", settings.toInjectedJson("  MyProject  ").getString("title"));
        // The project preset stays blank so a later rename is reflected naturally.
        assertEquals("", settings.toJson().getString("title"));
        settings.title = "  自定义\n标题  ";
        assertEquals("自定义 标题", settings.resolvedTitle("MyProject"));
        assertEquals("自定义 标题", settings.toInjectedJson("MyProject").getString("title"));
        assertEquals("GGTool 调试窗", new CppOverlaySettings().resolvedTitle("  "));

        CppOverlaySettings copy = settings.copy();
        copy.title = "changed";
        assertEquals("自定义 标题", settings.normalized().title);
        assertEquals("changed", copy.title);
    }

    @Test public void summaryAndLayoutLabelsDescribeTheChosenPreset() {
        CppOverlaySettings settings = new CppOverlaySettings();
        assertEquals("琥珀工程 · 标准 · 左上", settings.shortSummary());
        settings.palette = CppOverlaySettings.DAYLIGHT;
        settings.width = CppOverlaySettings.WIDE;
        settings.anchor = CppOverlaySettings.BOTTOM_RIGHT;
        settings.fontSize = CppOverlaySettings.LARGE;
        assertEquals("晴空浅色 · 宽屏 · 右下", settings.shortSummary());
        assertEquals(360, settings.panelWidthDp());
        assertEquals(1.18f, settings.fontScale(), 0.0001f);
        assertEquals("大号", CppOverlaySettings.fontLabel(settings.fontSize));
        assertEquals("简洁", CppOverlaySettings.detailLabel(CppOverlaySettings.DETAIL_CONCISE));
        settings.width = CppOverlaySettings.COMPACT;
        assertEquals(276, settings.panelWidthDp());
    }
}
