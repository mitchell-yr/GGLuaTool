package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

public class CppUiConsistencyTest {
    @Test public void reportsMissingIdsTypeMismatchAndWrongTarget() {
        CppOverlaySettings settings = new CppOverlaySettings().normalized();
        CppOverlaySettings.Page page = new CppOverlaySettings.Page(); page.id = "p";
        CppOverlaySettings.Widget text = new CppOverlaySettings.Widget();
        text.id = "note"; text.type = CppOverlaySettings.TYPE_INPUT;
        text.inputType = CppOverlaySettings.INPUT_TEXT;
        CppOverlaySettings.Widget slider = new CppOverlaySettings.Widget();
        slider.id = "speed"; slider.type = CppOverlaySettings.TYPE_SLIDER;
        slider.eventName = "change_speed"; slider.target = "m_11111111";
        page.widgets.add(text); page.widgets.add(slider); settings.pages.clear(); settings.pages.add(page);
        String source = "ui.integer(\"note\", 0); ui.text(\"deleted\", \"\"); "
                + "ui.triggered(\"missing_event\"); ui.integer(\"speed\", 0);";
        java.util.List<CppUiConsistency.Issue> issues = CppUiConsistency.check(source, settings, "m_22222222");
        assertEquals(4, issues.size());
        assertTrue(issues.get(0).message.contains("不是数字输入类型"));
        assertTrue(issues.get(1).message.contains("deleted"));
        assertTrue(issues.get(2).message.contains("missing_event"));
        assertTrue(issues.get(3).message.contains("目标不是当前模块"));
    }

    @Test public void renameOrDeleteImpactCanBeListedAcrossModules() throws Exception {
        File folder = Files.createTempDirectory("cpp-ui-impact").toFile();
        CppProject project = CppProject.open(folder);
        CppProject.Module module = project.modules.get(0);
        CppProject.writeText(project.source(module),
                "ui.integer(\"speed\", 0); if (ui.triggered(\"change_speed\")) {}\n");
        assertEquals(1, CppUiConsistency.affectedModules(project, "speed", "change_speed").size());
        assertTrue(CppUiConsistency.affectedModules(project, "renamed", "change_speed").get(0)
                .contains(module.name));
        assertTrue(CppUiConsistency.affectedModules(project, "speed", "other_event").get(0)
                .contains(module.name));
        assertTrue(CppUiConsistency.affectedModules(project, "unused", "unused_event").isEmpty());
    }
}
