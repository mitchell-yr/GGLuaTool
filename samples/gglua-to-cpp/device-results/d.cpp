#include "ggsearch.h"
#include "gglua_runtime.h"

#include <string>
#include <vector>

namespace gg = ggtool::script;

// Lua  d()
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    gg::runtime::Context rt;
    GG_TRY(rtResult1, rt.setRanges(static_cast<std::int64_t>(2.0)));
    GG_TRY(rtResult2, rt.searchNumber(std::string("360;0;0;1;-1;1;2;2;0", 20), static_cast<std::uint32_t>(16.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult3, rt.searchNumber(std::string("1", 1), static_cast<std::uint32_t>(16.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult4, rt.getResults(static_cast<std::int64_t>(14.0), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult5, rt.editAll(std::string("1000", 4), static_cast<std::uint32_t>(16.0)));
    GG_TRY(rtResult6, rt.searchNumber(std::string("1000", 4), static_cast<std::uint32_t>(16.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult7, rt.getResults(static_cast<std::int64_t>(14.0), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult8, rt.editAll(std::string("1", 1), static_cast<std::uint32_t>(16.0)));
    rt.notice(std::string("\344\277\256\346\224\271\346\210\220\345\212\237", 12));
    return gg::ok(rt.message());
}

GG_MODULE(run)
