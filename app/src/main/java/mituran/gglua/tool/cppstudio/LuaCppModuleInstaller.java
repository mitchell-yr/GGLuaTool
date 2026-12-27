package mituran.gglua.tool.cppstudio;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Conversion;

/** Add a converted Lua function to an existing C++ project without replacing its files. */
public final class LuaCppModuleInstaller {
    private static final String[] RUNTIME_HEADERS = {"ggtool.h", "ggsearch.h", "gglua_runtime.h"};

    public interface HeaderSource {
        byte[] read(String name) throws Exception;
    }

    private LuaCppModuleInstaller() {}

    /**
     * Adds a new, ordinary source module. Missing headers required by a memory
     * conversion are installed first; existing headers and modules are never replaced.
     */
    public static CppProject.Module add(CppProject project, Conversion result, HeaderSource headers)
            throws Exception {
        if (!result.runnable()) throw new IOException("此函数没有可保存的 C++ 源码");
        List<File> created = new ArrayList<>();
        try {
            if (result.cppSource().contains("\"gglua_runtime.h\"")) {
                for (String name : RUNTIME_HEADERS) installMissing(project, name, headers, created);
            }
            return project.addSourceModule(result.function().name(), result.cppSource());
        } catch (Exception | Error failure) {
            for (int i = created.size() - 1; i >= 0; i--) {
                try {
                    Files.deleteIfExists(created.get(i).toPath());
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    private static void installMissing(CppProject project, String name, HeaderSource headers,
                                       List<File> created) throws Exception {
        File target = new File(project.includeDir, name);
        Path path = target.toPath();
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return;
            throw new IOException(name + " 路径已被占用，无法安装 GGLua 运行时");
        }
        byte[] data = headers.read(name);
        if (data == null || data.length == 0) throw new IOException("缺少内置 " + name);
        Files.write(path, data, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        created.add(target);
    }
}
