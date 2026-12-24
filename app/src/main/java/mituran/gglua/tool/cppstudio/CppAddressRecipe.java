package mituran.gglua.tool.cppstudio;

import java.math.BigInteger;
import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;

/** Single-run data symbol and explicit, fixed pointer path recipes. */
final class CppAddressRecipe {
    static final String SYMBOL = "symbol";
    static final String INDEX = "index";
    static final String OFFSETS = "offsets";
    private static final int MAX_STEPS = 16;

    final Params data = new Params();
    final boolean chain;
    String symbol = "ggs_vmp_target";
    String index = "3";
    String offsets = "0,0";
    boolean bySymbol = true;
    boolean readFirst = true;
    boolean write;

    CppAddressRecipe(boolean chain) {
        this.chain = chain;
        data.name = chain ? "固定指针链" : "导出符号";
        data.moduleOffset = "";
        if (chain) {
            data.library = "libauthoring_examples.so";
            symbol = "ggs_authoring_root";
            data.expectedValue = "777";
        }
    }

    private BigInteger[] steps() throws ValidationException {
        String raw = requiredText(offsets, OFFSETS, "偏移链", 384);
        String[] parts = raw.split("[,，;；]", -1);
        if (parts.length > MAX_STEPS)
            throw new ValidationException(OFFSETS, "最多填写 16 个偏移");
        if (!readFirst && parts.length < 2)
            throw new ValidationException(OFFSETS, "未勾选起点读取时，至少填两个偏移，最后一个用于定位字段");
        BigInteger[] steps = new BigInteger[parts.length];
        for (int i = 0; i < parts.length; ++i)
            steps[i] = number(parts[i], OFFSETS, "第 " + (i + 1) + " 个偏移", Type.U64.maximum, false);
        return steps;
    }

    String generate() throws ValidationException {
        return generate(null);
    }

    String generate(CppControlRecipe.Plan plan) throws ValidationException {
        boolean dynamic = plan != null && plan.fromControl;
        boolean expected = data.expectedEnabled && !dynamic;
        if (dynamic && !write) throw new ValidationException(CppControlRecipe.NUMBER, "只读模式无需选择新值来源");
        requiredText(data.name, FIELD_NAME, "模块名称", 80);
        String library = requiredText(data.library, FIELD_LIBRARY, "库名或已加载路径", 240);
        Type type = data.type;
        boolean exported = !chain || bySymbol;
        String name = exported ? requiredText(symbol, SYMBOL, "导出符号", 240) : "";
        BigInteger start = exported ? BigInteger.ZERO
                : number(data.moduleOffset, FIELD_MODULE_OFFSET, "模块偏移", Type.U64.maximum, false);
        BigInteger[] path = chain ? steps() : null;
        if (chain && !readFirst && start.add(path[0]).compareTo(Type.U64.maximum) > 0)
            throw new ValidationException(OFFSETS, "模块偏移与第一个偏移相加超过 64 位地址范围");

        StringBuilder source = new StringBuilder(1600);
        source.append("#include <cstdint>\n#include <string>\n\n#include \"ggtool.h\"\n\n")
                .append("namespace gg = ggtool::script;\n\nnamespace recipe {\n")
                .append(plan == null ? "// ===== 可修改参数：" + (write ? "固定值修改" : "只读") + "、单次执行 =====\n"
                        : plan.constants)
                .append("constexpr const char* kLibraryName = \"").append(quote(library)).append("\";\n");
        if (exported)
            source.append("constexpr const char* kSymbol = \"").append(quote(name)).append("\";\n");
        else constant(source, "kModuleOffset", start);
        if (chain) {
            for (int i = 0; i < path.length; ++i) constant(source, "kOffset" + (i + 1), path[i]);
        } else {
            BigInteger width = BigInteger.valueOf(type == Type.U32 ? 4 : 8);
            BigInteger element = number(index, INDEX, "数组下标", Type.U64.maximum.divide(width), true);
            BigInteger field = number(data.fieldOffset, FIELD_FIELD_OFFSET, "附加字段偏移", Type.U64.maximum, true);
            if (element.multiply(width).add(field).compareTo(Type.U64.maximum) > 0)
                throw new ValidationException(FIELD_FIELD_OFFSET, "数组偏移与附加字段偏移相加超过 64 位地址范围");
            constant(source, "kIndex", element);
            constant(source, "kFieldOffset", field);
        }
        if (write) {
            if (!dynamic) value(source, "kNewValue", data.newValue, FIELD_NEW_VALUE, "固定新值");
            if (expected) value(source, "kExpectedOldValue", data.expectedValue, FIELD_EXPECTED, "期望旧值");
        }
        String targetType = "gg::" + type.cpp;
        String rootType = chain ? "std::uintptr_t" : targetType;
        source.append("} // namespace recipe\n\ngg::Result run(gg::Context&")
                .append(plan == null ? ") {\n" : " ctx) {\n" + plan.guard)
                .append("    GG_TRY(library, gg::Library::find(recipe::kLibraryName));\n");
        if (exported) {
            source.append("    auto symbol = library.symbol<").append(rootType).append(">(recipe::kSymbol);\n")
                    .append("    if (!symbol) return gg::fail(symbol.error().code, symbol.error().message\n")
                    .append("        + \"; check exported data symbol: \" + recipe::kSymbol);\n")
                    .append("    auto root = symbol.value();\n");
        } else source.append("    GG_TRY(root, library.address<std::uintptr_t>(recipe::kModuleOffset));\n");
        if (chain) {
            int layer = 0;
            String current = "root";
            if (readFirst) {
                source.append("    GG_TRY(ptr1, root.readPointer(1));\n");
                current = "ptr1";
                ++layer;
            }
            for (int i = 1; i <= path.length; ++i) {
                source.append("    GG_TRY(slot").append(i).append(", ").append(current)
                        .append(".offset(recipe::kOffset").append(i).append("));\n");
                if (i < path.length) {
                    current = "ptr" + (++layer);
                    source.append("    GG_TRY(").append(current).append(", slot").append(i)
                            .append(".readPointer(").append(layer).append("));\n");
                }
            }
            source.append("    auto target = slot").append(path.length).append(".as<").append(targetType).append(">();\n");
        } else {
            source.append("    GG_TRY(element, root.offset(recipe::kIndex * sizeof(").append(targetType).append(")));\n")
                    .append("    GG_TRY(target, element.offset(recipe::kFieldOffset));\n");
        }
        if (write) {
            if (expected && plan != null && plan.intervalMs > 0) {
                source.append("    GG_TRY(current, target.read());\n")
                        .append("    if (current == recipe::kNewValue) return gg::ok(\"already \" + std::to_string(current));\n");
            }
            source.append(verifiedChange(data.type, expected, dynamic))
                    .append("    return gg::ok(\"updated \" + std::to_string(change.before)\n")
                    .append("                  + \" -> \" + std::to_string(change.after));\n");
        } else {
            source.append("    GG_TRY(current, target.read());\n")
                    .append("    return gg::ok(\"value \" + std::to_string(current));\n");
        }
        return source.append("}\n\nGG_MODULE(run)\n").toString();
    }

    private static void constant(StringBuilder source, String id, BigInteger value) {
        source.append("constexpr std::uintptr_t ").append(id).append(" = ").append(hex(value, "ULL")).append(";\n");
    }

    private void value(StringBuilder source, String id, String raw, String field, String label)
            throws ValidationException {
        BigInteger n = number(raw, field, label, data.type.maximum, false);
        source.append("constexpr gg::").append(data.type.cpp).append(" ").append(id)
                .append(" = ").append(hex(n, data.type.suffix)).append(";\n");
    }
}
