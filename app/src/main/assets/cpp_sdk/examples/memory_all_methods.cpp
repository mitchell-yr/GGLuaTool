// 内存操作总览模板：一个模块内含多种内存读写和搜索方式。
// 默认只返回目录，不读写任何内存。把 kAction 改成某个 Action 后重新编译，
// 每次只运行一种方式。默认参数只适用于自有 VMP 靶场；换目标前先核对库名、
// 符号、偏移、类型和旧值。写入动作会改变靶场，重复试验前请先恢复初值。
//
//   AddressPatch             library.address<T> + patch(核对旧值、写入、读回)
//   AddressWriteVerified     Address<T>::writeVerified(不核对旧值，仍读回校验)
//   SymbolPatch              Library::symbol<T> + offset + patch
//   PointerChainPatch        readPointer 逐层指针 + offset + as<T> + patch
//   ReplaceUnique            gg::memory::replaceUnique<T>，仅整数
//   FindUniqueNeighborPatch  findUnique<T> + Found::read<U>()/patch<U>()
//   FindGroupPatch           gg::memory::findGroup<T> + Found::patch<U>()
//   KnownSession             Session::begin/refine/page/view/snapshot
//   UnknownSession           Session::beginUnknown + refine(ChangeCondition)
//   TypedPattern             Session::beginPattern，多字段强类型模式
//   BytePattern              Session::beginBytes，字节加掩码
//   GroupSearch              parseGroup + Session::beginGroup，GG 式联合搜索
//
// 低层搜索的 Compare：Eq、Ne、Lt、Le、Gt、Ge、InRange、OutOfRange、
// BitEqual、BitNotEqual；ChangeKind：Unchanged、Changed、Increased、
// Decreased、DeltaInRange、DeltaOutsideRange。完整类型为
// ValueType::I8/U8/I16/U16/I32/U32/I64/U64/F32/F64。
// 需要跨多次 run 等待结果时，另见 gghost.h 的 host::beginKnown / beginUnknown
// 和 Handle::summary / page / refineKnown / refineChange / cancel / release。
//
// 专业模式由载入流程在文件最前面添加 #define GG_TEMPLATE_PROFESSIONAL 1；
// 脚本模式直接使用 gg::Result run(gg::Context&) + GG_MODULE(run)。

#include "ggsearch.h"

#include <chrono>
#include <cstddef>
#include <cstdint>
#include <string>
#include <utility>

namespace gg = ggtool::script;

namespace memory_template {

enum class Action {
    Catalog = 0,
    AddressPatch,
    AddressWriteVerified,
    SymbolPatch,
    PointerChainPatch,
    ReplaceUnique,
    FindUniqueNeighborPatch,
    FindGroupPatch,
    KnownSession,
    UnknownSession,
    TypedPattern,
    BytePattern,
    GroupSearch
};

// 在这里选择要演示的方式；Catalog 只打印目录，不访问内存。
constexpr Action kAction = Action::Catalog;

constexpr const char *kLibraryName = "libvmpfixture.so";
constexpr const char *kPointerLibraryName = "libauthoring_examples.so";
constexpr const char *kSymbolName = "ggs_vmp_target";
constexpr const char *kPointerSymbol = "ggs_authoring_root";

// libvmpfixture.so 的 ggs_vmp_target[3]，初值 888。
constexpr std::uintptr_t kTargetOffset = 0x3B0Cu;
constexpr gg::u32 kExpectedU32 = 888u;
constexpr gg::u32 kReplacementU32 = 0x12345678u;
constexpr gg::u32 kOverwrittenU32 = 0x12345679u;

// 便捷搜索与 GroupSearch 默认围绕 ggs_vmp_target 的相邻字段。
constexpr gg::u32 kSearchValue = 1121u;
constexpr gg::u32 kUniqueNewValue = 0x00C0FFEEu;
constexpr std::uintptr_t kNeighborOffset = 4u;
constexpr std::uint16_t kNeighborU16 = 555u;
constexpr gg::u32 kNeighborNewValue = 556u;

// 指针链默认值来自 samples/cpp-authoring/recipe/pointer_chain_write.cpp。
constexpr std::uintptr_t kPointerOffset1 = 0u;
constexpr std::uintptr_t kPointerOffset2 = 0u;
constexpr gg::u32 kPointerExpected = 0x309u;
constexpr gg::u32 kPointerNewValue = 0x12345678u;

gg::Limits queryLimits() {
    gg::Limits limits;
    limits.maxHits = 65536;
    limits.maxBytes = 64ull * 1024 * 1024;
    limits.deadline = std::chrono::milliseconds(2000);
    return limits;
}

bool complete(const gg::search::SearchSummary &summary) {
    return summary.completeness == gg::search::Completeness::Complete
            && summary.moreMatches == gg::search::MoreMatches::No
            && summary.stopReason == gg::search::StopReason::Complete;
}

std::string report(const char *name, const gg::search::SearchSummary &summary) {
    return std::string(name) + ": candidates=" + std::to_string(summary.currentCount)
            + (complete(summary) ? " complete" : " partial (report only)");
}

std::string catalog() {
    return "set kAction: 1 address.patch 2 address.writeVerified 3 symbol.patch "
           "4 pointer.chain 5 replaceUnique 6 findUnique.offset 7 findGroup.offset "
           "8 knownSession 9 unknownSession 10 typedPattern 11 bytePattern 12 group";
}

gg::Result addressPatch(gg::Library &library) {
    GG_TRY(target, library.address<gg::u32>(kTargetOffset));
    GG_TRY(change, target.patch(kExpectedU32, kReplacementU32));
    return gg::ok("address.patch: " + std::to_string(change.before) + " -> "
            + std::to_string(change.after) + " verified");
}

gg::Result addressWriteVerified(gg::Library &library) {
    GG_TRY(target, library.address<gg::u32>(kTargetOffset));
    GG_TRY(change, target.writeVerified(kOverwrittenU32));
    return gg::ok("address.writeVerified: " + std::to_string(change.before) + " -> "
            + std::to_string(change.after));
}

gg::Result symbolPatch(gg::Library &library) {
    GG_TRY(root, library.symbol<gg::u32>(kSymbolName));
    GG_TRY(target, root.offset(3u * sizeof(gg::u32)));
    GG_TRY(change, target.patch(kExpectedU32, kReplacementU32));
    return gg::ok("symbol.patch: " + std::to_string(change.before) + " -> "
            + std::to_string(change.after));
}

gg::Result pointerChainPatch(gg::Library &library) {
    GG_TRY(root, library.symbol<std::uintptr_t>(kPointerSymbol));
    GG_TRY(first, root.readPointer(1));
    GG_TRY(firstSlot, first.offset(kPointerOffset1));
    GG_TRY(second, firstSlot.readPointer(2));
    GG_TRY(secondSlot, second.offset(kPointerOffset2));
    GG_TRY(change, secondSlot.as<gg::u32>().patch(kPointerExpected, kPointerNewValue));
    return gg::ok("pointer.patch: " + std::to_string(change.before) + " -> "
            + std::to_string(change.after));
}

gg::Result replaceUnique(gg::Library &library) {
    GG_TRY(change, gg::memory::replaceUnique<gg::u32>(
            library, kSearchValue, kUniqueNewValue));
    return gg::ok("replaceUnique: " + std::to_string(change.before) + " -> "
            + std::to_string(change.after));
}

gg::Result findUniqueNeighborPatch(gg::Library &library) {
    GG_TRY(found, gg::memory::findUnique<gg::u32>(library, kSearchValue));
    GG_TRY(before, found.read<gg::u32>(kNeighborOffset));
    GG_TRY(change, found.patch<gg::u32>(
            kNeighborOffset, kNeighborU16, kNeighborNewValue));
    return gg::ok("findUnique neighbour @" + std::to_string(found.address()) + ": "
            + std::to_string(change.before) + " -> " + std::to_string(change.after)
            + " (was " + std::to_string(before) + ")");
}

gg::Result findGroupPatch(gg::Library &library) {
    GG_TRY(found, gg::memory::findGroup<gg::u32>(library, {
            gg::memory::eq<gg::u32>(0u, kSearchValue),
            gg::memory::eq<std::uint16_t>(4u, kNeighborU16),
            gg::memory::eq<std::uint16_t>(6u, 0u),
            gg::memory::lt<gg::u32>(8u, 80u),
            gg::memory::ge<gg::u32>(12u, kExpectedU32)
    }));
    GG_TRY(change, found.patch<gg::u32>(12u, kExpectedU32, kReplacementU32));
    return gg::ok("findGroup: matched window at " + std::to_string(found.address())
            + ", field 12: " + std::to_string(change.before) + " -> "
            + std::to_string(change.after));
}

gg::Result knownSession(gg::Library &library) {
    gg::search::SearchSpec spec;
    spec.type = gg::search::ValueType::U32;
    spec.condition.compare = gg::search::Compare::InRange;
    spec.condition.first = gg::search::Value{std::uint32_t(1)};
    spec.condition.second = gg::search::Value{std::uint32_t(2000)};
    spec.alignment = gg::Alignment::Natural;
    spec.limits = queryLimits();
    GG_TRY(search, gg::search::Session::begin(
            gg::search::SearchSpace::module(library), spec));
    const gg::search::SearchSummary baseline = search.summary();

    gg::search::Condition exact;
    exact.compare = gg::search::Compare::Eq;
    exact.first = gg::search::Value{std::uint32_t(kSearchValue)};
    GG_TRY(refined, search.refine(exact));
    GG_TRY(page, search.page(0, refined.currentCount));

    gg::search::ViewFilter filter;
    filter.type = gg::search::ValueType::U32;
    filter.valueMin = gg::search::Value{std::uint32_t(kSearchValue)};
    filter.valueMax = gg::search::Value{std::uint32_t(kSearchValue)};
    GG_TRY(viewed, search.view(filter, 0, 16));
    GG_TRY(snapshot, search.snapshot());
    return gg::ok("known: start=" + std::to_string(baseline.currentCount) + " -> "
            + std::to_string(refined.currentCount) + " page=" + std::to_string(page.hits.size())
            + " view=" + std::to_string(viewed.hits.size()) + " snapshot="
            + std::to_string(snapshot.hits.size()));
}

gg::Result unknownSession(gg::Library &library) {
    GG_TRY(search, gg::search::Session::beginUnknown(
            gg::search::SearchSpace::module(library), gg::search::ValueType::U32,
            gg::Alignment::Natural, queryLimits()));
    const gg::search::SearchSummary baseline = search.summary();
    gg::search::ChangeCondition change;
    change.kind = gg::search::ChangeKind::Unchanged;
    GG_TRY(refined, search.refine(change));
    return gg::ok("unknown Unchanged: " + std::to_string(baseline.currentCount) + " -> "
            + std::to_string(refined.currentCount)
            + (complete(refined) ? " complete" : " partial (report only)"));
}

gg::Result typedPattern(gg::Library &library) {
    gg::search::Pattern pattern;
    pattern.spanBytes = 16u;
    pattern.tokens = {
            gg::memory::eq<gg::u32>(0u, kSearchValue),
            gg::memory::eq<std::uint16_t>(4u, kNeighborU16),
            gg::memory::lt<gg::u32>(8u, 80u),
            gg::memory::ge<gg::u32>(12u, kExpectedU32)
    };
    GG_TRY(search, gg::search::Session::beginPattern(
            gg::search::SearchSpace::module(library), pattern, gg::Alignment::Natural,
            queryLimits()));
    return gg::ok(report("typedPattern", search.summary()));
}

gg::Result bytePattern(gg::Library &library) {
    gg::search::BytePattern pattern;
    pattern.bytes = {0xDE, 0xA0, 0x00, 0xEF};
    pattern.mask = {0xFF, 0xF0, 0x00, 0xFF};
    GG_TRY(search, gg::search::Session::beginBytes(
            gg::search::SearchSpace::module(library), pattern, gg::Alignment::Byte,
            queryLimits()));
    return gg::ok(report("bytePattern", search.summary()));
}

gg::Result groupSearch(gg::Library &library) {
    GG_TRY(group, gg::search::parseGroup("1121D;555W::17", gg::search::ValueType::U32));
    GG_TRY(search, gg::search::Session::beginGroup(
            gg::search::SearchSpace::module(library), group, gg::Alignment::Natural,
            queryLimits()));
    return gg::ok(report("groupSearch", search.summary()));
}

gg::Result run(gg::Context &) {
    if (kAction == Action::Catalog) return gg::ok(catalog());
    const bool pointerChain = kAction == Action::PointerChainPatch;
    GG_TRY(library, gg::Library::find(pointerChain ? kPointerLibraryName : kLibraryName));
    switch (kAction) {
        case Action::AddressPatch: return addressPatch(library);
        case Action::AddressWriteVerified: return addressWriteVerified(library);
        case Action::SymbolPatch: return symbolPatch(library);
        case Action::PointerChainPatch: return pointerChainPatch(library);
        case Action::ReplaceUnique: return replaceUnique(library);
        case Action::FindUniqueNeighborPatch: return findUniqueNeighborPatch(library);
        case Action::FindGroupPatch: return findGroupPatch(library);
        case Action::KnownSession: return knownSession(library);
        case Action::UnknownSession: return unknownSession(library);
        case Action::TypedPattern: return typedPattern(library);
        case Action::BytePattern: return bytePattern(library);
        case Action::GroupSearch: return groupSearch(library);
        case Action::Catalog: break;
    }
    return gg::fail(gg::Code::InvalidQuery, "unknown template action");
}

} // namespace memory_template

#ifdef GG_TEMPLATE_PROFESSIONAL
int gg_user_entry(const std::string &input, std::string &output) {
    gg::Context ctx(input);
    if (!ctx.valid()) {
        output = "input: invalid UI";
        return static_cast<int>(gg::Code::InvalidInput);
    }
    gg::Result result = memory_template::run(ctx);
    if (!result) {
        output = result.error().message;
        return static_cast<int>(result.error().code);
    }
    output = std::move(result).value();
    return 0;
}
#else
gg::Result run(gg::Context &ctx) {
    return memory_template::run(ctx);
}

GG_MODULE(run)
#endif
