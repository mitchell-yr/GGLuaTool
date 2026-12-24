#include "fixture.h"
#include <cassert>
#include <iostream>
#include <limits>

using ggtool::script::Code;
using ggtool::script::Stage;
using ggtool::script::u32;
using review::Fault;

int main() {
    review::Library lib;
    auto find = [&](unsigned limit = 16) { return review::findUniqueU32(lib, 1121, {555, 79}, limit); };
    assert(!lib.address<u32>(2) && !lib.address<u32>(32));
    assert(!lib.address<u32>(std::numeric_limits<std::size_t>::max()));
    assert(find());
    lib.words[4] = 1121;
    assert(find(2).error().code == Code::Truncated); // before filtering
    assert(find());
    lib.fault = Fault::Neighbor;
    assert(find().error().stage == Stage::Read);
    lib.fault = Fault::None;
    lib.words[5] = 555;
    lib.words[6] = 79;
    assert(find().error().code == Code::Multiple);
    lib.words[0] = lib.words[4] = 42;
    assert(find().error().code == Code::NoCandidate);
    auto target = lib.address<u32>(12).value();
    lib.fault = Fault::Read;
    assert(target.patch(888, 900).error().code == Code::ReadFailed);
    lib.fault = Fault::Write;
    assert(target.patch(888, 900).error().code == Code::WriteFailed);
    lib.fault = Fault::None;
    assert(target.patch(1, 900).error().code == Code::UnexpectedValue);
    assert(lib.writes == 0 && lib.words[3] == 888);
    lib.fault = Fault::Verify;
    assert(target.patch(888, 900).error().code == Code::VerifyFailed);
    assert(lib.writes == 1 && lib.words[3] == 900);
    lib.fault = Fault::Mismatch;
    assert(target.writeVerified(901).error().code == Code::Mismatch);
    assert(lib.writes == 2 && lib.words[3] == 901);
    lib.fault = Fault::None;
    auto change = target.patch(901, 902).value();
    assert(change.before == 901 && change.after == 902 && change.offset == 12);
    std::cout << "fixture boundaries, refusal and verification: PASS\n";
}
