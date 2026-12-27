#include "ggsearch.h"
#include "gglua_runtime.h"

#include <string>
#include <vector>

namespace gg = ggtool::script;

// Lua  c()
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    gg::runtime::Context rt;
    int remaining = 1000000;
    rt.notice(std::string("\346\255\244\346\224\271\344\277\256\346\224\271\345\207\240\347\216\207\350\276\203\351\253\230", 24));
    GG_TRY(rtResult1, rt.clearResults());
    GG_TRY(rtResult2, rt.searchNumber(std::string("-9999", 5), static_cast<std::uint32_t>(4.0), false, static_cast<std::uint32_t>(5.36870912E8), static_cast<std::int64_t>(0.0), static_cast<std::int64_t>((-1.0)), static_cast<std::int64_t>(0.0)));
    GG_TRY(v3, rt.getResults(static_cast<std::int64_t>(20.0), static_cast<std::int64_t>(0.0)));  // jg
    {
        const double first = 1.0, limit = static_cast<double>((v3).size()), step = 1.0;
        if (!std::isfinite(first) || !std::isfinite(limit) || !std::isfinite(step) || step == 0.0) {
            return gg::fail(gg::Code::InvalidQuery, "Invalid loop bounds");
        }
        for (double i = first; (step > 0.0 ? i <= limit : i >= limit); i += step) {
            if (--remaining < 0) { return gg::fail(gg::Code::Internal, "Iteration limit"); }
            [[maybe_unused]] double v4 = i;  // i
            std::vector<gg::runtime::WriteEntry> v5;
            v5.push_back(gg::runtime::WriteEntry{(((v3)[static_cast<std::size_t>((v4) - 1.0)]).address + 8.0), 4.0, 9.9999999E7});
            GG_TRY(rtResult6, rt.setValues(v5));
        }
    }
    return gg::ok(rt.message());
}

GG_MODULE(run)
