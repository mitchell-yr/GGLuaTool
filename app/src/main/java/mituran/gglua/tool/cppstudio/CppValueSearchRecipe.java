package mituran.gglua.tool.cppstudio;

import java.math.BigInteger;
import java.util.StringJoiner;

import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;

/** Uses SDK v2's position-aware unique Dword search inside one named library. */
final class CppValueSearchRecipe {
    static final String FIELD_SEARCH = "searchValue";
    static final String FIELD_NEIGHBORS = "neighbors";
    static final String FIELD_LIMIT = "limit";
    static final int MAX_NEIGHBORS = 16;
    static final int MAX_NEIGHBOR_OFFSET = 4096;
    static final int MAX_LIMIT = 4096;

    static final class Params {
        String name = "值搜索修改";
        String library = "libvmpfixture.so";
        String value = "1121";
        String newValue = "0x00C0FFEE";
        String neighbors = "";
        String limit = "256";
    }

    private CppValueSearchRecipe() {}

    private static String dword(String raw, String field, String label) throws ValidationException {
        return number(raw, field, label, Type.U32.maximum, false).toString() + "u";
    }

    static String generate(Params p) throws ValidationException {
        return generate(p, null);
    }

    static String generate(Params p, CppControlRecipe.Plan plan) throws ValidationException {
        if (p == null) throw new ValidationException(FIELD_NAME, "配方参数不完整");
        requiredText(p.name, FIELD_NAME, "模块名称", 80);
        String library = requiredText(p.library, FIELD_LIBRARY, "库名或已加载路径", 240);
        String value = dword(p.value, FIELD_SEARCH, "搜索值");
        boolean dynamic = plan != null && plan.fromControl;
        if (plan != null && plan.intervalMs != 0)
            throw new ValidationException(CppControlRecipe.TIMING, "值搜索只支持启用一次或控件事件。首次写入后原搜索值会改变，周期重复将不再匹配。");
        if (dynamic && plan.numberMinimum < 0)
            throw new ValidationException(CppControlRecipe.LOW, "Dword 新值范围不能小于 0");
        String next = dynamic ? "static_cast<gg::u32>(selected)"
                : hex(number(p.newValue, FIELD_NEW_VALUE, "固定新值", Type.U32.maximum, false), "u");
        StringJoiner neighbors = new StringJoiner(", ");
        String raw = p.neighbors == null ? "" : p.neighbors.trim();
        if (!raw.isEmpty()) {
            String[] parts = raw.split("[,，;；]", MAX_NEIGHBORS + 1);
            if (parts.length > MAX_NEIGHBORS)
                throw new ValidationException(FIELD_NEIGHBORS, "最多填写 " + MAX_NEIGHBORS + " 个相对位置");
            java.util.HashSet<Integer> offsets = new java.util.HashSet<>();
            for (int i = 0; i < parts.length; ++i) {
                String[] pair = parts[i].trim().split("=", -1);
                if (pair.length != 2) throw new ValidationException(FIELD_NEIGHBORS,
                        "第 " + (i + 1) + " 项格式为 Dword偏移=期望值，例如 -1=555");
                int offset;
                try { offset = Integer.parseInt(pair[0].trim()); }
                catch (NumberFormatException error) {
                    throw new ValidationException(FIELD_NEIGHBORS, "相对位置请输入 Dword 项数");
                }
                if (offset == 0 || Math.abs((long) offset) > MAX_NEIGHBOR_OFFSET)
                    throw new ValidationException(FIELD_NEIGHBORS,
                            "相对位置不能为 0，范围为 ±" + MAX_NEIGHBOR_OFFSET + " 个 Dword");
                if (!offsets.add(offset)) throw new ValidationException(FIELD_NEIGHBORS, "相对位置不能重复");
                neighbors.add("{" + offset + ", " + dword(pair[1], FIELD_NEIGHBORS,
                        "第 " + (i + 1) + " 个相对值") + "}");
            }
        }
        int limit = number(p.limit, FIELD_LIMIT, "候选上限", BigInteger.valueOf(MAX_LIMIT), false).intValue();
        if (limit < 2) throw new ValidationException(FIELD_LIMIT, "候选上限需为 2～" + MAX_LIMIT + "，达到上限会停止");
        return "#include \"ggtool.h\"\n\n"
                + "namespace gg = ggtool::script;\n\n"
                + "namespace recipe {\n"
                + "// 可修改参数 · Dword（4 字节无符号整数）\n"
                + (plan == null ? "" : plan.constants)
                + "constexpr const char* kLibraryName = \"" + quote(library) + "\";\n"
                + "constexpr gg::u32 kSearchValue = " + value + ";\n"
                + (dynamic ? "" : "constexpr gg::u32 kNewValue = " + next + ";\n")
                + "constexpr std::size_t kLimit = " + limit + ";\n"
                + "const std::vector<gg::U32Neighbor> kNeighbors = {" + neighbors + "};\n"
                + "} // namespace recipe\n\n"
                + "gg::Result run(gg::Context&" + (plan == null ? "" : " ctx") + ") {\n"
                + (plan == null ? "" : plan.guard)
                + "    GG_TRY(library, gg::Library::find(recipe::kLibraryName));\n"
                + "    GG_TRY(searchResult, gg::findUniqueU32AtOffsets(library, recipe::kSearchValue,\n"
                + "            recipe::kNeighbors, recipe::kLimit, true));\n"
                + "    GG_TRY(change, searchResult.target.patch(recipe::kSearchValue, "
                + (dynamic ? next : "recipe::kNewValue") + "));\n"
                + "    return gg::ok(\"candidates \" + std::to_string(searchResult.initialCandidates)\n"
                + "                  + \" -> \" + std::to_string(searchResult.improvedCandidates)\n"
                + "                  + \", updated \" + std::to_string(change.before)\n"
                + "                  + \" -> \" + std::to_string(change.after));\n"
                + "}\n\nGG_MODULE(run)\n";
    }
}
