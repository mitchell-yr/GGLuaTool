package mituran.gglua.tool.cppstudio;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;
import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;
import static mituran.gglua.tool.cppstudio.CppControlRecipe.*;
import static mituran.gglua.tool.cppstudio.CppOverlaySettings.*;

public class CppValueSearchRecipeTest {
    private final CppValueSearchRecipe.Params p = new CppValueSearchRecipe.Params();

    @Test public void defaultsMatchStandaloneGoldenWithMandatoryProtections() throws Exception {
        Path root = Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
        String actual = CppValueSearchRecipe.generate(p);
        byte[] golden = Files.readAllBytes(root.resolve("samples/cpp-authoring/recipe/value_search.cpp"));
        assertEquals(new String(golden, java.nio.charset.StandardCharsets.UTF_8).replace("\r\n", "\n"), actual);
        assertTrue(actual.contains("gg::findUniqueU32AtOffsets("));
        assertTrue(actual.contains("searchResult.target.patch(recipe::kSearchValue, recipe::kNewValue)"));
        assertFalse(actual.contains("writeVerified("));
        assertTrue(actual.contains("kNeighbors = {};"));
        assertEquals(actual, CppValueSearchRecipe.generate(p));
    }

    @Test public void neighborsAndLibraryAreParsedWithoutSourceInterpolation() throws Exception {
        p.value = "0xFFFFFFFF";
        p.newValue = "0";
        p.limit = "0x1000";
        p.neighbors = "1=555，2=0x4F; -3=4； 4=5, 8=6";
        p.library = "lib\"x.so";
        String code = CppValueSearchRecipe.generate(p);
        assertTrue(code.contains("kSearchValue = 4294967295u"));
        assertTrue(code.contains("kNeighbors = {{1, 555u}, {2, 79u}, {-3, 4u}, {4, 5u}, {8, 6u}}"));
        assertTrue(code.contains("kLimit = 4096;"));
        assertTrue(code.contains("lib\\\"x.so"));
    }

    @Test public void invalidValuesPointAtTheirOwnField() {
        for (String invalid : new String[]{"-1", "0x100000000", "1.5", "", "12u", "1); bad();" }) {
            p.value = invalid;
            fails(CppValueSearchRecipe.FIELD_SEARCH);
            p.value = "0";
            p.newValue = invalid;
            fails(FIELD_NEW_VALUE);
            p.newValue = "1";
        }
        for (String invalid : new String[]{"1=555,", "1=1,,2=2", "0=1", "1=0x", "1=0x100000000",
                "1=1,1=2", "4097=2", "1,".repeat(16) + "2=3"}) {
            p.neighbors = invalid;
            fails(CppValueSearchRecipe.FIELD_NEIGHBORS);
        }
        p.neighbors = "";
        for (String invalid : new String[]{"0","1","4097","-5",""}) {
            p.limit = invalid;
            fails(CppValueSearchRecipe.FIELD_LIMIT);
        }
        p.library = " ";
        fails(FIELD_LIBRARY);
        p.name = "";
        fails(FIELD_NAME);
    }

    @Test public void familiarLabelsRetainCppWidthAndSemantics() throws Exception {
        assertEquals("Dword · 4 字节整数", Type.U32.label);
        assertEquals("Qword · 8 字节整数", Type.U64.label);
        Params base = new Params();
        base.newValue = "4294967296";
        assertThrows(ValidationException.class, () -> generate(base));
        base.type = Type.U64;
        assertTrue(generate(base).contains("gg::u64 kNewValue = 0x100000000ULL"));
    }

    @Test public void canUseAnEventGuardSafetySwitchAndBoundedControlValue() throws Exception {
        CppOverlaySettings overlay = new CppOverlaySettings();
        Page page = new Page();
        page.id = "main";
        page.title = "主页";
        Widget trigger = CppOverlaySettings.newWidget(TYPE_BUTTON, "apply");
        trigger.eventName = "searchNow";
        Widget arm = CppOverlaySettings.newWidget(TYPE_TOGGLE, "arm");
        arm.value = "false";
        Widget speed = CppOverlaySettings.newWidget(TYPE_SLIDER, "newValue");
        speed.min = 0;
        speed.max = 100;
        speed.value = "55";
        page.widgets.add(trigger);
        page.widgets.add(arm);
        page.widgets.add(speed);
        overlay.pages.clear();
        overlay.pages.add(page);
        Draft draft = new Draft(false);
        draft.values.put(TIMING, EVENT);
        draft.values.put(TRIGGER, "apply");
        draft.values.put(ARM, "arm");
        draft.values.put(NUMBER, "newValue");
        draft.values.put(LOW, "0");
        draft.values.put(HIGH, "100");
        Plan plan = resolve(draft, overlay, null, false, true);
        String source = CppValueSearchRecipe.generate(p, plan);
        assertTrue(source.contains("ctx.on(recipe::kTrigger, recipe::kEvent)"));
        assertTrue(source.contains("ctx.boolean(recipe::kArm, false)"));
        assertTrue(source.contains("ctx.requireInt(recipe::kNumber, recipe::kMin, recipe::kMax)"));
        assertTrue(source.contains("searchResult.target.patch(recipe::kSearchValue, static_cast<gg::u32>(selected))"));
        assertFalse(source.contains("constexpr gg::u32 kNewValue"));
        assertTrue(source.contains("constexpr gg::u32 kSearchValue = 1121u"));
        Path root = Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
        String golden = new String(Files.readAllBytes(
                root.resolve("samples/cpp-authoring/recipe/value_search_event.cpp")),
                java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(golden.replace("\r\n", "\n"), source);
    }

    @Test public void searchRejectsNegativeDynamicValuesAndPeriodicExecution() throws Exception {
        CppOverlaySettings overlay = new CppOverlaySettings();
        Page page = new Page();
        page.id = "main";
        Widget trigger = CppOverlaySettings.newWidget(TYPE_BUTTON, "apply");
        Widget arm = CppOverlaySettings.newWidget(TYPE_CHECKBOX, "arm");
        arm.value = "false";
        Widget input = CppOverlaySettings.newWidget(TYPE_INPUT, "newValue");
        input.inputType = INPUT_NUMBER;
        page.widgets.add(trigger);
        page.widgets.add(arm);
        page.widgets.add(input);
        overlay.pages.clear();
        overlay.pages.add(page);
        Draft draft = new Draft(false);
        draft.values.put(TIMING, EVENT);
        draft.values.put(TRIGGER, "apply");
        draft.values.put(ARM, "arm");
        draft.values.put(NUMBER, "newValue");
        draft.values.put(LOW, "-1");
        draft.values.put(HIGH, "100");
        Plan negative = resolve(draft, overlay, null, false, true);
        assertEquals(LOW, assertThrows(ValidationException.class,
                () -> CppValueSearchRecipe.generate(p, negative)).field);
        draft.values.put(LOW, "0");
        draft.values.put(TIMING, "500");
        Plan periodic = resolve(draft, overlay, null, false, true);
        assertEquals(TIMING, assertThrows(ValidationException.class,
                () -> CppValueSearchRecipe.generate(p, periodic)).field);
    }

    private void fails(String field) {
        ValidationException error = assertThrows(ValidationException.class, () -> CppValueSearchRecipe.generate(p));
        assertEquals(field, error.field);
    }
}
