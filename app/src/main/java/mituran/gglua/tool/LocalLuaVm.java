package mituran.gglua.tool;

import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Prototype;
import org.luaj.vm2.compiler.DumpState;
import org.luaj.vm2.compiler.LuaC;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** One-way export path. Only the fixed interpreter is ever sent to DumpState. */
final class LocalLuaVm {
    private static final int SOURCE_LIMIT = 512 * 1024;
    private static final int MODULE_LIMIT = 64;
    private static final Pattern LINE = Pattern.compile(":(\\d+):");
    private static final String IMAGE = "__LOCAL_VM_IMAGE_V1__";
    private static final String README = "解压后在 GameGuardian 中直接运行 protected_compiled.luac。\n"
            + "本地 VM 原型，仅含解释器和编码后的程序。真实 GG 调用与参数仍可能记录在日志中。\n";

    static File export(File directory, String filename, String code, boolean bundle) throws IOException {
        String suffix = bundle ? ".zip" : ".luac";
        String name = NewOutput.filename(filename, suffix);
        List<String> names = LuaModules.list(directory);
        if (names.size() > MODULE_LIMIT) throw new IOException("最多支持 64 个模块");
        Map<String, String> modules = new LinkedHashMap<>();
        long remaining = SOURCE_LIMIT;
        for (String module : names) {
            remaining -= LuaModules.resolve(directory, module).length();
            if (remaining < 0) throw new IOException("项目源码超过 512 KiB");
            modules.put(module, LuaModules.load(directory, module));
        }
        byte[] result = compile(code, modules);
        return NewOutput.publish(directory, name, suffix, out -> {
            if (bundle) NewOutput.bundle(out, "protected", null, README,
                    "Local VM v1 · 无源码 · 离线执行\n", stream -> stream.write(result));
            else out.write(result);
        });
    }

    static byte[] compile(String source, Map<String, String> modules) throws IOException {
        if (source == null || source.trim().isEmpty()) throw new IOException("主脚本为空");
        if (modules.size() > MODULE_LIMIT) throw new IOException("最多支持 64 个模块");
        try {
            Map<String, Prototype> units = new LinkedHashMap<>();
            int remaining = SOURCE_LIMIT - add(units, "", source, SOURCE_LIMIT);
            for (var module : modules.entrySet()) {
                if (!LuaModules.valid(module.getKey())) throw new IOException("模块名无效");
                remaining -= add(units, module.getKey(), module.getValue(), remaining);
            }
            byte[] image = VmImage.encode(units);
            return interpreter(image);
        } catch (StackOverflowError tooDeep) {
            throw new IOException("源码嵌套过深，无法保护导出");
        } catch (RuntimeException invalid) {
            throw new IOException("本地 VM 无法转换该项目，未生成文件", invalid);
        }
    }

    private static int add(Map<String, Prototype> units, String name, String source, int remaining)
            throws IOException {
        String label = name.isEmpty() ? "主脚本" : "模块 " + name;
        if (source.length() > remaining) throw new IOException("项目源码超过 512 KiB");
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > remaining) throw new IOException("项目源码超过 512 KiB");
        if (source.indexOf('\0') >= 0 || source.startsWith("\033Lua"))
            throw new IOException(label + "，只接受 Lua 源码");
        try {
            units.put(name, LuaC.ggInstance.compile(new ByteArrayInputStream(bytes), "@input"));
        } catch (Exception failure) {
            var m = LINE.matcher(String.valueOf(failure.getMessage()));
            throw new IOException(label + (m.find() ? "，第 " + m.group(1) + " 行" : "") + "，语法检查失败");
        }
        return bytes.length;
    }

    private static byte[] interpreter(byte[] image) throws IOException {
        Prototype host;
        try (InputStream runtime = LocalLuaVm.class.getResourceAsStream("local_vm.lua")) {
            if (runtime == null) throw new IOException("缺少本地 VM 运行库");
            host = LuaC.ggInstance.compile(runtime, "@local-vm");
        }
        int inserted = 0;
        for (int i = 0; i < host.k.length; i++) {
            LuaValue k = host.k[i];
            if (k.type() == LuaValue.TSTRING && IMAGE.equals(k.tojstring())) {
                host.k[i] = LuaString.valueOf(image);
                inserted++;
            }
        }
        if (inserted != 1) throw new IOException("本地 VM 运行库版本不匹配");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (DumpState.dump(host, out, true, 0, true) != 0) throw new IOException("生成 VM 宿主字节码失败");
        return out.toByteArray();
    }
}
