package mituran.gglua.tool;

import org.luaj.vm2.Prototype;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import mituran.gglua.tool.luaTool.LuaFunctionAndVariableObfuscate;
import mituran.gglua.tool.luaTool.LuaStringEncryptor;

public class LuaEncryptionModule {
    record PreparedSource(String code, EnumSet<EncryptionOption> changed) {}
    record BytecodeResult(boolean applied, boolean warning, String detail) {}

    enum Group {
        SOURCE("源码处理"), BYTECODE("编译保护"), RUNTIME("运行环境");

        final String title;

        Group(String title) { this.title = title; }
    }

    // 按原处理顺序声明。界面按 group 分组，配置只持久化 id，不能依赖下标或显示名称。
    public enum EncryptionOption {
        ANTI_LOG("anti_log", Group.RUNTIME, "防 Log 出源码",
                "依赖 GG，运行时会占用较多内存，可能导致卡顿。", LuaEncryptionModule::addAntiLogProtection),
        ANTI_UNLUAC("anti_unluac", Group.BYTECODE, "防 unluac / TD 反编译",
                "添加额外的控制流，可能影响编译兼容性。", LuaEncryptionModule::addAntiDecompileProtection),
        STRING_ENCRYPT("string_encrypt", Group.SOURCE, "字符串加密",
                "对引号字符串进行编码，运行时还原。", LuaEncryptionModule::encryptStrings),
        ANTI_LOAD("anti_load", Group.RUNTIME, "防 Load",
                "依赖 GG，会尝试重命名脚本文件，异常退出可能无法恢复。", LuaEncryptionModule::antiLoad),
        GARBAGE_CODE("garbage_code", Group.BYTECODE, "花指令",
                "暂未实现，不参与导出。", null),
        VARIABLE_OBFUSCATE("variable_obfuscate", Group.SOURCE, "变量名和函数名混淆",
                "改写局部变量名、函数名及 GG 函数引用。", LuaEncryptionModule::obfuscateVariables),
        CONTROL_FLOW("control_flow", Group.BYTECODE, "控制流混淆",
                "重排函数内的字节码块，可能增加跳转和文件大小。过短或过大的函数会跳过。",
                null, LuaControlFlow::rewriteForExport),
        LOCAL_VM("local_vm", Group.BYTECODE, "本地 VM 保护",
                "离线解释执行，开放 GG 101.1 的完整 gg 接口与 Lua 标准库。动态 load 的代码不受 VM 保护。单独使用，选中后替换其他选项。", null);

        final String id;
        final Group group;
        private final String name;
        private final String description;
        private final UnaryOperator<String> transform;
        final Function<Prototype, BytecodeResult> bytecodeTransform;

        EncryptionOption(String id, Group group, String name, String description,
                         UnaryOperator<String> transform) {
            this(id, group, name, description, transform, null);
        }

        EncryptionOption(String id, Group group, String name, String description,
                         UnaryOperator<String> transform, Function<Prototype, BytecodeResult> bytecodeTransform) {
            this.id = id;
            this.group = group;
            this.name = name;
            this.description = description;
            this.transform = transform;
            this.bytecodeTransform = bytecodeTransform;
        }

        public boolean isAvailable() { return this == LOCAL_VM || transform != null || bytecodeTransform != null; }

        public String getName() {
            return name;
        }

        public String getDescription() {
            return description;
        }
    }

    /**
     * 校验整个选择并执行源码阶段。字节码阶段只能在编译成功后运行。
     */
    public static String applyEncryption(String luaCode, Set<EncryptionOption> selectedOptions) {
        return prepareSource(luaCode, selectedOptions).code();
    }

    static PreparedSource prepareSource(String luaCode, Set<EncryptionOption> selectedOptions) {
        if (selectedOptions == null || selectedOptions.isEmpty())
            throw new IllegalArgumentException("请至少选择一个可用的加密选项");
        if (selectedOptions.contains(EncryptionOption.LOCAL_VM))
            throw new IllegalArgumentException("本地 VM 保护只能通过独立的编译导出流程生成");
        EnumSet<EncryptionOption> changed = EnumSet.noneOf(EncryptionOption.class);
        String result = luaCode;
        for (EncryptionOption option : EncryptionOption.values()) {
            if (!selectedOptions.contains(option)) continue;
            if (!option.isAvailable()) throw new IllegalArgumentException(option.getName() + "暂不可用");
            if (option.transform == null) continue;
            try {
                String next = option.transform.apply(result);
                if (!next.equals(result)) changed.add(option);
                result = next;
            } catch (RuntimeException failure) {
                throw new IllegalStateException(option.getName() + "处理失败", failure);
            }
        }
        return new PreparedSource(result, changed);
    }

    /**
     * 添加反编译保护
     */
    private static String addAntiDecompileProtection(String code) {
        StringBuilder protection = new StringBuilder();

        protection.append("function a() end a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a(a()))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))))) for i=1,0 do _() local _={} _._=_ _._=_._ _._={} for i in (_) do _[_]=_ end _()  local i={(BYQ or BYQ)} if i.i==i.i then i.i=i.i() end end while(true) do while(true) do break return end break end \n");

        return protection.toString() + code;
    }

    /**
     * 字符串加密
     */
    private static String encryptStrings(String code) {
        LuaStringEncryptor encryptor = new LuaStringEncryptor();
        String encryptedScript = encryptor.encryptString(code);
        return encryptedScript;
    }


    /**
     * 添加防log保护
     */
    private static String addAntiLogProtection(String code) {
        StringBuilder protection = new StringBuilder();

        protection.append("\nfrep=string.rep(\"mituran\",514514) for i=0,101 do gg.refineAddress(frep,0xFFFFFFFF) end \n");


        return protection.toString() + code;
    }

    /**
     * 变量名混淆
     */
    private static String obfuscateVariables(String code) {
        // 创建混淆器实例
        LuaFunctionAndVariableObfuscate obfuscator = new LuaFunctionAndVariableObfuscate();

// 启用gg函数混淆（默认开启）
        obfuscator.setObfuscateGGFunctions(true);

// 混淆Lua脚本
        String obfuscatedScript = obfuscator.encryptFunction(code);



        return obfuscatedScript;
    }

    /**
     * 防load
     */
    private static String antiLoad(String code) {
        StringBuilder protection = new StringBuilder();

        protection.append("""
                local timeinit=os.clock()
                for i=1,81 do
                loadfile("/system/priv-app/SystemUI/SystemUI.apk")
                loadfile("/system/priv-app/Settings/Settings.apk")
                end
                while os.clock()-timeinit>6 do
                gg.setVisible(true)
                print("请勿进行load操作")
                os.exit()
                end
                abc ={}\s
                abc.last = gg.getFile()\s
                abc.data = loadfile(abc.last)
                abc.cpp = abc.data \s
                if abc.cpp ~= nil then \s
                abc.data = nil \s
                ppb = abc.last:match("[^/]+$")
                ppi = "lohhhggg"\s
                pu = gg.getResults(5000) \s
                os.rename("" .. abc.last .. "", "" .. abc.last:gsub("/[^/]+$", "") .. "/" .. ppi .. "") \s
                prt = loadfile("" .. abc.last:gsub("/[^/]+$", "") .. "/" .. ppi .. "") \s
                if prt ~= nil then   \s
                os.rename("" .. abc.last:gsub("/[^/]+$", "") .. "/" .. ppi .. "", "" .. abc.last:gsub("/[^/]+$", "") .. "/" .. ppb .. "")   \s
                gg.alert("请勿LOAD")  \s
                while true do  \s
                os.exit()\s
                end
                end
                end
                """);

        return protection.toString() + code;
    }

}
