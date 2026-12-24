package mituran.gglua.tool.cppstudio;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;

/**
 * Read-only authoring for the typed {@code gg::search::Pattern}/{@code gg::search::PatternToken}
 * group API in {@code ggsearch.h}.
 *
 * <p>The workbench parses a small, deliberately separate authoring syntax into
 * exact typed C++ initializers. Generated C++ never parses the form text. One
 * {@code Session::beginPattern} scans each window once for every token.</p>
 */
final class CppPatternGroupRecipe {
    static final String FIELD_NAME = CppBaseOffsetRecipe.FIELD_NAME;
    static final String FIELD_LIBRARY = CppBaseOffsetRecipe.FIELD_LIBRARY;
    static final String FIELD_PATTERN = "pattern";
    static final String FIELD_INCLUDE_READ_ONLY = CppMemorySearchRecipe.FIELD_INCLUDE_READ_ONLY;
    static final String FIELD_ALIGNMENT = CppMemorySearchRecipe.FIELD_ALIGNMENT;
    static final String FIELD_STRIDE = CppMemorySearchRecipe.FIELD_STRIDE;
    static final String FIELD_MAX_HITS = CppMemorySearchRecipe.FIELD_MAX_HITS;
    static final String FIELD_MAX_BYTES = CppMemorySearchRecipe.FIELD_MAX_BYTES;
    static final String FIELD_DEADLINE_MS = CppMemorySearchRecipe.FIELD_DEADLINE_MS;

    static final int MAX_TOKENS = 64;
    static final int MAX_PATTERN_BYTES = 65536;
    static final int MAX_INPUT_CHARS = 16 * 1024;
    static final int DEFAULT_MAX_HITS = CppMemorySearchRecipe.DEFAULT_MAX_HITS;
    static final int HARD_MAX_HITS = CppMemorySearchRecipe.HARD_MAX_HITS;
    static final long DEFAULT_MAX_BYTES = CppMemorySearchRecipe.DEFAULT_MAX_BYTES;
    static final long HARD_MAX_BYTES = CppMemorySearchRecipe.HARD_MAX_BYTES;
    static final long DEFAULT_DEADLINE_MS = CppMemorySearchRecipe.DEFAULT_DEADLINE_MS;
    static final long HARD_MAX_DEADLINE_MS = CppMemorySearchRecipe.HARD_MAX_DEADLINE_MS;

    /** The ten shared ValueType values, with their generated C++ type names. */
    enum Kind {
        I8("i8", "std::int8_t", 1, true, false),
        U8("u8", "std::uint8_t", 1, false, false),
        I16("i16", "std::int16_t", 2, true, false),
        U16("u16", "std::uint16_t", 2, false, false),
        I32("i32", "std::int32_t", 4, true, false),
        U32("u32", "std::uint32_t", 4, false, false),
        I64("i64", "std::int64_t", 8, true, false),
        U64("u64", "std::uint64_t", 8, false, false),
        F32("f32", "float", 4, false, true),
        F64("f64", "double", 8, false, true);

        final String key;
        final String cppType;
        final int bytes;
        final boolean signed;
        final boolean floating;

        Kind(String key, String cppType, int bytes, boolean signed, boolean floating) {
            this.key = key;
            this.cppType = cppType;
            this.bytes = bytes;
            this.signed = signed;
            this.floating = floating;
        }

        static Kind parse(String raw, String field) throws ValidationException {
            String key = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            for (Kind kind : values()) if (kind.key.equals(key)) return kind;
            throw new ValidationException(field, "类型无效，可选 i8/u8/i16/u16/i32/u32/i64/u64/f32/f64");
        }
    }

    /** All ten shared Compare values; range needs two values, others exactly one. */
    enum Test {
        Eq("eq", "Eq", false, "=", "==", "eq"),
        Ne("ne", "Ne", false, "!=", "<>", "ne"),
        Lt("lt", "Lt", false, "<", "lt"),
        Le("le", "Le", false, "<=", "le"),
        Gt("gt", "Gt", false, ">", "gt"),
        Ge("ge", "Ge", false, ">=", "ge"),
        InRange("in", "InRange", true, "in", "inrange", "in_range", "range"),
        OutOfRange("out", "OutOfRange", true, "out", "outofrange", "out_of_range", "outside"),
        BitEqual("bit_eq", "BitEqual", false, "bit_eq", "biteq", "bit-eq", "&"),
        BitNotEqual("bit_ne", "BitNotEqual", false, "bit_ne", "bitne", "bit-ne", "!&");

        final String key;
        final String cppName;
        final boolean needsSecond;
        final String[] aliases;

        Test(String key, String cppName, boolean needsSecond, String... aliases) {
            this.key = key;
            this.cppName = cppName;
            this.needsSecond = needsSecond;
            this.aliases = aliases;
        }

        static Test parse(String raw, String field) throws ValidationException {
            String key = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            for (Test test : values())
                for (String alias : test.aliases) if (alias.equals(key)) return test;
            throw new ValidationException(field,
                    "比较符无效，可选 = == != <> < <= > >= in out bit_eq bit_ne");
        }
    }

    static final class Params {
        String name = "值组模式";
        String library = "libvmpfixture.so";
        String pattern = "0:U32 = 1121\n4:U16 = 555\n6:U16 = 0\n8:U32 < 80\n12:U32 >= 888";
        boolean includeReadOnly = false;
        String alignment = "natural";
        String stride = "1";
        String maxHits = Integer.toString(DEFAULT_MAX_HITS);
        String maxBytes = Long.toString(DEFAULT_MAX_BYTES);
        String deadlineMs = Long.toString(DEFAULT_DEADLINE_MS);
    }

    /** Bounded authoring preview; it is not a runtime candidate count. */
    static final class Summary {
        final int tokens;
        final int spanBytes;
        final String firstType;

        Summary(int tokens, int spanBytes, String firstType) {
            this.tokens = tokens;
            this.spanBytes = spanBytes;
            this.firstType = firstType;
        }
    }

    private static final class Literal {
        final String cpp;
        final BigInteger integer;
        final Float f32;
        final Double f64;

        Literal(String cpp, BigInteger integer, Float f32, Double f64) {
            this.cpp = cpp;
            this.integer = integer;
            this.f32 = f32;
            this.f64 = f64;
        }

        boolean isNan() {
            return (f32 != null && Float.isNaN(f32)) || (f64 != null && Double.isNaN(f64));
        }
    }

    private static final class Token {
        final int offset;
        final Kind kind;
        final Test test;
        final Literal first;
        final Literal second;

        Token(int offset, Kind kind, Test test, Literal first, Literal second) {
            this.offset = offset;
            this.kind = kind;
            this.test = test;
            this.first = first;
            this.second = second;
        }
    }

    private CppPatternGroupRecipe() {}

    static String generate(Params p) throws ValidationException {
        return generate(p, null);
    }

    static String generate(Params p, CppControlRecipe.Plan plan) throws ValidationException {
        if (p == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        if (plan != null) {
            if (plan.intervalMs != 0)
                throw new ValidationException(CppControlRecipe.TIMING,
                        "值组模式只支持启用一次或控件事件，不支持周期执行。");
            if (plan.fromControl)
                throw new ValidationException(CppControlRecipe.NUMBER,
                        "值组模式使用固定类型化条件，不使用悬浮窗数值控件。");
        }
        requiredText(p.name, FIELD_NAME, "模块名称", 80);
        String library = requiredText(p.library, FIELD_LIBRARY, "库名或已加载路径", 240);
        List<Token> tokens = parseTokens(p.pattern);
        int spanBytes = tokens.get(tokens.size() - 1).offset
                + tokens.get(tokens.size() - 1).kind.bytes;
        CppMemorySearchRecipe.Alignment alignment =
                CppMemorySearchRecipe.Alignment.parse(p.alignment, FIELD_ALIGNMENT);
        long stride = 0;
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            stride = CppMemorySearchRecipe.limit(p.stride, FIELD_STRIDE, "对齐步长", 1, 0xFFFFFFFFL);
        int maxHits = (int) CppMemorySearchRecipe.limit(
                p.maxHits, FIELD_MAX_HITS, "候选上限", 1, HARD_MAX_HITS);
        long maxBytes = CppMemorySearchRecipe.limit(
                p.maxBytes, FIELD_MAX_BYTES, "最大读取字节", 0, HARD_MAX_BYTES);
        long deadlineMs = CppMemorySearchRecipe.limit(
                p.deadlineMs, FIELD_DEADLINE_MS, "截止时间", 0, HARD_MAX_DEADLINE_MS);

        Kind first = tokens.get(0).kind;
        StringBuilder source = new StringBuilder(8192 + tokens.size() * 260);
        source.append("#include \"ggsearch.h\"\n\n")
                .append("#include <chrono>\n")
                .append("#include <cstdint>\n")
                .append("#include <limits>\n")
                .append("#include <string>\n")
                .append("#include <utility>\n\n")
                .append("namespace gg = ggtool::script;\n")
                .append("namespace recipe {\n")
                .append("// 可修改参数 · ggsearch.h 类型化值组（单次窗口扫描；只读报告，永不写入）\n");
        if (plan != null) source.append(plan.constants);
        source.append("constexpr const char* kLibraryName = \"").append(quote(library)).append("\";\n")
                .append("constexpr std::size_t kMaxHits = ").append(maxHits).append(";\n")
                .append("constexpr std::uint64_t kMaxBytes = ").append(maxBytes).append("ULL;\n")
                .append("constexpr std::uint64_t kDeadlineMs = ").append(deadlineMs).append("ULL;\n")
                .append("constexpr std::size_t kTokenCount = ").append(tokens.size()).append(";\n")
                .append("constexpr std::uint32_t kSpanBytes = ").append(spanBytes).append("u;\n");
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            source.append("constexpr std::uint32_t kStride = ").append(stride).append("u;\n");
        source.append("} // namespace recipe\n\n")
                .append("gg::Result run(gg::Context&").append(plan == null ? "" : " ctx").append(") {\n");
        if (plan != null) source.append(plan.guard);
        source.append("    GG_TRY(library, gg::Library::find(recipe::kLibraryName));\n")
                .append("    gg::search::Pattern pattern;\n")
                .append("    pattern.spanBytes = recipe::kSpanBytes;\n")
                .append("    pattern.tokens.reserve(recipe::kTokenCount);\n");
        for (int index = 0; index < tokens.size(); ++index) {
            Token token = tokens.get(index);
            source.append("    {\n")
                    .append("        gg::search::PatternToken token{};\n")
                    .append("        token.byteOffset = ").append(token.offset).append("u;\n")
                    .append("        token.type = gg::search::ValueType::").append(token.kind.name()).append(";\n")
                    .append("        token.compare = gg::search::Compare::").append(token.test.cppName).append(";\n")
                    .append("        token.first.emplace<").append(token.kind.cppType).append(">(")
                    .append(token.first.cpp).append(");\n");
            if (token.second != null)
                source.append("        token.second.emplace<").append(token.kind.cppType).append(">(")
                        .append(token.second.cpp).append(");\n");
            source.append("        pattern.tokens.push_back(token);\n")
                    .append("    }\n");
        }
        source.append("    gg::Limits limits;\n")
                .append("    limits.maxHits = recipe::kMaxHits;\n")
                .append("    limits.maxBytes = recipe::kMaxBytes;\n")
                .append("    limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);\n")
                .append("    gg::search::SearchSpec spec;\n")
                .append("    spec.type = gg::search::ValueType::").append(first.name()).append(";\n")
                .append("    spec.alignment = gg::Alignment::").append(alignment.cppName).append(";\n");
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            source.append("    spec.stride = recipe::kStride;\n");
        source.append("    spec.limits = limits;\n")
                .append("    auto space = gg::search::SearchSpace::module(library);\n");
        if (p.includeReadOnly) source.append("    space.includeReadOnly();\n");
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE) {
            source.append("    GG_TRY(search, gg::search::Session::beginPattern(std::move(space), pattern, gg::Alignment::Stride, recipe::kStride, spec.limits));\n");
        } else {
            source.append("    GG_TRY(search, gg::search::Session::beginPattern(std::move(space), pattern, spec.alignment, spec.limits));\n");
        }
        source.append("    const auto summary = search.summary();\n")
                .append("    const bool complete = summary.completeness == gg::search::Completeness::Complete\n")
                .append("            && summary.moreMatches == gg::search::MoreMatches::No\n")
                .append("            && summary.stopReason == gg::search::StopReason::Complete;\n")
                .append("    if (!complete)\n")
                .append("        return gg::ok(\"pattern group partial: candidates \" + std::to_string(summary.currentCount)\n")
                .append("                + \", stopReason \" + std::to_string(static_cast<unsigned>(summary.stopReason))\n")
                .append("                + \"; report only, not written\");\n")
                .append("    return gg::ok(\"pattern group complete: candidates \" + std::to_string(summary.currentCount)\n")
                .append("            + \"; report only, not written\");\n")
                .append("}\n\nGG_MODULE(run)\n");
        return source.toString();
    }

    static Summary summarize(Params p) throws ValidationException {
        if (p == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        List<Token> tokens = parseTokens(p.pattern);
        Token last = tokens.get(tokens.size() - 1);
        return new Summary(tokens.size(), last.offset + last.kind.bytes, tokens.get(0).kind.key);
    }

    private static List<Token> parseTokens(String source) throws ValidationException {
        if (source == null) throw new ValidationException(FIELD_PATTERN, "值组条件不能为空");
        if (source.length() > MAX_INPUT_CHARS)
            throw new ValidationException(FIELD_PATTERN, "值组条件文本过长，最多 " + MAX_INPUT_CHARS + " 字符");
        List<Token> tokens = new ArrayList<>();
        String[] lines = source.split("\\r?\\n", -1);
        for (int lineIndex = 0; lineIndex < lines.length; ++lineIndex) {
            String line = stripComment(lines[lineIndex]).trim();
            if (line.isEmpty()) continue;
            int lineNumber = lineIndex + 1;
            if (tokens.size() >= MAX_TOKENS)
                throw new ValidationException(FIELD_PATTERN, "最多 " + MAX_TOKENS + " 个值组条件（第 " + lineNumber + " 行）");
            int colon = line.indexOf(':');
            if (colon <= 0)
                throw new ValidationException(FIELD_PATTERN,
                        "第 " + lineNumber + " 行格式应为 偏移:类型 比较 值 [第二值]");
            int offset;
            try {
                offset = parseOffset(line.substring(0, colon));
            } catch (IllegalArgumentException invalid) {
                throw new ValidationException(FIELD_PATTERN, "第 " + lineNumber + " 行偏移无效：" + invalid.getMessage());
            }
            String[] parts = line.substring(colon + 1).trim().split("\\s+");
            if (parts.length < 3)
                throw new ValidationException(FIELD_PATTERN,
                        "第 " + lineNumber + " 行缺少比较符或值；格式为 偏移:类型 比较 值 [第二值]");
            Kind kind = Kind.parse(parts[0], FIELD_PATTERN);
            Test test = Test.parse(parts[1], FIELD_PATTERN);
            int expected = test.needsSecond ? 4 : 3;
            if (parts.length != expected)
                throw new ValidationException(FIELD_PATTERN, "第 " + lineNumber + " 行 " + test.key
                        + " " + kind.key + " 需要 " + (expected - 2) + " 个值，实际 " + (parts.length - 2) + " 个");
            Literal first;
            Literal second = null;
            try {
                first = parseLiteral(kind, parts[2]);
                if (test.needsSecond) second = parseLiteral(kind, parts[3]);
            } catch (IllegalArgumentException invalid) {
                throw new ValidationException(FIELD_PATTERN, "第 " + lineNumber + " 行值无效：" + invalid.getMessage());
            }
            if (test.needsSecond && (first.isNan() || second.isNan() || compareLiteral(first, second) > 0))
                throw new ValidationException(FIELD_PATTERN, "第 " + lineNumber + " 行区间下界必须不大于上界，且不能为 NaN");
            if (tokens.isEmpty() && offset != 0)
                throw new ValidationException(FIELD_PATTERN, "首个条件（第 " + lineNumber + " 行）的偏移必须为 0");
            if (!tokens.isEmpty()) {
                Token previous = tokens.get(tokens.size() - 1);
                long previousEnd = (long) previous.offset + previous.kind.bytes;
                if (offset < previousEnd)
                    throw new ValidationException(FIELD_PATTERN, "第 " + lineNumber + " 行偏移 " + offset
                            + " 与前一条件重叠或未递增；前一条件结束于 " + previousEnd);
            }
            long end = (long) offset + kind.bytes;
            if (end > MAX_PATTERN_BYTES)
                throw new ValidationException(FIELD_PATTERN, "第 " + lineNumber + " 行结束偏移超过 " + MAX_PATTERN_BYTES + " 字节");
            tokens.add(new Token(offset, kind, test, first, second));
        }
        if (tokens.isEmpty()) throw new ValidationException(FIELD_PATTERN, "至少需要一个类型化值组条件");
        return Collections.unmodifiableList(tokens);
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        int slash = line.indexOf("//");
        int cut = line.length();
        if (hash >= 0) cut = Math.min(cut, hash);
        if (slash >= 0) cut = Math.min(cut, slash);
        return line.substring(0, cut);
    }

    private static int parseOffset(String raw) {
        String value = raw.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("缺少数字");
        boolean hex = value.startsWith("0x") || value.startsWith("0X");
        String digits = hex ? value.substring(2) : value;
        if (!digits.matches(hex ? "[0-9a-fA-F]+" : "[0-9]+"))
            throw new IllegalArgumentException("仅支持非负十进制或 0x 十六进制");
        BigInteger parsed = new BigInteger(digits, hex ? 16 : 10);
        if (parsed.compareTo(BigInteger.valueOf(MAX_PATTERN_BYTES)) > 0)
            throw new IllegalArgumentException("超出 " + MAX_PATTERN_BYTES);
        return parsed.intValue();
    }

    private static Literal parseLiteral(Kind kind, String raw) {
        if (!kind.floating) return parseInteger(kind, raw);
        if (kind == Kind.F32) return parseF32(raw);
        return parseF64(raw);
    }

    private static Literal parseInteger(Kind kind, String raw) {
        String value = raw.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("缺少整数");
        boolean negative = false;
        if (value.startsWith("-")) {
            negative = true;
            value = value.substring(1);
            if (value.isEmpty()) throw new IllegalArgumentException("缺少数字");
        }
        boolean hex = value.startsWith("0x") || value.startsWith("0X");
        String digits = hex ? value.substring(2) : value;
        if (digits.isEmpty() || !digits.matches(hex ? "[0-9a-fA-F]+" : "[0-9]+"))
            throw new IllegalArgumentException("整数仅支持十进制或 0x 十六进制");
        BigInteger parsed = new BigInteger(digits, hex ? 16 : 10);
        if (negative) parsed = parsed.negate();
        BigInteger minimum = minimum(kind), maximum = maximum(kind);
        if (parsed.compareTo(minimum) < 0 || parsed.compareTo(maximum) > 0)
            throw new IllegalArgumentException(kind.key + " 超出范围 [" + minimum + ", " + maximum + "]");
        String cpp;
        if (kind == Kind.I64) {
            if (parsed.equals(minimum)) cpp = "(-9223372036854775807LL - 1LL)";
            else cpp = parsed.toString() + "LL";
        } else if (kind == Kind.U64) {
            cpp = parsed.toString() + "ULL";
        } else if (kind.signed) {
            if (parsed.equals(minimum)) cpp = "(" + parsed.add(BigInteger.ONE) + "LL - 1LL)";
            else cpp = parsed.toString() + "LL";
        } else {
            cpp = parsed.toString() + "ULL";
        }
        return new Literal("static_cast<" + kind.cppType + ">(" + cpp + ")", parsed, null, null);
    }

    private static BigInteger minimum(Kind kind) {
        switch (kind) {
            case I8: return BigInteger.valueOf(Byte.MIN_VALUE);
            case U8: return BigInteger.ZERO;
            case I16: return BigInteger.valueOf(Short.MIN_VALUE);
            case U16: return BigInteger.ZERO;
            case I32: return BigInteger.valueOf(Integer.MIN_VALUE);
            case U32: return BigInteger.ZERO;
            case I64: return BigInteger.valueOf(Long.MIN_VALUE);
            case U64: return BigInteger.ZERO;
            default: throw new IllegalArgumentException("不是整数类型");
        }
    }

    private static BigInteger maximum(Kind kind) {
        switch (kind) {
            case I8: return BigInteger.valueOf(Byte.MAX_VALUE);
            case U8: return BigInteger.valueOf(255);
            case I16: return BigInteger.valueOf(Short.MAX_VALUE);
            case U16: return BigInteger.valueOf(65535);
            case I32: return BigInteger.valueOf(Integer.MAX_VALUE);
            case U32: return BigInteger.valueOf(0xFFFFFFFFL);
            case I64: return BigInteger.valueOf(Long.MAX_VALUE);
            case U64: return new BigInteger("18446744073709551615");
            default: throw new IllegalArgumentException("不是整数类型");
        }
    }

    private static Literal parseF32(String raw) {
        String value = raw.trim(), lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("nan") || lower.equals("+nan") || lower.equals("-nan"))
            return new Literal("std::numeric_limits<float>::quiet_NaN()", null, Float.NaN, null);
        if (lower.equals("inf") || lower.equals("+inf") || lower.equals("infinity") || lower.equals("+infinity"))
            return new Literal("std::numeric_limits<float>::infinity()", null, Float.POSITIVE_INFINITY, null);
        if (lower.equals("-inf") || lower.equals("-infinity"))
            return new Literal("-std::numeric_limits<float>::infinity()", null, Float.NEGATIVE_INFINITY, null);
        try {
            float parsed = Float.parseFloat(value);
            if (Float.isNaN(parsed))
                return new Literal("std::numeric_limits<float>::quiet_NaN()", null, Float.NaN, null);
            if (Float.isInfinite(parsed)) throw new IllegalArgumentException("超出 float 范围；无穷请写 inf 或 -inf");
            return new Literal(Float.toHexString(parsed) + "f", null, parsed, null);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("不是有效的 float（支持十进制、十六进制浮点、inf、nan）");
        }
    }

    private static Literal parseF64(String raw) {
        String value = raw.trim(), lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("nan") || lower.equals("+nan") || lower.equals("-nan"))
            return new Literal("std::numeric_limits<double>::quiet_NaN()", null, null, Double.NaN);
        if (lower.equals("inf") || lower.equals("+inf") || lower.equals("infinity") || lower.equals("+infinity"))
            return new Literal("std::numeric_limits<double>::infinity()", null, null, Double.POSITIVE_INFINITY);
        if (lower.equals("-inf") || lower.equals("-infinity"))
            return new Literal("-std::numeric_limits<double>::infinity()", null, null, Double.NEGATIVE_INFINITY);
        try {
            double parsed = Double.parseDouble(value);
            if (Double.isNaN(parsed))
                return new Literal("std::numeric_limits<double>::quiet_NaN()", null, null, Double.NaN);
            if (Double.isInfinite(parsed)) throw new IllegalArgumentException("超出 double 范围；无穷请写 inf 或 -inf");
            return new Literal(Double.toHexString(parsed), null, null, parsed);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("不是有效的 double（支持十进制、十六进制浮点、inf、nan）");
        }
    }

    private static int compareLiteral(Literal left, Literal right) {
        if (left.integer != null) return left.integer.compareTo(right.integer);
        if (left.f32 != null) return left.f32 < right.f32 ? -1 : left.f32 > right.f32 ? 1 : 0;
        return left.f64 < right.f64 ? -1 : left.f64 > right.f64 ? 1 : 0;
    }
}
