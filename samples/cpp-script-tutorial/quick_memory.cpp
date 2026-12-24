// 教程第 2.5 节：用 gg::memory 找唯一整数并受保护地修改。
// 仅针对 GGTool 自有 VMP 靶场 libvmpfixture.so；T0 初值为 1121。
#include <cstdint>
#include <string>

#include "ggsearch.h"

namespace gg = ggtool::script;

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(library, 1121u, 12648430u));
    return gg::ok("quick: updated T0 " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
