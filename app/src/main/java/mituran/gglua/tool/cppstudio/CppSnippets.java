package mituran.gglua.tool.cppstudio;

import android.content.Context;
import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import mituran.gglua.tool.CppCompiler;

/** C++17 module templates plus any user templates from the shared template folder. */
final class CppSnippets {
    static final class Snippet {
        final String name;
        final String code;
        final boolean legacy;

        Snippet(String name, String code, boolean legacy) {
            this.name = name;
            this.code = code;
            this.legacy = legacy;
        }
    }

    private CppSnippets() {}

    static List<Snippet> load(Context context) {
        List<Snippet> result = new ArrayList<>();
        result.add(new Snippet("模块入口（当前 ABI）", entry(), false));
        result.add(new Snippet("读取悬浮窗控件（ggui.h）", uiControls(), false));
        result.add(new Snippet("读取 uint32（ggmemory.h）", readU32(), false));
        result.add(new Snippet("写入并读回 uint32", writeU32(), false));
        result.add(new Snippet("头文件起始", "#pragma once\n\n// 项目内共享声明写在这里。\n", false));

        try {
            CppCompiler.ensureBuiltinTemplates("cpp", context);
            File dir = new File(Environment.getExternalStorageDirectory(), "GGtool/templates/cpp");
            File[] files = dir.listFiles();
            if (files != null) {
                java.util.Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
                for (File file : files) {
                    if (!file.isFile() || !file.getName().endsWith(".json")) continue;
                    try {
                        JSONObject json = new JSONObject(CppProject.readText(file));
                        String code = json.getString("code");
                        if (code.trim().isEmpty()) continue;
                        String name = file.getName().substring(0, file.getName().length() - 5);
                        result.add(new Snippet("旧版参考 · " + name, code, true));
                    } catch (Exception ignored) { /* skip one malformed user template */ }
                }
            }
        } catch (Exception ignored) { /* external templates are optional */ }
        return result;
    }

    private static String entry() {
        return String.join("\n",
                "#include <string>",
                "",
                "// 每次执行时 input 来自悬浮窗/运行器；返回值 0 表示成功。",
                "int gg_user_entry(const std::string &input, std::string &output) {",
                "    output = \"module-ready:\" + input;",
                "    return 0;",
                "}",
                "");
    }

    private static String readU32() {
        return String.join("\n",
                "#include <cstdint>",
                "#include <string>",
                "",
                "#include \"ggmemory.h\"",
                "",
                "int gg_user_entry(const std::string &input, std::string &output) {",
                "    (void)input;",
                "    using namespace ggtool::memory;",
                "    // 改成目标进程已加载的库名和导出数据符号。",
                "    const std::uintptr_t address = resolveExport(\"libexample.so\", \"g_example_value\");",
                "    if (address == 0) { output = lastError(); return 1; }",
                "    std::uint32_t value = 0;",
                "    if (!readU32(address, value)) { output = lastError(); return 2; }",
                "    output = \"value=\" + std::to_string(value);",
                "    return 0;",
                "}",
                "");
    }

    private static String uiControls() {
        return String.join("\n",
                "#include <string>",
                "",
                "#include \"ggui.h\"",
                "",
                "int gg_user_entry(const std::string &input, std::string &output) {",
                "    ggtool::ui::Input ui(input);",
                "    if (!ui.valid()) { output = \"invalid ggui input\"; return 1; }",
                "    // 控件默认事件名：按钮 click，值控件 change；可在样式编辑器里修改。",
                "    if (ui.triggered(\"click\")) {",
                "        const bool arm = ui.boolean(\"arm\", false);",
                "        const long long speed = ui.integer(\"speed\", 50);",
                "        output = \"click arm=\" + std::to_string(arm) + \" speed=\" + std::to_string(speed);",
                "    } else {",
                "        output = \"tick mode=\" + ui.text(\"mode\", \"fast\")",
                "                + \" note=\" + ui.text(\"note\", \"\");",
                "    }",
                "    return 0;",
                "}",
                "");
    }

    private static String writeU32() {
        return String.join("\n",
                "#include <cstdint>",
                "#include <string>",
                "",
                "#include \"ggmemory.h\"",
                "",
                "int gg_user_entry(const std::string &input, std::string &output) {",
                "    (void)input;",
                "    using namespace ggtool::memory;",
                "    // 仅修改目标进程中有权限写的地址；先确认库及符号属于目标。",
                "    const std::uintptr_t address = resolveExport(\"libexample.so\", \"g_example_value\");",
                "    if (address == 0) { output = lastError(); return 1; }",
                "    constexpr std::uint32_t kValue = 12345u;",
                "    if (!writeU32(address, kValue)) { output = lastError(); return 2; }",
                "    std::uint32_t check = 0;",
                "    if (!readU32(address, check) || check != kValue) {",
                "        output = \"verify failed\";",
                "        return 3;",
                "    }",
                "    output = \"write ok: \" + std::to_string(check);",
                "    return 0;",
                "}",
                "");
    }
}
