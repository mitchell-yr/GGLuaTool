package mituran.gglua.tool;

import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.Prototype;
import org.luaj.vm2.compiler.DumpState;

import java.io.*;

public class LuaCompiler {

    private BuildOutputLogManager logManager;
    private Prototype compiledPrototype; // 保存编译后的原型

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
            InputStream is = new ByteArrayInputStream(luaCode.getBytes("UTF-8"));
            compiledPrototype = LuaC.ggInstance.compile(is, "script");

            logManager.logSuccess("语法检查通过");
            logManager.logInfo("脚本编译成功");

            // 输出编译信息
            String[] lines = luaCode.split("\n");
            logManager.logDebug("脚本行数: " + lines.length);
            logManager.logDebug("脚本大小: " + luaCode.length() + " 字节");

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

    /**
     * 编译并加密脚本
     */
    public boolean compileWithEncryption(String luaCode, boolean encrypt, boolean[] encryptionOptions) {
        compiledPrototype = null;
        logManager.clear();
        logManager.logInfo("开始编译Lua脚本...");

        if (luaCode == null || luaCode.trim().isEmpty()) {
            logManager.logError("脚本内容为空");
            return false;
        }

        try {
            String processedCode = luaCode;

            // 如果启用加密
            if (encrypt) {
                logManager.logInfo("正在应用加密保护...");
                processedCode = LuaEncryptionModule.applyEncryption(luaCode, encryptionOptions);

                // 记录应用的加密选项
                for (int i = 0; i < encryptionOptions.length; i++) {
                    if (encryptionOptions[i]) {
                        logManager.logSuccess("✓ " +
                                LuaEncryptionModule.EncryptionOption.values()[i].getName());


                    }
                }
            }

            // 编译处理后的代码
            logManager.logInfo("正在编译脚本...");
            InputStream is = new ByteArrayInputStream(processedCode.getBytes("UTF-8"));
            compiledPrototype = LuaC.ggInstance.compile(is, "script");

            logManager.logSuccess("脚本编译成功");

            // 输出统计信息
            String[] lines = processedCode.split("\n");
            logManager.logDebug("处理后行数: " + lines.length);
            logManager.logDebug("处理后大小: " + processedCode.length() + " 字节");

            if (encrypt) {
                logManager.logInfo("加密保护已应用");
            }

            return true;

        } catch (Exception e) {
            logManager.logError("编译失败: " + e.getMessage());
            compiledPrototype = null;
            return false;
        }
    }

    private void dump(OutputStream out) throws IOException {
        if (compiledPrototype == null || DumpState.dump(compiledPrototype, out, true, 0, true) != 0)
            throw new IOException("字节码生成失败");
    }

    public File export(File directory, String filename, String sourceName, String code,
                       boolean bundle, boolean encrypted, boolean[] options) {
        try {
            code = LuaModules.bundle(directory,code);
            if (!(encrypted ? compileWithEncryption(code, true, options) : compile(code))) return null;
            String bundledSource = code;
            String base = sourceName.substring(0, sourceName.length() - 4);
            String info = createInfoContent(sourceName, new java.util.Date().toString(), encrypted, options);
            File result = NewOutput.publish(directory, filename, bundle ? ".zip" : ".luac", out -> {
                if (bundle) NewOutput.bundle(out, base, bundledSource, info,
                        encrypted ? createEncryptionInfo(options) : null, this::dump);
                else dump(out);
            });
            logManager.logSuccess("导出成功 " + result.getName());
            return result;
        } catch (Exception error) {
            logManager.logError("导出失败，" + error.getMessage());
            return null;
        }
    }

    private String createInfoContent(String sourcePath, String timestamp, boolean encrypted, boolean[] options) {
        StringBuilder sb = new StringBuilder();
        sb.append("========================================\n");
        sb.append("        Lua Script Compilation Package\n");
        sb.append("========================================\n\n");
        sb.append("Compilation Time: ").append(timestamp).append("\n");
        sb.append("Source File: ").append(sourcePath).append("\n");
        sb.append("Compiler: LuaJ 3.0.1\n");
        sb.append("Platform: Android\n");
        sb.append("Encrypted: ").append(encrypted ? "Yes" : "No").append("\n");

        if (compiledPrototype != null) {
            sb.append("\n--- Bytecode Information ---\n");
            sb.append("Functions: ").append(compiledPrototype.p.length).append("\n");
            sb.append("Constants: ").append(compiledPrototype.k.length).append("\n");
            sb.append("Instructions: ").append(compiledPrototype.code.length).append("\n");
        }

        sb.append("\n========================================\n");
        return sb.toString();
    }

    /**
     * 创建加密信息
     */
    private String createEncryptionInfo(boolean[] options) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== Encryption Settings ===\n\n");
        sb.append("Applied protections:\n");

        LuaEncryptionModule.EncryptionOption[] allOptions =
                LuaEncryptionModule.EncryptionOption.values();

        for (int i = 0; i < options.length && i < allOptions.length; i++) {
            if (options[i]) {
                sb.append("✓ ").append(allOptions[i].getName()).append("\n");
                sb.append("  ").append(allOptions[i].getDescription()).append("\n\n");
            }
        }

        return sb.toString();
    }
}
