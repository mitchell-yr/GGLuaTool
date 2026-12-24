package mituran.gglua.tool.cppstudio;

import com.ggtool.clang.plugin.api.CompilerApi;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Atomic source replacement used only after the recipe's explicit overwrite confirmation. */
final class CppRecipeFiles {
    private CppRecipeFiles() {}

    /** Bind confirmation to the actual file, including changes made while previewing. */
    static String targetVersion(CppProject project, CppProject.Module module) throws IOException {
        if (module == null || !module.hasSource()) throw new IOException("目标模块已移除或没有源码");
        if (module.intervalMs != 0)
            throw new IOException("此配方只支持单次执行。请先将模块运行方式改为启用时执行一次。");
        project.validateSource(module.source);
        File target = project.source(module);
        if (!Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("目标源码不可用");
        for (CppProject.Module other : project.modules) {
            if (!other.id.equals(module.id) && other.hasSource()
                    && project.source(other).getCanonicalFile().equals(target.getCanonicalFile()))
                throw new IOException("该源码也关联了「" + other.name + "」。请新建模块，避免一并覆盖。");
        }
        return module.name + "\n" + module.source + "\n" + CppProject.sha256(target);
    }

    /** Roll back only a header created by this save, never an existing or edited copy. */
    static synchronized CppProject.Module save(CppProject project, String name, String code,
                                              String overwriteId, String version, byte[] sdk) throws Exception {
        return save(project, name, code, overwriteId, version, sdk, null, null, 0, "", null, null);
    }

    /** Also allows a search recipe to ship the separate ggsearch.h asset. */
    static synchronized CppProject.Module save(CppProject project, String name, String code,
                                              String overwriteId, String version, byte[] sdk,
                                              byte[] searchSdk) throws Exception {
        return save(project, name, code, overwriteId, version, sdk, searchSdk, null, 0, "", null, null);
    }

    /** Also allows a host-session recipe to ship the separate gghost.h asset. */
    static synchronized CppProject.Module save(CppProject project, String name, String code,
                                              String overwriteId, String version, byte[] sdk,
                                              byte[] searchSdk, byte[] hostSdk) throws Exception {
        return save(project, name, code, overwriteId, version, sdk, searchSdk, hostSdk, 0, "", null, null);
    }

    static synchronized CppProject.Module save(CppProject project, String name, String code,
                                              String overwriteId, String version, byte[] sdk,
                                              int period, String bindId, String configVersion) throws Exception {
        return save(project, name, code, overwriteId, version, sdk, null, null, period, bindId, configVersion, null);
    }

    static synchronized CppProject.Module save(CppProject project, String name, String code,
                                              String overwriteId, String version, byte[] sdk,
                                              int period, String bindId, String configVersion,
                                              CppAuthoring authoring) throws Exception {
        return save(project, name, code, overwriteId, version, sdk, null, null, period, bindId, configVersion, authoring);
    }

    static synchronized CppProject.Module save(CppProject project, String name, String code,
                                              String overwriteId, String version, byte[] sdk,
                                              byte[] searchSdk, int period, String bindId,
                                              String configVersion, CppAuthoring authoring) throws Exception {
        return save(project, name, code, overwriteId, version, sdk, searchSdk, null,
                period, bindId, configVersion, authoring);
    }

    static synchronized CppProject.Module save(CppProject project, String name, String code,
                                              String overwriteId, String version, byte[] sdk,
                                              byte[] searchSdk, byte[] hostSdk, int period,
                                              String bindId, String configVersion,
                                              CppAuthoring authoring) throws Exception {
        if (period != 0 && (!CppControlRecipe.isPeriod(Integer.toString(period)) || !bindId.isEmpty()))
            throw new IOException("无效的周期或控件绑定");
        if ((period != 0 || !bindId.isEmpty()) && (overwriteId != null || configVersion == null))
            throw new IOException("调整周期或绑定触发控件时请新建模块并重新预览。");
        if (configVersion != null && !configVersion.equals(CppProject.sha256(new File(project.dir, CppProject.CONFIG))))
            throw new IOException("悬浮窗或项目配置已变化，请返回修改并重新预览。");
        if (authoring != null && (authoring.detached || !authoring.matches(CppAuthoring.sha256(code))))
            throw new IOException("配方关联与生成源码不一致");
        boolean needsHost = CppMemorySdk.requiresHostApi(code);
        boolean needsSearch = needsHost || CppMemorySdk.requiresSearchApi(code);
        CppMemorySdk.InstalledHeaders installed = CppMemorySdk.installHeaders(project, sdk,
                needsSearch ? searchSdk : null, needsHost ? hostSdk : null);
        try {
            int minimumApi = needsSearch || code.contains("findUniqueU32AtOffsets(") ? 2 : 1;
            CppMemorySdk.requireScriptHeader(project, minimumApi);
            if (needsSearch) CppMemorySdk.requireSearchHeader(project);
            if (needsHost) CppMemorySdk.requireHostHeader(project);
            if (overwriteId == null)
                return project.addSourceModule(name, code, period, bindId, authoring);
            CppProject.Module target = project.byId(overwriteId);
            if (!targetVersion(project, target).equals(version))
                throw new IOException("目标源码已变化。请重新打开配方并确认覆盖内容。");
            byte[] previous = Files.readAllBytes(project.source(target).toPath());
            CppAuthoring previousAuthoring = target.authoring;
            overwrite(project, target, code);
            try {
                target.authoring = authoring;
                project.save();
            } catch (Exception failure) {
                target.authoring = previousAuthoring;
                try {
                    replaceBytes(project.source(target), previous);
                } catch (IOException restore) {
                    failure.addSuppressed(restore);
                }
                throw failure;
            }
            return target;
        } catch (Exception failure) {
            installed.rollback(failure);
            throw failure;
        }
    }

    static void overwrite(CppProject project, CppProject.Module module, String code) throws Exception {
        if (project == null || module == null || !module.hasSource()) throw new IOException("目标模块没有源码");
        if (code == null || code.trim().isEmpty()) throw new IOException("生成源码为空");
        byte[] bytes = code.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > CompilerApi.MAX_SOURCE_BYTES) throw new IOException("入口源码过大");
        project.validateSource(module.source);
        File target = project.source(module);
        if (!Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("目标源码不可用");
        replaceBytes(target, bytes);
    }

    private static void replaceBytes(File target, byte[] bytes) throws IOException {
        Path pending = Files.createTempFile(target.getParentFile().toPath(), "recipe-", ".pending");
        try {
            Files.write(pending, bytes);
            CppProject.moveReplace(pending.toFile(), target);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
