package mituran.gglua.tool;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import mituran.gglua.tool.cppstudio.CppProject;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Conversion;

/** Publish only a complete, independently editable, single-module project. */
final class LuaCppProject {
    private LuaCppProject() {}

    static File save(ProjectStore store, String origin, Conversion result) throws Exception {
        return save(store, null, origin, result);
    }

    static File save(ProjectStore store, Context context, String origin, Conversion result) throws Exception {
        if (!result.runnable()) throw new IOException("此函数没有可保存的 C++ 源码");
        String name = result.function().name();
        String stem = "C++_" + shortName(origin) + "_" + shortName(name);
        File target = ProjectStore.available(store.projects, stem);
        return store.create(target.getName(), dir -> {
            ProjectTransfer.initialize(dir, "标准cpp项目");
            // CppProject.open adopts the existing main.cpp as its sole module.
            CppProject.writeText(new File(dir, CppProject.SRC + "/main.cpp"), result.cppSource());
            CppProject project = CppProject.open(dir);
            if (result.cppSource().contains("gglua_runtime.h")) {
                if (context == null) throw new IOException("缺少上下文，无法安装 GGLua 运行时头文件");
                // A memory module needs the runtime and the two headers it includes.
                for (String header : new String[]{"ggtool.h", "ggsearch.h", "gglua_runtime.h"}) {
                    CppProject.writeText(new File(project.includeDir, header), asset(context, header));
                }
            }
            project.rename(project.modules.get(0), name);
        });
    }

    private static String asset(Context context, String name) throws IOException {
        try (InputStream stream = context.getAssets().open("cpp_sdk/" + name)) {
            byte[] bytes = new byte[8192];
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            for (int count; (count = stream.read(bytes)) != -1; ) output.write(bytes, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String shortName(String name) {
        String safe = name.replaceAll("[^\\p{L}\\p{N}_-]+", "_");
        return safe.substring(0, Math.min(32, safe.length()));
    }
}
