// M4A optional simulation bridge. This library only links the M1 review
// examples and their isolated review::Library test double. It is never part of
// a compiled module ZIP, the injected runtime, or a source export.

#include <jni.h>

#include <cstdio>
#include <string>

#include "sim_engine.h"

namespace {

std::string fromJString(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

std::string escapeJson(const std::string& value) {
    std::string out;
    out.reserve(value.size() + 16);
    for (const unsigned char c : value) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buffer[7];
                    std::snprintf(buffer, sizeof(buffer), "\\u%04x", unsigned(c));
                    out += buffer;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    return out;
}

void appendWords(std::string& out, const std::array<ggtool::script::u32, 8>& words) {
    out += '[';
    for (std::size_t index = 0; index < words.size(); ++index) {
        if (index) out += ',';
        out += std::to_string(words[index]);
    }
    out += ']';
}

std::string resultJson(const ggtool_sim::Result& result) {
    if (!result.ok) {
        return "{\"ok\":false,\"error\":\"" + escapeJson(result.error) + "\"}";
    }
    std::string out = "{\"ok\":true";
    out += ",\"rc\":" + std::to_string(result.rc);
    out += ",\"output\":\"" + escapeJson(result.output) + "\"";
    out += ",\"stage\":\"" + escapeJson(result.stage) + "\"";
    out += ",\"calls\":" + std::to_string(result.calls);
    out += ",\"reads\":" + std::to_string(result.reads);
    out += ",\"writes\":" + std::to_string(result.writes);
    out += ",\"verifications\":" + std::to_string(result.verifications);
    out += ",\"before\":";
    appendWords(out, result.before);
    out += ",\"after\":";
    appendWords(out, result.after);
    out += '}';
    return out;
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_mituran_gglua_tool_cppstudio_CppSimulation_nativeRun(
        JNIEnv* env, jclass, jstring scenarioValue, jstring messageValue, jstring faultValue) {
    const std::string scenarioText = fromJString(env, scenarioValue);
    const std::string message = fromJString(env, messageValue);
    const std::string faultText = fromJString(env, faultValue);
    ggtool_sim::Result result;
    ggtool_sim::Scenario scenario;
    ggtool_sim::Fault fault;
    if (!ggtool_sim::parseScenario(scenarioText, scenario)) {
        result.error = "unknown simulation scenario";
    } else if (!ggtool_sim::parseFault(faultText, fault)) {
        result.error = "unknown simulation fault";
    } else {
        result = ggtool_sim::run(scenario, message, fault);
    }
    const std::string json = resultJson(result);
    return env->NewStringUTF(json.c_str());
}
