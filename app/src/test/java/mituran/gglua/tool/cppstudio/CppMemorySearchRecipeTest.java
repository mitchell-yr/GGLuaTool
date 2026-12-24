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

public class CppMemorySearchRecipeTest {
    private CppMemorySearchRecipe.Params p = new CppMemorySearchRecipe.Params();

    private static Path root() {
        return Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
    }

    private static String golden(String name) throws IOException {
        return new String(Files.readAllBytes(root().resolve("samples/cpp-authoring/recipe/" + name)),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String fails(CppMemorySearchRecipe.Params p, String field) {
        CppBaseOffsetRecipe.ValidationException error = assertThrows(CppBaseOffsetRecipe.ValidationException.class,
                () -> CppMemorySearchRecipe.generate(p));
        assertEquals(field, error.field);
        return error.getMessage();
    }

    @Test public void defaultsGenerateStructuredGgsearchRecipeAndMatchGolden() throws Exception {
        String source = CppMemorySearchRecipe.generate(p);
        assertEquals(golden("memory_search.cpp"), source);
        assertTrue(source.startsWith("#include \"ggsearch.h\"\n"));
        assertFalse(source.contains("findUniqueU32AtOffsets"));
        assertFalse(source.contains("writeVerified"));
        assertFalse(source.contains("space.includeReadOnly()"));
        assertTrue(source.contains("constexpr std::uint32_t kSearchValue = static_cast<std::uint32_t>(1121ULL);"));
        assertTrue(source.contains("constexpr std::size_t kMaxHits = 4096;"));
        assertTrue(source.contains("constexpr std::uint64_t kMaxBytes = 268435456ULL;"));
        assertTrue(source.contains("constexpr std::uint64_t kDeadlineMs = 3000ULL;"));
        assertTrue(source.contains("gg::memory::Options options;"));
        assertTrue(source.contains("options.alignment = gs::Alignment::Natural;"));
        assertTrue(source.contains("options.limits.maxHits = recipe::kMaxHits;"));
        assertTrue(source.contains("options.limits.maxBytes = recipe::kMaxBytes;"));
        assertTrue(source.contains("options.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);"));
        assertTrue(source.contains("GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(library, recipe::kSearchValue, recipe::kNewValue, options));"));
        assertFalse(source.contains("Session::begin"));
        assertFalse(source.contains("gg::Address"));
        assertFalse(source.contains("spec.condition"));
        assertTrue(source.contains("return gg::ok(\"candidate 1, updated \" + std::to_string(change.before)"));
        assertTrue(source.lines().count() <= 32);
        assertEquals(source, CppMemorySearchRecipe.generate(p));
    }

    @Test public void rangeAndFloatGoldensMatchAndAreReadOnly() throws Exception {
        p.type = "i32";
        p.compare = "in_range";
        p.low = "-100";
        p.high = "1000";
        p.includeReadOnly = true;
        p.write = false;
        p.alignment = "byte";
        p.maxHits = "512";
        p.maxBytes = "1048576";
        p.deadlineMs = "1500";
        String range = CppMemorySearchRecipe.generate(p);
        assertEquals(golden("memory_search_range.cpp"), range);
        assertTrue(range.contains("gs::Compare::InRange"));
        assertTrue(range.contains("constexpr std::int32_t kSearchLow = static_cast<std::int32_t>(-100LL);"));
        assertTrue(range.contains("constexpr std::int32_t kSearchHigh = static_cast<std::int32_t>(1000LL);"));
        assertTrue(range.contains("spec.condition.first = gs::Value{recipe::kSearchLow};"));
        assertTrue(range.contains("spec.condition.second = gs::Value{recipe::kSearchHigh};"));
        assertTrue(range.contains("gs::Alignment::Byte"));
        assertTrue(range.contains("space.includeReadOnly();"));
        assertTrue(range.contains("kMaxHits = 512;"));
        assertTrue(range.contains("kMaxBytes = 1048576ULL;"));
        assertTrue(range.contains("kDeadlineMs = 1500ULL;"));
        assertFalse(range.contains("kNewValue"));
        assertFalse(range.contains(".patch("));
        assertFalse(range.contains("gg::Address<"));

        p = new CppMemorySearchRecipe.Params();
        p.type = "f64";
        p.compare = "ge";
        p.value = "-2.5";
        p.write = false;
        p.alignment = "stride";
        p.stride = "8";
        p.maxHits = "1";
        p.maxBytes = "0";
        p.deadlineMs = "0";
        String floating = CppMemorySearchRecipe.generate(p);
        assertEquals(golden("memory_search_float.cpp"), floating);
        assertTrue(floating.contains("gs::ValueType::F64"));
        assertTrue(floating.contains("constexpr double kSearchValue = -2.5;"));
        assertTrue(floating.contains("spec.condition.first = gs::Value{recipe::kSearchValue};"));
        assertTrue(floating.contains("gs::Alignment::Stride"));
        assertTrue(floating.contains("constexpr std::uint32_t kStride = 8u;"));
        assertTrue(floating.contains("spec.stride = recipe::kStride;"));
        assertTrue(floating.contains("kMaxHits = 1;"));
        assertTrue(floating.contains("kMaxBytes = 0ULL;"));
        assertTrue(floating.contains("kDeadlineMs = 0ULL;"));
        assertFalse(floating.contains("kNewValue"));
        assertFalse(floating.contains(".patch("));
    }

    @Test public void allTenTypesKeepTheirVariantCategoryAndWidth() throws Exception {
        String[][] cases = {
                {"i8", "-128", "I8", "constexpr std::int8_t kSearchValue = static_cast<std::int8_t>(-128LL);"},
                {"u8", "255", "U8", "constexpr std::uint8_t kSearchValue = static_cast<std::uint8_t>(255ULL);"},
                {"i16", "-32768", "I16", "constexpr std::int16_t kSearchValue = static_cast<std::int16_t>(-32768LL);"},
                {"u16", "65535", "U16", "constexpr std::uint16_t kSearchValue = static_cast<std::uint16_t>(65535ULL);"},
                {"i32", "-2147483648", "I32", "constexpr std::int32_t kSearchValue = static_cast<std::int32_t>(-2147483648LL);"},
                {"u32", "0xFFFFFFFF", "U32", "constexpr std::uint32_t kSearchValue = static_cast<std::uint32_t>(4294967295ULL);"},
                {"i64", "-9223372036854775808", "I64", "constexpr std::int64_t kSearchValue = static_cast<std::int64_t>(-9223372036854775807LL - 1);"},
                {"u64", "0xFFFFFFFFFFFFFFFF", "U64", "constexpr std::uint64_t kSearchValue = static_cast<std::uint64_t>(18446744073709551615ULL);"},
                {"f32", "1.5", "F32", "constexpr float kSearchValue = 1.5f;"},
                {"f64", "-2.5", "F64", "constexpr double kSearchValue = -2.5;"}
        };
        for (String[] item : cases) {
            p = new CppMemorySearchRecipe.Params();
            p.type = item[0];
            p.value = item[1];
            p.write = false;
            String source = CppMemorySearchRecipe.generate(p);
            assertTrue(item[0], source.contains("gs::ValueType::" + item[2] + ";"));
            assertTrue(item[0], source.contains(item[3]));
            assertTrue(item[0], source.contains("spec.condition.first = gs::Value{recipe::kSearchValue};"));
            assertFalse(item[0], source.contains("kNewValue"));
        }
    }

    @Test public void hexIntegerInputIsABitPatternButDecimalIsSigned() throws Exception {
        p.type = "i32";
        p.value = "0xFFFFFFFF";
        p.write = false;
        String source = CppMemorySearchRecipe.generate(p);
        assertTrue(source.contains("static_cast<std::int32_t>(-1LL)"));
        assertFalse(source.contains("4294967295ULL"));

        p.value = "0x80000000";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::int32_t>(-2147483648LL)"));
        p.value = "-1";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::int32_t>(-1LL)"));
        p.value = "2147483647";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::int32_t>(2147483647LL)"));

        p.type = "u32";
        p.value = "0xFFFFFFFF";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::uint32_t>(4294967295ULL)"));
        p.value = "4294967295";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::uint32_t>(4294967295ULL)"));
        p.value = "-1";
        fails(p, CppMemorySearchRecipe.FIELD_VALUE);
        p.value = "4294967296";
        fails(p, CppMemorySearchRecipe.FIELD_VALUE);
        p.value = "0x100000000";
        fails(p, CppMemorySearchRecipe.FIELD_VALUE);

        p.type = "i8";
        p.value = "0xFF";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::int8_t>(-1LL)"));
        p.value = "128";
        fails(p, CppMemorySearchRecipe.FIELD_VALUE);
        p.value = "0x100";
        fails(p, CppMemorySearchRecipe.FIELD_VALUE);
        p.value = "-128";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::int8_t>(-128LL)"));

        p.type = "i64";
        p.value = "0xFFFFFFFFFFFFFFFF";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("static_cast<std::int64_t>(-1LL)"));
        p.value = "9223372036854775808";
        fails(p, CppMemorySearchRecipe.FIELD_VALUE);
    }

    @Test public void everyHeaderCompareIsExposedAndOnlyRangesUseASecondValue() throws Exception {
        String[][] single = {
                {"eq", "Eq"}, {"ne", "Ne"}, {"lt", "Lt"}, {"le", "Le"},
                {"gt", "Gt"}, {"ge", "Ge"}, {"bit_equal", "BitEqual"}, {"bit_not_equal", "BitNotEqual"}
        };
        for (String[] item : single) {
            p = new CppMemorySearchRecipe.Params();
            p.type = "i32";
            p.compare = item[0];
            p.value = "7";
            p.write = false;
            p.low = "not used";
            p.high = "not used";
            String source = CppMemorySearchRecipe.generate(p);
            assertTrue(item[0], source.contains("gs::Compare::" + item[1] + ";"));
            assertTrue(item[0], source.contains("gs::Value{recipe::kSearchValue}"));
            assertFalse(item[0], source.contains("kSearchLow"));
            assertFalse(item[0], source.contains("spec.condition.second"));
        }
        for (String[] item : new String[][]{{"in_range", "InRange"}, {"out_of_range", "OutOfRange"}}) {
            p = new CppMemorySearchRecipe.Params();
            p.type = "i32";
            p.compare = item[0];
            p.low = "-5";
            p.high = "9";
            p.write = false;
            String source = CppMemorySearchRecipe.generate(p);
            assertTrue(source.contains("gs::Compare::" + item[1] + ";"));
            assertTrue(source.contains("gs::Value{recipe::kSearchLow}"));
            assertTrue(source.contains("gs::Value{recipe::kSearchHigh}"));
            assertFalse(source.contains("kSearchValue"));
        }
        p = new CppMemorySearchRecipe.Params();
        p.compare = "InRange";
        p.low = "1";
        p.high = "2";
        p.write = false;
        assertTrue(CppMemorySearchRecipe.generate(p).contains("gs::Compare::InRange;"));
        p.compare = "not-a-compare";
        fails(p, CppMemorySearchRecipe.FIELD_COMPARE);
    }

    @Test public void rangesRequireOrderedTypeCompatibleNonNanBounds() throws Exception {
        p.type = "i32";
        p.compare = "in_range";
        p.low = "10";
        p.high = "5";
        p.write = false;
        fails(p, CppMemorySearchRecipe.FIELD_HIGH);
        p.low = "-5";
        p.high = "-5";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kSearchLow = static_cast<std::int32_t>(-5LL);"));
        p.low = "-2147483648";
        p.high = "2147483647";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kSearchHigh = static_cast<std::int32_t>(2147483647LL);"));
        p.low = "-2147483649";
        p.high = "1";
        fails(p, CppMemorySearchRecipe.FIELD_LOW);
        p.low = "1";
        p.high = "2147483648";
        fails(p, CppMemorySearchRecipe.FIELD_HIGH);

        p = new CppMemorySearchRecipe.Params();
        p.type = "f64";
        p.compare = "out_of_range";
        p.low = "-1.0";
        p.high = "1.0";
        p.write = false;
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kSearchLow = -1.0;\n"));
        p.low = "1.0";
        p.high = "-1.0";
        fails(p, CppMemorySearchRecipe.FIELD_HIGH);
        p.low = "NaN";
        p.high = "1.0";
        fails(p, CppMemorySearchRecipe.FIELD_LOW);
        p.low = "-1.0";
        p.high = "NaN";
        fails(p, CppMemorySearchRecipe.FIELD_HIGH);
        p.low = "-inf";
        p.high = "inf";
        String infinity = CppMemorySearchRecipe.generate(p);
        assertTrue(infinity.contains("kSearchLow = -std::numeric_limits<double>::infinity();"));
        assertTrue(infinity.contains("kSearchHigh = std::numeric_limits<double>::infinity();"));
    }

    @Test public void alignmentsMapToHeaderEnumAndStrideIsValidatedOnlyForStride() throws Exception {
        p.write = false;
        p.alignment = "natural";
        p.stride = "ignored";
        String natural = CppMemorySearchRecipe.generate(p);
        assertTrue(natural.contains("spec.alignment = gs::Alignment::Natural;"));
        assertFalse(natural.contains("kStride"));
        assertFalse(natural.contains("spec.stride"));
        p.alignment = "byte";
        String bytes = CppMemorySearchRecipe.generate(p);
        assertTrue(bytes.contains("spec.alignment = gs::Alignment::Byte;"));
        assertFalse(bytes.contains("kStride"));
        p.alignment = "Natural";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("gs::Alignment::Natural;"));
        p.alignment = "word";
        fails(p, CppMemorySearchRecipe.FIELD_ALIGNMENT);

        p.alignment = "stride";
        p.stride = "8";
        String stride = CppMemorySearchRecipe.generate(p);
        assertTrue(stride.contains("gs::Alignment::Stride"));
        assertTrue(stride.contains("constexpr std::uint32_t kStride = 8u;"));
        assertTrue(stride.contains("spec.stride = recipe::kStride;"));
        p.stride = "1";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kStride = 1u;"));
        p.stride = "4294967295";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kStride = 4294967295u;"));
        for (String invalid : new String[]{"0", "-1", "4294967296", "4.5", "abc", ""}) {
            p.stride = invalid;
            fails(p, CppMemorySearchRecipe.FIELD_STRIDE);
        }
    }

    @Test public void limitsMirrorHeaderConstantsAndRejectOutOfRangeValues() throws Exception {
        assertEquals(4096, CppMemorySearchRecipe.DEFAULT_MAX_HITS);
        assertEquals(65536, CppMemorySearchRecipe.HARD_MAX_HITS);
        assertEquals(256L * 1024 * 1024, CppMemorySearchRecipe.DEFAULT_MAX_BYTES);
        assertEquals(2048L * 1024 * 1024, CppMemorySearchRecipe.HARD_MAX_BYTES);
        assertEquals(3000L, CppMemorySearchRecipe.DEFAULT_DEADLINE_MS);
        assertEquals(60000L, CppMemorySearchRecipe.HARD_MAX_DEADLINE_MS);
        String header = new String(Files.readAllBytes(root().resolve("app/src/main/assets/cpp_sdk/ggsearch.h")),
                StandardCharsets.UTF_8);
        assertEquals(1, headerConstant(header, "kSearchApiVersion"));
        assertEquals(CppMemorySearchRecipe.DEFAULT_MAX_HITS, headerConstant(header, "kDefaultMaxHits"));
        assertEquals(CppMemorySearchRecipe.HARD_MAX_HITS, headerConstant(header, "kHardMaxHits"));
        assertEquals(CppMemorySearchRecipe.DEFAULT_MAX_BYTES, headerConstant(header, "kDefaultMaxBytes"));
        assertEquals(CppMemorySearchRecipe.HARD_MAX_BYTES, headerConstant(header, "kHardMaxBytes"));
        assertEquals(CppMemorySearchRecipe.DEFAULT_DEADLINE_MS, headerConstant(header, "kDefaultDeadlineMs"));
        assertEquals(CppMemorySearchRecipe.HARD_MAX_DEADLINE_MS, headerConstant(header, "kHardMaxDeadlineMs"));
        assertTrue(header.contains("static ResultValue<Session> begin(SearchSpace space, const SearchSpec& spec"));
        assertTrue(header.contains("struct SearchSummary"));
        assertTrue(header.contains("enum class Completeness"));
        assertTrue(header.contains("enum class MoreMatches"));
        assertTrue(header.contains("enum class StopReason"));

        p.write = false;
        p.maxHits = "1";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kMaxHits = 1;"));
        p.maxHits = "65536";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kMaxHits = 65536;"));
        p.maxHits = "4096";
        p.maxBytes = "0";
        p.deadlineMs = "0";
        String zeroDefaults = CppMemorySearchRecipe.generate(p);
        assertTrue(zeroDefaults.contains("kMaxBytes = 0ULL;"));
        assertTrue(zeroDefaults.contains("kDeadlineMs = 0ULL;"));
        p.maxBytes = "2147483648";
        p.deadlineMs = "60000";
        String maxima = CppMemorySearchRecipe.generate(p);
        assertTrue(maxima.contains("kMaxBytes = 2147483648ULL;"));
        assertTrue(maxima.contains("kDeadlineMs = 60000ULL;"));
        p.maxBytes = String.valueOf(CppMemorySearchRecipe.DEFAULT_MAX_BYTES);
        p.deadlineMs = String.valueOf(CppMemorySearchRecipe.DEFAULT_DEADLINE_MS);

        for (String invalid : new String[]{"0", "-1", "65537", "1.5", "abc", ""}) {
            p.maxHits = invalid;
            fails(p, CppMemorySearchRecipe.FIELD_MAX_HITS);
        }
        p.maxHits = "4096";
        for (String invalid : new String[]{"-1", "2147483649", "1e6", "0x10", "abc", ""}) {
            p.maxBytes = invalid;
            fails(p, CppMemorySearchRecipe.FIELD_MAX_BYTES);
        }
        p.maxBytes = "0";
        for (String invalid : new String[]{"-1", "60001", "1.5", "abc", ""}) {
            p.deadlineMs = invalid;
            fails(p, CppMemorySearchRecipe.FIELD_DEADLINE_MS);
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

    @Test public void onlyWritableIntegerEqRecipesEmitPatch() throws Exception {
        String[] integers = {"i8", "u8", "i16", "u16", "i32", "u32", "i64", "u64"};
        String[] cpp = {"std::int8_t", "std::uint8_t", "std::int16_t", "std::uint16_t",
                "std::int32_t", "std::uint32_t", "std::int64_t", "std::uint64_t"};
        for (int index = 0; index < integers.length; ++index) {
            p = new CppMemorySearchRecipe.Params();
            p.type = integers[index];
            p.value = "1";
            p.newValue = integers[index].startsWith("i") ? "-1" : "1";
            String source = CppMemorySearchRecipe.generate(p);
            assertTrue(integers[index], source.contains("gg::memory::replaceUnique<" + cpp[index]
                    + ">(library, recipe::kSearchValue, recipe::kNewValue, options)"));
            assertTrue(integers[index], source.contains("constexpr " + cpp[index] + " kNewValue"));
            assertFalse(integers[index], source.contains("gg::Address<"));
        }
        p = new CppMemorySearchRecipe.Params();
        p.type = "i8";
        p.value = "1";
        p.newValue = "0xFF";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("std::int8_t kNewValue = static_cast<std::int8_t>(-1LL);"));
        p.type = "i64";
        p.newValue = "-9223372036854775808";
        assertTrue(CppMemorySearchRecipe.generate(p).contains(
                "std::int64_t kNewValue = static_cast<std::int64_t>(-9223372036854775807LL - 1);"));

        for (String type : new String[]{"f32", "f64"}) {
            p = new CppMemorySearchRecipe.Params();
            p.type = type;
            fails(p, CppMemorySearchRecipe.FIELD_WRITE);
        }
        for (String compare : new String[]{"ne", "lt", "le", "gt", "ge", "in_range", "out_of_range",
                "bit_equal", "bit_not_equal"}) {
            p = new CppMemorySearchRecipe.Params();
            p.type = "i32";
            p.compare = compare;
            p.value = "1";
            p.low = "1";
            p.high = "2";
            fails(p, CppMemorySearchRecipe.FIELD_WRITE);
        }
        p = new CppMemorySearchRecipe.Params();
        p.includeReadOnly = true;
        fails(p, CppMemorySearchRecipe.FIELD_WRITE);

        p = new CppMemorySearchRecipe.Params();
        p.includeReadOnly = true;
        p.write = false;
        String readOnly = CppMemorySearchRecipe.generate(p);
        assertFalse(readOnly.contains(".patch("));
        assertFalse(readOnly.contains("kNewValue"));
        assertTrue(readOnly.contains("space.includeReadOnly();"));
        assertTrue(readOnly.contains("return gg::ok(\"search complete: candidates \""));
        p = new CppMemorySearchRecipe.Params();
        p.type = "f64";
        p.compare = "in_range";
        p.low = "-1.0";
        p.high = "1.0";
        p.write = false;
        String floatRange = CppMemorySearchRecipe.generate(p);
        assertFalse(floatRange.contains(".patch("));
        assertFalse(floatRange.contains("NoCandidate"));
    }

    @Test public void newValueIsCheckedOnlyWhenWriting() throws Exception {
        p = new CppMemorySearchRecipe.Params();
        p.write = false;
        p.newValue = "not a value";
        assertFalse(CppMemorySearchRecipe.generate(p).contains("kNewValue"));
        p.write = true;
        fails(p, CppMemorySearchRecipe.FIELD_NEW_VALUE);
        p.newValue = "";
        p.write = false;
        assertFalse(CppMemorySearchRecipe.generate(p).contains("kNewValue"));

        p = new CppMemorySearchRecipe.Params();
        p.type = "i8";
        p.value = "1";
        p.newValue = "128";
        fails(p, CppMemorySearchRecipe.FIELD_NEW_VALUE);
        p.newValue = "-129";
        fails(p, CppMemorySearchRecipe.FIELD_NEW_VALUE);
        p.type = "u8";
        p.newValue = "-1";
        fails(p, CppMemorySearchRecipe.FIELD_NEW_VALUE);
        p.newValue = "0xFF";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("kNewValue = static_cast<std::uint8_t>(255ULL);"));
        p.type = "f64";
        p.newValue = "1.5";
        fails(p, CppMemorySearchRecipe.FIELD_WRITE);
    }

    @Test public void summaryGuardsPrecedeTheSinglePatch() throws Exception {
        String source = CppMemorySearchRecipe.generate(new CppMemorySearchRecipe.Params());
        String newValue = "constexpr std::uint32_t kNewValue";
        String options = "gg::memory::Options options;";
        String patch = "GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(library, recipe::kSearchValue, recipe::kNewValue, options));";
        assertTrue(source.indexOf(newValue) >= 0 && source.indexOf(options) > source.indexOf(newValue));
        assertTrue(source.indexOf(patch) > source.indexOf(options));
        assertEquals(source.indexOf(patch), source.lastIndexOf(patch));
        assertFalse(source.contains("gs::Session::begin"));
        assertFalse(source.contains("summary.currentCount"));
        // The complete/unique/old-value/read-back guards live in the facade and
        // are exercised by the C++ host matrix; generated code must delegate
        // instead of duplicating a weaker hand-written sequence.
        assertTrue(source.contains("options.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);"));
        assertFalse(source.contains("writeVerified("));
        assertFalse(source.contains("findUniqueU32"));
    }

    @Test public void specialFloatLiteralsUseNumericLimitsAndNumericOverflowIsRejected() throws Exception {
        p.type = "f32";
        p.value = "NaN";
        p.write = false;
        assertTrue(CppMemorySearchRecipe.generate(p).contains(
                "constexpr float kSearchValue = std::numeric_limits<float>::quiet_NaN();"));
        p.value = "inf";
        assertTrue(CppMemorySearchRecipe.generate(p).contains(
                "constexpr float kSearchValue = std::numeric_limits<float>::infinity();"));
        p.value = "-Infinity";
        assertTrue(CppMemorySearchRecipe.generate(p).contains(
                "constexpr float kSearchValue = -std::numeric_limits<float>::infinity();"));
        p.value = "1.5";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("constexpr float kSearchValue = 1.5f;"));
        p.value = "-0.0";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("constexpr float kSearchValue = -0.0f;"));
        p.type = "f64";
        p.value = "NaN";
        assertTrue(CppMemorySearchRecipe.generate(p).contains(
                "constexpr double kSearchValue = std::numeric_limits<double>::quiet_NaN();"));
        p.value = "-inf";
        assertTrue(CppMemorySearchRecipe.generate(p).contains(
                "constexpr double kSearchValue = -std::numeric_limits<double>::infinity();"));
        p.value = "1e-3";
        assertTrue(CppMemorySearchRecipe.generate(p).contains("constexpr double kSearchValue = 0.001;"));
        for (String invalid : new String[]{"", "abc", "1e100", "1.0u"}) {
            p.type = "f32";
            p.value = invalid;
            fails(p, CppMemorySearchRecipe.FIELD_VALUE);
        }
        p.type = "f64";
        for (String invalid : new String[]{"", "abc", "1e400", "1.0u"}) {
            p.value = invalid;
            fails(p, CppMemorySearchRecipe.FIELD_VALUE);
        }
    }

    @Test public void invalidFieldsAreReportedWithoutLeakingInputIntoGeneratedCode() throws Exception {
        fails(null, CppMemorySearchRecipe.FIELD_NAME);
        p.name = " ";
        fails(p, CppMemorySearchRecipe.FIELD_NAME);
        p.name = "x".repeat(81);
        fails(p, CppMemorySearchRecipe.FIELD_NAME);
        p = new CppMemorySearchRecipe.Params();
        p.library = " ";
        fails(p, CppMemorySearchRecipe.FIELD_LIBRARY);
        p.library = "lib\"x.so\\y";
        String quoted = CppMemorySearchRecipe.generate(p);
        assertTrue(quoted.contains("kLibraryName = \"lib\\\"x.so\\\\y\";"));
        p = new CppMemorySearchRecipe.Params();
        p.type = "i128";
        fails(p, CppMemorySearchRecipe.FIELD_TYPE);
        p.type = "";
        fails(p, CppMemorySearchRecipe.FIELD_TYPE);
        p = new CppMemorySearchRecipe.Params();
        p.compare = "unknown";
        fails(p, CppMemorySearchRecipe.FIELD_COMPARE);
        p = new CppMemorySearchRecipe.Params();
        p.write = false;
        for (String invalid : new String[]{"", "abc", "1.5", "12u", "1); bad();", "99999999999999999999999999"}) {
            p.value = invalid;
            fails(p, CppMemorySearchRecipe.FIELD_VALUE);
        }
        p.value = "1";
        p.alignment = "unknown";
        fails(p, CppMemorySearchRecipe.FIELD_ALIGNMENT);
        p = new CppMemorySearchRecipe.Params();
        p.type = "u32";
        p.value = "1";
        p.write = true;
        p.includeReadOnly = true;
        fails(p, CppMemorySearchRecipe.FIELD_WRITE);
    }

    @Test public void controlPlanEmitsGuardButRejectsNumberSourceAndPeriod() throws Exception {
        CppOverlaySettings overlay = new CppOverlaySettings();
        Page page = new Page();
        page.id = "main";
        page.title = "主页";
        Widget trigger = newWidget(TYPE_BUTTON, "apply");
        trigger.eventName = "searchNow";
        Widget arm = newWidget(TYPE_TOGGLE, "arm");
        arm.value = "false";
        Widget input = newWidget(TYPE_INPUT, "newValue");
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
        String source = CppMemorySearchRecipe.generate(new CppMemorySearchRecipe.Params(), event);
        assertTrue(source.contains("constexpr const char* kTrigger = \"apply\";"));
        assertTrue(source.contains("gg::Result run(gg::Context& ctx)"));
        assertTrue(source.contains("ctx.on(recipe::kTrigger, recipe::kEvent)"));
        assertTrue(source.contains("ctx.boolean(recipe::kArm, false)"));
        assertTrue(source.contains("GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(library, recipe::kSearchValue, recipe::kNewValue, options));"));
        assertFalse(source.contains("gs::Session::begin"));
        assertFalse(source.contains("selected"));

        draft.values.put(TIMING, ONCE);
        Plan once = resolve(draft, overlay, null, false, false);
        assertTrue(CppMemorySearchRecipe.generate(new CppMemorySearchRecipe.Params(), once)
                .contains("if (!ctx.isTick()) return gg::ok(recipe::kIdle);"));

        draft.values.put(TIMING, EVENT);
        draft.values.put(NUMBER, "newValue");
        Plan numeric = resolve(draft, overlay, null, false, true);
        assertTrue(numeric.fromControl);
        CppBaseOffsetRecipe.ValidationException numberError = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppMemorySearchRecipe.generate(new CppMemorySearchRecipe.Params(), numeric));
        assertEquals(NUMBER, numberError.field);

        Draft periodic = new Draft(false);
        periodic.values.put(TIMING, "500");
        periodic.values.put(ARM, "arm");
        Plan period = resolve(periodic, overlay, null, false, false);
        assertTrue(period.intervalMs > 0);
        CppBaseOffsetRecipe.ValidationException periodError = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppMemorySearchRecipe.generate(new CppMemorySearchRecipe.Params(), period));
        assertEquals(TIMING, periodError.field);
    }

    @Test public void authoringRegistersV2WithoutReplacingLegacyValueSearch() throws Exception {
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.VALUE_SEARCH));
        assertTrue(CppAuthoring.RECIPES.contains(CppAuthoring.VALUE_SEARCH_V2));
        assertFalse(CppAuthoring.VALUE_SEARCH.equals(CppAuthoring.VALUE_SEARCH_V2));
        JSONObject params = new JSONObject()
                .put("name", "v2").put("library", "libvmpfixture.so")
                .put("type", "u32").put("compare", "eq").put("value", "1121")
                .put("low", "1").put("high", "2").put("includeReadOnly", false)
                .put("alignment", "natural").put("stride", "1")
                .put("maxHits", "128").put("maxBytes", "0").put("deadlineMs", "0")
                .put("write", false).put("newValue", "1");
        String source = CppMemorySearchRecipe.generate(new CppMemorySearchRecipe.Params());
        CppAuthoring v2 = CppAuthoring.recipe(CppAuthoring.VALUE_SEARCH_V2, params, source);
        assertTrue(v2.supported());
        assertEquals(CppAuthoring.VALUE_SEARCH_V2, v2.recipe);
        assertEquals(CppAuthoring.RECIPE_VERSION, v2.recipeVersion);
        assertEquals(CppAuthoring.sha256(source), v2.generatedSha256);
        CppAuthoring reopened = CppAuthoring.fromJson(new JSONObject(v2.toJson().toString()));
        assertNotNull(reopened);
        assertTrue(reopened.supported());
        assertEquals("eq", reopened.parameters.getString("compare"));
        assertEquals("128", reopened.parameters.getString("maxHits"));
        CppAuthoring legacy = CppAuthoring.recipe(CppAuthoring.VALUE_SEARCH, params,
                CppValueSearchRecipe.generate(new CppValueSearchRecipe.Params()));
        assertTrue(legacy.supported());
        assertEquals(CppAuthoring.VALUE_SEARCH, legacy.recipe);
    }
}
