// 教程第 2.5 节：用类型化值组定位 T0，再按偏移读取并修改 T2。
// 仅针对 GGTool 自有 VMP 靶场 libvmpfixture.so；T0/T1/T2 初值为 1121/555/79。
#include <cstdint>
#include <string>

#include "ggsearch.h"

namespace gg = ggtool::script;

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(hit, gg::memory::findGroup<std::uint32_t>(library, {
        gg::memory::eq<std::uint32_t>(0, 1121u),
        gg::memory::eq<std::uint16_t>(4, static_cast<std::uint16_t>(555)),
        gg::memory::eq<std::uint32_t>(8, 79u)
    }));
    GG_TRY(oldValue, hit.read<std::uint32_t>(8));
    GG_TRY(changed, hit.patch<std::uint32_t>(8, oldValue, 777u));
    return gg::ok("quick: updated T2 " + std::to_string(changed.before)
                  + " -> " + std::to_string(changed.after));
}

GG_MODULE(run)
