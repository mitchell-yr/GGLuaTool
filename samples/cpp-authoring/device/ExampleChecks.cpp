#include <jni.h>
#include <cstdint>
#include <stdexcept>
#include "example_cases.h"
#include "fixture.h"
#include "ggsearch.h"

// Only build the fixed APK assets. Keep each example's identically named
// entry and helpers separate, with shared headers already included above.
namespace hello {
#include "hello.cpp"
}
namespace ui_preview {
#include "cpp_sdk/examples/ui_preview.cpp"
}
namespace base_offset {
#include "base_offset.cpp"
}
namespace ui {
#include "ui.cpp"
}
namespace unique {
#include "unique.cpp"
}

namespace process_check {
namespace gg = ggtool::script;

extern "C" __attribute__((visibility("default"))) std::uint32_t
    ggs_authoring_target[8] = {1121, 555, 79, 888, 2468, 1357, 0, 777};
extern "C" __attribute__((visibility("default"))) std::uintptr_t
    ggs_authoring_link = reinterpret_cast<std::uintptr_t>(&ggs_authoring_target[7]);
extern "C" __attribute__((visibility("default"))) std::uintptr_t
    ggs_authoring_root = reinterpret_cast<std::uintptr_t>(&ggs_authoring_link);

struct Restore {
    ~Restore() {
        ggs_authoring_target[0] = 1121;
        ggs_authoring_target[1] = 555;
        ggs_authoring_target[3] = 888;
    }
};

int run() {
    Restore restore;
    int cases = 0;
    auto unwrap = [&](auto result) {
        if (!result) throw std::runtime_error(result.error().message);
        ++cases;
        return std::move(result).value();
    };
    auto expect = [&](bool condition, const char* message) {
        if (!condition) throw std::runtime_error(message);
        ++cases;
    };

    auto library = unwrap(gg::Library::find("libauthoring_examples.so"));
    auto table = unwrap(library.symbol<gg::u32>("ggs_authoring_target"));
    expect(unwrap(table.read()) == 1121, "symbol read");

    expect(table.raw() >= library.base(), "symbol outside module");
    const auto tableOffset = table.raw() - library.base();
    auto third = unwrap(library.address<gg::u32>(tableOffset + 3 * sizeof(gg::u32)));
    auto baseChange = unwrap(third.patch(888, 900));
    expect(baseChange.before == 888 && baseChange.after == 900
           && ggs_authoring_target[3] == 900, "base+offset independent read-back");
    unwrap(third.writeVerified(888));

    auto unique = unwrap(gg::memory::findGroup<gg::u32>(library, {
        gg::memory::eq<gg::u32>(0, 1121u),
        gg::memory::eq<std::uint16_t>(4, static_cast<std::uint16_t>(555u)),
        gg::memory::eq<gg::u32>(8, 79u)
    }));
    expect(unique.address() == table.raw(), "unique search selected wrong address");
    auto searchChange = unwrap(unique.patch(1121u, 1200u));
    expect(searchChange.after == 1200 && ggs_authoring_target[0] == 1200,
           "search independent read-back");
    unwrap(unique.patch(1200u, 1121u));

    gg::Context click(R"({"ggui":2,"event":"click","id":"apply","values":{"arm":"true","speed":"75"}})");
    expect(click.on("apply", "click") && click.boolean("arm", false), "UI event snapshot");
    const auto speed = unwrap(click.requireInt("speed", 0, 100));
    auto first = unwrap(table.offset(sizeof(gg::u32)));
    auto uiChange = unwrap(first.writeVerified(static_cast<gg::u32>(speed)));
    expect(uiChange.after == 75 && ggs_authoring_target[1] == 75,
           "UI write independent read-back");
    unwrap(first.writeVerified(555));

    auto link = unwrap(library.symbol<std::uintptr_t>("ggs_authoring_link"));
    auto pointee = unwrap(link.readPointer(0));
    expect(unwrap(pointee.as<gg::u32>().read()) == 777, "process pointer chain");
    expect(ggs_authoring_target[0] == 1121 && ggs_authoring_target[1] == 555
           && ggs_authoring_target[3] == 888, "fixture restore");
    return cases;
}
} // namespace process_check

extern "C" JNIEXPORT void JNICALL
Java_mituran_gglua_tool_cppstudio_AuthoringCheck_resetChain(JNIEnv*, jclass, jint emptyLayer) {
    using namespace process_check;
    ggs_authoring_root = emptyLayer == 1 ? 0 : reinterpret_cast<std::uintptr_t>(&ggs_authoring_link);
    ggs_authoring_link = emptyLayer == 2 ? 0 : reinterpret_cast<std::uintptr_t>(&ggs_authoring_target[7]);
    ggs_authoring_target[7] = 777;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_mituran_gglua_tool_cppstudio_AuthoringCheck_chainMatches(JNIEnv*, jclass, jint value) {
    const std::uint32_t expected[] = {1121, 555, 79, 888, 2468, 1357, 0, static_cast<std::uint32_t>(value)};
    for (int i = 0; i < 8; ++i)
        if (process_check::ggs_authoring_target[i] != expected[i]) return false;
    return true;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_mituran_gglua_tool_cppstudio_AuthoringCheck_fixtureMatches(
        JNIEnv*, jclass, jint third, jint found, jint first) {
    return process_check::ggs_authoring_target[3] == static_cast<std::uint32_t>(third)
        && process_check::ggs_authoring_target[0] == static_cast<std::uint32_t>(found)
        && process_check::ggs_authoring_target[1] == static_cast<std::uint32_t>(first);
}
extern "C" JNIEXPORT jint JNICALL
Java_mituran_gglua_tool_cppstudio_AuthoringCheck_checkProcessBackend(JNIEnv* env, jclass) {
    try {
        return process_check::run();
    } catch (const std::exception& error) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
        return 0;
    }
}
extern "C" JNIEXPORT jint JNICALL
Java_mituran_gglua_tool_cppstudio_AuthoringCheck_checkExample(JNIEnv* env, jclass, jstring sample) {
    const char* chars = env->GetStringUTFChars(sample, nullptr);
    if (!chars) return 0;
    try {
        const std::string name(chars);
        env->ReleaseStringUTFChars(sample, chars);
        chars = nullptr;
        if (name == "hello") return checkExample(name, hello::gg_user_entry);
        if (name == "ui_preview") return checkExample(name, ui_preview::gg_user_entry);
        if (name == "base_offset") return checkExample(name, base_offset::gg_user_entry);
        if (name == "ui") return checkExample(name, ui::gg_user_entry);
        if (name == "unique") return checkExample(name, unique::gg_user_entry);
        throw std::invalid_argument(name);
    } catch (const std::exception& error) {
        if (chars) env->ReleaseStringUTFChars(sample, chars);
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
        return 0;
    }
}
