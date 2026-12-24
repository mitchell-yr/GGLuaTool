package mituran.gglua.tool.cppstudio;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;
import static mituran.gglua.tool.cppstudio.CppControlRecipe.*;
import static mituran.gglua.tool.cppstudio.CppOverlaySettings.*;

public class CppUnknownSearchRecipeTest {
    private CppUnknownSearchRecipe.Params p = new CppUnknownSearchRecipe.Params();

    private static Path root() {
        return Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
    }

    private static String golden(String name) throws IOException {
        return new String(Files.readAllBytes(root().resolve("samples/cpp-authoring/recipe/" + name)),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String fails(CppUnknownSearchRecipe.Params p, String field) {
        CppBaseOffsetRecipe.ValidationException error = assertThrows(CppBaseOffsetRecipe.ValidationException.class,
                () -> CppUnknownSearchRecipe.generate(p));
        assertEquals(field, error.field);
        return error.getMessage();
    }

    private static int count(String source, String fragment) {
        int total = 0;
        for (int index = source.indexOf(fragment); index >= 0; index = source.indexOf(fragment, index + fragment.length()))
            ++total;
        return total;
    }

    @Test public void defaultsGenerateStaticHostHandleRecipeAndMatchGolden() throws Exception {
        String source = CppUnknownSearchRecipe.generate(p);
        assertEquals(golden("unknown_search.cpp"), source);
        assertTrue(source.startsWith("#include \"gghost.h\"\n"));
        assertFalse(source.contains("beginKnown"));
        assertFalse(source.contains("refineKnown"));
        assertFalse(source.contains(".patch("));
        assertFalse(source.contains("writeVerified"));
        assertFalse(source.contains("gg::Address<"));
        assertTrue(source.contains("namespace gg = ggtool::script;"));
        assertTrue(source.contains("gg::host::Handle unknownHandle;"));
        assertTrue(source.contains("std::uint32_t refineQueuedFor = 0;"));
        assertTrue(source.contains("void resetUnknown() {"));
        assertTrue(source.contains("if (unknownHandle) (void) unknownHandle.release();"));
        assertTrue(source.contains("unknownHandle = gg::host::Handle();"));
        assertTrue(source.contains("gg::host::SpaceSpec space = gg::host::SpaceSpec::moduleNamed(recipe::kLibraryName);"));
        assertTrue(source.contains("gg::host::beginUnknown(space, recipe::kType, gg::Alignment::Natural, limits)"));
        assertTrue(source.contains("limits.maxHits = recipe::kMaxHits;"));
        assertTrue(source.contains("limits.maxBytes = recipe::kMaxBytes;"));
        assertTrue(source.contains("limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);"));
        assertTrue(source.contains("auto opened = gg::host::beginUnknown"));
        assertTrue(source.contains("return gg::ok(\"unknown baseline queued\");"));
        assertFalse(source.contains("space.includeReadOnlyRegions();"));
        assertTrue(source.contains("gg::search::ChangeKind::Changed"));
        assertTrue(source.contains("auto refined = unknownHandle.refineChange(snapshot.generation, change);"));
        assertTrue(source.contains("snapshot.search.completeness != gg::search::Completeness::Complete"));
        assertTrue(source.contains("snapshot.search.moreMatches != gg::search::MoreMatches::No"));
        assertTrue(source.contains("snapshot.search.stopReason != gg::search::StopReason::Complete"));
        assertTrue(source.contains("unknown baseline Partial"));
        assertTrue(source.contains("not refined, not written"));
        assertFalse(source.contains("unknown search unique"));
        assertTrue(source.contains("; report only, not written"));
        assertEquals(source, CppUnknownSearchRecipe.generate(p));
    }

    @Test public void deltaGoldensShowTypedBoundsAndReadOnlyByteScope() throws Exception {
        p.type = "f32";
        p.change = "delta_in_range";
        p.deltaLow = "-0.5";
        p.deltaHigh = "1.5";
        p.includeReadOnly = true;
        p.alignment = "byte";
        p.maxHits = "512";
        p.maxBytes = "1048576";
        p.deadlineMs = "1500";
        String f32 = CppUnknownSearchRecipe.generate(p);
        assertEquals(golden("unknown_search_delta.cpp"), f32);
        assertTrue(f32.contains("constexpr gg::search::ValueType kType = gg::search::ValueType::F32;"));
        assertTrue(f32.contains("constexpr gg::search::ChangeKind kChange = gg::search::ChangeKind::DeltaInRange;"));
        assertTrue(f32.contains("constexpr float kDeltaLow = -0.5f;"));
        assertTrue(f32.contains("constexpr float kDeltaHigh = 1.5f;"));
        assertTrue(f32.contains("change.first = gg::search::Value{recipe::kDeltaLow};"));
        assertTrue(f32.contains("change.second = gg::search::Value{recipe::kDeltaHigh};"));
        assertTrue(f32.contains("space.includeReadOnlyRegions();"));
        assertTrue(f32.contains("gg::Alignment::Byte"));
        assertTrue(f32.contains("kMaxHits = 512;"));
        assertTrue(f32.contains("kMaxBytes = 1048576ULL;"));
        assertTrue(f32.contains("kDeadlineMs = 1500ULL;"));
        assertFalse(f32.contains(".patch("));
        assertFalse(f32.contains("kStride"));

        p = new CppUnknownSearchRecipe.Params();
        p.type = "i32";
        p.change = "delta_outside_range";
        p.deltaLow = "-100";
        p.deltaHigh = "100";
        String i32 = CppUnknownSearchRecipe.generate(p);
        assertEquals(golden("unknown_search_i32_delta.cpp"), i32);
        assertTrue(i32.contains("constexpr std::int32_t kDeltaLow = static_cast<std::int32_t>(-100LL);"));
        assertTrue(i32.contains("constexpr std::int32_t kDeltaHigh = static_cast<std::int32_t>(100LL);"));
        assertTrue(i32.contains("gg::search::ChangeKind::DeltaOutsideRange"));
    }

    @Test public void allTenTypesAndSixChangeKindsMapToHeaderEnums() throws Exception {
        String[][] types = {
                {"i8", "I8"}, {"u8", "U8"}, {"i16", "I16"}, {"u16", "U16"},
                {"i32", "I32"}, {"u32", "U32"}, {"i64", "I64"}, {"u64", "U64"},
                {"f32", "F32"}, {"f64", "F64"}
        };
        for (String[] item : types) {
            p = new CppUnknownSearchRecipe.Params();
            p.type = item[0];
            p.change = "changed";
            String source = CppUnknownSearchRecipe.generate(p);
            assertTrue(item[0], source.contains("gg::search::ValueType::" + item[1] + ";"));
            assertTrue(item[0], source.contains("gg::search::ChangeKind::Changed;"));
            assertFalse(item[0], source.contains("kDeltaLow"));
        }
        String[][] kinds = {
                {"unchanged", "Unchanged", "false"},
                {"changed", "Changed", "false"},
                {"increased", "Increased", "false"},
                {"decreased", "Decreased", "false"},
                {"delta_in_range", "DeltaInRange", "true"},
                {"delta_outside_range", "DeltaOutsideRange", "true"}
        };
        for (String[] item : kinds) {
            p = new CppUnknownSearchRecipe.Params();
            p.type = "i32";
            p.change = item[0];
            p.deltaLow = "-5";
            p.deltaHigh = "5";
            String source = CppUnknownSearchRecipe.generate(p);
            assertTrue(item[0], source.contains("gg::search::ChangeKind::" + item[1] + ";"));
            assertEquals(item[0], Boolean.parseBoolean(item[2]), source.contains("kDeltaLow"));
            assertEquals(item[0], Boolean.parseBoolean(item[2]), source.contains("change.first = gg::search::Value{recipe::kDeltaLow};"));
        }
        p = new CppUnknownSearchRecipe.Params();
        p.type = "i32";
        p.change = "DeltaOutsideRange";
        p.deltaLow = "-1";
        p.deltaHigh = "1";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains("gg::search::ChangeKind::DeltaOutsideRange;"));
        p.change = "delta-in-range";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains("gg::search::ChangeKind::DeltaInRange;"));
        p.change = "not-a-change";
        fails(p, CppUnknownSearchRecipe.FIELD_CHANGE);
        p.type = "i128";
        fails(p, CppUnknownSearchRecipe.FIELD_TYPE);
    }

    @Test public void deltaBoundsAreTypedOrderedAndValidatedBeforeGeneration() throws Exception {
        p.type = "i32";
        p.change = "delta_in_range";
        p.deltaLow = "10";
        p.deltaHigh = "5";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_HIGH);
        p.deltaLow = "-5";
        p.deltaHigh = "-5";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains("kDeltaLow = static_cast<std::int32_t>(-5LL);"));
        p.deltaLow = "-2147483648";
        p.deltaHigh = "2147483647";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains("kDeltaHigh = static_cast<std::int32_t>(2147483647LL);"));
        p.deltaLow = "-2147483649";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
        p.deltaLow = "0";
        p.deltaHigh = "2147483648";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_HIGH);

        p = new CppUnknownSearchRecipe.Params();
        p.type = "u32";
        p.change = "delta_in_range";
        p.deltaLow = "-1";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
        p.deltaLow = "0";
        p.deltaHigh = "0xFFFFFFFF";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains(
                "kDeltaHigh = static_cast<std::uint32_t>(4294967295ULL);"));
        p.deltaHigh = "0x100000000";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_HIGH);

        p = new CppUnknownSearchRecipe.Params();
        p.type = "f64";
        p.change = "delta_outside_range";
        p.deltaLow = "NaN";
        p.deltaHigh = "1.0";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
        p.deltaLow = "1.0";
        p.deltaHigh = "NaN";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_HIGH);
        p.deltaLow = "1.0";
        p.deltaHigh = "-1.0";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_HIGH);
        p.deltaLow = "-inf";
        p.deltaHigh = "inf";
        String infinities = CppUnknownSearchRecipe.generate(p);
        assertTrue(infinities.contains("kDeltaLow = -std::numeric_limits<double>::infinity();"));
        assertTrue(infinities.contains("kDeltaHigh = std::numeric_limits<double>::infinity();"));
        p.deltaLow = "1e400";
        p.deltaHigh = "inf";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
    }

    @Test public void nonDeltaChangeIgnoresDeltaFieldsAndKeepsChangeValuesEmpty() throws Exception {
        p.type = "i8";
        p.change = "increased";
        p.deltaLow = "not-a-bound";
        p.deltaHigh = "999999999999999999999999";
        String source = CppUnknownSearchRecipe.generate(p);
        assertFalse(source.contains("kDelta"));
        assertFalse(source.contains("change.first"));
        assertFalse(source.contains("change.second"));
        assertTrue(source.contains("change.kind = recipe::kChange;"));
    }

    @Test public void alignmentAllowsOnlyNaturalAndByte() throws Exception {
        p.alignment = "natural";
        String natural = CppUnknownSearchRecipe.generate(p);
        assertTrue(natural.contains("gg::Alignment::Natural"));
        assertFalse(natural.contains("kStride"));
        p.alignment = "byte";
        String bytes = CppUnknownSearchRecipe.generate(p);
        assertTrue(bytes.contains("gg::Alignment::Byte"));
        assertFalse(bytes.contains("gg::Alignment::Natural"));
        p.alignment = "Byte";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains("gg::Alignment::Byte"));
        for (String invalid : new String[]{"stride", "Stride", "word", ""}) {
            p.alignment = invalid;
            fails(p, CppUnknownSearchRecipe.FIELD_ALIGNMENT);
        }
        p.alignment = "byte";
        String source = CppUnknownSearchRecipe.generate(p);
        assertFalse(source.contains("spec.stride"));
        assertFalse(source.contains("gg::Alignment::Stride"));
    }

    @Test public void limitsMirrorHeaderConstantsAndRejectOutOfRangeValues() throws Exception {
        assertEquals(4096, CppUnknownSearchRecipe.DEFAULT_MAX_HITS);
        assertEquals(65536, CppUnknownSearchRecipe.HARD_MAX_HITS);
        assertEquals(256L * 1024 * 1024, CppUnknownSearchRecipe.DEFAULT_MAX_BYTES);
        assertEquals(2048L * 1024 * 1024, CppUnknownSearchRecipe.HARD_MAX_BYTES);
        assertEquals(3000L, CppUnknownSearchRecipe.DEFAULT_DEADLINE_MS);
        assertEquals(60000L, CppUnknownSearchRecipe.HARD_MAX_DEADLINE_MS);
        String header = new String(Files.readAllBytes(root().resolve("app/src/main/assets/cpp_sdk/ggsearch.h")),
                StandardCharsets.UTF_8);
        assertEquals(CppUnknownSearchRecipe.DEFAULT_MAX_HITS, headerConstant(header, "kDefaultMaxHits"));
        assertEquals(CppUnknownSearchRecipe.HARD_MAX_HITS, headerConstant(header, "kHardMaxHits"));
        assertEquals(CppUnknownSearchRecipe.DEFAULT_MAX_BYTES, headerConstant(header, "kDefaultMaxBytes"));
        assertEquals(CppUnknownSearchRecipe.HARD_MAX_BYTES, headerConstant(header, "kHardMaxBytes"));
        assertEquals(CppUnknownSearchRecipe.DEFAULT_DEADLINE_MS, headerConstant(header, "kDefaultDeadlineMs"));
        assertEquals(CppUnknownSearchRecipe.HARD_MAX_DEADLINE_MS, headerConstant(header, "kHardMaxDeadlineMs"));
        String host = new String(Files.readAllBytes(root().resolve("app/src/main/assets/cpp_sdk/gghost.h")),
                StandardCharsets.UTF_8);
        assertEquals(1, headerConstant(host, "kHostApiVersion"));
        assertTrue(host.contains("inline ResultValue<Handle> beginUnknown(const SpaceSpec &spaceSpec"));
        assertTrue(host.contains("ResultValue<Summary> refineChange(std::uint32_t expectedGeneration"));

        p.maxHits = "1";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains("kMaxHits = 1;"));
        p.maxHits = "65536";
        assertTrue(CppUnknownSearchRecipe.generate(p).contains("kMaxHits = 65536;"));
        p.maxHits = "4096";
        p.maxBytes = "0";
        p.deadlineMs = "0";
        String zeros = CppUnknownSearchRecipe.generate(p);
        assertTrue(zeros.contains("kMaxBytes = 0ULL;"));
        assertTrue(zeros.contains("kDeadlineMs = 0ULL;"));
        p.maxBytes = "2147483648";
        p.deadlineMs = "60000";
        String maxima = CppUnknownSearchRecipe.generate(p);
        assertTrue(maxima.contains("kMaxBytes = 2147483648ULL;"));
        assertTrue(maxima.contains("kDeadlineMs = 60000ULL;"));
        p.maxBytes = String.valueOf(CppUnknownSearchRecipe.DEFAULT_MAX_BYTES);
        p.deadlineMs = String.valueOf(CppUnknownSearchRecipe.DEFAULT_DEADLINE_MS);
        for (String invalid : new String[]{"0", "-1", "65537", "1.5", "abc", ""}) {
            p.maxHits = invalid;
            fails(p, CppUnknownSearchRecipe.FIELD_MAX_HITS);
        }
        p.maxHits = "4096";
        for (String invalid : new String[]{"-1", "2147483649", "1e6", "0x10", "abc", ""}) {
            p.maxBytes = invalid;
            fails(p, CppUnknownSearchRecipe.FIELD_MAX_BYTES);
        }
        p.maxBytes = "0";
        for (String invalid : new String[]{"-1", "60001", "1.5", "abc", ""}) {
            p.deadlineMs = invalid;
            fails(p, CppUnknownSearchRecipe.FIELD_DEADLINE_MS);
        }
    }

    private static long headerConstant(String header, String name) {
        Matcher matcher = Pattern.compile("\\b" + Pattern.quote(name) + "\\s*=\\s*([^;]+);").matcher(header);
        assertTrue("missing header constant " + name, matcher.find());
        String expression = matcher.group(1).replaceAll("(?i)ull", "").trim();
        long value = 1;
        for (String factor : expression.split("\\*")) value *= Long.parseLong(factor.trim());
        return value;
    }

    @Test public void baselinePartialIsCheckedBeforeAnyRefineEnqueue() throws Exception {
        String source = CppUnknownSearchRecipe.generate(p);
        int ready = source.indexOf("if (snapshot.generation == 1)");
        int partial = source.indexOf("if (snapshot.search.completeness != gg::search::Completeness::Complete");
        int queued = source.indexOf("if (refineQueuedFor == snapshot.generation)");
        int refine = source.indexOf("auto refined = unknownHandle.refineChange(snapshot.generation, change);");
        assertTrue(ready >= 0 && partial > ready && queued > partial && refine > queued);
        assertTrue(source.contains("return gg::ok(\"unknown baseline Partial: candidates \""));
        assertTrue(source.contains("+ \"; not refined, not written\");"));
        assertEquals(source.indexOf("unknownHandle.refineChange("), source.lastIndexOf("unknownHandle.refineChange("));
        assertEquals(source.indexOf("gg::host::beginUnknown("), source.lastIndexOf("gg::host::beginUnknown("));
        assertFalse(source.contains("refineKnown("));
        assertFalse(source.contains("writeVerified"));
        assertFalse(source.contains(".patch("));
        assertFalse(source.contains("unique"));
    }

    @Test public void onlyACompleteReadyBaselineQueuesOneRefineAndReportsCounts() throws Exception {
        String source = CppUnknownSearchRecipe.generate(p);
        int completeCheck = source.indexOf("snapshot.search.completeness != gg::search::Completeness::Complete");
        int moreCheck = source.indexOf("snapshot.search.moreMatches != gg::search::MoreMatches::No");
        int stopCheck = source.indexOf("snapshot.search.stopReason != gg::search::StopReason::Complete");
        int refine = source.indexOf("unknownHandle.refineChange(snapshot.generation, change);");
        int queuedFor = source.indexOf("refineQueuedFor = snapshot.generation;");
        assertTrue(completeCheck > 0 && moreCheck > completeCheck && stopCheck > moreCheck && refine > stopCheck);
        assertTrue(queuedFor > refine);
        assertTrue(source.contains("return gg::ok(\"unknown baseline complete: candidates \""));
        assertTrue(source.contains("refineChange queued\");"));
        assertTrue(source.contains("return gg::ok(\"unknown search running: generation \""));
        assertTrue(source.contains("return gg::ok(\"unknown search complete: generation \""));
        assertTrue(source.contains("+ \"; report only, not written\");"));
        assertTrue(source.contains("return gg::ok(\"unknown refine Partial: generation \""));
        assertTrue(source.contains("if (code == gg::host::Code::Busy) return gg::ok(\"unknown refine pending\");"));
        assertTrue(source.contains("if (code == gg::host::Code::StaleGeneration) return gg::ok(\"unknown refine skipped: stale generation\");"));
        assertTrue(source.indexOf("if (snapshot.generation == 1)") < source.indexOf("unknown search complete: generation"));
    }

    @Test public void expiryRevocationAndTerminalStatesResetTheStaticHandle() throws Exception {
        String source = CppUnknownSearchRecipe.generate(p);
        for (String marker : new String[]{
                "code == gg::host::Code::Expired", "code == gg::host::Code::InvalidToken",
                "code == gg::host::Code::Forbidden", "code == gg::host::Code::SessionClosed",
                "snapshot.state == gg::host::State::Expired", "snapshot.state == gg::host::State::Released",
                "snapshot.state == gg::host::State::Failed", "snapshot.state == gg::host::State::Cancelled"})
            assertTrue(marker, source.contains(marker));
        assertTrue(source.contains("resetUnknown();"));
        assertTrue(source.contains("unknown handle reset after expiry/revocation; rerun to start a new baseline"));
        assertTrue(source.contains("baseline state reset"));
        assertTrue(source.indexOf("if (!unknownHandle)") < source.indexOf("auto summaryResult = unknownHandle.summary();"));
        assertTrue(count(source, "resetUnknown();") >= 4);
        assertTrue(source.contains("void resetUnknown() {\n    if (unknownHandle) (void) unknownHandle.release();\n    unknownHandle = gg::host::Handle();\n    refineQueuedFor = 0;\n}"));
        assertTrue(source.contains("return gg::ok(\"unknown baseline queued\");"));
        assertTrue(source.contains("auto opened = gg::host::beginUnknown"));
        assertFalse(source.contains("beginKnown"));
    }

    @Test public void controlPlanSupportsEventAndOnceButRejectsNumberAndPeriod() throws Exception {
        CppOverlaySettings overlay = new CppOverlaySettings();
        Page page = new Page();
        page.id = "main";
        page.title = "主页";
        Widget trigger = newWidget(TYPE_BUTTON, "apply");
        trigger.eventName = "unknownNow";
        Widget arm = newWidget(TYPE_TOGGLE, "arm");
        arm.value = "false";
        Widget input = newWidget(TYPE_INPUT, "amount");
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
        Plan event = resolve(draft, overlay, null, false, false);
        String source = CppUnknownSearchRecipe.generate(p, event);
        assertTrue(source.contains("constexpr const char* kTrigger = \"apply\";"));
        assertTrue(source.contains("constexpr const char* kEvent = \"unknownNow\";"));
        assertTrue(source.contains("gg::Result run(gg::Context& ctx)"));
        assertTrue(source.contains("ctx.on(recipe::kTrigger, recipe::kEvent)"));
        assertTrue(source.contains("ctx.boolean(recipe::kArm, false)"));
        assertTrue(source.indexOf("ctx.on(recipe::kTrigger, recipe::kEvent)") < source.indexOf("gg::host::SpaceSpec space"));
        assertFalse(source.contains("selected"));

        draft.values.put(TIMING, ONCE);
        Plan once = resolve(draft, overlay, null, false, false);
        assertTrue(CppUnknownSearchRecipe.generate(p, once)
                .contains("if (!ctx.isTick()) return gg::ok(recipe::kIdle);"));

        draft.values.put(TIMING, EVENT);
        draft.values.put(NUMBER, "amount");
        Plan numeric = resolve(draft, overlay, null, false, true);
        assertTrue(numeric.fromControl);
        CppBaseOffsetRecipe.ValidationException numberError = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppUnknownSearchRecipe.generate(p, numeric));
        assertEquals(NUMBER, numberError.field);

        Draft periodic = new Draft(false);
        periodic.values.put(TIMING, "500");
        periodic.values.put(ARM, "arm");
        Plan period = resolve(periodic, overlay, null, false, false);
        assertTrue(period.intervalMs > 0);
        CppBaseOffsetRecipe.ValidationException periodError = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppUnknownSearchRecipe.generate(p, period));
        assertEquals(TIMING, periodError.field);
    }

    @Test public void floatDeltaLiteralsUseNumericLimitsAndRejectOverflow() throws Exception {
        p.type = "f32";
        p.change = "delta_in_range";
        p.deltaLow = "NaN";
        p.deltaHigh = "1.0";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
        p.deltaLow = "-inf";
        p.deltaHigh = "inf";
        String f32 = CppUnknownSearchRecipe.generate(p);
        assertTrue(f32.contains("constexpr float kDeltaLow = -std::numeric_limits<float>::infinity();"));
        assertTrue(f32.contains("constexpr float kDeltaHigh = std::numeric_limits<float>::infinity();"));
        p.deltaLow = "-0.0";
        p.deltaHigh = "1.5";
        String zero = CppUnknownSearchRecipe.generate(p);
        assertTrue(zero.contains("kDeltaLow = -0.0f;"));
        assertTrue(zero.contains("kDeltaHigh = 1.5f;"));
        p.deltaLow = "abc";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
        p.deltaLow = "1e100";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
        p.type = "f64";
        p.deltaLow = "-2.5";
        p.deltaHigh = "1e-3";
        String f64 = CppUnknownSearchRecipe.generate(p);
        assertTrue(f64.contains("constexpr double kDeltaLow = -2.5;"));
        assertTrue(f64.contains("constexpr double kDeltaHigh = 0.001;"));
        p.deltaLow = "NaN";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
    }

    @Test public void invalidFieldsPointAtTheirOwnFieldAndLibraryIsEscaped() throws Exception {
        fails(null, CppUnknownSearchRecipe.FIELD_NAME);
        p.name = " ";
        fails(p, CppUnknownSearchRecipe.FIELD_NAME);
        p.name = "x".repeat(81);
        fails(p, CppUnknownSearchRecipe.FIELD_NAME);
        p = new CppUnknownSearchRecipe.Params();
        p.library = " ";
        fails(p, CppUnknownSearchRecipe.FIELD_LIBRARY);
        p.library = "lib\"x.so\\y";
        String quoted = CppUnknownSearchRecipe.generate(p);
        assertTrue(quoted.contains("kLibraryName = \"lib\\\"x.so\\\\y\";"));
        p = new CppUnknownSearchRecipe.Params();
        p.type = "u128";
        fails(p, CppUnknownSearchRecipe.FIELD_TYPE);
        p.type = "";
        fails(p, CppUnknownSearchRecipe.FIELD_TYPE);
        p = new CppUnknownSearchRecipe.Params();
        p.change = "gone";
        fails(p, CppUnknownSearchRecipe.FIELD_CHANGE);
        p.change = "delta_in_range";
        p.deltaLow = "bad";
        p.deltaHigh = "1";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_LOW);
        p.deltaLow = "0";
        p.deltaHigh = "bad";
        fails(p, CppUnknownSearchRecipe.FIELD_DELTA_HIGH);
        p = new CppUnknownSearchRecipe.Params();
        p.alignment = "stride";
        fails(p, CppUnknownSearchRecipe.FIELD_ALIGNMENT);
    }

    @Test public void authoringRegistersUnknownSearchWithoutChangingExistingModes() throws Exception {
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.UNKNOWN_SEARCH));
        assertFalse(CppAuthoring.RECIPES.contains("value_search"));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.VALUE_SEARCH_V2));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.BASE_OFFSET));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.SYMBOL));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.POINTER_CHAIN));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.CONTROL));
        JSONObject params = new JSONObject()
                .put("name", "unknown").put("library", "libvmpfixture.so")
                .put("type", "u32").put("change", "delta_in_range")
                .put("deltaLow", "-5").put("deltaHigh", "5")
                .put("includeReadOnly", false).put("alignment", "byte")
                .put("maxHits", "512").put("maxBytes", "0").put("deadlineMs", "0");
        String source = CppUnknownSearchRecipe.generate(new CppUnknownSearchRecipe.Params());
        CppAuthoring authoring = CppAuthoring.recipe(CppAuthoring.UNKNOWN_SEARCH, params, source);
        assertTrue(authoring.supported());
        assertEquals(CppAuthoring.UNKNOWN_SEARCH, authoring.recipe);
        assertEquals(CppAuthoring.RECIPE_VERSION, authoring.recipeVersion);
        CppAuthoring reopened = CppAuthoring.fromJson(new JSONObject(authoring.toJson().toString()));
        assertNotNull(reopened);
        assertTrue(reopened.supported());
        assertEquals("byte", reopened.parameters.getString("alignment"));
        assertEquals("-5", reopened.parameters.getString("deltaLow"));
    }
}
