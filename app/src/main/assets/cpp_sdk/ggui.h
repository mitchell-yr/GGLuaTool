#ifndef GGTOOL_GGUI_H
#define GGTOOL_GGUI_H

// GGTool authored-overlay input helper, protocol ggui=2.
//
// Include this header from a module's gg_user_entry. If the project's preset has
// no interactive controls, `input` is the original "overlay-on" string and
// legacy() is true. As soon as a button, switch, checkbox, input, slider or
// radio exists, the runtime sends compact JSON:
//
// {"ggui":2,"seq":4,"page":"home","event":"apply","id":"run_button",
//  "value":"1","values":{"speed":"42","mode":"fast","arm":"true"}}
//
// Every invocation contains a complete snapshot in values. Button taps and
// committed control changes also carry event/id/value. String values are fully
// decoded by Input, so Chinese text, quotes and backslashes are safe.
//
//   #include "ggui.h"
//   int gg_user_entry(const std::string &input, std::string &output) {
//       ggtool::ui::Input ui(input);
//       if (!ui.valid()) { output = "bad ui input"; return 1; }
//       if (ui.triggered("apply")) {
//           int speed = ui.integer("speed", 10);
//           bool arm = ui.boolean("arm", false);
//           output = "apply speed=" + std::to_string(speed);
//       } else {
//           output = "tick mode=" + ui.text("mode", "fast");
//       }
//       return 0;
//   }
//
// This file is header-only C++17 and has no Android dependency.

#include <cerrno>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <map>
#include <set>
#include <string>

namespace ggtool {
namespace ui {

class Input {
public:
    Input() = default;
    explicit Input(const std::string &raw) { parse(raw); }

    /** True for legacy "overlay-on" and for a complete ggui=2 document. */
    bool valid() const { return valid_; }
    /** True when the project did not declare any interactive controls. */
    bool legacy() const { return legacy_; }
    bool hasControls() const { return valid_ && !legacy_; }

    /** Monotonic UI change sequence; unchanged across pure periodic invocations. */
    long long sequence() const { return sequence_; }
    const std::string &page() const { return page_; }
    /** Event configured for this control, e.g. "click", "apply", "change". */
    const std::string &event() const { return event_; }
    /** Key of the control that produced the event. Empty on a pure tick. */
    const std::string &id() const { return id_; }
    /** Value committed by the control. Empty on a pure tick. */
    const std::string &value() const { return value_; }

    bool triggered(const std::string &eventName) const {
        return valid_ && !legacy_ && !event_.empty() && event_ == eventName;
    }
    bool changed(const std::string &key) const {
        return valid_ && !legacy_ && !event_.empty() && id_ == key;
    }
    bool has(const std::string &key) const { return values_.find(key) != values_.end(); }
    const std::map<std::string, std::string> &values() const { return values_; }

    std::string text(const std::string &key, const std::string &fallback = "") const {
        std::map<std::string, std::string>::const_iterator it = values_.find(key);
        return it == values_.end() ? fallback : it->second;
    }

    long long integer(const std::string &key, long long fallback = 0) const {
        const std::string raw = text(key);
        if (raw.empty()) return fallback;
        errno = 0;
        char *end = nullptr;
        long long parsed = std::strtoll(raw.c_str(), &end, 10);
        if (errno != 0 || end == raw.c_str() || *end != '\0') return fallback;
        return parsed;
    }

    double number(const std::string &key, double fallback = 0.0) const {
        const std::string raw = text(key);
        if (raw.empty()) return fallback;
        errno = 0;
        char *end = nullptr;
        double parsed = std::strtod(raw.c_str(), &end);
        if (errno != 0 || end == raw.c_str() || *end != '\0' || !std::isfinite(parsed)) return fallback;
        return parsed;
    }

    bool boolean(const std::string &key, bool fallback = false) const {
        std::map<std::string, std::string>::const_iterator it = values_.find(key);
        if (it == values_.end()) return fallback;
        std::string raw = lower(it->second);
        if (raw == "true" || raw == "1" || raw == "on" || raw == "yes") return true;
        if (raw == "false" || raw == "0" || raw == "off" || raw == "no") return false;
        return fallback;
    }

private:
    bool valid_ = false;
    bool legacy_ = false;
    long long sequence_ = 0;
    std::string page_, event_, id_, value_;
    std::map<std::string, std::string> values_;

    static std::string lower(std::string value) {
        for (char &ch : value) if (ch >= 'A' && ch <= 'Z') ch = static_cast<char>(ch - 'A' + 'a');
        return value;
    }

    static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    static void appendUtf8(std::string &out, unsigned int cp) {
        if (cp <= 0x7f) out.push_back(static_cast<char>(cp));
        else if (cp <= 0x7ff) {
            out.push_back(static_cast<char>(0xc0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else if (cp <= 0xffff) {
            out.push_back(static_cast<char>(0xe0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else {
            out.push_back(static_cast<char>(0xf0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        }
    }

    struct Parser {
        const std::string &s;
        std::size_t at = 0;
        explicit Parser(const std::string &text) : s(text) {}

        void space() {
            while (at < s.size() && (s[at] == ' ' || s[at] == '\t' || s[at] == '\n' || s[at] == '\r')) ++at;
        }
        bool take(char expected) {
            space();
            if (at >= s.size() || s[at] != expected) return false;
            ++at;
            return true;
        }
        bool hex4(unsigned int &value) {
            if (at + 4 > s.size()) return false;
            value = 0;
            for (int i = 0; i < 4; ++i) {
                int digit = hexDigit(s[at + i]);
                if (digit < 0) return false;
                value = (value << 4) | static_cast<unsigned int>(digit);
            }
            at += 4;
            return true;
        }
        bool string(std::string &out) {
            space();
            if (at >= s.size() || s[at] != '"') return false;
            ++at;
            out.clear();
            while (at < s.size()) {
                unsigned char c = static_cast<unsigned char>(s[at++]);
                if (c == '"') return true;
                if (c < 0x20) return false;
                if (c != '\\') { out.push_back(static_cast<char>(c)); continue; }
                if (at >= s.size()) return false;
                char esc = s[at++];
                switch (esc) {
                    case '"': out.push_back('"'); break;
                    case '\\': out.push_back('\\'); break;
                    case '/': out.push_back('/'); break;
                    case 'b': out.push_back('\b'); break;
                    case 'f': out.push_back('\f'); break;
                    case 'n': out.push_back('\n'); break;
                    case 'r': out.push_back('\r'); break;
                    case 't': out.push_back('\t'); break;
                    case 'u': {
                        unsigned int cp = 0;
                        if (!hex4(cp)) return false;
                        if (cp >= 0xd800 && cp <= 0xdbff && at + 2 <= s.size()
                                && s[at] == '\\' && s[at + 1] == 'u') {
                            at += 2;
                            unsigned int low = 0;
                            if (!hex4(low) || low < 0xdc00 || low > 0xdfff) return false;
                            cp = 0x10000 + ((cp - 0xd800) << 10) + (low - 0xdc00);
                        } else if (cp >= 0xd800 && cp <= 0xdfff) {
                            return false;
                        }
                        appendUtf8(out, cp);
                        break;
                    }
                    default: return false;
                }
            }
            return false;
        }
        bool numberToken(std::string &out) {
            space();
            std::size_t begin = at;
            if (at < s.size() && s[at] == '-') ++at;
            std::size_t digits = at;
            while (at < s.size() && s[at] >= '0' && s[at] <= '9') ++at;
            if (at == digits || (at - digits > 1 && s[digits] == '0')) return false;
            if (at < s.size() && s[at] == '.') {
                ++at;
                std::size_t fraction = at;
                while (at < s.size() && s[at] >= '0' && s[at] <= '9') ++at;
                if (at == fraction) return false;
            }
            if (at < s.size() && (s[at] == 'e' || s[at] == 'E')) {
                ++at;
                if (at < s.size() && (s[at] == '+' || s[at] == '-')) ++at;
                std::size_t exponent = at;
                while (at < s.size() && s[at] >= '0' && s[at] <= '9') ++at;
                if (at == exponent) return false;
            }
            out = s.substr(begin, at - begin);
            return true;
        }
        bool literal(const char *word) {
            std::size_t n = std::char_traits<char>::length(word);
            if (s.compare(at, n, word) != 0) return false;
            at += n;
            return true;
        }
        bool skipValue(int depth = 0) {
            if (depth > 24) return false;
            space();
            if (at >= s.size()) return false;
            if (s[at] == '"') { std::string ignored; return string(ignored); }
            if (s[at] == '{') {
                ++at; space();
                if (at < s.size() && s[at] == '}') { ++at; return true; }
                while (true) {
                    std::string ignored;
                    if (!string(ignored) || !take(':') || !skipValue(depth + 1)) return false;
                    space();
                    if (at < s.size() && s[at] == ',') { ++at; continue; }
                    return take('}');
                }
            }
            if (s[at] == '[') {
                ++at; space();
                if (at < s.size() && s[at] == ']') { ++at; return true; }
                while (true) {
                    if (!skipValue(depth + 1)) return false;
                    space();
                    if (at < s.size() && s[at] == ',') { ++at; continue; }
                    return take(']');
                }
            }
            if (s[at] == 't') return literal("true");
            if (s[at] == 'f') return literal("false");
            if (s[at] == 'n') return literal("null");
            std::string ignored;
            return numberToken(ignored);
        }
        bool readValues(std::map<std::string, std::string> &values) {
            if (!take('{')) return false;
            space();
            if (at < s.size() && s[at] == '}') { ++at; return true; }
            while (true) {
                std::string key, val;
                if (!string(key) || !take(':') || !string(val)) return false;
                if (!values.emplace(key, val).second) return false;
                space();
                if (at < s.size() && s[at] == ',') { ++at; continue; }
                return take('}');
            }
        }
    };

    void parse(const std::string &raw) {
        if (raw == "overlay-on") {
            valid_ = true;
            legacy_ = true;
            return;
        }
        Parser p(raw);
        if (!p.take('{')) return;
        p.space();
        if (p.at < raw.size() && raw[p.at] == '}') return;
        bool versionSeen = false;
        std::set<std::string> fields;
        while (p.at < raw.size()) {
            std::string key, val;
            if (!p.string(key) || !p.take(':') || !fields.insert(key).second) return;
            p.space();
            if (p.at >= raw.size()) return;
            char first = raw[p.at];
            if (key == "values") {
                if (!p.readValues(values_)) return;
            } else if (key == "ggui" || key == "seq") {
                if (!p.numberToken(val)) return;
                if (key == "ggui") {
                    if (val != "2") return;
                    versionSeen = true;
                } else {
                    errno = 0;
                    char *end = nullptr;
                    sequence_ = std::strtoll(val.c_str(), &end, 10);
                    if (errno != 0 || *end != '\0' || sequence_ < 0) return;
                }
            } else if (key == "page" || key == "event" || key == "id" || key == "value") {
                if (first != '"' || !p.string(val)) return;
                if (key == "page") page_ = val;
                else if (key == "event") event_ = val;
                else if (key == "id") id_ = val;
                else value_ = val;
            } else if (!p.skipValue()) {
                return;
            }
            p.space();
            if (p.at >= raw.size()) return;
            if (raw[p.at] == ',') { ++p.at; continue; }
            if (raw[p.at] == '}') {
                ++p.at;
                p.space();
                valid_ = versionSeen && p.at == raw.size();
                return;
            }
            return;
        }
    }
};

} // namespace ui
} // namespace ggtool

#endif // GGTOOL_GGUI_H
