package mituran.gglua.tool.cppstudio;

import java.util.Locale;

import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;

/**
 * Generates the M5 read-only byte-pattern recipe on top of {@code ggsearch.h}.
 *
 * <p>The authoring side parses hex/AOB or text exactly once with
 * {@link CppBytePatternParser}. The generated C++ contains only the resulting
 * byte and mask arrays and calls {@code gg::search::Session::beginBytes}; the raw form
 * text is never embedded or parsed in C++. Every variant is report-only.</p>
 */
final class CppBytePatternRecipe {
    static final String FIELD_NAME = CppBaseOffsetRecipe.FIELD_NAME;
    static final String FIELD_LIBRARY = CppBaseOffsetRecipe.FIELD_LIBRARY;
    static final String FIELD_INPUT_MODE = "inputMode";
    static final String FIELD_PATTERN = "pattern";
    static final String FIELD_INCLUDE_READ_ONLY = CppMemorySearchRecipe.FIELD_INCLUDE_READ_ONLY;
    static final String FIELD_ALIGNMENT = CppMemorySearchRecipe.FIELD_ALIGNMENT;
    static final String FIELD_STRIDE = CppMemorySearchRecipe.FIELD_STRIDE;
    static final String FIELD_MAX_HITS = CppMemorySearchRecipe.FIELD_MAX_HITS;
    static final String FIELD_MAX_BYTES = CppMemorySearchRecipe.FIELD_MAX_BYTES;
    static final String FIELD_DEADLINE_MS = CppMemorySearchRecipe.FIELD_DEADLINE_MS;

    static final int DEFAULT_MAX_HITS = CppMemorySearchRecipe.DEFAULT_MAX_HITS;
    static final int HARD_MAX_HITS = CppMemorySearchRecipe.HARD_MAX_HITS;
    static final long DEFAULT_MAX_BYTES = CppMemorySearchRecipe.DEFAULT_MAX_BYTES;
    static final long HARD_MAX_BYTES = CppMemorySearchRecipe.HARD_MAX_BYTES;
    static final long DEFAULT_DEADLINE_MS = CppMemorySearchRecipe.DEFAULT_DEADLINE_MS;
    static final long HARD_MAX_DEADLINE_MS = CppMemorySearchRecipe.HARD_MAX_DEADLINE_MS;

    /** Input forms exposed by the workbench; only hex is converted to a byte mask here. */
    enum InputMode {
        HEX("hex"), UTF8("utf8"), UTF16LE("utf16le");

        final String key;

        InputMode(String key) { this.key = key; }

        static InputMode parse(String raw, String field) throws ValidationException {
            String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT)
                    .replace("_", "-");
            if (value.equals("hex") || value.equals("aob")) return HEX;
            if (value.equals("utf8") || value.equals("utf-8")) return UTF8;
            if (value.equals("utf16le") || value.equals("utf-16le")
                    || value.equals("utf-16-le")) return UTF16LE;
            throw new ValidationException(field, "输入模式无效，可选 hex、utf8、utf16le");
        }
    }

    static final class Params {
        String name = "字节模式";
        String library = "libvmpfixture.so";
        String inputMode = "hex";
        String pattern = "DE A? ?? EF";
        boolean includeReadOnly = false;
        String alignment = "byte";
        String stride = "1";
        String maxHits = Integer.toString(DEFAULT_MAX_HITS);
        String maxBytes = Long.toString(DEFAULT_MAX_BYTES);
        String deadlineMs = Long.toString(DEFAULT_DEADLINE_MS);
    }

    /** Exact counts shown by the preview; independent of any runtime hit summary. */
    static final class PatternStats {
        final int bytes;
        final int exactBytes;
        final int wildcardBytes;
        final int fullWildcardBytes;
        final int nibbleWildcardBytes;
        final int wildcardNibbles;

        PatternStats(int bytes, int exactBytes, int wildcardBytes,
                     int fullWildcardBytes, int nibbleWildcardBytes, int wildcardNibbles) {
            this.bytes = bytes;
            this.exactBytes = exactBytes;
            this.wildcardBytes = wildcardBytes;
            this.fullWildcardBytes = fullWildcardBytes;
            this.nibbleWildcardBytes = nibbleWildcardBytes;
            this.wildcardNibbles = wildcardNibbles;
        }
    }

    private CppBytePatternRecipe() {}

    static String generate(Params p) throws ValidationException {
        return generate(p, null);
    }

    static String generate(Params p, CppControlRecipe.Plan plan) throws ValidationException {
        if (p == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        if (plan != null) {
            if (plan.intervalMs != 0)
                throw new ValidationException(CppControlRecipe.TIMING,
                        "字节模式只支持启用一次或控件事件，不支持周期执行。");
            if (plan.fromControl)
                throw new ValidationException(CppControlRecipe.NUMBER,
                        "字节模式使用固定字节模式，不使用悬浮窗数值控件。");
        }
        requiredText(p.name, FIELD_NAME, "模块名称", 80);
        String library = requiredText(p.library, FIELD_LIBRARY, "库名或已加载路径", 240);
        CppBytePatternParser.Pattern pattern = parsePattern(p);
        PatternStats stats = stats(pattern);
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

        String initializer = CppBytePatternParser.cppInitializer(pattern).trim();
        StringBuilder source = new StringBuilder(4096 + initializer.length());
        source.append("#include \"ggsearch.h\"\n\n")
                .append("#include <chrono>\n")
                .append("#include <cstdint>\n")
                .append("#include <string>\n")
                .append("#include <utility>\n\n")
                .append("namespace gg = ggtool::script;\n")
                .append("namespace recipe {\n")
                .append("// 可修改参数 · ggsearch.h 字节模式（只读报告，永不写入）\n");
        if (plan != null) source.append(plan.constants);
        source.append("constexpr const char* kLibraryName = \"").append(quote(library)).append("\";\n")
                .append("constexpr std::size_t kMaxHits = ").append(maxHits).append(";\n")
                .append("constexpr std::uint64_t kMaxBytes = ").append(maxBytes).append("ULL;\n")
                .append("constexpr std::uint64_t kDeadlineMs = ").append(deadlineMs).append("ULL;\n");
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            source.append("constexpr std::uint32_t kStride = ").append(stride).append("u;\n");
        source.append("} // namespace recipe\n\n")
                .append("gg::Result run(gg::Context&").append(plan == null ? "" : " ctx").append(") {\n");
        if (plan != null) source.append(plan.guard);
        source.append("    GG_TRY(library, gg::Library::find(recipe::kLibraryName));\n")
                .append("    ").append(initializer.replace("\n", "\n    ")).append("\n")
                .append("    gg::Limits limits;\n")
                .append("    limits.maxHits = recipe::kMaxHits;\n")
                .append("    limits.maxBytes = recipe::kMaxBytes;\n")
                .append("    limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);\n")
                .append("    // beginBytes 固定按 U8 报告命中；本配方不设置字段值比较。\n")
                .append("    gg::search::SearchSpec spec;\n")
                .append("    spec.type = gg::search::ValueType::U8;\n")
                .append("    spec.alignment = gg::Alignment::").append(alignment.cppName).append(";\n");
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            source.append("    spec.stride = recipe::kStride;\n");
        source.append("    spec.limits = limits;\n")
                .append("    auto space = gg::search::SearchSpace::module(library);\n");
        if (p.includeReadOnly) source.append("    space.includeReadOnly();\n");
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE) {
            source.append("    GG_TRY(search, gg::search::Session::beginBytes(std::move(space), pattern, gg::Alignment::Stride, recipe::kStride, spec.limits));\n");
        } else {
            source.append("    GG_TRY(search, gg::search::Session::beginBytes(std::move(space), pattern, spec.alignment, spec.limits));\n");
        }
        source.append("    const auto summary = search.summary();\n")
                .append("    const bool complete = summary.completeness == gg::search::Completeness::Complete\n")
                .append("            && summary.moreMatches == gg::search::MoreMatches::No\n")
                .append("            && summary.stopReason == gg::search::StopReason::Complete;\n")
                .append("    if (!complete)\n")
                .append("        return gg::ok(\"byte pattern partial: candidates \" + std::to_string(summary.currentCount)\n")
                .append("                + \", stopReason \" + std::to_string(static_cast<unsigned>(summary.stopReason))\n")
                .append("                + \"; report only, not written\");\n")
                .append("    return gg::ok(\"byte pattern complete: candidates \" + std::to_string(summary.currentCount)\n")
                .append("            + \"; report only, not written\");\n")
                .append("}\n\nGG_MODULE(run)\n");
        return source.toString();
    }

    static PatternStats patternStats(Params p) throws ValidationException {
        if (p == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        return stats(parsePattern(p));
    }

    static PatternStats stats(CppBytePatternParser.Pattern pattern) {
        int exact = 0, wildcard = 0, full = 0, nibble = 0, wildcardNibbles = 0;
        for (byte raw : pattern.mask) {
            int mask = raw & 0xFF;
            if (mask == 0xFF) ++exact;
            else {
                ++wildcard;
                if (mask == 0) ++full;
                else ++nibble;
            }
            if ((mask & 0x0F) == 0) ++wildcardNibbles;
            if ((mask & 0xF0) == 0) ++wildcardNibbles;
        }
        return new PatternStats(pattern.length(), exact, wildcard, full, nibble, wildcardNibbles);
    }

    private static CppBytePatternParser.Pattern parsePattern(Params p) throws ValidationException {
        InputMode mode = InputMode.parse(p.inputMode, FIELD_INPUT_MODE);
        try {
            if (mode == InputMode.HEX) return CppBytePatternParser.hex(p.pattern);
            if (mode == InputMode.UTF8) return CppBytePatternParser.text(p.pattern, "utf-8");
            return CppBytePatternParser.text(p.pattern, "utf-16le");
        } catch (IllegalArgumentException invalid) {
            String message = invalid.getMessage();
            throw new ValidationException(FIELD_PATTERN,
                    message == null || message.isEmpty() ? "字节模式无效" : message);
        }
    }
}
