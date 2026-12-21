package mituran.gglua.tool.editor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import mituran.gglua.tool.editor.LuaCompletionCatalog.Entry;
import mituran.gglua.tool.editor.LuaCompletionCatalog.Kind;

/**
 * Script completions, not the more restricted GG formula calculator.
 * See https://docs.gameguardian.net/lua_details.html and the Lua 5.3 and 5.2 manuals.
 * GG retains bit32 and older math functions, omits coroutine and blocks io.popen / os.execute.
 */
final class LuaBuiltins {
    private static final Map<String, Entry> GLOBALS = new LinkedHashMap<>();
    private static final Map<String, List<Entry>> LIBRARIES = new LinkedHashMap<>();

    static {
        global("if", "条件判断", Kind.KEYWORD);
        global("end", "结束代码块", Kind.KEYWORD);
        global("then", "条件成立", Kind.KEYWORD);
        global("elseif", "其他条件", Kind.KEYWORD);
        global("else", "其他情况", Kind.KEYWORD);
        global("for", "遍历循环", Kind.KEYWORD);
        global("while", "条件循环", Kind.KEYWORD);
        global("do", "开始代码块", Kind.KEYWORD);
        global("repeat", "重复执行", Kind.KEYWORD);
        global("until", "循环结束条件", Kind.KEYWORD);
        global("break", "跳出循环", Kind.KEYWORD);
        global("in", "遍历迭代器", Kind.KEYWORD);
        global("function", "定义函数", Kind.KEYWORD);
        global("local", "局部声明", Kind.KEYWORD);
        global("return", "返回结果", Kind.KEYWORD);
        global("goto", "跳转标签", Kind.KEYWORD);
        global("and", "逻辑与", Kind.KEYWORD);
        global("or", "逻辑或", Kind.KEYWORD);
        global("not", "逻辑非", Kind.KEYWORD);
        global("true", "真", Kind.KEYWORD);
        global("false", "假", Kind.KEYWORD);
        global("nil", "空值", Kind.KEYWORD);

        basic("print", "输出内容", "...");
        basic("pairs", "遍历键值", "t");
        basic("ipairs", "遍历数组", "t");
        basic("next", "下一个键", "table [, index]");
        basic("assert", "断言", "v [, message]");
        basic("collectgarbage", "垃圾回收", "[opt [, arg]]");
        basic("dofile", "执行文件", "[filename]");
        basic("error", "抛出错误", "message [, level]");
        basic("getmetatable", "获取元表", "object");
        basic("load", "加载代码", "chunk [, chunkname [, mode [, env]]]");
        basic("loadfile", "加载文件", "[filename [, mode [, env]]]");
        basic("pcall", "保护调用", "f [, ...]");
        basic("rawequal", "原始相等比较", "v1, v2");
        basic("rawget", "直接读表", "table, index");
        basic("rawlen", "原始长度", "v");
        basic("rawset", "直接写表", "table, index, value");
        basic("require", "加载模块", "modname");
        basic("select", "选择参数", "index, ...");
        basic("setmetatable", "设置元表", "table, metatable");
        basic("tonumber", "转为数字", "e [, base]");
        basic("tostring", "转为字符串", "v");
        basic("type", "获取类型", "v");
        basic("xpcall", "捕获错误", "f, msgh [, ...]");
        global("_ENV", "当前环境", Kind.CONSTANT);
        global("_G", "全局环境", Kind.CONSTANT);
        global("_VERSION", "版本号", Kind.CONSTANT);

        global("gg", "GG接口", Kind.MODULE);

        global("io", "文件读写", Kind.MODULE);
        function("io", "open", "打开文件", "filename [, mode]");
        function("io", "read", "读取输入", "...");
        function("io", "write", "写入输出", "...");
        function("io", "close", "关闭文件", "[file]");
        function("io", "lines", "逐行读取", "[filename, ...]");
        function("io", "flush", "刷新输出", "");
        function("io", "input", "默认输入", "[file]");
        function("io", "output", "默认输出", "[file]");
        function("io", "tmpfile", "临时文件", "");
        function("io", "type", "文件状态", "obj");
        field("io", "stdin", "标准输入");
        field("io", "stdout", "标准输出");
        field("io", "stderr", "标准错误");

        global("os", "系统与时间", Kind.MODULE);
        function("os", "time", "时间戳", "[table]");
        function("os", "date", "格式化时间", "[format [, time]]");
        function("os", "clock", "CPU时间", "");
        function("os", "difftime", "时间差", "t2, t1");
        function("os", "exit", "结束脚本", "");
        function("os", "getenv", "环境变量", "varname");
        function("os", "remove", "删除文件", "filename");
        function("os", "rename", "重命名", "oldname, newname");
        function("os", "setlocale", "区域设置", "locale [, category]");
        function("os", "tmpname", "临时文件名", "");

        global("string", "字符串", Kind.MODULE);
        function("string", "format", "格式化", "formatstring, ...");
        function("string", "sub", "截取子串", "s, i [, j]");
        function("string", "find", "查找位置", "s, pattern [, init [, plain]]");
        function("string", "match", "匹配文本", "s, pattern [, init]");
        function("string", "gmatch", "迭代匹配", "s, pattern");
        function("string", "gsub", "替换匹配", "s, pattern, repl [, n]");
        function("string", "len", "字节长度", "s");
        function("string", "byte", "字节值", "s [, i [, j]]");
        function("string", "char", "字节转字符", "...");
        function("string", "dump", "导出字节码", "function [, strip]");
        function("string", "lower", "转小写", "s");
        function("string", "upper", "转大写", "s");
        function("string", "pack", "打包数据", "fmt, ...");
        function("string", "packsize", "打包长度", "fmt");
        function("string", "unpack", "解包数据", "fmt, s [, pos]");
        function("string", "rep", "重复字符串", "s, n [, sep]");
        function("string", "reverse", "反转字符串", "s");

        global("table", "表操作", Kind.MODULE);
        function("table", "insert", "插入元素", "list, [pos,] value");
        function("table", "remove", "移除元素", "list [, pos]");
        function("table", "concat", "拼接元素", "list [, sep [, i [, j]]]");
        function("table", "sort", "排序", "list [, comp]");
        function("table", "move", "移动元素", "a1, f, e, t [, a2]");
        function("table", "pack", "参数转表", "...");
        function("table", "unpack", "展开列表", "list [, i [, j]]");

        global("utf8", "UTF-8编码", Kind.MODULE);
        function("utf8", "len", "字符数量", "s [, i [, j]]");
        function("utf8", "char", "码点转字符", "...");
        function("utf8", "codepoint", "获取码点", "s [, i [, j]]");
        function("utf8", "codes", "遍历码点", "s");
        function("utf8", "offset", "字节偏移", "s, n [, i]");
        field("utf8", "charpattern", "单字符模式");

        global("math", "数学运算", Kind.MODULE);
        function("math", "abs", "绝对值", "x");
        function("math", "floor", "向下取整", "x");
        function("math", "ceil", "向上取整", "x");
        function("math", "random", "随机数", "[m [, n]]");
        function("math", "randomseed", "随机种子", "x");
        function("math", "max", "最大值", "x, ...");
        function("math", "min", "最小值", "x, ...");
        function("math", "sqrt", "平方根", "x");
        function("math", "pow", "乘方", "x, y");
        function("math", "sin", "正弦", "x");
        function("math", "cos", "余弦", "x");
        function("math", "tan", "正切", "x");
        function("math", "asin", "反正弦", "x");
        function("math", "acos", "反余弦", "x");
        function("math", "atan", "反正切", "y [, x]");
        function("math", "atan2", "象限反正切", "y, x");
        function("math", "cosh", "双曲余弦", "x");
        function("math", "sinh", "双曲正弦", "x");
        function("math", "tanh", "双曲正切", "x");
        function("math", "deg", "弧度转角度", "x");
        function("math", "rad", "角度转弧度", "x");
        function("math", "exp", "自然指数", "x");
        function("math", "log", "对数", "x [, base]");
        function("math", "fmod", "取余", "x, y");
        function("math", "modf", "拆分整数和小数", "x");
        function("math", "frexp", "拆分尾数和指数", "x");
        function("math", "ldexp", "还原浮点数", "m, e");
        function("math", "tointeger", "转为整数", "x");
        function("math", "type", "数值类型", "x");
        function("math", "ult", "无符号小于", "m, n");
        field("math", "pi", "圆周率");
        field("math", "huge", "正无穷");
        field("math", "maxinteger", "最大整数");
        field("math", "mininteger", "最小整数");

        global("bit32", "32位运算", Kind.MODULE);
        function("bit32", "band", "按位与", "...");
        function("bit32", "bor", "按位或", "...");
        function("bit32", "bxor", "按位异或", "...");
        function("bit32", "bnot", "按位取反", "x");
        function("bit32", "btest", "按位与非零", "...");
        function("bit32", "lshift", "逻辑左移", "x, disp");
        function("bit32", "rshift", "逻辑右移", "x, disp");
        function("bit32", "arshift", "算术右移", "x, disp");
        function("bit32", "lrotate", "循环左移", "x, disp");
        function("bit32", "rrotate", "循环右移", "x, disp");
        function("bit32", "extract", "提取位段", "n, field [, width]");
        function("bit32", "replace", "替换位段", "n, v, field [, width]");

        global("package", "模块管理", Kind.MODULE);
        field("package", "loaded", "已加载模块");
        field("package", "preload", "预加载模块");
        field("package", "path", "Lua搜索路径");
        field("package", "config", "路径配置");
        field("package", "searchers", "模块搜索器");
        function("package", "searchpath", "查找模块路径", "name, path [, sep [, rep]]");

        global("debug", "调试信息", Kind.MODULE);
        function("debug", "traceback", "调用栈", "[thread,] [message [, level]]");
        function("debug", "getinfo", "函数信息", "[thread,] f [, what]");
        function("debug", "getlocal", "读取局部变量", "[thread,] f, local");
        function("debug", "setlocal", "设置局部变量", "[thread,] level, local, value");
        function("debug", "getupvalue", "读取上值", "f, up");
        function("debug", "setupvalue", "设置上值", "f, up, value");
        function("debug", "upvalueid", "上值标识", "f, n");
        function("debug", "upvaluejoin", "共享上值", "f1, n1, f2, n2");
        function("debug", "getmetatable", "获取元表", "value");
        function("debug", "setmetatable", "设置元表", "value, table");
        function("debug", "getregistry", "获取注册表", "");
        function("debug", "gethook", "查询调试钩子", "[thread]");
        function("debug", "sethook", "设置调试钩子", "[thread,] hook, mask [, count]");
        function("debug", "getuservalue", "读取关联值", "u");
        function("debug", "setuservalue", "设置关联值", "u, value");
    }

    private LuaBuiltins() {}

    static String[] names() {
        return GLOBALS.keySet().toArray(new String[0]);
    }

    static Entry global(String name) {
        return GLOBALS.get(name);
    }

    static List<Entry> members(String library) {
        return LIBRARIES.getOrDefault(library, Collections.emptyList());
    }

    private static void global(String name, String summary, Kind kind) {
        GLOBALS.put(name, new Entry(name, name, summary, null, summary, kind, name.length()));
    }

    private static void basic(String name, String summary, String args) {
        // Keep plain names for globals: functions such as print and pairs can be passed as values.
        String signature = name + "(" + args + ")";
        GLOBALS.put(name, new Entry(name, name, summary, signature, signature, Kind.FUNCTION, name.length()));
    }

    private static void function(String lib, String name, String summary, String args) {
        String signature = lib + "." + name + "(" + args + ")";
        boolean filename = lib.equals("io") && name.equals("open");
        String insertion = name + (filename ? "(\"\")" : "()");
        int cursor = args.isEmpty() ? insertion.length() : name.length() + (filename ? 2 : 1);
        add(lib, new Entry(name, insertion, summary, signature, signature, Kind.FUNCTION, cursor));
    }

    private static void field(String lib, String name, String summary) {
        add(lib, new Entry(name, name, summary, null, lib + "." + name, Kind.CONSTANT, name.length()));
    }

    private static void add(String lib, Entry entry) {
        LIBRARIES.computeIfAbsent(lib, ignored -> new ArrayList<>()).add(entry);
    }
}
