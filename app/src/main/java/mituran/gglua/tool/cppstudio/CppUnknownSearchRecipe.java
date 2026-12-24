package mituran.gglua.tool.cppstudio;

import java.util.Locale;

import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;

/**
 * Generates the M4 unknown-value recipe using the asynchronous gghost.h handle.
 *
 * <p>The generated module keeps only a process-local handle token. A first
 * matching invocation starts an unknown baseline; later invocations poll it.
 * A complete, committed baseline enqueues one refineChange and later polls
 * report candidate counts. Partial baselines are reported but never refined.
 * The recipe never writes target memory.</p>
 */
final class CppUnknownSearchRecipe {
    static final String FIELD_TYPE = CppMemorySearchRecipe.FIELD_TYPE;
    static final String FIELD_CHANGE = "change";
    static final String FIELD_DELTA_LOW = "deltaLow";
    static final String FIELD_DELTA_HIGH = "deltaHigh";
    static final String FIELD_INCLUDE_READ_ONLY = CppMemorySearchRecipe.FIELD_INCLUDE_READ_ONLY;
    static final String FIELD_ALIGNMENT = CppMemorySearchRecipe.FIELD_ALIGNMENT;
    static final String FIELD_MAX_HITS = CppMemorySearchRecipe.FIELD_MAX_HITS;
    static final String FIELD_MAX_BYTES = CppMemorySearchRecipe.FIELD_MAX_BYTES;
    static final String FIELD_DEADLINE_MS = CppMemorySearchRecipe.FIELD_DEADLINE_MS;
    static final String FIELD_NAME = CppBaseOffsetRecipe.FIELD_NAME;
    static final String FIELD_LIBRARY = CppBaseOffsetRecipe.FIELD_LIBRARY;

    static final int DEFAULT_MAX_HITS = CppMemorySearchRecipe.DEFAULT_MAX_HITS;
    static final int HARD_MAX_HITS = CppMemorySearchRecipe.HARD_MAX_HITS;
    static final long DEFAULT_MAX_BYTES = CppMemorySearchRecipe.DEFAULT_MAX_BYTES;
    static final long HARD_MAX_BYTES = CppMemorySearchRecipe.HARD_MAX_BYTES;
    static final long DEFAULT_DEADLINE_MS = CppMemorySearchRecipe.DEFAULT_DEADLINE_MS;
    static final long HARD_MAX_DEADLINE_MS = CppMemorySearchRecipe.HARD_MAX_DEADLINE_MS;

    /** Order and spelling mirror ggtool::search::ChangeKind. */
    enum ChangeKind {
        UNCHANGED("unchanged", "Unchanged", false),
        CHANGED("changed", "Changed", false),
        INCREASED("increased", "Increased", false),
        DECREASED("decreased", "Decreased", false),
        DELTA_IN_RANGE("delta_in_range", "DeltaInRange", true),
        DELTA_OUTSIDE_RANGE("delta_outside_range", "DeltaOutsideRange", true);

        final String key, cppName;
        final boolean delta;

        ChangeKind(String key, String cppName, boolean delta) {
            this.key = key;
            this.cppName = cppName;
            this.delta = delta;
        }

        static ChangeKind parse(String raw, String field) throws ValidationException {
            String value = raw == null ? "" : raw.trim().replace("-", "_").toLowerCase(Locale.ROOT);
            String compact = value.replace("_", "");
            for (ChangeKind kind : values())
                if (kind.key.equals(value) || kind.key.replace("_", "").equals(compact)
                        || kind.cppName.toLowerCase(Locale.ROOT).equals(compact)) return kind;
            throw new ValidationException(field,
                    "变化条件无效，可选 unchanged、changed、increased、decreased、delta_in_range、delta_outside_range");
        }
    }

    static final class Params {
        String name = "未知值搜索";
        String library = "libvmpfixture.so";
        String type = "u32";
        String change = "changed";
        String deltaLow = "0";
        String deltaHigh = "0";
        boolean includeReadOnly = false;
        String alignment = "natural";
        String maxHits = Integer.toString(DEFAULT_MAX_HITS);
        String maxBytes = Long.toString(DEFAULT_MAX_BYTES);
        String deadlineMs = Long.toString(DEFAULT_DEADLINE_MS);
    }

    private CppUnknownSearchRecipe() {}

    static String generate(Params p) throws ValidationException {
        return generate(p, null);
    }

    static String generate(Params p, CppControlRecipe.Plan plan) throws ValidationException {
        if (p == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        if (plan != null) {
            if (plan.intervalMs != 0)
                throw new ValidationException(CppControlRecipe.TIMING,
                        "未知值搜索只支持启用一次或控件事件，不支持周期执行。");
            if (plan.fromControl)
                throw new ValidationException(CppControlRecipe.NUMBER,
                        "未知值搜索只使用固定变化条件，不使用悬浮窗数值控件。");
        }
        requiredText(p.name, FIELD_NAME, "模块名称", 80);
        String library = requiredText(p.library, FIELD_LIBRARY, "库名或已加载路径", 240);
        CppMemorySearchRecipe.Type type = CppMemorySearchRecipe.Type.parse(p.type, FIELD_TYPE);
        CppMemorySearchRecipe.Alignment alignment =
                CppMemorySearchRecipe.Alignment.parse(p.alignment, FIELD_ALIGNMENT);
        if (alignment == CppMemorySearchRecipe.Alignment.STRIDE)
            throw new ValidationException(FIELD_ALIGNMENT, "未知值搜索只支持自然对齐或逐字节对齐，不支持固定步长");
        ChangeKind change = ChangeKind.parse(p.change, FIELD_CHANGE);
        String deltaLow = null, deltaHigh = null;
        if (change.delta) {
            CppMemorySearchRecipe.Value low = CppMemorySearchRecipe.value(
                    p.deltaLow, type, FIELD_DELTA_LOW, "变化量下界");
            CppMemorySearchRecipe.Value high = CppMemorySearchRecipe.value(
                    p.deltaHigh, type, FIELD_DELTA_HIGH, "变化量上界");
            requireOrdered(low, high);
            deltaLow = low.cpp;
            deltaHigh = high.cpp;
        }
        int maxHits = (int) CppMemorySearchRecipe.limit(
                p.maxHits, FIELD_MAX_HITS, "候选上限", 1, HARD_MAX_HITS);
        long maxBytes = CppMemorySearchRecipe.limit(
                p.maxBytes, FIELD_MAX_BYTES, "最大读取字节", 0, HARD_MAX_BYTES);
        long deadlineMs = CppMemorySearchRecipe.limit(
                p.deadlineMs, FIELD_DEADLINE_MS, "截止时间", 0, HARD_MAX_DEADLINE_MS);

        StringBuilder source = new StringBuilder(5200);
        source.append("#include \"gghost.h\"\n\n")
                .append("#include <chrono>\n")
                .append("#include <cstdint>\n")
                .append("#include <limits>\n")
                .append("#include <string>\n")
                .append("#include <utility>\n")
                .append("#include <variant>\n\n")
                .append("namespace gg = ggtool::script;\n")
                .append("namespace recipe {\n")
                .append("// 可修改参数 · gghost.h 未知值搜索（静态宿主 Handle；只读报告，永不写入）\n");
        if (plan != null) source.append(plan.constants);
        source.append("constexpr const char* kLibraryName = \"").append(quote(library)).append("\";\n")
                .append("constexpr gg::search::ValueType kType = gg::search::ValueType::").append(type.cppName).append(";\n")
                .append("constexpr gg::search::ChangeKind kChange = gg::search::ChangeKind::").append(change.cppName).append(";\n");
        if (change.delta) {
            source.append("constexpr ").append(type.cppType).append(" kDeltaLow = ").append(deltaLow).append(";\n")
                    .append("constexpr ").append(type.cppType).append(" kDeltaHigh = ").append(deltaHigh).append(";\n");
        }
        source.append("constexpr std::size_t kMaxHits = ").append(maxHits).append(";\n")
                .append("constexpr std::uint64_t kMaxBytes = ").append(maxBytes).append("ULL;\n")
                .append("constexpr std::uint64_t kDeadlineMs = ").append(deadlineMs).append("ULL;\n")
                .append("} // namespace recipe\n\n")
                .append("namespace {\n")
                .append("gg::host::Handle unknownHandle;\n")
                .append("std::uint32_t refineQueuedFor = 0;\n\n")
                .append("void resetUnknown() {\n")
                .append("    if (unknownHandle) (void) unknownHandle.release();\n")
                .append("    unknownHandle = gg::host::Handle();\n")
                .append("    refineQueuedFor = 0;\n")
                .append("}\n")
                .append("} // namespace\n\n")
                .append("gg::Result run(gg::Context&").append(plan == null ? "" : " ctx").append(") {\n");
        if (plan != null) source.append(plan.guard);
        source.append("    gg::host::SpaceSpec space = gg::host::SpaceSpec::moduleNamed(recipe::kLibraryName);\n");
        if (p.includeReadOnly) source.append("    space.includeReadOnlyRegions();\n");
        source.append("    if (!unknownHandle) {\n")
                .append("        gg::Limits limits;\n")
                .append("        limits.maxHits = recipe::kMaxHits;\n")
                .append("        limits.maxBytes = recipe::kMaxBytes;\n")
                .append("        limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);\n")
                .append("        auto opened = gg::host::beginUnknown(space, recipe::kType, gg::Alignment::")
                .append(alignment.cppName).append(", limits);\n")
                .append("        if (!opened)\n")
                .append("            return gg::fail(gg::Code::Internal, \"beginUnknown failed (\" + std::to_string(static_cast<int>(opened.error().code)) + \"): \" + opened.error().message);\n")
                .append("        unknownHandle = std::move(opened).value();\n")
                .append("        refineQueuedFor = 0;\n")
                .append("        return gg::ok(\"unknown baseline queued\");\n")
                .append("    }\n")
                .append("    auto summaryResult = unknownHandle.summary();\n")
                .append("    if (!summaryResult) {\n")
                .append("        const auto code = summaryResult.error().code;\n")
                .append("        if (code == gg::host::Code::Expired || code == gg::host::Code::InvalidToken\n")
                .append("                || code == gg::host::Code::Forbidden || code == gg::host::Code::SessionClosed) {\n")
                .append("            resetUnknown();\n")
                .append("            return gg::ok(\"unknown handle reset after expiry/revocation; rerun to start a new baseline\");\n")
                .append("        }\n")
                .append("        return gg::fail(gg::Code::Internal, \"host summary failed (\" + std::to_string(static_cast<int>(code)) + \"): \" + summaryResult.error().message);\n")
                .append("    }\n")
                .append("    auto snapshot = std::move(summaryResult).value();\n")
                .append("    if (snapshot.state == gg::host::State::Expired || snapshot.state == gg::host::State::Released) {\n")
                .append("        resetUnknown();\n")
                .append("        return gg::ok(\"unknown handle reset after expiry/revocation; rerun to start a new baseline\");\n")
                .append("    }\n")
                .append("    if (snapshot.state == gg::host::State::Failed || snapshot.state == gg::host::State::Cancelled) {\n")
                .append("        std::string reason = snapshot.error;\n")
                .append("        if (reason.empty()) reason = std::to_string(static_cast<int>(snapshot.errorCode));\n")
                .append("        const bool failed = snapshot.state == gg::host::State::Failed;\n")
                .append("        resetUnknown();\n")
                .append("        return gg::fail(gg::Code::Internal, std::string(failed ? \"unknown search Failed: \"\n")
                .append("                : \"unknown search Cancelled: \") + reason + \"; baseline state reset\");\n")
                .append("    }\n")
                .append("    if (snapshot.state == gg::host::State::Queued || snapshot.state == gg::host::State::Running)\n")
                .append("        return gg::ok(\"unknown search running: generation \" + std::to_string(snapshot.generation)\n")
                .append("                + \", candidates \" + std::to_string(snapshot.search.currentCount));\n")
                .append("    if (snapshot.generation == 0)\n")
                .append("        return gg::ok(\"unknown search has no committed generation yet\");\n")
                .append("    if (snapshot.generation == 1) {\n")
                .append("        if (snapshot.search.completeness != gg::search::Completeness::Complete\n")
                .append("                || snapshot.search.moreMatches != gg::search::MoreMatches::No\n")
                .append("                || snapshot.search.stopReason != gg::search::StopReason::Complete)\n")
                .append("            return gg::ok(\"unknown baseline Partial: candidates \" + std::to_string(snapshot.search.currentCount)\n")
                .append("                    + \", stopReason \" + std::to_string(static_cast<unsigned>(snapshot.search.stopReason))\n")
                .append("                    + \"; not refined, not written\");\n")
                .append("        if (refineQueuedFor == snapshot.generation)\n")
                .append("            return gg::ok(\"unknown refine pending: baseline candidates \" + std::to_string(snapshot.search.currentCount));\n")
                .append("        gg::search::ChangeCondition change;\n")
                .append("        change.kind = recipe::kChange;\n");
        if (change.delta) {
            source.append("        change.first = gg::search::Value{recipe::kDeltaLow};\n")
                    .append("        change.second = gg::search::Value{recipe::kDeltaHigh};\n");
        }
        source.append("        auto refined = unknownHandle.refineChange(snapshot.generation, change);\n")
                .append("        if (!refined) {\n")
                .append("            const auto code = refined.error().code;\n")
                .append("            if (code == gg::host::Code::Expired || code == gg::host::Code::InvalidToken\n")
                .append("                    || code == gg::host::Code::Forbidden || code == gg::host::Code::SessionClosed) {\n")
                .append("                resetUnknown();\n")
                .append("                return gg::ok(\"unknown handle reset after expiry/revocation; rerun to start a new baseline\");\n")
                .append("            }\n")
                .append("            if (code == gg::host::Code::Busy) return gg::ok(\"unknown refine pending\");\n")
                .append("            if (code == gg::host::Code::StaleGeneration) return gg::ok(\"unknown refine skipped: stale generation\");\n")
                .append("            return gg::fail(gg::Code::Internal, \"refineChange failed (\" + std::to_string(static_cast<int>(code)) + \"): \" + refined.error().message);\n")
                .append("        }\n")
                .append("        refineQueuedFor = snapshot.generation;\n")
                .append("        return gg::ok(\"unknown baseline complete: candidates \" + std::to_string(snapshot.search.currentCount) + \"; refineChange queued\");\n")
                .append("    }\n")
                .append("    if (snapshot.search.completeness != gg::search::Completeness::Complete)\n")
                .append("        return gg::ok(\"unknown refine Partial: generation \" + std::to_string(snapshot.generation)\n")
                .append("                + \", candidates \" + std::to_string(snapshot.search.currentCount)\n")
                .append("                + \", stopReason \" + std::to_string(static_cast<unsigned>(snapshot.search.stopReason))\n")
                .append("                + \"; report only, not written\");\n")
                .append("    return gg::ok(\"unknown search complete: generation \" + std::to_string(snapshot.generation)\n")
                .append("            + \", candidates \" + std::to_string(snapshot.search.currentCount)\n")
                .append("            + \"; report only, not written\");\n")
                .append("}\n\nGG_MODULE(run)\n");
        return source.toString();
    }

    private static void requireOrdered(CppMemorySearchRecipe.Value low,
                                       CppMemorySearchRecipe.Value high) throws ValidationException {
        if (low.floating) {
            if (Double.isNaN(low.number))
                throw new ValidationException(FIELD_DELTA_LOW, "变化量下界不能为 NaN");
            if (Double.isNaN(high.number))
                throw new ValidationException(FIELD_DELTA_HIGH, "变化量上界不能为 NaN");
            if (low.number > high.number)
                throw new ValidationException(FIELD_DELTA_HIGH, "变化量下界不能大于上界");
        } else if (low.integer.compareTo(high.integer) > 0) {
            throw new ValidationException(FIELD_DELTA_HIGH, "变化量下界不能大于上界");
        }
    }
}
