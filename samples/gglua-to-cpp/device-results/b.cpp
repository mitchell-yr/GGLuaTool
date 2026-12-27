#include "ggsearch.h"
#include "gglua_runtime.h"

#include <string>
#include <vector>

namespace gg = ggtool::script;

// Lua  b()
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    gg::runtime::Context rt;
    GG_TRY(rtResult1, rt.searchNumber(std::string("25;3;3F;0.0002F", 15), static_cast<std::uint32_t>(4.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult2, rt.searchNumber(std::string("3", 1), static_cast<std::uint32_t>(16.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult3, rt.getResults(static_cast<std::int64_t>(10.0), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult4, rt.editAll(std::string("3000", 4), static_cast<std::uint32_t>(16.0)));
    GG_TRY(rtResult5, rt.clearResults());
    GG_TRY(rtResult6, rt.searchNumber(std::string("25;3;12;0.0002F", 15), static_cast<std::uint32_t>(4.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult7, rt.searchNumber(std::string("12", 2), static_cast<std::uint32_t>(4.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult8, rt.getResults(static_cast<std::int64_t>(10.0), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult9, rt.editAll(std::string("3000", 4), static_cast<std::uint32_t>(4.0)));
    GG_TRY(rtResult10, rt.clearResults());
    GG_TRY(rtResult11, rt.searchNumber(std::string("180;55", 6), static_cast<std::uint32_t>(4.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult12, rt.searchNumber(std::string("180", 3), static_cast<std::uint32_t>(4.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult13, rt.getResults(static_cast<std::int64_t>(10.0), static_cast<std::int64_t>(0.0)));
    GG_TRY(rtResult14, rt.editAll(std::string("999999", 6), static_cast<std::uint32_t>(4.0)));
    rt.notice(std::string("\344\277\256\346\224\271\346\210\220\345\212\237", 12));
    GG_TRY(rtResult15, rt.clearResults());
    return gg::ok(rt.message());
}

GG_MODULE(run)
