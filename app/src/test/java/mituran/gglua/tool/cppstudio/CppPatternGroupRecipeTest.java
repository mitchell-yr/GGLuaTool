package mituran.gglua.tool.cppstudio;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class CppPatternGroupRecipeTest {
    private CppPatternGroupRecipe.Params p = new CppPatternGroupRecipe.Params();

    private static String golden(String name) throws Exception {
        Path root = Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
        return new String(Files.readAllBytes(root.resolve("samples/cpp-authoring/recipe/" + name)),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String fails(CppPatternGroupRecipe.Params p, String field) {
        CppBaseOffsetRecipe.ValidationException error = assertThrows(CppBaseOffsetRecipe.ValidationException.class,
                () -> CppPatternGroupRecipe.generate(p));
        assertEquals(field, error.field);
        return error.getMessage();
    }

    @Test public void defaultsMatchGoldenAndUseOneReadOnlyTypedGroupScan() throws Exception {
        String source = CppPatternGroupRecipe.generate(p);
        assertEquals(golden("pattern_group.cpp"), source);
        assertTrue(source.startsWith("#include \"ggsearch.h\"\n"));
        assertFalse(source.contains("gghost"));
        assertFalse(source.contains("gg::host::"));
        assertTrue(source.contains("namespace gg = ggtool::script;"));
        assertTrue(source.contains("constexpr std::size_t kMaxHits = 4096;"));
        assertTrue(source.contains("constexpr std::uint64_t kMaxBytes = 268435456ULL;"));
        assertTrue(source.contains("constexpr std::uint64_t kDeadlineMs = 3000ULL;"));
        assertTrue(source.contains("constexpr std::size_t kTokenCount = 5;"));
        assertTrue(source.contains("constexpr std::uint32_t kSpanBytes = 16u;"));
        assertTrue(source.contains("gg::search::Pattern pattern;"));
        assertTrue(source.contains("pattern.spanBytes = recipe::kSpanBytes;"));
        assertTrue(source.contains("token.byteOffset = 0u;"));
        assertTrue(source.contains("token.type = gg::search::ValueType::U32;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::Eq;"));
        assertTrue(source.contains("token.first.emplace<std::uint32_t>(static_cast<std::uint32_t>(1121ULL));"));
        assertTrue(source.contains("token.first.emplace<std::uint16_t>(static_cast<std::uint16_t>(555ULL));"));
        assertTrue(source.contains("token.byteOffset = 6u;"));
        assertTrue(source.contains("token.first.emplace<std::uint16_t>(static_cast<std::uint16_t>(0ULL));"));
        assertTrue(source.contains("token.compare = gg::search::Compare::Lt;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::Ge;"));
        assertTrue(source.contains("pattern.tokens.push_back(token);"));
        assertFalse(source.contains("gg::search::PatternToken token;\n"));
        assertFalse(source.contains("token.second.emplace"));
        assertTrue(source.contains("spec.type = gg::search::ValueType::U32;"));
        assertTrue(source.contains("spec.alignment = gg::Alignment::Natural;"));
        assertTrue(source.contains("spec.limits = limits;"));
        assertFalse(source.contains("spec.stride"));
        assertTrue(source.contains("auto space = gg::search::SearchSpace::module(library);"));
        assertFalse(source.contains("space.includeReadOnly();"));
        assertTrue(source.contains(
                "GG_TRY(search, gg::search::Session::beginPattern(std::move(space), pattern, spec.alignment, spec.limits));"));
        assertFalse(source.contains("beginBytes"));
        assertFalse(source.contains("beginUnknown"));
        assertFalse(source.contains("beginKnown"));
        assertFalse(source.contains("refine("));
        assertFalse(source.contains(".patch("));
        assertFalse(source.contains("writeVerified"));
        assertFalse(source.contains("gg::Address"));
        assertFalse(source.contains("kNewValue"));
        assertFalse(source.contains(p.pattern));
        assertFalse(source.contains("CppPatternGroupRecipe"));
        assertTrue(source.contains("summary.completeness == gg::search::Completeness::Complete"));
        assertTrue(source.contains("summary.moreMatches == gg::search::MoreMatches::No"));
        assertTrue(source.contains("summary.stopReason == gg::search::StopReason::Complete"));
        assertTrue(source.contains("pattern group partial: candidates"));
        assertTrue(source.contains("pattern group complete: candidates"));
        assertTrue(source.contains("; report only, not written"));
        assertEquals(source, CppPatternGroupRecipe.generate(p));
        assertEquals(1, source.split("beginPattern\\(", -1).length - 1);
        CppPatternGroupRecipe.Summary summary = CppPatternGroupRecipe.summarize(p);
        assertEquals(5, summary.tokens);
        assertEquals(16, summary.spanBytes);
        assertEquals("u32", summary.firstType);
    }

    @Test public void allTenTypesUseExactWidthsAndTypedInitializers() throws Exception {
        p.pattern = String.join("\n",
                "0:i8 < -128",
                "1:u8 <= 255",
                "2:i16 = -32768",
                "4:u16 > 0",
                "6:i32 = -2147483648",
                "10:u32 != 4294967295",
                "14:i64 = -9223372036854775808",
                "22:u64 >= 18446744073709551615",
                "30:f32 = -inf",
                "34:f64 in -0x1.0p+4 0x1.8p+4");
        String source = CppPatternGroupRecipe.generate(p);
        assertTrue(source.contains("constexpr std::size_t kTokenCount = 10;"));
        assertTrue(source.contains("constexpr std::uint32_t kSpanBytes = 42u;"));
        assertTrue(source.contains("token.type = gg::search::ValueType::I8;"));
        assertTrue(source.contains("token.first.emplace<std::int8_t>(static_cast<std::int8_t>((-127LL - 1LL)));"));
        assertTrue(source.contains("token.first.emplace<std::uint8_t>(static_cast<std::uint8_t>(255ULL));"));
        assertTrue(source.contains("token.first.emplace<std::int16_t>(static_cast<std::int16_t>((-32767LL - 1LL)));"));
        assertTrue(source.contains("token.first.emplace<std::int32_t>(static_cast<std::int32_t>((-2147483647LL - 1LL)));"));
        assertTrue(source.contains("token.first.emplace<std::uint32_t>(static_cast<std::uint32_t>(4294967295ULL));"));
        assertTrue(source.contains("token.first.emplace<std::int64_t>(static_cast<std::int64_t>((-9223372036854775807LL - 1LL)));"));
        assertTrue(source.contains("token.first.emplace<std::uint64_t>(static_cast<std::uint64_t>(18446744073709551615ULL));"));
        assertTrue(source.contains("token.type = gg::search::ValueType::F32;"));
        assertTrue(source.contains("token.first.emplace<float>(-std::numeric_limits<float>::infinity());"));
        assertTrue(source.contains("token.type = gg::search::ValueType::F64;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::InRange;"));
        assertTrue(source.contains("token.first.emplace<double>(-0x1.0p4);"));
        assertTrue(source.contains("token.second.emplace<double>(0x1.8p4);"));
        assertTrue(source.contains("spec.type = gg::search::ValueType::I8;"));
        assertTrue(source.contains("token.byteOffset = 34u;"));
    }

    @Test public void allComparisonsAndFloatBitValuesArePreserved() throws Exception {
        p.pattern = String.join("\n",
                "0:i16 >= -3",
                "2:i16 out -10 10",
                "4:u32 = 0xDEADBEEF",
                "8:u32 bit_eq 0x0F0F0F0F",
                "12:u32 bit_ne 0x00FF00FF",
                "16:f32 = nan",
                "20:f32 bit_eq -0.0",
                "24:f32 bit_ne +inf",
                "28:f64 = -0x0.0p0",
                "36:f64 out -1.5 2.5e-3");
        String source = CppPatternGroupRecipe.generate(p);
        assertTrue(source.contains("token.compare = gg::search::Compare::Ge;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::OutOfRange;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::BitEqual;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::BitNotEqual;"));
        assertTrue(source.contains("token.first.emplace<std::uint32_t>(static_cast<std::uint32_t>(3735928559ULL));"));
        assertTrue(source.contains("token.first.emplace<float>(std::numeric_limits<float>::quiet_NaN());"));
        assertTrue(source.contains("token.first.emplace<float>(-0x0.0p0f);"));
        assertTrue(source.contains("token.first.emplace<float>(std::numeric_limits<float>::infinity());"));
        assertTrue(source.contains("token.first.emplace<double>(-0x0.0p0);"));
        assertTrue(source.contains("token.first.emplace<double>(-0x1.8p0);"));
        assertTrue(source.contains("token.second.emplace<double>(0x1.47ae147ae147bp-9);"));
        assertTrue(source.contains("token.byteOffset = 36u;"));
    }

    @Test public void strideUsesExplicitOverloadAndReadOnlyIsOptIn() throws Exception {
        p.includeReadOnly = true;
        p.alignment = "stride";
        p.stride = "8";
        String source = CppPatternGroupRecipe.generate(p);
        assertTrue(source.contains("constexpr std::uint32_t kStride = 8u;"));
        assertTrue(source.contains("spec.stride = recipe::kStride;"));
        assertTrue(source.contains("bool complete"));
        assertTrue(source.contains("space.includeReadOnly();"));
        assertTrue(source.contains(
                "GG_TRY(search, gg::search::Session::beginPattern(std::move(space), pattern, gg::Alignment::Stride, recipe::kStride, spec.limits));"));
        assertFalse(source.contains("beginBytes"));
        assertFalse(source.contains("writeVerified"));
        for (String alignment : new String[]{"byte", "byte", "natural", "natural"}) {
            p.alignment = alignment;
            String out = CppPatternGroupRecipe.generate(p);
            assertFalse(out.contains("kStride"));
            assertFalse(out.contains("spec.stride"));
        }
        p.alignment = "stride";
        p.stride = "0";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_STRIDE).contains("步长"));
    }

    @Test public void gapsCommentsAliasesHexOffsetsAndBoundaryMinimumsAreAccepted() throws Exception {
        p.pattern = "# lead\n\n  0x0 : u8 == 0 // trailing\r\n 0x10:i64 >= -128\n";
        String source = CppPatternGroupRecipe.generate(p);
        assertTrue(source.contains("constexpr std::size_t kTokenCount = 2;"));
        assertTrue(source.contains("constexpr std::uint32_t kSpanBytes = 24u;"));
        assertTrue(source.contains("token.byteOffset = 16u;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::Eq;"));
        assertTrue(source.contains("token.compare = gg::search::Compare::Ge;"));
        assertTrue(source.contains("token.first.emplace<std::int64_t>(static_cast<std::int64_t>(-128LL));"));
        p.pattern = "0:u64 = 18446744073709551615\n8:i64 = 9223372036854775807";
        source = CppPatternGroupRecipe.generate(p);
        assertTrue(source.contains("token.first.emplace<std::int64_t>(static_cast<std::int64_t>(9223372036854775807LL));"));
        p.pattern = "0:f64 in -inf inf";
        assertTrue(CppPatternGroupRecipe.generate(p).contains("token.second.emplace<double>(std::numeric_limits<double>::infinity());"));
    }

    @Test public void malformedOrUnsafeGroupsAreRejectedBeforeCodeGeneration() {
        p.pattern = "";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("至少"));
        p.pattern = "4:u32 = 1";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("偏移必须为 0"));
        p.pattern = "0:u32 = 1\n3:u8 = 2";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("重叠"));
        p.pattern = "0:u32 = 1\n8:u8 = 2\n4:u8 = 3";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("重叠或未递增"));
        StringBuilder many = new StringBuilder("0:u32 = 1");
        for (int index = 1; index <= 64; ++index) many.append("\n").append(index * 4).append(":u32 = 2");
        p.pattern = many.toString();
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("最多 64"));
        p.pattern = "0:u32 = 1\n0x" + "10000" + ":u8 = 0";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("超过"));
        p.pattern = "0:u128 = 1";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("类型无效"));
        p.pattern = "0:u32 like 1";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("比较符无效"));
        p.pattern = "0:u32";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("缺少"));
        p.pattern = "0:u32 in 1 2 3";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("需要 2 个值"));
        p.pattern = "0:u32 = 1 2";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("需要 1 个值"));
        p.pattern = "0:i8 = 128";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("超出范围"));
        p.pattern = "0:u8 = -1";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("超出范围"));
        p.pattern = "0:u32 = 4294967296";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("超出范围"));
        p.pattern = "0:u64 = 18446744073709551616";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("超出范围"));
        p.pattern = "0:i64 = -9223372036854775809";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("超出范围"));
        p.pattern = "0:u32 = 12x";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("整数仅支持"));
        p.pattern = "0:f32 = 1e100";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("超出 float"));
        p.pattern = "0:f32 = nope";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("不是有效的 float"));
        p.pattern = "0:f32 in 2 1";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("下界"));
        p.pattern = "0:f64 in nan 1";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("NaN"));
        p.pattern = "not-a-line";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_PATTERN).contains("格式"));
        p.pattern = "0:u32 = 1";
        p.alignment = "stride";
        p.stride = "0";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_STRIDE).contains("步长"));
        p.alignment = "natural";
        p.maxHits = "0";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_MAX_HITS).contains("候选上限"));
        p.maxHits = "4096";
        p.maxBytes = "-1";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_MAX_BYTES).contains("最大读取字节"));
        p.maxBytes = "268435456";
        p.deadlineMs = "60001";
        assertTrue(fails(p, CppPatternGroupRecipe.FIELD_DEADLINE_MS).contains("截止时间"));
    }

    @Test public void periodicAndNumberControlPlansAreRejected() throws Exception {
        CppControlRecipe.Plan periodic = new CppControlRecipe.Plan("", "", "", "", false, 100, 0, 0);
        CppBaseOffsetRecipe.ValidationException timing = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppPatternGroupRecipe.generate(p, periodic));
        assertEquals(CppControlRecipe.TIMING, timing.field);
        CppControlRecipe.Plan number = new CppControlRecipe.Plan("", "", "", "", true, 0, 0, 0);
        CppBaseOffsetRecipe.ValidationException control = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class,
                () -> CppPatternGroupRecipe.generate(p, number));
        assertEquals(CppControlRecipe.NUMBER, control.field);
        assertNotNull(CppPatternGroupRecipe.generate(p, new CppControlRecipe.Plan("", "", "", "", false, 0, 0, 0)));
    }
}
