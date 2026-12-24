package mituran.gglua.tool.cppstudio;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;
import static mituran.gglua.tool.cppstudio.CppControlRecipe.*;
import static mituran.gglua.tool.cppstudio.CppOverlaySettings.*;
import static org.junit.Assert.*;

public class CppControlRecipeTest {
    private final CppOverlaySettings overlay = overlay();

    private static CppOverlaySettings overlay() {
        CppOverlaySettings settings = new CppOverlaySettings();
        CppOverlaySettings.Page page = new CppOverlaySettings.Page();
        page.id = "main";
        page.title = "主页";
        CppOverlaySettings.Widget run = CppOverlaySettings.newWidget(TYPE_BUTTON, "apply");
        run.eventName = "customRun";
        CppOverlaySettings.Widget arm = CppOverlaySettings.newWidget(TYPE_TOGGLE, "arm");
        arm.value = "false";
        CppOverlaySettings.Widget speed = CppOverlaySettings.newWidget(TYPE_SLIDER, "speed");
        speed.min = 5;
        speed.max = 95;
        speed.value = "50";
        page.widgets.add(run);
        page.widgets.add(arm);
        page.widgets.add(speed);
        settings.pages.clear();
        settings.pages.add(page);
        return settings;
    }

    private Draft event(boolean standalone) {
        Draft d = new Draft(standalone);
        d.values.put(TIMING, EVENT);
        d.values.put(TRIGGER, "apply");
        d.values.put(ARM, "arm");
        return d;
    }

    @Test public void customTriggerAndDefaultClosedSafetyAreExplicit() throws Exception {
        Draft d = event(false);
        Plan plan = resolve(d, overlay, null, false, false);
        String source = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params(), plan);
        assertTrue(source.contains("ctx.on(recipe::kTrigger, recipe::kEvent)"));
        assertTrue(source.contains("kEvent = \"customRun\""));
        assertTrue(source.contains("ctx.boolean(recipe::kArm, false)"));
        assertFalse(source.contains("isTick()"));
        CppOverlaySettings.Widget arm = find(overlay, "arm");
        arm.value = "true";
        ValidationException enabled = assertThrows(ValidationException.class,
                () -> resolve(d, overlay, null, false, false));
        assertEquals(ARM, enabled.field);
        assertTrue(enabled.getMessage().contains("初始值必须为关"));
    }

    @Test public void buttonCannotAlsoBeSafetySwitchAndReservedTargetIsRejected() {
        Draft d = event(false);
        d.values.put(ARM, "apply");
        assertEquals(ARM, assertThrows(ValidationException.class,
                () -> resolve(d, overlay, null, false, false)).field);
        d.values.put(ARM, "arm");
        find(overlay, "apply").target = "another-module";
        assertEquals(TRIGGER, assertThrows(ValidationException.class,
                () -> resolve(d, overlay, null, false, false)).field);
    }

    @Test public void dynamicIntegerMustFitConfiguredAndSliderRanges() throws Exception {
        Draft d = event(true);
        d.values.put(NUMBER, "speed");
        d.values.put(LOW, "5");
        d.values.put(HIGH, "95");
        d.values.put(LOW, "10");
        d.values.put(HIGH, "90");
        String generated = generate("安全回显", resolve(d, overlay, null, true, true));
        assertTrue(generated.contains("ctx.requireInt(recipe::kNumber, recipe::kMin, recipe::kMax)"));
        assertTrue(generated.contains("kMin = 10, kMax = 90"));
        assertFalse(generated.contains("writeVerified"));
        assertEquals(LOW, assertThrows(ValidationException.class, () -> {
            d.values.put(LOW, "4");
            resolve(d, overlay, null, true, true);
        }).field);
        d.values.put(LOW, "-2147483648");
        assertEquals(LOW, assertThrows(ValidationException.class,
                () -> resolve(d, overlay, null, true, true)).field);
        d.values.put(LOW, "10");
        d.values.put(HIGH, "2147483648");
        assertEquals(HIGH, assertThrows(ValidationException.class,
                () -> resolve(d, overlay, null, true, true)).field);
        d.values.put(HIGH, "90");
        d.values.put(NUMBER, "arm");
        assertEquals(NUMBER, assertThrows(ValidationException.class,
                () -> resolve(d, overlay, null, true, true)).field);
    }

    @Test public void tickAndOneShotNeverTreatAButtonAsTheirAction() throws Exception {
        Draft d = event(false);
        d.values.put(TIMING, "1000");
        Plan tick = resolve(d, overlay, null, false, false);
        String source = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params(), tick);
        assertTrue(source.contains("if (!ctx.isTick()) return gg::ok(recipe::kIdle)"));
        assertFalse(source.contains("ctx.on("));
        assertEquals(1000, tick.intervalMs);
        d.values.put(TIMING, ONCE);
        assertEquals(0, resolve(d, overlay, null, false, false).intervalMs);
    }

    @Test public void periodicDraftCannotOverwrite() {
        Draft d = event(false);
        d.values.put(TIMING, "500");
        assertEquals(TIMING, assertThrows(ValidationException.class,
                () -> resolve(d, overlay, "existing", false, false)).field);
    }

    @Test public void periodicFixedWritesAreIdempotentButStillRejectDrift() throws Exception {
        Draft d = new Draft(false);
        d.values.put(TIMING, "1000");
        d.values.put(ARM, "arm");
        Plan plan = resolve(d, overlay, null, false, false);
        String base = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params(), plan);
        assertEquals(golden("base_offset_periodic.cpp"), base);
        assertTrue(base.contains("if (!ctx.isTick())"));
        assertTrue(base.contains("GG_TRY(current, target.read());"));
        assertTrue(base.contains("if (current == recipe::kNewValue) return gg::ok(\"already \" + std::to_string(current));"));
        assertTrue(base.contains("target.patch(recipe::kExpectedOldValue, recipe::kNewValue)"));
        assertTrue(base.contains("kExpectedOldValue = 0x378u"));
        for (CppAddressRecipe recipe : new CppAddressRecipe[]{new CppAddressRecipe(false), new CppAddressRecipe(true)}) {
            recipe.write = true;
            String code = recipe.generate(plan);
            assertTrue(code.contains("if (!ctx.isTick())"));
            assertTrue(code.contains("GG_TRY(current, target.read());"));
            assertTrue(code.contains("if (current == recipe::kNewValue) return gg::ok(\"already \" + std::to_string(current));"));
            assertTrue(code.contains("target.patch(recipe::kExpectedOldValue, recipe::kNewValue)"));
            assertTrue(code.contains("constexpr gg::u32 kExpectedOldValue ="));
        }
        d.values.put(TIMING, ONCE);
        Plan once = resolve(d, overlay, null, false, false);
        assertFalse(CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params(), once).contains("already "));
        CppAddressRecipe symbol = new CppAddressRecipe(false);
        symbol.write = true;
        assertFalse(symbol.generate(once).contains("already "));
    }

    @Test public void dynamicControlValueUsesVerifiedWriteNotFixedOldValueGuard() throws Exception {
        Draft d = new Draft(false);
        d.values.put(TIMING, "1000");
        d.values.put(ARM, "arm");
        d.values.put(NUMBER, "speed");
        d.values.put(LOW, "5");
        d.values.put(HIGH, "95");
        Plan dynamic = resolve(d, overlay, null, false, true);
        assertTrue(dynamic.fromControl && dynamic.intervalMs == 1000);
        for (String code : new String[]{CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params(), dynamic)}) {
            assertFalse(code.contains("kExpectedOldValue"));
            assertFalse(code.contains("target.patch"));
            assertTrue(code.contains("target.writeVerified(static_cast<gg::u32>(selected))"));
        }
        for (CppAddressRecipe recipe : new CppAddressRecipe[]{new CppAddressRecipe(false), new CppAddressRecipe(true)}) {
            recipe.write = true;
            String code = recipe.generate(dynamic);
            assertFalse(code.contains("kExpectedOldValue"));
            assertFalse(code.contains("target.patch"));
            assertTrue(code.contains("target.writeVerified(static_cast<gg::u32>(selected))"));
        }
    }

    @Test public void generatedControlSourcesAreDeterministic() throws Exception {
        Draft d = event(true);
        d.values.put(NUMBER, "speed");
        d.values.put(LOW, "5");
        d.values.put(HIGH, "95");
        Plan p = resolve(d, overlay, null, true, true);
        String first = generate("控制回显", p);
        assertEquals(first, generate("控制回显", p));
        assertTrue(first.contains("ctx.on(recipe::kTrigger, recipe::kEvent)"));
        assertTrue(first.contains("return gg::ok(std::string(recipe::kDone)"));
    }

    @Test public void standaloneControlGoldensStayInSyncWithGenerator() throws Exception {
        Draft eventDraft = new Draft(true);
        eventDraft.values.put(TIMING, EVENT);
        eventDraft.values.put(TRIGGER, "apply");
        eventDraft.values.put(ARM, "arm");
        eventDraft.values.put(NUMBER, "speed");
        eventDraft.values.put(LOW, "10");
        eventDraft.values.put(HIGH, "90");
        Plan eventPlan = resolve(eventDraft, overlay, null, true, true);
        assertEquals(golden("control_event.cpp"), generate("control_event", eventPlan));

        Draft periodicDraft = new Draft(true);
        periodicDraft.values.put(TIMING, "1000");
        periodicDraft.values.put(ARM, "arm");
        periodicDraft.values.put(IDLE, "等待周期调用");
        periodicDraft.values.put(REFUSED, "请先打开安全开关");
        periodicDraft.values.put(DONE, "周期调用已接收");
        Plan periodicPlan = resolve(periodicDraft, overlay, null, true, false);
        assertEquals(golden("control_periodic.cpp"), generate("control_periodic", periodicPlan));
    }

    private static String golden(String name) throws Exception {
        Path root = Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
        return new String(Files.readAllBytes(root.resolve("samples/cpp-authoring/recipe/" + name)),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
