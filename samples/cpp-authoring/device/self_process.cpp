#include "ggsearch.h"
namespace gg = ggtool::script;

// Self-targeted module: edits only libauthoring_examples.so in the test process.
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    GG_TRY(library, gg::Library::find("libauthoring_examples.so"));
    GG_TRY(table, library.symbol<gg::u32>("ggs_authoring_target"));
    if (table.raw() < library.base()) return gg::fail(gg::Code::InvalidOffset, "bad fixture base");
    const auto offset = table.raw() - library.base();
    GG_TRY(third, library.address<gg::u32>(offset + 3 * sizeof(gg::u32)));
    GG_TRY(first, table.offset(sizeof(gg::u32)));
    if (ctx.legacy()) {
        GG_TRY(baseChange, third.patch(888, 900));
        GG_TRY(target, gg::memory::findGroup<gg::u32>(library, {
            gg::memory::eq<gg::u32>(0, 1121u),
            gg::memory::eq<std::uint16_t>(4, static_cast<std::uint16_t>(555u)),
            gg::memory::eq<gg::u32>(8, 79u)
        }));
        GG_TRY(searchChange, target.patch(1121u, 1200u));
        GG_TRY(uiChange, first.writeVerified(75));
        return gg::ok("process-module " + std::to_string(baseChange.after)
            + " " + std::to_string(searchChange.after) + " " + std::to_string(uiChange.after));
    }
    if (ctx.text("action") == "restore") {
        GG_TRY(restoredThird, third.writeVerified(888));
        GG_TRY(original, library.address<gg::u32>(offset));
        GG_TRY(restoredOriginal, original.writeVerified(1121));
        GG_TRY(restoredFirst, first.writeVerified(555));
        return gg::ok("restored");
    }
    return gg::ok("idle");
}

GG_MODULE(run)
