package mituran.gglua.tool.cppstudio;

import java.math.BigInteger;
import java.util.Locale;

import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;

/**
 * Generates a typed, bounded {@code ggsearch.h} value-search recipe.
 *
 * <p>A write is emitted only for an integer {@code Eq} search over writable
 * module mappings. Every other combination produces a read-only report.
 * The generated code also refuses to write unless the summary is complete,
 * has no more matches and has exactly one candidate.</p>
 */
final class CppMemorySearchRecipe {
    static final String FIELD_TYPE = "type";
    static final String FIELD_COMPARE = "compare";
    static final String FIELD_VALUE = "value";
    static final String FIELD_LOW = "low";
    static final String FIELD_HIGH = "high";
    static final String FIELD_INCLUDE_READ_ONLY = "includeReadOnly";
    static final String FIELD_ALIGNMENT = "alignment";
    static final String FIELD_STRIDE = "stride";
    static final String FIELD_MAX_HITS = "maxHits";
    static final String FIELD_MAX_BYTES = "maxBytes";
    static final String FIELD_DEADLINE_MS = "deadlineMs";
    static final String FIELD_WRITE = "write";
    static final String FIELD_NAME = CppBaseOffsetRecipe.FIELD_NAME;
    static final String FIELD_LIBRARY = CppBaseOffsetRecipe.FIELD_LIBRARY;
    static final String FIELD_NEW_VALUE = CppBaseOffsetRecipe.FIELD_NEW_VALUE;

    // Must match ggsearch.h: kDefault*/kHard* limits.
    static final int DEFAULT_MAX_HITS = 4096;
    static final int HARD_MAX_HITS = 65536;
    static final long DEFAULT_MAX_BYTES = 256L * 1024 * 1024;
    static final long HARD_MAX_BYTES = 2048L * 1024 * 1024;
    static final long DEFAULT_DEADLINE_MS = 3000;
    static final long HARD_MAX_DEADLINE_MS = 60000;

    /** Order and spelling mirror ggtool::search::ValueType and its Value variant. */
    enum Type {
        I8("i8", "I8", "std::int8_t", 8, true, false),
        U8("u8", "U8", "std::uint8_t", 8, false, false),
        I16("i16", "I16", "std::int16_t", 16, true, false),
        U16("u16", "U16", "std::uint16_t", 16, false, false),
        I32("i32", "I32", "std::int32_t", 32, true, false),
        U32("u32", "U32", "std::uint32_t", 32, false, false),
        I64("i64", "I64", "std::int64_t", 64, true, false),
        U64("u64", "U64", "std::uint64_t", 64, false, false),
        F32("f32", "F32", "float", 32, false, true),
        F64("f64", "F64", "double", 64, false, true);

        final String key, cppName, cppType;
        final int bits;
        final boolean signed, floating;

        Type(String key, String cppName, String cppType, int bits, boolean signed, boolean floating) {
            this.key = key;
            this.cppName = cppName;
            this.cppType = cppType;
            this.bits = bits;
            this.signed = signed;
            this.floating = floating;
        }

        boolean integer() { return !floating; }

        static Type parse(String raw, String field) throws ValidationException {
            String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            for (Type type : values())
                if (type.key.equals(value) || type.cppName.toLowerCase(Locale.ROOT).equals(value)) return type;
            throw new ValidationException(field, "数据类型无效，可选 i8、u8、i16、u16、i32、u32、i64、u64、f32、f64");
        }
    }

    /** All comparisons exposed by ggsearch.h. Only EQ is eligible for a write. */
    enum Compare {
        EQ("eq", "Eq", false), NE("ne", "Ne", false),
        LT("lt", "Lt", false), LE("le", "Le", false),
        GT("gt", "Gt", false), GE("ge", "Ge", false),
        IN_RANGE("in_range", "InRange", true), OUT_OF_RANGE("out_of_range", "OutOfRange", true),
        BIT_EQUAL("bit_equal", "BitEqual", false), BIT_NOT_EQUAL("bit_not_equal", "BitNotEqual", false);

        final String key, cppName;
        final boolean range;

        Compare(String key, String cppName, boolean range) {
            this.key = key;
            this.cppName = cppName;
            this.range = range;
        }

        static Compare parse(String raw, String field) throws ValidationException {
            String value = raw == null ? "" : raw.trim().replace("-", "_").toLowerCase(Locale.ROOT);
            String compact = value.replace("_", "");
            for (Compare compare : values())
                if (compare.key.equals(value) || compare.key.replace("_", "").equals(compact)
                        || compare.cppName.toLowerCase(Locale.ROOT).equals(compact)) return compare;
            throw new ValidationException(field, "比较条件无效，可选 eq、ne、lt、le、gt、ge、in_range、out_of_range、bit_equal、bit_not_equal");
        }
    }

    enum Alignment {
        NATURAL("natural", "Natural"), BYTE("byte", "Byte"), STRIDE("stride", "Stride");

        final String key, cppName;

        Alignment(String key, String cppName) {
            this.key = key;
            this.cppName = cppName;
        }

        static Alignment parse(String raw, String field) throws ValidationException {
            String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            for (Alignment alignment : values())
                if (alignment.key.equals(value) || alignment.cppName.toLowerCase(Locale.ROOT).equals(value))
                    return alignment;
            throw new ValidationException(field, "对齐方式无效，可选 natural、byte、stride");
        }
    }

    static final class Params {
        String name = "值搜索修改";
        String library = "libvmpfixture.so";
        String type = "u32";
        String compare = "eq";
        String value = "1121";
        String low = "1121";
        String high = "1121";
        boolean includeReadOnly = false;
        String alignment = "natural";
        String stride = "1";
        String maxHits = Integer.toString(DEFAULT_MAX_HITS);
        String maxBytes = Long.toString(DEFAULT_MAX_BYTES);
        String deadlineMs = Long.toString(DEFAULT_DEADLINE_MS);
        boolean write = true;
        String newValue = "0x00C0FFEE";
    }

    static final class Value {
        final String cpp;
        final BigInteger integer;
        final double number;
        final boolean floating;

        Value(String cpp, BigInteger integer, double number, boolean floating) {
            this.cpp = cpp;
            this.integer = integer;
            this.number = number;
            this.floating = floating;
        }
    }

    private CppMemorySearchRecipe() {}

    static String generate(Params p) throws ValidationException {
        return generate(p, null);
    }

    static String generate(Params p, CppControlRecipe.Plan plan) throws ValidationException {
        if (p == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        if (plan != null) {
            if (plan.intervalMs != 0)
                throw new ValidationException(CppControlRecipe.TIMING,
                        "值搜索只支持启用一次或控件事件。首次写入后原搜索值会改变，周期重复将不再匹配。");
            if (plan.fromControl)
                throw new ValidationException(CppControlRecipe.NUMBER,
                        "新版值搜索只支持固定新值，不使用悬浮窗数值控件。");
        }
        requiredText(p.name, FIELD_NAME, "模块名称", 80);
        String library = requiredText(p.library, FIELD_LIBRARY, "库名或已加载路径", 240);
        Type type = Type.parse(p.type, FIELD_TYPE);
        Compare compare = Compare.parse(p.compare, FIELD_COMPARE);
        Value first, second = null;
        if (compare.range) {
            first = value(p.low, type, FIELD_LOW, "区间下界");
            second = value(p.high, type, FIELD_HIGH, "区间上界");
            requireOrdered(first, second);
        } else {
            first = value(p.value, type, FIELD_VALUE, "搜索值");
        }
        Alignment alignment = Alignment.parse(p.alignment, FIELD_ALIGNMENT);
        long stride = 0;
        if (alignment == Alignment.STRIDE)
            stride = limit(p.stride, FIELD_STRIDE, "对齐步长", 1, 0xFFFFFFFFL);
        int maxHits = (int) limit(p.maxHits, FIELD_MAX_HITS, "候选上限", 1, HARD_MAX_HITS);
        long maxBytes = limit(p.maxBytes, FIELD_MAX_BYTES, "最大读取字节", 0, HARD_MAX_BYTES);
        long deadlineMs = limit(p.deadlineMs, FIELD_DEADLINE_MS, "截止时间", 0, HARD_MAX_DEADLINE_MS);
        String next = null;
        boolean write = p.write;
        if (write) {
            if (type.floating)
                throw new ValidationException(FIELD_WRITE, "浮点搜索只生成只读报告；如需修改请使用整数类型");
            if (compare != Compare.EQ)
                throw new ValidationException(FIELD_WRITE, "只有整数 Eq 搜索会生成写入；其他条件请关闭修改");
            if (p.includeReadOnly)
                throw new ValidationException(FIELD_WRITE, "包含只读映射的搜索只生成只读报告；修改请只搜索可写映射");
            next = integerLiteral(type, integer(p.newValue, type, FIELD_NEW_VALUE, "固定新值"));
        }

        if (write) {
            // The common integer-Eq edit uses the ergonomic layer. Its checks
            // are the same ones the long form spelled out here (writable
            // module only, complete + unique, old-value check, read-back).
            StringBuilder quick = new StringBuilder(1800);
            quick.append("#include \"ggsearch.h\"\n\n")
                    .append("#include <chrono>\n")
                    .append("#include <cstdint>\n")
                    .append("#include <string>\n\n")
                    .append("namespace gg = ggtool::script;\n")
                    .append("namespace gs = ggtool::search;\n\n")
                    .append("namespace recipe {\n")
                    .append("// 可修改参数 · 便捷 API：只搜可写映射；完整且唯一才修改，写入复核旧值并读回\n");
            if (plan != null) quick.append(plan.constants);
            quick.append("constexpr const char* kLibraryName = \"").append(quote(library)).append("\";\n")
                    .append("constexpr ").append(type.cppType).append(" kSearchValue = ").append(first.cpp).append(";\n")
                    .append("constexpr std::size_t kMaxHits = ").append(maxHits).append(";\n")
                    .append("constexpr std::uint64_t kMaxBytes = ").append(maxBytes).append("ULL;\n")
                    .append("constexpr std::uint64_t kDeadlineMs = ").append(deadlineMs).append("ULL;\n");
            if (alignment == Alignment.STRIDE)
                quick.append("constexpr std::uint32_t kStride = ").append(stride).append("u;\n");
            quick.append("constexpr ").append(type.cppType).append(" kNewValue = ").append(next).append(";\n")
                    .append("} // namespace recipe\n\n")
                    .append("gg::Result run(gg::Context&").append(plan == null ? "" : " ctx").append(") {\n");
            if (plan != null) quick.append(plan.guard);
            quick.append("    GG_TRY(library, gg::Library::find(recipe::kLibraryName));\n")
                    .append("    gg::memory::Options options;\n")
                    .append("    options.alignment = gs::Alignment::").append(alignment.cppName).append(";\n");
            if (alignment == Alignment.STRIDE)
                quick.append("    options.stride = recipe::kStride;\n");
            quick.append("    options.limits.maxHits = recipe::kMaxHits;\n")
                    .append("    options.limits.maxBytes = recipe::kMaxBytes;\n")
                    .append("    options.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);\n")
                    .append("    GG_TRY(change, gg::memory::replaceUnique<").append(type.cppType)
                    .append(">(library, recipe::kSearchValue, recipe::kNewValue, options));\n")
                    .append("    return gg::ok(\"candidate 1, updated \" + std::to_string(change.before)\n")
                    .append("                  + \" -> \" + std::to_string(change.after));\n")
                    .append("}\n\nGG_MODULE(run)\n");
            return quick.toString();
        }

        StringBuilder source = new StringBuilder(2600);
        source.append("#include \"ggsearch.h\"\n\n")
                .append("#include <chrono>\n")
                .append("#include <cstdint>\n")
                .append("#include <limits>\n")
                .append("#include <string>\n")
                .append("#include <utility>\n")
                .append("#include <variant>\n\n")
                .append("namespace gg = ggtool::script;\n")
                .append("namespace gs = ggtool::search;\n\n")
                .append("namespace recipe {\n")
                .append(write
                        ? "// 可修改参数 · ggsearch.h 内存搜索；仅在完整、唯一、整数 Eq 且未包含只读映射时修改\n"
                        : "// 可修改参数 · ggsearch.h 内存搜索（只读报告）\n");
        if (plan != null) source.append(plan.constants);
        source.append("constexpr const char* kLibraryName = \"").append(quote(library)).append("\";\n")
                .append("constexpr gs::ValueType kType = gs::ValueType::").append(type.cppName).append(";\n")
                .append("constexpr gs::Compare kCompare = gs::Compare::").append(compare.cppName).append(";\n");
        if (compare.range) {
            source.append("constexpr ").append(type.cppType).append(" kSearchLow = ").append(first.cpp).append(";\n")
                    .append("constexpr ").append(type.cppType).append(" kSearchHigh = ").append(second.cpp).append(";\n");
        } else {
            source.append("constexpr ").append(type.cppType).append(" kSearchValue = ").append(first.cpp).append(";\n");
        }
        source.append("constexpr std::size_t kMaxHits = ").append(maxHits).append(";\n")
                .append("constexpr std::uint64_t kMaxBytes = ").append(maxBytes).append("ULL;\n")
                .append("constexpr std::uint64_t kDeadlineMs = ").append(deadlineMs).append("ULL;\n");
        if (alignment == Alignment.STRIDE)
            source.append("constexpr std::uint32_t kStride = ").append(stride).append("u;\n");
        if (write)
            source.append("constexpr ").append(type.cppType).append(" kNewValue = ").append(next).append(";\n");
        source.append("} // namespace recipe\n\n")
                .append("gg::Result run(gg::Context&").append(plan == null ? "" : " ctx").append(") {\n");
        if (plan != null) source.append(plan.guard);
        source.append("    GG_TRY(library, gg::Library::find(recipe::kLibraryName));\n")
                .append("    gs::SearchSpec spec;\n")
                .append("    spec.type = recipe::kType;\n")
                .append("    spec.condition.compare = recipe::kCompare;\n");
        if (compare.range) {
            source.append("    spec.condition.first = gs::Value{recipe::kSearchLow};\n")
                    .append("    spec.condition.second = gs::Value{recipe::kSearchHigh};\n");
        } else {
            source.append("    spec.condition.first = gs::Value{recipe::kSearchValue};\n");
        }
        source.append("    spec.alignment = gs::Alignment::").append(alignment.cppName).append(";\n");
        if (alignment == Alignment.STRIDE)
            source.append("    spec.stride = recipe::kStride;\n");
        source.append("    spec.limits.maxHits = recipe::kMaxHits;\n")
                .append("    spec.limits.maxBytes = recipe::kMaxBytes;\n")
                .append("    spec.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);\n")
                .append("    auto space = gs::SearchSpace::module(library);\n");
        if (p.includeReadOnly)
            source.append("    space.includeReadOnly();\n");
        source.append("    GG_TRY(search, gs::Session::begin(std::move(space), spec));\n")
                .append("    const auto summary = search.summary();\n")
                .append("    const bool complete = summary.completeness == gs::Completeness::Complete\n")
                .append("            && summary.moreMatches == gs::MoreMatches::No\n")
                .append("            && summary.stopReason == gs::StopReason::Complete;\n")
                .append("    if (!complete)\n")
                .append("        return gg::ok(\"partial search: candidates \" + std::to_string(summary.currentCount)\n")
                .append("                + \", stopReason \" + std::to_string(static_cast<unsigned>(summary.stopReason)));\n");
        if (!write) {
            source.append("    return gg::ok(\"search complete: candidates \" + std::to_string(summary.currentCount));\n");
        } else {
            source.append("    if (summary.currentCount == 0)\n")
                    .append("        return gg::fail(gg::Code::NoCandidate, \"candidates 0\");\n")
                    .append("    if (summary.currentCount != 1)\n")
                    .append("        return gg::fail(gg::Code::Multiple, \"candidates \" + std::to_string(summary.currentCount));\n")
                    .append("    GG_TRY(pageResult, search.page(0, 1));\n")
                    .append("    if (pageResult.hits.size() != 1)\n")
                    .append("        return gg::fail(gg::Code::Internal, \"search result changed before write\");\n")
                    .append("    const auto& hit = pageResult.hits.front();\n")
                    .append("    GG_TRY(change, gg::Address<").append(type.cppType).append(">(library, hit.address)\n")
                    .append("            .patch(std::get<").append(type.cppType).append(">(hit.value), recipe::kNewValue));\n")
                    .append("    return gg::ok(\"candidate 1, updated \" + std::to_string(change.before)\n")
                    .append("                  + \" -> \" + std::to_string(change.after));\n");
        }
        source.append("}\n\nGG_MODULE(run)\n");
        return source.toString();
    }

    static Value value(String raw, Type type, String field, String label) throws ValidationException {
        if (type.floating) return floating(raw, type, field, label);
        BigInteger parsed = integer(raw, type, field, label);
        return new Value(integerLiteral(type, parsed), parsed, 0, false);
    }

    private static BigInteger integer(String raw, Type type, String field, String label) throws ValidationException {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) throw new ValidationException(field, label + "不能为空");
        boolean hexadecimal = text.startsWith("0x") || text.startsWith("0X");
        BigInteger parsed;
        if (hexadecimal) {
            String digits = text.substring(2);
            if (digits.isEmpty() || !digits.matches("[0-9a-fA-F]+"))
                throw new ValidationException(field, label + "含有非法十六进制字符");
            parsed = new BigInteger(digits, 16);
            BigInteger unsignedMax = BigInteger.ONE.shiftLeft(type.bits).subtract(BigInteger.ONE);
            if (parsed.compareTo(unsignedMax) > 0)
                throw new ValidationException(field, label + "超出 " + type.bits + " 位范围，最大为 0x"
                        + unsignedMax.toString(16).toUpperCase(Locale.ROOT));
            if (type.signed && parsed.testBit(type.bits - 1))
                parsed = parsed.subtract(BigInteger.ONE.shiftLeft(type.bits));
            return parsed;
        }
        if (!text.matches("-?[0-9]+"))
            throw new ValidationException(field, label + "仅支持十进制或 0x 十六进制整数");
        if (text.startsWith("-") && !type.signed)
            throw new ValidationException(field, label + "不能为负数");
        parsed = new BigInteger(text, 10);
        BigInteger minimum = type.signed ? BigInteger.ONE.shiftLeft(type.bits - 1).negate() : BigInteger.ZERO;
        BigInteger maximum = type.signed
                ? BigInteger.ONE.shiftLeft(type.bits - 1).subtract(BigInteger.ONE)
                : BigInteger.ONE.shiftLeft(type.bits).subtract(BigInteger.ONE);
        if (parsed.compareTo(minimum) < 0 || parsed.compareTo(maximum) > 0)
            throw new ValidationException(field, label + "超出范围，最小为 " + minimum + "，最大为 " + maximum);
        return parsed;
    }

    private static String integerLiteral(Type type, BigInteger value) {
        if (type.signed) {
            if (type.bits == 64 && value.equals(BigInteger.ONE.shiftLeft(63).negate()))
                return "static_cast<" + type.cppType + ">(-9223372036854775807LL - 1)";
            return "static_cast<" + type.cppType + ">(" + value + "LL)";
        }
        return "static_cast<" + type.cppType + ">(" + value + "ULL)";
    }

    private static Value floating(String raw, Type type, String field, String label) throws ValidationException {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) throw new ValidationException(field, label + "不能为空");
        boolean f32 = type == Type.F32;
        String name = f32 ? "float" : "double";
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.equals("nan") || lower.equals("+nan") || lower.equals("-nan"))
            return new Value("std::numeric_limits<" + name + ">::quiet_NaN()", null, Double.NaN, true);
        if (lower.equals("inf") || lower.equals("+inf") || lower.equals("infinity") || lower.equals("+infinity")
                || lower.equals("-inf") || lower.equals("-infinity")) {
            String infinity = "std::numeric_limits<" + name + ">::infinity()";
            boolean negative = lower.startsWith("-");
            return new Value(negative ? "-" + infinity : infinity, null,
                    negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY, true);
        }
        try {
            if (f32) {
                float parsed = Float.parseFloat(text);
                if (!Float.isFinite(parsed))
                    throw new ValidationException(field, label + "超出 F32 范围");
                return new Value(Float.toString(parsed) + "f", null, parsed, true);
            }
            double parsed = Double.parseDouble(text);
            if (!Double.isFinite(parsed))
                throw new ValidationException(field, label + "超出 F64 范围");
            return new Value(Double.toString(parsed), null, parsed, true);
        } catch (NumberFormatException error) {
            throw new ValidationException(field, label + "不是有效的 " + (f32 ? "F32" : "F64") + " 浮点数");
        }
    }

    private static void requireOrdered(Value low, Value high) throws ValidationException {
        if (low.floating) {
            if (Double.isNaN(low.number)) throw new ValidationException(FIELD_LOW, "区间下界不能为 NaN");
            if (Double.isNaN(high.number)) throw new ValidationException(FIELD_HIGH, "区间上界不能为 NaN");
            if (low.number > high.number) throw new ValidationException(FIELD_HIGH, "区间下界不能大于上界");
        } else if (low.integer.compareTo(high.integer) > 0) {
            throw new ValidationException(FIELD_HIGH, "区间下界不能大于上界");
        }
    }

    static long limit(String raw, String field, String label, long minimum, long maximum)
            throws ValidationException {
        String text = raw == null ? "" : raw.trim();
        if (!text.matches("[0-9]+"))
            throw new ValidationException(field, label + "请输入十进制整数");
        BigInteger parsed = new BigInteger(text, 10);
        if (parsed.compareTo(BigInteger.valueOf(minimum)) < 0
                || parsed.compareTo(BigInteger.valueOf(maximum)) > 0)
            throw new ValidationException(field, label + "需为 " + minimum + "～" + maximum
                    + (minimum == 0 ? "（0 表示使用内置默认）" : ""));
        return parsed.longValue();
    }
}
