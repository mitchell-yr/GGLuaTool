# 从 GGLua 函数生成 C++ 模块

可以从两个地方发起转换：普通 Lua 编辑器的“编辑”菜单，或标准 C++ 工作台。两边使用同一套转换器；前者可以分析尚未保存的编辑内容，后者从系统文件选择器读取一个 `.lua` 文件，把预览确认后的源码加入当前 C++ 工程。

## 在 Lua 编辑器中使用

1. 打开 Lua 项目，在“编辑”菜单选择“转换为 C++ 模块”。默认分析当前编辑内容，包含尚未保存的修改。已有选区时只分析选区，需选中完整的函数定义。
2. 按签名和起止行选择一个函数。同名定义分别列出。只选择一个函数时也会显示列表。
3. 转换成功后可以预览或复制完整源码。“新建项目并打开”会在标准项目列表中创建 `C++_<来源项目>_<函数名>`，进入 C++ 工作台。每个项目只有一个源码模块，文件为 `src/main.cpp`。重名时追加 `_1`、`_2` 等后缀。
4. 遇到不兼容的调用，可以点击诊断跳到原行、复制诊断或重选函数。语法错误也有行号提示。若同一文件中的其他代码无法解析，可以单独选中目标函数重试。

整个流程在本地进行。分析器不执行 Lua，不调用外部模型，不修改原项目，也不自动运行生成的 C++。

## 在 C++ 工作台中使用

1. 打开一个标准 C++ 项目，在“工具”页的“Lua 转 C++ 模块”卡片点击“选择 Lua 文件并转换”。也可以在“工程文件”页点“新建模块”，选择“从 Lua 函数转换”，进入同一个流程。
2. 从系统文件选择器选择一个 UTF-8 编码的 `.lua` 文件（读取上限 4 MiB），再按签名和行号选择函数。此入口读取所选文件的内容，不包含另一个编辑器中尚未保存的修改。
3. 函数可以转换时先显示 C++ 源码预览；点击“添加到当前工程”后新增一个独立源码模块，函数名作为模块名，源码保存为 `src/<模块标识>.cpp`。不会修改已有模块、原 Lua 文件或创建新工程，也不会自动编译或运行新模块。
4. 含内存调用的函数会在当前工程的 `include/` 中自动补齐缺失的 `ggtool.h`、`ggsearch.h`、`gglua_runtime.h`，已有同名头文件不覆盖。若项目原有的旧版或修改版头文件与生成源码不兼容，需要自行更新；纯计算函数不安装这些头文件。
5. 有诊断时可以重选函数或复制诊断；在预览页也可以重选函数或复制源码。提示文字需要确认改为模块输出时，与编辑器入口的处理一致。

## 两类输出

### 纯计算函数

```lua
local function sum(n)
  local total = 0
  for i = 1, n do
    total = total + i
  end
  return total
end
```

该类函数继续生成 `int gg_user_entry(const std::string &input, std::string &output)`。输入 `5` 时，输出为 `15`，入口返回状态码 `0`。

```lua
function greet()
  local msg = "你好"
  gg.toast(msg)
end
```

如果函数末尾只有一次独立的 `gg.toast` 调用，且没有其他调用或嵌套函数，编辑器会询问是否将提示改成模块文本输出。选择“改为输出并预览”后仍会检查函数和参数类型。多参数提示、依赖局部同名对象的调用和 `gg.alert` 不做此替换。

### 含 gg.* 内存调用的函数

出现 `gg.clearResults`、搜索、结果集读取、写内存等调用时，转换器生成真正的 GGTool 模块：

```cpp
gg::Result run(gg::Context& ctx) { ... }
GG_MODULE(run)
```

模块使用 `ggsearch.h` 和 `gglua_runtime.h`。`gg::runtime::Context` 复刻 GameGuardian 的“当前结果集”语义，而不是逐句机械翻译搜索调用：

- `gg.searchNumber` 在当前没有结果时开始新搜索；已有结果时在现有候选地址上 refine（`a`、`b`、`d` 都依赖这一点）。
- `gg.refineNumber` 只做 refine；当前没有结果时为空操作。
- `gg.getResults(n[,skip])` 返回结果行表（`address/value/flags`）并标记已加载前缀；`gg.editAll` 只能修改这份已加载结果。
- `gg.clearResults()` 同时清空完整候选集和已加载集。
- `gg.setValues({...})` 按表中的地址直接写，不依赖结果集。
- `gg.setRanges(gg.REGION_*)` 设定之后搜索使用的内存范围。
- `gg.toast` 和被忽略返回值的 `gg.alert` 累积到模块输出消息中，不阻塞执行。

当前已经支持的内存调用：

| GGLua API | 当前支持范围 |
| --- | --- |
| `gg.clearResults()` | 完整支持 |
| `gg.searchNumber(text[,type,encrypted,sign,from,to,limit])` | 类型 BYTE/WORD/DWORD/QWORD/FLOAT/DOUBLE；未加密；`SIGN_EQUAL`；支持单值、范围和刚加入的 GG 式联合搜索文本；默认组大小 512。未调用 `setRanges` 时使用 GG 默认堆范围思路：可写的 anonymous/ashmem（C/C++ heap 到 Anonymous，含 Java heap），不扫只读 CFI shadow 或其他只读伪映射 |
| `gg.refineNumber(...)` | 与 `searchNumber` 相同的参数形式，筛选当前候选集；结果集为空时直接成功返回 |
| `gg.getResults(maxCount[,skip])` | 支持计数与跳过，返回带 `address/value/flags` 的行表；其他筛选参数暂不支持 |
| `gg.getResultsCount()` | 支持表达式和独立调用 |
| `gg.editAll(value,type)` | 必须先 `getResults`；只写已加载结果；value 是单个数值字面量 |
| `gg.setValues({...})` | 支持直接写的数组表，每项为 `{address=,flags=,value=}`，数值型 value |
| `gg.setRanges(mask)` | 支持单个 GG range 常量或合并后的数值 mask；目前按 GGTool region 类型近似映射（JAVA_HEAP → 可写 anonymous/ashmem）。本项目 LuaJ 3.0.1 不接受 Lua `\|` 位或写法，需要组合时直接传数值 mask |
| `gg.toast(msg)` / `gg.alert(msg)` | 转成模块输出消息；alert 的返回值若被使用则不支持 |

核心语义先经过主机合成内存测试：样例 `a` 的“两次 searchNumber → getResults → editAll”、`b` 的混合类型联合搜索后按 FLOAT refine、`c` 的 `for i=1,#jg` 与 `address+0x8` 表写入、`d` 的 `setRanges(REGION_JAVA_HEAP)`+编辑后用新值继续搜索都已覆盖。

2026-12-26 已在 **MI 8 / Android 10 / API 29 / arm64-v8a** 做了真机自进程验收，最终输出 `GGLUA DEVICE CHECK PASS`：设备内用生产转换器生成 a–d，经 GGTool Clang 0.5.0 实际编译为 `.so`，再由生产 `ModuleRuntime` 和真实 `/proc/self/mem` 执行；a/b/c/d 的靶场读写结果逐字节核对通过，完整日志、生成源码、SO 摘要和复现步骤见 [`samples/gglua-to-cpp/device-results/README.md`](../samples/gglua-to-cpp/device-results/README.md)。这是自建匿名 mmap 靶场，不是任意游戏目标；`d` 的 Java heap 仍是可写匿名/ashmem 的近似映射，不是 ART Java 对象。

## 当前边界

- 含内存调用的函数暂不支持形参；不接受显式 `return`（普通无参修改脚本不需要）。
- 任意 Lua 表/闭包/元表/协程、`while`/`repeat`/`pairs` 仍不支持；目前只支持数值 `for`、`if`、`do` 和作用在结果表上的 `#jg`/`jg[i].address` 等有限结构。
- `gg.searchNumber`/`gg.refineNumber` 仅支持 `SIGN_EQUAL`、未加密、非 XOR/ AUTO 的已知类型；在已有结果集上做含 `;` 的联合 refine、模糊/加密/指针/地址搜索暂不支持。
- 混合类型结果上的 refine 会按调用时给出的类型重新读取候选地址；不可读的候选被丢弃。
- 结果数受 SDK 上限（最多 65536 条候选）约束；Partial（限额、预算、截止、读错）会变成明确错误，不把截断结果继续用于写入。
- `gg.setValues` 目前只接受数值且必须是直接写在调用里的表构造器；`getValues`、列表 API、`sleep` 等尚未接入。
- 内存函数暂不支持终端事件/周期策略切换；生成模块每次 `run` 都是新的结果集和 range 状态，不继承上一次运行或 GGTool 全局状态。
- GG range mask 到 GGTool region 分类是近似映射；不能精确表达的范围可能比 GG 宽或窄，不能假设完全等价。当前默认范围刻意不包含线程栈、ART 线程内部表、只读 CFI shadow 和文件映射；需要这些区域时要显式选对应范围，并自行承担易失映射/权限限制。

## 兼容范围（纯计算部分）

| 项目 | 当前行为 |
| --- | --- |
| 函数定义 | 顶层 `function f()`、`local function f()`、`function M.f()`、`f = function()` 和 `local f = function()`。方法的隐式 `self` 和可变参数会给出诊断 |
| 参数 | 纯计算函数按声明顺序输入有限数字，用空格分隔。所有数值按 C++ `double` 处理，依赖 64 位整数精度的计算不适用。内存函数暂不支持参数 |
| 局部变量 | 一次声明并初始化一个变量，可同类型重新赋值。支持作用域和同名变量遮蔽。外部变量和捕获值不能自动带入 |
| 值和运算 | 数字、布尔值、字符串、字符串字节长度、四则运算、数值比较、同类型相等比较、布尔逻辑。条件必须是布尔值；LuaJ 3.0.1 的语法不包含按位或等 GG 扩展位运算符 |
| 控制流 | `do` 块、`if/elseif/else`、数值 `for` 和单值返回。循环边界仅求值一次，可使用负步长。所有循环合计最多执行 100 万次 |
| 输出 | 纯计算函数每条路径返回一个标量，数字以最多 17 位有效数字输出，布尔值为 `true` 或 `false`；内存函数的 toast/alert 合并为输出消息 |
| 其他结构 | 多返回值、动态表、闭包、普通函数调用、`while`、通用迭代器等暂不生成 C++。LuaJ AST 语法覆盖小于编辑器使用的 GG 方言的部分扩展运算符/转义会在解析阶段报错 |

## 四个样例的转换结果

`app/src/test/resources/gglua_conversion_cases.lua` 中四个函数现在都应完整转换：

| 函数 | 覆盖的核心能力 |
| --- | --- |
| `a` | 联合搜索 → 同结果集 refine → `getResults(10)` → `editAll` → `toast` |
| `b` | 多轮 `clearResults` 状态机；`25;3;3F;0.0002F` 混合类型联合搜索后按 FLOAT refine；INT 与 FLOAT 写入 |
| `c` | `alert` 输出；`local jg=gg.getResults(20)`；`#jg` 数值循环；`jg[i].address+0x8`；表构造 `gg.setValues` |
| `d` | `setRanges(REGION_JAVA_HEAP)`；9 项 FLOAT 联合搜索（含重复 0、1、2）；编辑后继续用 `searchNumber("1000")` refine；恢复 1 |

转换器测试会检查生成源码的关键调用；开启 `GGTOOL_TEST_CPP=1` 后还会用 `g++ -std=c++17 -Wall -Wextra -Werror -fsyntax-only` 检查四个生成模块。运行时另有主机合成后端测试 `samples/cpp-authoring/tests/gglua_runtime.cpp`，与真实设备无关。

## 实现与验证

- `LuaFunctionParser` 复用项目内的 LuaJ 解析器和名称解析器，按抽象语法树提取函数。按原文记录 UTF-16 偏移和行号，处理中文标识符、UTF-8 字符串、长注释、长字符串及 CRLF。
- `GgLuaCppConverter` 遍历选定函数，收集调用和嵌套定义。任何错误都会丢弃整段输出并报告行号；当前已识别的内存调用交给 `LuaCppEmitter`，其他不支持的 `gg.*` 仍会阻塞转换。
- `LuaCppEmitter` 的纯计算路径保持原输出；内存路径生成 `gg::Result run(gg::Context&)` + `GG_MODULE(run)`，并将 GG 常量（类型、符号、range 等）、结果表行访问、`#`、数值 `for` 和 `gg.setValues` 表构造转成类型化 C++。
- `gglua_runtime.h` 是头文件形式的 C++17 兼容运行时：维护候选集、已加载集、range mask；搜索复用刚加入的 `gg::search::parseGroup`/`beginGroup`，混合类型 refine 按调用类型重读候选地址。真机补强了默认可写堆范围和易失线程映射过滤，并在 Partial 错误中报告 stop 原因、候选/扫描量、读错数和耗时。
- 真机进程内搜索会扫到自己的运行时内存，因此 `ggsearch.h` 为 `Session::start`（单值/未知值初扫）和 group 扫描增加了自匹配防护：group tokens 的地址区间从 `SearchSpace` 排除；Android 扫描缓冲在范围选定后新 `mmap`；扫描期间 `Hit::value` 用不匹配占位符、真实值暂存于编码后的 `Hit::serial`，扫描结束后恢复；Session 析构/`clear` 与运行时候选/loaded 替换前清零旧命中存储。字节/模式窗口扫描等其它搜索入口未纳入本次验收，不宣称已有同等加固。
- `LuaCppConversionSheet` 在后台分析并检查编辑版本。`LuaCppProject` 使用 `ProjectStore` 的临时目录和 `CppProject` 的标准工程格式，完成后再发布到项目列表。工作台入口用 `LuaCppModuleInstaller` 直接把结果添加为当前工程的新源码模块：只新增源码和缺失的运行时头文件，不替换已有同名头文件；安装失败时清理本次创建的头文件。
- 单次分析最多接收 1,048,576 个 UTF-16 单元，单行上限 65,535，生成源码最多 524,288 个 UTF-16 单元。超过限制时可按函数拆分。

在安装了 JDK、Android SDK 和 g++ 的开发环境中，可以从项目根目录运行：

```powershell
$env:GGTOOL_TEST_CPP = '1'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

`GgLuaCppConverterTest` 覆盖四个原始样例的完整转换与关键生成结构、源码范围与失败路径。`LuaCppProjectTest` 验证新建项目、重开和重名保存。`LuaCppModuleInstallerTest` 验证向已有工程添加模块、保留已有模块和头文件、只补缺失头文件、回滚安装失败及拒绝不可运行结果。`LuaCppExecutionTest` 对纯计算样例执行 LuaJ 差分并编译运行生成的 C++；开启 `GGTOOL_TEST_CPP` 时还会对四个内存模块做 g++ 语法编译。`samples/cpp-authoring/tests/gglua_runtime.cpp` 保持主机合成后端语义测试。

真机专项用独立的 [GgLuaCheck.java](../samples/gglua-to-cpp/device/GgLuaCheck.java) 测试壳和原生靶场；2026-12-26 在 MI 8/Android 10/API 29 上运行最终版本，得到 `GGLUA DEVICE CHECK PASS`。真机日志、结果表、暴露的问题与修复、边界和复现命令统一见 [device-results/README.md](../samples/gglua-to-cpp/device-results/README.md)。这次真机验收证明了 a–d 的转换→真 Clang 编译→真 Android 内存读写全链路，不代表任意游戏目标或编辑器 UI 自动化；`d` 使用的是自建匿名 `mmap`，不是 ART Java 对象。
