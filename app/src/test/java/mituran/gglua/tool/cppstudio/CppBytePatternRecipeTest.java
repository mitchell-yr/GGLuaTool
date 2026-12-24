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

public class CppBytePatternRecipeTest {
    private CppBytePatternRecipe.Params p = new CppBytePatternRecipe.Params();

    private static Path root() {
        return Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
    }

    private static String golden(String name) throws IOException {
        return new String(Files.readAllBytes(root().resolve("samples/cpp-authoring/recipe/" + name)),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String fails(CppBytePatternRecipe.Params p, String field) {
        CppBaseOffsetRecipe.ValidationException error = assertThrows(CppBaseOffsetRecipe.ValidationException.class,
                () -> CppBytePatternRecipe.generate(p));
        assertEquals(field, error.field);
        return error.getMessage();
    }

    @Test public void defaultsMatchGoldenAndGenerateReadOnlyBeginBytesRecipe() throws Exception {
        String source = CppBytePatternRecipe.generate(p);
        assertEquals(golden("byte_pattern.cpp"), source);
        assertTrue(source.startsWith("#include \"ggsearch.h\"\n"));
        assertFalse(source.contains("gghost"));
        assertFalse(source.contains("ggtool::host"));
        assertFalse(source.contains("gg::host::"));
        assertTrue(source.contains("namespace gg = ggtool::script;"));
        assertTrue(source.contains("constexpr std::size_t kMaxHits = 4096;"));
        assertTrue(source.contains("constexpr std::uint64_t kMaxBytes = 268435456ULL;"));
        assertTrue(source.contains("constexpr std::uint64_t kDeadlineMs = 3000ULL;"));
        assertTrue(source.contains("gg::search::BytePattern pattern;"));
        assertTrue(source.contains("pattern.bytes = {0xDE, 0xA0, 0x00, 0xEF};"));
        assertTrue(source.contains("pattern.mask = {0xFF, 0xF0, 0x00, 0xFF};"));
        assertFalse(source.contains(p.pattern));
        assertFalse(source.contains("CppBytePatternParser"));
        assertTrue(source.contains("gg::search::SearchSpec spec;"));
        assertTrue(source.contains("spec.type = gg::search::ValueType::U8;"));
        assertTrue(source.contains("spec.alignment = gg::Alignment::Byte;"));
        assertTrue(source.contains("spec.limits = limits;"));
        assertFalse(source.contains(".condition"));
        assertFalse(source.contains("spec.stride"));
        assertTrue(source.contains("auto space = gg::search::SearchSpace::module(library);"));
        assertFalse(source.contains("space.includeReadOnly();"));
        assertTrue(source.contains(
                "GG_TRY(search, gg::search::Session::beginBytes(std::move(space), pattern, spec.alignment, spec.limits));"));
        assertFalse(source.contains("beginUnknown"));
        assertFalse(source.contains("beginKnown"));
        assertFalse(source.contains("beginPattern"));
        assertFalse(source.contains("refine("));
        assertFalse(source.contains(".patch("));
        assertFalse(source.contains("writeVerified"));
        assertFalse(source.contains("gg::Address"));
        assertFalse(source.contains("kNewValue"));
        assertTrue(source.contains("summary.completeness == gg::search::Completeness::Complete"));
        assertTrue(source.contains("summary.moreMatches == gg::search::MoreMatches::No"));
        assertTrue(source.contains("summary.stopReason == gg::search::StopReason::Complete"));
        assertTrue(source.contains("byte pattern partial: candidates"));
        assertTrue(source.contains("byte pattern complete: candidates"));
        assertTrue(source.contains("; report only, not written"));
        assertEquals(source, CppBytePatternRecipe.generate(p));

        CppBytePatternRecipe.PatternStats stats = CppBytePatternRecipe.patternStats(p);
        assertEquals(4, stats.bytes);
        assertEquals(2, stats.exactBytes);
        assertEquals(2, stats.wildcardBytes);
        assertEquals(1, stats.fullWildcardBytes);
        assertEquals(1, stats.nibbleWildcardBytes);
        assertEquals(3, stats.wildcardNibbles);
    }

    @Test public void multilineHexAndByteMaskMatchGoldenWithExactCounts() throws Exception {
        p.pattern = "DE A? ??\nEF\n 0? ?F";
        p.includeReadOnly = true;
        String source = CppBytePatternRecipe.generate(p);
        assertEquals(golden("byte_pattern_multiline.cpp"), source);
        assertTrue(source.contains("pattern.bytes = {0xDE, 0xA0, 0x00, 0xEF, 0x00, 0x0F};"));
        assertTrue(source.contains("pattern.mask = {0xFF, 0xF0, 0x00, 0xFF, 0xF0, 0x0F};"));
        assertTrue(source.contains("space.includeReadOnly();"));
        assertFalse(source.contains(p.pattern));
        assertFalse(source.contains("gghost"));
        CppBytePatternRecipe.PatternStats stats = CppBytePatternRecipe.patternStats(p);
        assertEquals(6, stats.bytes);
        assertEquals(2, stats.exactBytes);
        assertEquals(4, stats.wildcardBytes);
        assertEquals(1, stats.fullWildcardBytes);
        assertEquals(3, stats.nibbleWildcardBytes);
        assertEquals(5, stats.wildcardNibbles);

        p = new CppBytePatternRecipe.Params();
        p.pattern = "?F de 0A";
        CppBytePatternRecipe.PatternStats mixedCase = CppBytePatternRecipe.patternStats(p);
        assertEquals(3, mixedCase.bytes);
        assertEquals(2, mixedCase.exactBytes);
        assertEquals(1, mixedCase.wildcardBytes);
        assertEquals(0, mixedCase.fullWildcardBytes);
        assertEquals(1, mixedCase.nibbleWildcardBytes);
        assertEquals(1, mixedCase.wildcardNibbles);
        assertTrue(CppBytePatternRecipe.generate(p)
                .contains("pattern.mask = {0x0F, 0xFF, 0xFF};"));
    }

    @Test public void utf8AndUtf16leMatchGoldensAndAreExactBytes() throws Exception {
        p.inputMode = "utf8";
        p.pattern = "A中";
        p.includeReadOnly = true;
        p.alignment = "natural";
        p.maxHits = "512";
        p.maxBytes = "1048576";
        p.deadlineMs = "1500";
        String utf8 = CppBytePatternRecipe.generate(p);
        assertEquals(golden("byte_pattern_utf8.cpp"), utf8);
        assertTrue(utf8.contains("pattern.bytes = {0x41, 0xE4, 0xB8, 0xAD};"));
        assertTrue(utf8.contains("pattern.mask = {0xFF, 0xFF, 0xFF, 0xFF};"));
        assertTrue(utf8.contains("spec.alignment = gg::Alignment::Natural;"));
        assertTrue(utf8.contains("space.includeReadOnly();"));
        assertTrue(utf8.contains("kMaxHits = 512;"));
        assertTrue(utf8.contains("kMaxBytes = 1048576ULL;"));
        assertTrue(utf8.contains("kDeadlineMs = 1500ULL;"));
        assertFalse(utf8.contains("A中"));
        assertFalse(utf8.contains("kStride"));
        CppBytePatternRecipe.PatternStats stats = CppBytePatternRecipe.patternStats(p);
        assertEquals(4, stats.bytes);
        assertEquals(4, stats.exactBytes);
        assertEquals(0, stats.wildcardBytes);
        assertEquals(0, stats.wildcardNibbles);

        p = new CppBytePatternRecipe.Params();
        p.inputMode = "utf16le";
        p.pattern = "A中";
        p.alignment = "stride";
        p.stride = "2";
        p.maxHits = "64";
        p.maxBytes = "0";
        p.deadlineMs = "0";
        String utf16 = CppBytePatternRecipe.generate(p);
        assertEquals(golden("byte_pattern_utf16le_stride.cpp"), utf16);
        assertTrue(utf16.contains("pattern.bytes = {0x41, 0x00, 0x2D, 0x4E};"));
        assertTrue(utf16.contains("pattern.mask = {0xFF, 0xFF, 0xFF, 0xFF};"));
        assertTrue(utf16.contains("constexpr std::uint32_t kStride = 2u;"));
        assertTrue(utf16.contains("spec.alignment = gg::Alignment::Stride;"));
        assertTrue(utf16.contains("spec.stride = recipe::kStride;"));
        assertTrue(utf16.contains("GG_TRY(search, gg::search::Session::beginBytes(std::move(space), pattern, "
                + "gg::Alignment::Stride, recipe::kStride, spec.limits));"));
        assertTrue(utf16.contains("kMaxHits = 64;"));
        assertTrue(utf16.contains("kMaxBytes = 0ULL;"));
        assertTrue(utf16.contains("kDeadlineMs = 0ULL;"));
        assertFalse(utf16.contains("A中"));
        assertFalse(utf16.contains("space.includeReadOnly();"));
        assertFalse(utf16.contains(".patch("));
        assertEquals(4, CppBytePatternRecipe.patternStats(p).bytes);
    }

    @Test public void inputModeAliasesAreParsedButUnknownEncodingsAreRejected() throws Exception {
        String[][] aliases = {
                {"hex", "DE AD"}, {"HEX", "DE AD"}, {"aob", "DE AD"},
                {"utf8", "A中"}, {"UTF-8", "A中"}, {"utf_8", "A中"},
                {"utf16le", "A中"}, {"UTF_16LE", "A中"}, {"utf-16-le", "A中"}
        };
        for (String[] item : aliases) {
            p = new CppBytePatternRecipe.Params();
            p.inputMode = item[0];
            p.pattern = item[1];
            assertTrue(item[0], CppBytePatternRecipe.patternStats(p).bytes > 0);
        }
        for (String invalid : new String[]{"utf32", "utf-16be", "latin1", "hex16", "", "  "}) {
            p = new CppBytePatternRecipe.Params();
            p.inputMode = invalid;
            fails(p, CppBytePatternRecipe.FIELD_INPUT_MODE);
        }
        p = new CppBytePatternRecipe.Params();
        p.inputMode = null;
        fails(p, CppBytePatternRecipe.FIELD_INPUT_MODE);
    }

    @Test public void emptyMalformedAndOversizePatternsAreRejectedAtPatternField() throws Exception {
        for (String bad : new String[]{null, "", "   ", "\n\t", "D", "DE GG", "0xDE", "DEF", "DE,AD", "DE A? B"}) {
            p = new CppBytePatternRecipe.Params();
            p.pattern = bad;
            assertFalse(fails(p, CppBytePatternRecipe.FIELD_PATTERN).isEmpty());
        }
        for (String bad : new String[]{null, ""}) {
            p = new CppBytePatternRecipe.Params();
            p.inputMode = "utf8";
            p.pattern = bad;
            fails(p, CppBytePatternRecipe.FIELD_PATTERN);
        }
        p = new CppBytePatternRecipe.Params();
        p.inputMode = "utf16le";
        p.pattern = "";
        fails(p, CppBytePatternRecipe.FIELD_PATTERN);

        p = new CppBytePatternRecipe.Params();
        p.pattern = "?? ".repeat(65537);
        assertTrue(fails(p, CppBytePatternRecipe.FIELD_PATTERN).contains("65536"));
        p.pattern = "?? ".repeat(65536);
        assertEquals(65536, CppBytePatternRecipe.patternStats(p).bytes);

        p = new CppBytePatternRecipe.Params();
        p.inputMode = "utf8";
        p.pattern = "中".repeat(22000);
        assertTrue(fails(p, CppBytePatternRecipe.FIELD_PATTERN).contains("65536"));
        p.inputMode = "utf16le";
        p.pattern = "A".repeat(32769);
        assertTrue(fails(p, CppBytePatternRecipe.FIELD_PATTERN).contains("65536"));
        p.pattern = "A".repeat(32768);
        assertEquals(65536, CppBytePatternRecipe.patternStats(p).bytes);
        assertEquals(0, CppBytePatternRecipe.patternStats(p).wildcardBytes);
    }

    @Test public void alignmentAllowsAllThreeAndStrideIsBoundedOnlyForStrideMode() throws Exception {
        p.alignment = "natural";
        p.stride = "not-a-stride";
        String natural = CppBytePatternRecipe.generate(p);
        assertTrue(natural.contains("gg::Alignment::Natural"));
        assertFalse(natural.contains("kStride"));
        assertFalse(natural.contains("spec.stride"));
        p.alignment = "byte";
        assertTrue(CppBytePatternRecipe.generate(p).contains("gg::Alignment::Byte"));
        p.alignment = "stride";
        p.stride = "1";
        assertTrue(CppBytePatternRecipe.generate(p).contains("constexpr std::uint32_t kStride = 1u;"));
        p.stride = "4294967295";
        assertTrue(CppBytePatternRecipe.generate(p).contains("constexpr std::uint32_t kStride = 4294967295u;"));
        for (String invalid : new String[]{"0", "-1", "4294967296", "1.5", "0x10", "abc", ""}) {
            p.stride = invalid;
            fails(p, CppBytePatternRecipe.FIELD_STRIDE);
        }
        for (String invalid : new String[]{"word", "", "stride2"}) {
            p = new CppBytePatternRecipe.Params();
            p.alignment = invalid;
            fails(p, CppBytePatternRecipe.FIELD_ALIGNMENT);
        }
    }

    @Test public void limitsMirrorHeaderConstantsAndRejectOutOfRangeValues() throws Exception {
        assertEquals(4096, CppBytePatternRecipe.DEFAULT_MAX_HITS);
        assertEquals(65536, CppBytePatternRecipe.HARD_MAX_HITS);
        assertEquals(256L * 1024 * 1024, CppBytePatternRecipe.DEFAULT_MAX_BYTES);
        assertEquals(2048L * 1024 * 1024, CppBytePatternRecipe.HARD_MAX_BYTES);
        assertEquals(3000L, CppBytePatternRecipe.DEFAULT_DEADLINE_MS);
        assertEquals(60000L, CppBytePatternRecipe.HARD_MAX_DEADLINE_MS);
        String header = new String(Files.readAllBytes(root().resolve("app/src/main/assets/cpp_sdk/ggsearch.h")),
                StandardCharsets.UTF_8);
        assertEquals(CppBytePatternRecipe.DEFAULT_MAX_HITS, headerConstant(header, "kDefaultMaxHits"));
        assertEquals(CppBytePatternRecipe.HARD_MAX_HITS, headerConstant(header, "kHardMaxHits"));
        assertEquals(CppBytePatternRecipe.DEFAULT_MAX_BYTES, headerConstant(header, "kDefaultMaxBytes"));
        assertEquals(CppBytePatternRecipe.HARD_MAX_BYTES, headerConstant(header, "kHardMaxBytes"));
        assertEquals(CppBytePatternRecipe.DEFAULT_DEADLINE_MS, headerConstant(header, "kDefaultDeadlineMs"));
        assertEquals(CppBytePatternRecipe.HARD_MAX_DEADLINE_MS, headerConstant(header, "kHardMaxDeadlineMs"));
        assertTrue(header.contains("Session::beginBytes(SearchSpace space, const BytePattern& pattern,\n"
                + "                                                Alignment alignment, std::uint32_t stride,"));

        p.maxHits = "1";
        assertTrue(CppBytePatternRecipe.generate(p).contains("kMaxHits = 1;"));
        p.maxHits = "65536";
        assertTrue(CppBytePatternRecipe.generate(p).contains("kMaxHits = 65536;"));
        p.maxHits = "4096";
        p.maxBytes = "0";
        p.deadlineMs = "0";
        String zeros = CppBytePatternRecipe.generate(p);
        assertTrue(zeros.contains("kMaxBytes = 0ULL;"));
        assertTrue(zeros.contains("kDeadlineMs = 0ULL;"));
        p.maxBytes = "2147483648";
        p.deadlineMs = "60000";
        String maxima = CppBytePatternRecipe.generate(p);
        assertTrue(maxima.contains("kMaxBytes = 2147483648ULL;"));
        assertTrue(maxima.contains("kDeadlineMs = 60000ULL;"));
        p.maxBytes = String.valueOf(CppBytePatternRecipe.DEFAULT_MAX_BYTES);
        p.deadlineMs = String.valueOf(CppBytePatternRecipe.DEFAULT_DEADLINE_MS);
        for (String invalid : new String[]{"0", "-1", "65537", "1.5", "abc", ""}) {
            p.maxHits = invalid;
            fails(p, CppBytePatternRecipe.FIELD_MAX_HITS);
        }
        p.maxHits = "4096";
        for (String invalid : new String[]{"-1", "2147483649", "1e6", "0x10", "abc", ""}) {
            p.maxBytes = invalid;
            fails(p, CppBytePatternRecipe.FIELD_MAX_BYTES);
        }
        p.maxBytes = "0";
        for (String invalid : new String[]{"-1", "60001", "1.5", "abc", ""}) {
            p.deadlineMs = invalid;
            fails(p, CppBytePatternRecipe.FIELD_DEADLINE_MS);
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

    @Test public void controlPlanSupportsEventAndOnceButRejectsNumberAndPeriod() throws Exception {
        CppOverlaySettings overlay = new CppOverlaySettings();
        Page page = new Page();
        page.id = "main";
        page.title = "主页";
        Widget trigger = newWidget(TYPE_BUTTON, "bytesNow");
        trigger.eventName = "bytesNowEvent";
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
        draft.values.put(TRIGGER, "bytesNow");
        draft.values.put(ARM, "arm");
        Plan event = resolve(draft, overlay, null, false, false);
        String source = CppBytePatternRecipe.generate(p, event);
        assertTrue(source.contains("constexpr const char* kTrigger = \"bytesNow\";"));
        assertTrue(source.contains("constexpr const char* kEvent = \"bytesNowEvent\";"));
        assertTrue(source.contains("gg::Result run(gg::Context& ctx)"));
        assertTrue(source.contains("ctx.on(recipe::kTrigger, recipe::kEvent)"));
        assertTrue(source.contains("ctx.boolean(recipe::kArm, false)"));
        assertTrue(source.indexOf("ctx.on(recipe::kTrigger, recipe::kEvent)")
                < source.indexOf("GG_TRY(library, gg::Library::find(recipe::kLibraryName));"));

        draft.values.put(TIMING, ONCE);
        Plan once = resolve(draft, overlay, null, false, false);
        assertTrue(CppBytePatternRecipe.generate(p, once)
                .contains("if (!ctx.isTick()) return gg::ok(recipe::kIdle);"));

        draft.values.put(TIMING, EVENT);
        draft.values.put(NUMBER, "amount");
        Plan numeric = resolve(draft, overlay, null, false, true);
        assertTrue(numeric.fromControl);
        CppBaseOffsetRecipe.ValidationException numberError = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppBytePatternRecipe.generate(p, numeric));
        assertEquals(NUMBER, numberError.field);

        Draft periodic = new Draft(false);
        periodic.values.put(TIMING, "500");
        periodic.values.put(ARM, "arm");
        Plan period = resolve(periodic, overlay, null, false, false);
        assertTrue(period.intervalMs > 0);
        CppBaseOffsetRecipe.ValidationException periodError = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppBytePatternRecipe.generate(p, period));
        assertEquals(TIMING, periodError.field);
    }

    @Test public void invalidFieldsPointAtTheirOwnFieldAndLibraryIsEscaped() throws Exception {
        fails(null, CppBytePatternRecipe.FIELD_NAME);
        p.name = " ";
        fails(p, CppBytePatternRecipe.FIELD_NAME);
        p.name = "x".repeat(81);
        fails(p, CppBytePatternRecipe.FIELD_NAME);
        p = new CppBytePatternRecipe.Params();
        p.library = " ";
        fails(p, CppBytePatternRecipe.FIELD_LIBRARY);
        p.library = "lib\"x.so\\y";
        assertTrue(CppBytePatternRecipe.generate(p).contains("kLibraryName = \"lib\\\"x.so\\\\y\";"));
    }

    @Test public void authoringRegistersBytePatternAndRoundTripsPatternText() throws Exception {
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.BYTE_PATTERN));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.UNKNOWN_SEARCH));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.VALUE_SEARCH_V2));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.BASE_OFFSET));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.SYMBOL));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.POINTER_CHAIN));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.CONTROL));
        p.pattern = "DE A? ??\nEF";
        p.alignment = "stride";
        p.stride = "2";
        p.includeReadOnly = true;
        JSONObject params = new JSONObject()
                .put("name", "字节模式").put("library", "libvmpfixture.so")
                .put("inputMode", "hex").put("pattern", p.pattern)
                .put("includeReadOnly", true).put("alignment", "stride").put("stride", "2")
                .put("maxHits", "512").put("maxBytes", "0").put("deadlineMs", "0")
                .put("control", new JSONObject());
        String source = CppBytePatternRecipe.generate(p);
        CppAuthoring authoring = CppAuthoring.recipe(CppAuthoring.BYTE_PATTERN, params, source);
        assertTrue(authoring.supported());
        assertEquals(CppAuthoring.BYTE_PATTERN, authoring.recipe);
        assertEquals(CppAuthoring.RECIPE_VERSION, authoring.recipeVersion);
        CppAuthoring reopened = CppAuthoring.fromJson(new JSONObject(authoring.toJson().toString()));
        assertNotNull(reopened);
        assertTrue(reopened.supported());
        assertEquals("DE A? ??\nEF", reopened.parameters.getString("pattern"));
        assertEquals("stride", reopened.parameters.getString("alignment"));
        assertEquals("2", reopened.parameters.getString("stride"));

        // A maximum-size hex pattern is valid; only byte_pattern opts into the
        // wider persistence bounds, so one can be saved/reopened as schema 2.
        String maximal = "?? ".repeat(CppBytePatternParser.MAX_BYTES);
        JSONObject large = new JSONObject()
                .put("name", "max-pattern").put("library", "libvmpfixture.so")
                .put("inputMode", "hex").put("pattern", maximal)
                .put("includeReadOnly", false).put("alignment", "byte").put("stride", "1")
                .put("maxHits", "4096").put("maxBytes", "0").put("deadlineMs", "0");
        assertThrows(IOException.class, () -> CppAuthoring.boundedParameters(large));
        CppAuthoring big = CppAuthoring.recipe(CppAuthoring.BYTE_PATTERN, large, "// max pattern");
        CppAuthoring reloaded = CppAuthoring.fromJson(new JSONObject(big.toJson().toString()));
        assertNotNull(reloaded);
        assertTrue(reloaded.supported());
        assertEquals(maximal, reloaded.parameters.getString("pattern"));
    }
}
