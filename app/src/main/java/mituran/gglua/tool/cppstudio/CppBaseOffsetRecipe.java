package mituran.gglua.tool.cppstudio;

import java.math.BigInteger;
import java.util.Locale;

/** Deterministic mode-A source generator for the first fixed-value, one-shot recipe. */
final class CppBaseOffsetRecipe {
    static final String FIELD_NAME = "name";
    static final String FIELD_LIBRARY = "library";
    static final String FIELD_MODULE_OFFSET = "moduleOffset";
    static final String FIELD_FIELD_OFFSET = "fieldOffset";
    static final String FIELD_NEW_VALUE = "newValue";
    static final String FIELD_EXPECTED = "expected";

    private static final BigInteger MAX_U32 = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE);
    private static final BigInteger MAX_U64 = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    enum Type {
        U32("u32", MAX_U32, "u", "Dword · 4 字节整数"),
        U64("u64", MAX_U64, "ULL", "Qword · 8 字节整数");
        final String cpp;
        final BigInteger maximum;
        final String suffix;
        final String label;
        Type(String cpp, BigInteger maximum, String suffix, String label) {
            this.cpp = cpp;
            this.maximum = maximum;
            this.suffix = suffix;
            this.label = label;
        }
    }

    static final class Params {
        String name = "基址偏移修改";
        String library = "libvmpfixture.so";
        Type type = Type.U32;
        String moduleOffset = "0x3B0C";
        String fieldOffset = "0";
        String newValue = "0x12345678";
        boolean expectedEnabled = true;
        String expectedValue = "888";

        Params copy() {
            Params value = new Params();
            value.name = name;
            value.library = library;
            value.type = type;
            value.moduleOffset = moduleOffset;
            value.fieldOffset = fieldOffset;
            value.newValue = newValue;
            value.expectedEnabled = expectedEnabled;
            value.expectedValue = expectedValue;
            return value;
        }
    }

    static final class ValidationException extends Exception {
        final String field;
        ValidationException(String field, String message) {
            super(message);
            this.field = field;
        }
    }

    private CppBaseOffsetRecipe() {}

    static String generate(Params input) throws ValidationException {
        return generate(input, null);
    }

    static String generate(Params input, CppControlRecipe.Plan plan) throws ValidationException {
        if (input == null || input.type == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        Params value = input.copy();
        value.name = requiredText(value.name, FIELD_NAME, "模块名称", 80);
        value.library = requiredText(value.library, FIELD_LIBRARY, "库名或已加载路径", 240);
        BigInteger module = number(value.moduleOffset, FIELD_MODULE_OFFSET, "模块偏移", MAX_U64, false);
        BigInteger field = number(value.fieldOffset, FIELD_FIELD_OFFSET, "附加字段偏移", MAX_U64, true);
        if (module.add(field).compareTo(MAX_U64) > 0)
            throw new ValidationException(FIELD_FIELD_OFFSET, "模块偏移与附加字段偏移相加后超过 64 位地址范围");
        boolean dynamic = plan != null && plan.fromControl;
        boolean guardExpected = value.expectedEnabled && !dynamic;
        BigInteger next = dynamic ? null : number(value.newValue, FIELD_NEW_VALUE, "固定新值", value.type.maximum, false);
        BigInteger expected = value.expectedEnabled
                ? number(value.expectedValue, FIELD_EXPECTED, "期望旧值", value.type.maximum, false) : BigInteger.ZERO;

        StringBuilder source = new StringBuilder(1400);
        source.append("#include <cstdint>\n#include <string>\n\n#include \"ggtool.h\"\n\n")
                .append("namespace gg = ggtool::script;\n\n")
                .append("namespace recipe {\n")
                .append(plan == null ? "// ===== 可修改参数：固定值、单次执行 =====\n" : plan.constants)
                .append("constexpr const char* kLibraryName = \"").append(quote(value.library)).append("\";\n")
                .append("constexpr std::uintptr_t kModuleOffset = ").append(hex(module, "ULL")).append(";\n")
                .append("constexpr std::uintptr_t kFieldOffset = ").append(hex(field, "ULL")).append(";\n");
        if (!dynamic) source.append("constexpr gg::").append(value.type.cpp).append(" kNewValue = ")
                .append(hex(next, value.type.suffix)).append(";\n");
        if (guardExpected) source.append("constexpr gg::").append(value.type.cpp)
                .append(" kExpectedOldValue = ").append(hex(expected, value.type.suffix)).append(";\n");
        source.append("} // namespace recipe\n\n")
                .append("gg::Result run(gg::Context& ctx) {\n")
                .append(plan == null ? "    (void)ctx; // 单次执行，不读取悬浮窗控件。\n" : plan.guard)
                .append("    GG_TRY(library, gg::Library::find(recipe::kLibraryName));\n")
                .append("    GG_TRY(base, library.address<gg::").append(value.type.cpp)
                .append(">(recipe::kModuleOffset));\n")
                .append("    GG_TRY(target, base.offset(recipe::kFieldOffset));\n");
        if (guardExpected && plan != null && plan.intervalMs > 0) {
            source.append("    GG_TRY(current, target.read());\n")
                    .append("    if (current == recipe::kNewValue) return gg::ok(\"already \" + std::to_string(current));\n");
        }
        source.append(verifiedChange(value.type, guardExpected, dynamic))
                .append("    return gg::ok(\"updated \" + std::to_string(change.before)\n")
                .append("                  + \" -> \" + std::to_string(change.after));\n")
                .append("}\n\nGG_MODULE(run)\n");
        return source.toString();
    }

    static String verifiedChange(Type type, boolean expected, boolean dynamic) {
        String next = dynamic ? "static_cast<gg::" + type.cpp + ">(selected)" : "recipe::kNewValue";
        return "    GG_TRY(change, target." + (expected ? "patch(recipe::kExpectedOldValue, " : "writeVerified(")
                + next + "));\n";
    }

    static String requiredText(String raw, String field, String label, int maximum)
            throws ValidationException {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) throw new ValidationException(field, label + "不能为空");
        if (value.length() > maximum)
            throw new ValidationException(field, label + "最多 " + maximum + " 个字符");
        for (int i = 0; i < value.length(); ++i) {
            char c = value.charAt(i);
            if (c < 32 || c == 127) throw new ValidationException(field, label + "不能包含控制字符");
        }
        return value;
    }

    static BigInteger number(String raw, String field, String label, BigInteger maximum,
                                     boolean emptyAsZero) throws ValidationException {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            if (emptyAsZero) return BigInteger.ZERO;
            throw new ValidationException(field, label + "不能为空");
        }
        if (value.startsWith("-")) throw new ValidationException(field, label + "不能为负数");
        if (value.startsWith("+")) throw new ValidationException(field, label + "不要包含正号；请输入十进制或 0x 十六进制");
        boolean hexadecimal = value.startsWith("0x") || value.startsWith("0X");
        String digits = hexadecimal ? value.substring(2) : value;
        if (digits.isEmpty()) throw new ValidationException(field, label + "缺少数字");
        if (!digits.matches(hexadecimal ? "[0-9a-fA-F]+" : "[0-9]+"))
            throw new ValidationException(field, label + (hexadecimal ? "含有非法十六进制字符" : "仅支持十进制或 0x 十六进制"));
        int radix = hexadecimal ? 16 : 10;
        int start = 0;
        while (start < digits.length() - 1 && digits.charAt(start) == '0') ++start;
        if (digits.length() - start <= maximum.toString(radix).length()) {
            BigInteger parsed = new BigInteger(digits.substring(start), radix);
            if (parsed.compareTo(maximum) <= 0) return parsed;
        }
        throw new ValidationException(field, label + "超出范围，最大为 " + maximum
                + "（0x" + maximum.toString(16).toUpperCase(Locale.ROOT) + "）");
    }

    static String hex(BigInteger value, String suffix) {
        return "0x" + value.toString(16).toUpperCase(Locale.ROOT) + suffix;
    }

    static String quote(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
