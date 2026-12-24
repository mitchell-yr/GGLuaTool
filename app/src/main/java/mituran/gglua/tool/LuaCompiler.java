package mituran.gglua.tool;

import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.Prototype;
import org.luaj.vm2.compiler.DumpState;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Set;
import mituran.gglua.tool.LuaEncryptionModule.BytecodeResult;
import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;
import mituran.gglua.tool.LuaEncryptionModule.PreparedSource;

public class LuaCompiler {

    private final BuildOutputLogManager logManager;
    private Prototype compiledPrototype; // 保存编译后的原型
    private record ExportReport(String settings, int applied, String notice) {}
    private ExportReport report;
    private String downgradeNotice = "";

    String exportNotice() {
        String notice = report == null ? "" : report.notice();
        if (downgradeNotice.isEmpty()) return notice;
        return notice.isEmpty() ? downgradeNotice : notice + "\n" + downgradeNotice;
    }

    public LuaCompiler(BuildOutputLogManager logManager) {
        this.logManager = logManager;
    }

    /**
     * 编译Lua脚本
     */
    public boolean compile(String luaCode) {
        compiledPrototype = null;
        logManager.clear();
        logManager.logInfo("开始编译Lua脚本...");

        if (luaCode == null || luaCode.trim().isEmpty()) {
            logManager.logError("脚本内容为空");
            return false;
        }

        try {
            // 语法检查
            logManager.logInfo("正在进行语法检查...");
            // 编译脚本为Prototype
            byte[] bytes = luaCode.getBytes(StandardCharsets.UTF_8);
            InputStream is = new ByteArrayInputStream(bytes);
            compiledPrototype = LuaC.ggInstance.compile(is, "script");

            logManager.logSuccess("语法检查通过");
            logManager.logInfo("脚本编译成功");

            // 输出编译信息
            String[] lines = luaCode.split("\n");
            logManager.logDebug("脚本行数: " + lines.length);
            logManager.logDebug("脚本大小: " + bytes.length + " 字节");

            // 检查特征
            if (luaCode.contains("function")) {
                logManager.logInfo("检测到函数定义");
            }
            if (luaCode.matches(".*\\b[a-zA-Z_][a-zA-Z0-9_]*\\s*=.*")) {
                logManager.logInfo("检测到变量赋值");
            }

            logManager.logSuccess("编译完成，无错误");
            return true;

        } catch (Exception e) {
            logManager.logError("编译失败: " + e.getMessage());
            compiledPrototype = null;
            return false;
        }
    }

    /** 返回该次导出的实际处理清单。任何阶段失败均不发布文件。 */
    private ExportReport compileWithEncryption(String luaCode, Set<EncryptionOption> options,
                                               boolean downgradeVmp) {
        compiledPrototype = null;
        logManager.clear();
        if (luaCode == null || luaCode.trim().isEmpty()) {
            logManager.logError("脚本内容为空");
            return null;
        }

        byte[] source = luaCode.getBytes(StandardCharsets.UTF_8);
        Prototype original = compileStage(source, "源码语法检查");
        if (original == null) return null;
        logManager.logSuccess("源码语法检查通过");
        PreparedSource processed;
        try {
            processed = LuaEncryptionModule.prepareSource(luaCode, options);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            logManager.logError("选项处理失败，" + failure.getMessage());
            return null;
        }
        String effective = downgradeVmp ? VmpFallback.apply(processed.code()) : processed.code();
        boolean unchanged = effective.equals(luaCode);
        byte[] bytes = unchanged ? source : effective.getBytes(StandardCharsets.UTF_8);
        Prototype output = unchanged ? original : compileStage(bytes, "处理后编译");
        if (output == null) return null;
        StringBuilder settings = new StringBuilder("=== Encryption Settings ===\n\n");
        StringBuilder notice = new StringBuilder();
        int applied = 0;
        for (EncryptionOption option : options) {
            boolean changed = processed.changed().contains(option);
            String detail = changed ? option.getDescription() : "源码未发生变化";
            boolean warning = !changed;
            if (option.bytecodeTransform != null) {
                try {
                    BytecodeResult result = option.bytecodeTransform.apply(output);
                    changed = result.applied();
                    detail = result.detail();
                    warning = result.warning();
                } catch (RuntimeException failure) {
                    logManager.logError(option.getName() + "处理或校验失败，已中止导出");
                    return null;
                }
            }
            if (changed) applied++;
            String status = (changed ? "✓ " : "未应用 ") + option.getName();
            settings.append(status).append("\n  ").append(detail).append("\n\n");
            if (option.bytecodeTransform != null || warning) {
                status += " · " + detail;
                if (notice.length() > 0) notice.append('\n');
                notice.append(status);
            }
            if (warning) logManager.logWarning(status);
            else logManager.logInfo(status);
        }
        if (downgradeVmp) {
            applied++;
            settings.append("✓ vmp 专用接口降级\n  ")
                    .append("仅本次编译改由普通 gg.searchNumber / gg.getResults / gg.setValues 执行；")
                    .append("原脚本未修改，不再具有抗日志还原效果。\n\n");
            if (notice.length() > 0) notice.append('\n');
            notice.append("vmp 普通接口降级（仅本次编译，原脚本未修改，不具抗日志还原效果）");
            logManager.logWarning("vmp 专用接口已降级为普通 GG 调用（仅本次编译，原脚本未修改）");
        }
        compiledPrototype = output;
        logManager.logSuccess("处理后编译通过，共应用 " + applied + " 项");
        logManager.logDebug("源码 " + source.length + " 字节，处理后 " + bytes.length + " 字节");
        return new ExportReport(settings.toString(), applied, notice.toString());
    }

    private Prototype compileStage(byte[] source, String stage) {
        try {
            return LuaC.ggInstance.compile(new ByteArrayInputStream(source), "script");
        } catch (Exception failure) {
            // 只提取行号，原始编译错误可能包含源码。
            var line = java.util.regex.Pattern.compile(":(\\d+):").matcher(String.valueOf(failure.getMessage()));
            logManager.logError(stage + "失败" + (line.find() ? "，第 " + line.group(1) + " 行" : ""));
            return null;
        }
    }

    private void dump(OutputStream out) throws IOException {
        if (compiledPrototype == null || DumpState.dump(compiledPrototype, out, true, 0, true) != 0)
            throw new IOException("字节码生成失败");
    }

    public File export(File directory, String filename, String sourceName, String code,
                       boolean bundle, boolean encrypted, Set<EncryptionOption> selected) {
        return export(directory, filename, sourceName, code, bundle, encrypted, selected, false);
    }

    /**
     * @param allowVmpDowngrade the user explicitly accepted replacing vmp.* with
     *        ordinary GG calls in the compilation input. The source is never written.
     */
    public File export(File directory, String filename, String sourceName, String code,
                       boolean bundle, boolean encrypted, Set<EncryptionOption> selected,
                       boolean allowVmpDowngrade) {
        long started = System.nanoTime();
        report = null;
        downgradeNotice = "";
        try {
            if (selected != null && selected.contains(EncryptionOption.LOCAL_VM)) {
                compiledPrototype = null;
                logManager.clear();
                if (!encrypted || selected.size() != 1)
                    throw new IOException("请开启脚本加密，并单独选择本地 VM 保护");
                logManager.logInfo("正在检查主脚本和项目模块，生成本地 VM 程序…");
                File result = LocalLuaVm.export(directory, filename, code, bundle);
                report = new ExportReport("Local VM v1", 1,
                        "已应用本地 VM 保护，未附带源码。真实 GG 调用及参数仍可能被记录。");
                logManager.logSuccess("本地 VM 导出成功 " + result.getName() + " · " + result.length()
                        + " 字节 · " + ((System.nanoTime() - started) / 1_000_000) + " ms");
                return result;
            }
            EnumSet<EncryptionOption> options = EnumSet.noneOf(EncryptionOption.class);
            if (encrypted && selected != null) options.addAll(selected);
            code = LuaModules.bundle(directory, code);
            boolean usesVmp = VmpFallback.uses(code);
            if (usesVmp && !allowVmpDowngrade) {
                logManager.clear();
                logManager.logWarning("检测到 vmp 专用接口；普通导出需要用户同意编译期降级，"
                        + "或改用本地 VM 保护。未生成文件。");
                return null;
            }
            boolean downgradeVmp = usesVmp && allowVmpDowngrade;
            if (encrypted) {
                report = compileWithEncryption(code, options, downgradeVmp);
                if (report == null) return null;
            } else if (!compile(downgradeVmp ? VmpFallback.apply(code) : code)) {
                return null;
            } else if (downgradeVmp) {
                downgradeNotice = "vmp 普通接口降级（仅本次编译，原脚本未修改，不具抗日志还原效果）";
                logManager.logWarning("vmp 专用接口已降级为普通 GG 调用（仅本次编译，原脚本未修改）");
            }
            String bundledSource = code;
            String base = sourceName.substring(0, sourceName.length() - 4);
            String info = createInfoContent(sourceName, new java.util.Date().toString());
            File result = NewOutput.publish(directory, filename, bundle ? ".zip" : ".luac", out -> {
                if (bundle) NewOutput.bundle(out, base, bundledSource, info,
                        report == null ? null : report.settings(), this::dump);
                else dump(out);
            });
            logManager.logSuccess("导出成功 " + result.getName() + " · " + result.length()
                    + " 字节 · " + ((System.nanoTime() - started) / 1_000_000) + " ms");
            return result;
        } catch (Exception error) {
            logManager.logError("导出失败，" + error.getMessage());
            return null;
        }
    }

    private String createInfoContent(String sourcePath, String timestamp) {
        StringBuilder sb = new StringBuilder();
        sb.append("========================================\n");
        sb.append("        Lua Script Compilation Package\n");
        sb.append("========================================\n\n");
        sb.append("Compilation Time: ").append(timestamp).append("\n");
        sb.append("Source File: ").append(sourcePath).append("\n");
        sb.append("Compiler: LuaJ 3.0.1\n");
        sb.append("Platform: Android\n");
        sb.append("Source included: ").append(report == null ? "Yes" : "No").append("\n");
        sb.append("Options applied: ").append(report == null ? 0 : report.applied()).append("\n");

        if (compiledPrototype != null) {
            sb.append("\n--- Main chunk ---\n");
            sb.append("Direct child functions: ").append(compiledPrototype.p.length).append("\n");
            sb.append("Constants: ").append(compiledPrototype.k.length).append("\n");
            sb.append("Instructions: ").append(compiledPrototype.code.length).append("\n");
        }

        sb.append("\n========================================\n");
        return sb.toString();
    }

}
