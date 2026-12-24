# C++ 模块编写教程：入口、内存与悬浮窗

本教程面向 GGtool「C++ 项目工作台」里编写可注入模块的读者。读完可以独立写出这样的 C++ 模块：

1. 在悬浮窗里放开关、滑杆、输入框和按钮；
2. 用 `ggui.h` 读取控件值与事件；
3. 按当前值搜索时用 `ggsearch.h` 的 `gg::memory` 查找、限定并修改目标，需要时用 `ggmemory.h` 做直接的符号或偏移读写并读回验证；
4. 知道什么时候该拒绝写入，以及如何定位一个没按预期运行的模块。

如果只想先看事件、tick、快照或故障分支的返回码和错误阶段，可以在工作台“工具 → 模拟测试”打开独立模拟页；它只运行内置评审示例和隔离测试替身，不是真机执行，也不会修改你的项目源码。

> 对应版本：`GGTool Clang 0.5.0+`、脚本 SDK API v2、`ggmemory.h` API v1、`ggsearch.h` 搜索 API v1、悬浮窗输入协议 `ggui=2`。
> 文中默认目标都是仓库中的**自有 VMP 靶场** `libvmpfixture.so`，不要把这些固定名称、数值和偏移直接用于其他应用。内存操作只允许用于你有权修改且用于测试的进程。
>
> **App 内置教程**：在 GGtool 的「社区 → 教程」里点「C++ 模块编写教程」即可离线阅读。内置版由 [`tools/sync_cpp_tutorial.py`](../tools/sync_cpp_tutorial.py) 从本文生成：仓库相对链接改为纯文本，文末保留对应的源码路径，正文和代码不变。

完整示例随教程放在 [`samples/cpp-script-tutorial/`](../samples/cpp-script-tutorial/README.md)：

| 文件 | 用途 |
| --- | --- |
| [`hello.cpp`](../samples/cpp-script-tutorial/hello.cpp) | 只有一个入口的最小模块 |
| [`ui_memory_demo.cpp`](../samples/cpp-script-tutorial/ui_memory_demo.cpp) | 第 4 节的完整示例：UI 控件触发一次受保护的内存写入 |
| [`quick_memory.cpp`](../samples/cpp-script-tutorial/quick_memory.cpp) | 第 2.5 节：用 `replaceUnique` 查找、核对并修改唯一整数 |
| [`quick_group_memory.cpp`](../samples/cpp-script-tutorial/quick_group_memory.cpp) | 第 2.5 节：类型化值组定位，再从命中地址按字节偏移读取和修改 |
| [`tests/ui_flow_test.cpp`](../samples/cpp-script-tutorial/tests/ui_flow_test.cpp) | 在电脑上检查示例依赖的事件、快照和旧格式输入 |
| [`logs/`](../samples/cpp-script-tutorial/logs/) | 配套示例的严格编译与协议测试输出 |

## 快速上手 · 用 ggtool.h 回显控件

想先确认一个按钮能不能把参数送进模块，可以用下面这个只显示输入值的例子。打开 C++ 项目，点顶部编译环境状态，选择「添加 ggtool.h」，再点「创建回显示例」。已有该头文件时可直接创建。输入名称并确认后，新模块会在编辑器打开，不会自动编译或执行。

```cpp
#include "ggtool.h"
namespace gg = ggtool::script;

// Use the ID and event name configured in the overlay editor.
gg::Result run(gg::Context& ctx) {
    if (ctx.legacy()) return gg::ok("ready");
    if (!ctx.on("apply", "click")) return gg::ok("idle");
    if (!ctx.boolean("arm", false)) return gg::fail(gg::Code::Refused, "arm is OFF");
    GG_TRY(speed, ctx.requireInt("speed", 0, 100));
    return gg::ok("speed=" + std::to_string(speed));
}

GG_MODULE(run)
```

示例源文件是 [ui_preview.cpp](../samples/cpp-authoring/ui_preview.cpp)。如果手动复制，请替换整个默认入口，每个文件只保留一个入口。编译需要兼容的 GGTool Clang 插件。

### 先看输出

| 操作或场景 | 预期结果 |
| --- | --- |
| 项目没有交互控件，收到旧格式 `overlay-on` | `ready` |
| 纯周期调用、其他控件事件，或按钮的事件名不是 `click` | `idle` |
| 点 `apply`，开关 `arm` 关闭、缺失或值无效 | `refused: arm is OFF` |
| 开关开启，`speed` 为 75，再点 `apply` | `speed=75` |
| 开关开启，`speed` 为 101，再点 `apply` | `parameter: speed out of range` |

在悬浮窗编辑器中，按钮的键设为 `apply`，事件设为 `click`，接收模块选刚建的示例。开关键用 `arm`，初始值选关。数值输入框或滑杆的键用 `speed`。显示文字可以自定。运行器可能恢复上次保存的值，`false` 只在快照缺值或值无效时生效。

### 脚本 SDK v2 速查

| 写法 | 含义 |
| --- | --- |
| `GG_MODULE(run)` | 在全局生成一个入口。输入无效时返回错误码 10，业务函数不会执行 |
| `gg::ok("ready")` / `gg::fail(gg::Code::Refused, "arm is OFF")` | 返回成功消息或带阶段的错误。输出保留前 200 个 UTF-8 字节，不拆分完整字符 |
| `ctx.legacy()` / `ctx.isTick()` | 区分旧格式与合法的无事件快照 |
| `ctx.on(id, event)` | 同时匹配控件键与事件名。只需一个条件时用 `from` 或 `eventIs` |
| `ctx.page()`、`id()`、`event()`、`value()`、`sequence()` | 读取本次页面、事件控件、事件名、提交值和交互序号。序号不代表调用次数 |
| `ctx.has(key)` / `ctx.text(key, fallback)` | 区分未提供与提供空字符串。可选文本仅在缺失时回退 |
| `ctx.boolean(key, false)` | 严格识别字符串 `true` 和 `false`，其他值使用回退值 |
| `ctx.requireInt(key, low, high)` | 读取十进制整数，含上下限。拒绝空白、加号、尾随字符及越界值 |
| `GG_TRY(n, expr)` | 在花括号内作为声明使用。表达式求值一次，失败立即返回原错误，成功后 `n` 就是值 |

用普通 C++ 写法可以在返回错误前检查 `result.error().code` 和 `result.error().stage`。

脚本 SDK API v2 增加 `U32Neighbor` 和 `findUniqueU32AtOffsets`。相对位置按 Dword 项数填写，可正可负，0 无效；工作台限制最多 16 条，偏移绝对值不超过 4096。返回结果包含初筛和过滤后的候选数。旧 `findUniqueU32` 连续邻值接口继续保留。若项目已有 API v1 的 `ggtool.h`，值搜索配方会拒绝保存，且不会覆盖旧头文件。其他 API v1 配方仍可使用旧副本。以上是旧版兼容接口；新的有界、多类型、可继续筛选的搜索从独立的 `ggsearch.h` 开始，搜索 API 版本独立于 `ggtool.h` 的脚本 API。

```cpp
auto result = ctx.requireInt("speed", 0, 100);
if (!result) return result.error();
int speed = result.value();
```

### 高级内存接口

以下三份示例直接调用 Android 进程内后端，不使用测试数组：[基址+偏移](../samples/cpp-authoring/native/base_offset.cpp)、[唯一搜索](../samples/cpp-authoring/native/unique.cpp)、[UI 触发写入](../samples/cpp-authoring/native/ui.cpp)。它们仍只针对自有 VMP 靶场。

基址+偏移的完整模块如下：

```cpp
#include "ggtool.h"
namespace gg = ggtool::script;

// GGTool's own VMP fixture only: ggs_vmp_target[3], initially 888.
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(target, library.address<gg::u32>(0x3B0C));
    GG_TRY(change, target.patch(888u, 0x12345678u));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
```

| 写法 | 含义 |
| --- | --- |
| `gg::Library::find(name)` | 定位当前进程已经加载的模块，失败返回 `locate` 错误 |
| `library.address<T>(offset)` / `library.symbol<T>(name)` | 从模块基址+偏移或导出符号得到类型化地址，只计算地址，不暗中读写 |
| `address.read()` | 按 `T` 的宽度读取；`T` 必须是非 const 的可平凡复制类型 |
| `address.patch(old, next)` | 先读并核对旧值，再写入、读回。旧值不符时不写 |
| `address.writeVerified(next)` | 不预设旧值，但仍先记录旧值，并在写后读回 |
| `address.offset(bytes)` / `address.as<U>()` | 检查偏移溢出，或保留地址并改变最终字段类型 |
| `pointer.readPointer(layer)` / `pointer.as<T>()` | 读取 `Address<std::uintptr_t>` 指向的下一层，空指针和读取错误带层号；最后转换为字段类型 |
| `gg::findUniqueU32(library, value, {next1, next2}, limit)` | 旧兼容接口：初搜并多取一个候选判断截断；零命中、多命中、实际超过上限返回错误。邻值不可读只淘汰该候选，不中止其他候选，不写内存 |

`Address` 依赖对应 `Library` 的生命周期。每次入口调用重新定位模块、符号、指针和搜索结果，不把它们保存为跨调用静态地址。`Change<T>` 包含 `before`、`after` 和实际 `address`。

所有写入失败和读回失败都可能发生在目标值已经改变之后，错误中的 `value may have changed` 不是回滚提示。需要保留原值或恢复时，应在业务代码中另行处理。

这一节是 `ggtool.h` 的类型化 `Library` / `Address<T>` 底层用法，适合已经知道导出符号或固定偏移的字段。只知道当前值时，先用第 2.5 节的 `gg::memory`；需要枚举候选、筛选未知值、搜索字节模式或使用异步句柄时，再看 [C++ 内存搜索 API](cpp-memory-search-api.md) 的 `gs::Session` 与 `gghost.h`。

### 按提示排查

| 提示 | 先检查哪里 |
| --- | --- |
| 找不到 `ggtool.h` 或 `ggui.h` | 确认当前项目的 `include/`。旧项目沿用自己的副本，头文件内容可能与内置版本不同 |
| 重复定义 `gg_user_entry` | 检查是否同时保留了默认入口和 `GG_MODULE` |
| 一直显示 `idle` | 核对事件名、控件键及接收模块。可先输出 `ctx.id()` 和 `ctx.event()` |
| `input`（10） | 检查 JSON、协议版本、事件与控件键是否配对。旧版控件头的校验可能不同 |
| `parameter`（11～15） | 依次对应缺字段、空值、非法整数、尾随字符和超出范围。按提示中的字段名修正 |
| `locate`（20～24） | 检查模块是否已加载、符号是否导出、搜索是否无候选/多候选/截断，以及地址或偏移是否有效 |
| `read`（30～31） / `write`（32） / `verify`（33～34） | 区分读取、旧值不符、写入、读回及读回不一致。写和验证错误不代表已经回滚 |
| `internal`（40）或 `refused`（50） | 前者检查上下限顺序或意外异常，后者检查示例的开关条件 |
| 修改头文件后多个模块提示重编 | 所有共享头都会进入编译包。若旧记录显示“头文件未校验”，成功重编即可更新 |

## 新建模块 · 从表单生成第一份源码

在 C++ 项目的「工程文件」页点「新建模块」。三个入口都使用同一个源码编辑器，生成后可以直接手改，也可以在同一项目里混用。

| 入口 | 什么时候用 | 创建的内容 |
| --- | --- | --- |
| 简易模式 | 已知偏移、当前值、导出数据名或固定指针路径 | 选对应配方，填表预览后保存普通 `.cpp` |
| 脚本模式 | 想直接写业务逻辑 | 引用 `ggtool.h` 的最小 `run` 函数，初始返回 `ready` |
| 专业模式 | 需要精细控制时使用 | 原来的 `gg_user_entry` 手写入口，底层用法见第 0～5 节 |

### 第一次生成

选「简易模式」，也可以从「工具 → 新建功能模块」进入。同一次编辑中，切换配方会保留各自的参数。先选「基址 + 偏移」。下面的参数只适用于本仓库这版自有 VMP 靶场的 T3。练习到编译成功即可，无需执行模块。

| 字段 | 练习值 | 用途 |
| --- | --- | --- |
| 模块显示名 | 基址偏移修改 | 在工程里识别模块，最多 80 个字符 |
| 库名或已加载路径 | `libvmpfixture.so` | 库名须唯一匹配，重名时填写完整路径 |
| 模块偏移 | `0x3B0C` | 从模块基址起算的字节数 |
| 附加字段偏移 | `0` | 留空按 0 计算。两项偏移之和不能超过 64 位无符号整数上限 |
| 数据类型 | Dword · 4 字节整数 | Dword 对应源码 `gg::u32`，Qword 对应 `gg::u64`（8 字节）。按字段宽度选择，简易模式只接受非负整数 |
| 固定新值 | `0x12345678` | 接受无符号十进制或 `0x` 十六进制 |
| 期望旧值 | `888` | 展开「安全与运行方式」查看。默认开启，旧值不符会拒绝写入 |

点「预览完整源码」核对文件列表和蓝色参数区。默认启用时执行一次，写后始终读回核对。可在「触发方式与控件」选择控件事件、周期运行和安全开关，也可将支持的数值控件作为新值来源。返回修改会保留表单。确认保存时才会创建模块，并在缺少时添加共享头 `include/ggtool.h`。已有副本会保留，新增共享头可能让其他模块需要重编。

固定新值配合周期运行并开启旧值保护时，写入是幂等的：第一次从旧值写为目标值，后续若当前已是目标值会返回 `already <值> rc=0`，不会重复写；若被外部改成既非旧值也非目标值，仍按旧值不符拒绝，不会自动变成冻结器。复位回旧值后可以再次写入。若新值来自悬浮窗数值控件，则不能套用固定旧值：模块按本次控件的选定值写入并读回；选择周期时会持续按当前控件值刷新，选择事件时只在匹配事件到达且安全开关打开时写。

点「保存并编辑」打开源码，再点编译。没有兼容插件也能生成、编辑和保存，编译需要同签名的 GGTool Clang 0.5.0 或更高版本。保存不会自动编译、注入或执行。

### 只知道当前数值时选「值搜索」

新版工作台的「值搜索」默认生成 `value_search_v2`，使用独立的 `ggsearch.h` 搜索 API v1；已保存的旧 `value_search` 配方继续按旧 Dword 生成器打开和保存，不会静默改变。完整接口、全部条件/变化/模式语义和宿主异步句柄见 [C++ 内存搜索 API](cpp-memory-search-api.md)。

工作台默认的整数 Eq 写入配方现在直接生成 `gg::memory::Options` 和 `replaceUnique`，不再展开完整会话与候选数组；预览源码从 58 行缩到 **32 行**，[生成样例](../samples/cpp-authoring/recipe/memory_search.cpp) 仍要求只搜可写映射、完整且唯一、复核旧值并写后读回。手写模块的完整示例、`findGroup` 偏移读写和 `Options` 写法见第 2.5 节；`replaceUnique` 只允许整数类型，它不是绕过安全门禁的“裸写”。需要枚举多个候选、自定义比较、读只读映射或做未知值/字节模式搜索时，仍用底层 `gs::Session` / `gghost.h`，详见 [C++ 内存搜索 API](cpp-memory-search-api.md)。

用自有靶场的 T0 练习。库名保留 `libvmpfixture.so`，数据类型选 U32，比较条件选 Eq，搜索值填 `1121`，固定新值填 `0x00C0FFEE`。可搜索 I8/U8、I16/U16、I32/U32、I64/U64、F32/F64；整数可从十进制或 `0x` 位模式解析，浮点使用对应宽度的数值（NaN、正负无穷另有明确语义）。比较条件包括 Eq、Ne、Lt、Le、Gt、Ge、InRange、OutOfRange，以及检测浮点位型的 BitEqual、BitNotEqual。InRange/OutOfRange 使用闭区间下界和上界，下界不能大于上界。

默认只搜索指定库的可读写映射且要求自然对齐。勾选「包含只读映射」会扩大该库的搜索范围，但只生成只读报告，不写入。高级区可选择 Natural、Byte 或 Stride 对齐；Stride 的步长按字节填，必须是正整数。候选上限、最大读取字节和毫秒截止时间都进入生成源码；`maxBytes` 或 `deadlineMs` 填 0 使用 SDK 有界默认值，不是“无限”。

默认写入调用 `replaceUnique` 内部只接受完整覆盖（`Completeness::Complete`）、没有更多候选（`MoreMatches::No`）、正常结束（`StopReason::Complete`）且恰好一个候选的结果；任何命中上限、字节预算、截止时间、取消或读取失败导致的 Partial 都返回错误，绝不写入。自动写入仅对整数 Eq、未包含只读映射的搜索开放；其他类型或条件生成只读报告，报告代码同样显式检查完整性和停止原因。写入前用实际命中值和类型复核旧值，写入后读回；不满足时明确返回候选拒绝。

点预览只生成源码，实际搜索在模块运行时进行。新版值搜索可以使用一次运行、按钮事件或安全开关，但只支持上方固定的新值，不读取悬浮窗数值控件，也不提供周期选项。这个入口是单次、同步、有界的已知值搜索，不让周期调用重复做已改变值的全盘搜索。

### 不知道当前数值时选「未知值搜索」

同一入口的「未知值搜索」生成 `unknown_search`，使用 `gghost.h` 的宿主异步句柄，是只读报告、永不写入的 M4 流程。选择 I8/U8、I16/U16、I32/U32、I64/U64、F32/F64 之一，可搜索指定库的可读写映射或包含只读映射，对齐只支持 Natural 或 Byte。数值限制与已知值搜索共用；变化条件可选 Unchanged、Changed、Increased、Decreased、DeltaInRange、DeltaOutsideRange；后两种要填同类型的变化量下界和上界，闭区间且下界不能大于上界。该模式允许一次或控件事件触发与安全开关，但不接受周期运行或悬浮窗数值控件。

首次触发只把“对当前所有对齐位置建立未知值基线”的工作交给 runtime 工作线程，模块很快返回 `unknown baseline queued`；之后触发用于轮询 Status。基线完整覆盖后才能按选定变化条件筛选。练习时可以先建立基线，等扫描完成并让游戏数值变化，再触发下一次调用；若基线仍然 Queued/Running 会继续等待，如果已 Ready 则下一次调用入队一次 `refineChange`，再次调用读到第 2 代结果。只有 `Completeness::Complete`、`MoreMatches::No`、`StopReason::Complete` 的基线才进入筛选。Partial 基线会显示 `unknown baseline Partial ...; not refined, not written`，不会继续筛选、不会声称唯一，更不会写入；可减少范围/放宽候选与预算后重新建立基线。筛选完成只报告候选数，由调用者自行决定下一步。关闭悬浮窗总开关会撤销当前模块的句柄；句柄过期或被撤销后再次调用会复位并提示重跑，随后的一次触发建立新基线。完整宿主 API 与内存/数量/TTL 限额见 [C++ 内存搜索 API](cpp-memory-search-api.md)。

### 寻找固定字节特征时选「字节模式」

「字节模式」生成只读的 `byte_pattern` 配方，底层是 `gs::Session::beginBytes`；它报告命中个数，不写目标内存。库名默认 `libvmpfixture.so`。输入方式可选 `hex`（AOB/HEX）、`utf8` 或 `utf16le`。HEX 按空白分隔字节，`??` 或 `?` 是完全通配字节，`A?`、`?F` 只固定高/低半字节；文本只按所选编码精确转字节，不会解释成十六进制，也不会在 C++ 侧再次解析 UI 文本。

例如十六进制 `DE A? ?? EF` 是 4 字节模式：两个精确字节、一个半字节通配、一个整字节通配。预览会给出总字节数、精确/通配字节和通配半字节数。模式非空、合法且不超过 65536 字节；超限、非法十六进制或空文本都会在开始前拒绝。可勾选「包含只读映射（只读报告）」，默认只搜指定库可读写映射；高级区支持 Natural、Byte 或带显式字节步长的 Stride，以及 `maxHits/maxBytes/deadlineMs`。模式搜索允许一次/事件/安全开关，不读取悬浮窗数值控件，也不运行周期任务。

生成代码先确认 `Completeness::Complete`、`MoreMatches::No`、`StopReason::Complete`，再把候选数作为只读报告；命中上限/预算/截止/读错导致的 Partial 同样只报告，不继续筛选也不写入。

### 同时匹配多个不同类型的字段时选「值组模式」

「值组模式」生成只读的 `pattern_group` 配方，底层是一次 `gs::Session::beginPattern`：每个候选窗口同时验证全部 `PatternToken`，不会为每个 token 重复全盘扫描。它适合“开头是 U32 标识，后面是 U16 状态和 F32 坐标”这类结构；与字节模式的 AOB/HEX/`??` 通配是两套独立语法。

在“类型化值组条件”里每行写 `偏移:类型 比较 值 [第二值]`，例如：

```
0:U32 = 1121
4:U16 = 555
6:U16 = 0
8:F32 in 1.0 10.0
12:U64 >= 888
```

偏移按字节计（十进制或 `0x` 前缀），类型可选 I/U8、I/U16、I/U32、I/U64、F32、F64；比较符可用 `=`/`==`、`!=`/`<>`、`<`、`<=`、`>`、`>=`、`in`、`out`、`bit_eq`、`bit_ne`。整数值支持十进制或 `0x`；浮点支持十进制、十六进制浮点、`inf`/`-inf`/`nan`。`in/out` 必须写上下两个边界且下界不能大于上界；NaN 不能作边界。最多 64 项，首项偏移必须为 0，后续严格递增不重叠，span 自动取最后一项末尾且最多 65536 字节。行首 `#` 或 `//` 是作者层注释。

所有输入在作者层解析并检查，生成的 C++ 使用强类型 `std::variant::emplace<T>`，不嵌入原始文本，也不拼接要执行的表达式；预览显示条件数、span 与首个 token 的类型。默认按 Natural 对齐并只搜库的可读写映射，可切 Byte 或带显式步长的 Stride、包含只读映射和调整 `maxHits/maxBytes/deadlineMs`。命中值的类型取首个 token；它只报告候选，不提供写入入口，Partial 不继续唯一性结论。

### 知道公开的数据名称时选「导出符号」

用自有靶场的数组 `ggs_vmp_target` 练习，选择 Dword 并保留下标 `3`。下标从 0 开始，因此读到第 4 项，初值为 `888`。改成下标 `2` 和附加偏移 `4` 字节，也指向同一项。下标会按类型换算，附加偏移始终按字节填写。遇到 `check exported data symbol`，检查库名、数据名称的大小写和该数据是否已导出。

### 已知逐层偏移时选「指针链」

默认例子使用独立测试包中的 `libauthoring_examples.so`，仅在该测试进程中有对应数据。起点为 `ggs_authoring_root`，勾选「在起点先读取一次指针」，填 `0,0`。先读取根指针，加第一个 0 后再读一次指针，最后加 0 读取 Dword，结果为 `777`。在源码中可按 `readPointer(1)`、`readPointer(2)` 核对层号。

最多填 16 个非负字节偏移，支持十进制和 `0x` 十六进制。最后一项直接定位字段。如果取消起点读取，至少需要两个偏移。要从模块偏移开始，取消「从导出符号开始」并填写起点。出现 `null pointer at layer 2` 表示第二次读取的指针为空，模块会停止。

这两种配方默认只读。先看预览中的「只读」和 `target.read()`。需要在自有测试库中练习修改时，返回勾选「修改数值」，填写固定新值，展开「安全与运行方式」核对期望旧值。生成的修改代码会在写入后读回，旧值不符时默认拒绝修改。

### 练习纠错和手改

1. 回到「基址 + 偏移」，在 Dword 下填入 `4294967296`，点预览。固定新值下方会显示上限 `4294967295`（`0xFFFFFFFF`）。只改回 `0x12345678`，检查其他字段仍在，然后保存并编译。
2. 再打开模块，找到 `namespace recipe` 里的 `kNewValue`。它决定写入的新值。将 `0x12345678u` 改成 `0x12345679u`，保留末尾的 `u`，再次编译。期望旧值 `0x378u` 就是十进制的 888。

项目只保存生成的源码。以后直接在编辑器修改即可。需要重新生成时，建议先新建模块。模块详情里的「用简易配方覆盖」会用整份新源码替换原文件，手写部分也会丢失。预览页会列出目标和文件名，确认前可返回。多模块共享的源码和周期模块不能直接覆盖。

### 默认参数生成的完整源码

```cpp
#include <cstdint>
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
// ===== 可修改参数：固定值、单次执行 =====
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::uintptr_t kModuleOffset = 0x3B0CULL;
constexpr std::uintptr_t kFieldOffset = 0x0ULL;
constexpr gg::u32 kNewValue = 0x12345678u;
constexpr gg::u32 kExpectedOldValue = 0x378u;
} // namespace recipe

gg::Result run(gg::Context& ctx) {
    (void)ctx; // 单次执行，不读取悬浮窗控件。
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    GG_TRY(base, library.address<gg::u32>(recipe::kModuleOffset));
    GG_TRY(target, base.offset(recipe::kFieldOffset));
    GG_TRY(change, target.patch(recipe::kExpectedOldValue, recipe::kNewValue));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
```

## 0. 先看懂一次调用

### 0.1 你写的是进程内模块，不是独立程序

```text
你的 .cpp 源码
   │ GGTool Clang 编译
   ▼
项目内 libggm_<模块id>.so
   │ 自动注入包把库放进目标 APK
   ▼
目标进程里的 GGTool 运行器 ──调用──► gg_user_entry(input, output)
                                         │
                 ggui.h 读控件 ──────────┤
                 ggmemory.h 读写内存 ────┤
                                         ▼
                          output → 悬浮窗模块行 + GGToolOverlay 日志
```

一个源码模块只需要提供下面这个全局函数，不需要写 `main`，也不要自己写 JNI 导出：

```cpp
int gg_user_entry(const std::string &input, std::string &output);
```

它被编译进注入的 `.so`，在**目标进程内部**以目标应用自己的 UID 和 SELinux 权限执行。`ggmemory.h` 访问的是当前进程自己的虚拟地址空间，不提供 root，也不附加其他进程。

### 0.2 每次调用都重新进入 `gg_user_entry`

- 运行器在**同一个后台线程**上按顺序调用模块；一次调用返回后才会执行下一项。不要指望两次调用之间保留函数局部变量，需要跨调用保留时可用 `static`/命名空间变量，但它只在当前进程加载的这个 `.so` 内有效。
- 总开关 **OFF** 时不调用 native 代码；**ON** 时，已启用的单次模块执行一次，周期模块按设置的间隔重复执行（工作台可选 500 / 1000 / 2000 ms）。周期从上次执行完毕后再计时，不是硬实时定时器。
- 按钮或控件的提交事件也会触发一次调用。事件按控件的「接收模块」投递：`auto` 会先选首个已启用的模块，没有则选首个模块；指定模块 id 时交给那个模块。事件投递不要求该模块已经开启周期，但仍必须打开顶部总开关。
- **OFF 只取消后续调度**：它不卸载已加载的 `.so`，不会撤销已经写入的值，也不会清零你的静态变量。重新 ON 会重新开始模块计数和周期。改了代码或重新注入后，需要结束目标进程再启动，已加载的旧库不能热替换。
- 长按图标/标题栏只是隐藏窗口，周期仍可能继续运行；离开目标应用（其 Activity 全部停止）会自动 OFF 并移除窗口，回来后是图标态且总开关为 OFF。
- OFF 或模块正忙时修改控件，值仍会保存；每个目标模块只保留**最新一条待投递事件**。再次 ON 会先投递它，然后进入周期。快速连续点击不保证逐次重放，因此不要用点击次数做队列计数。

### 0.3 第一次运行的前置步骤

1. 确认安装过与 GGtool **同签名、0.5.0 或更高版本**的 GGTool Clang 插件并打开过一次；工作台显示编译环境就绪。
2. 在工具页点「内存修改模板 → 载入模板」可直接得到两个可编辑示例；也可以新建标准 C++ 项目，再在项目里「新建源码模块」。项目首次打开时会自动把 `ggmemory.h`、`ggui.h` 安装到项目的 `include/`。要手写第 2.5 节的 `gg::memory`，项目还需有兼容搜索 API v1 的 `include/ggsearch.h`：新建模块时保存一张需要搜索 SDK 的配方（例如默认的值搜索）会自动补入，已有头文件不会被静默覆盖。
3. 在源码编辑器里修改并点「保存并编译」，或回到项目页对模块点「编译」。成功后会得到当前模块的 `.so`；显示「源码已变更」的旧产物不能代表当前源码。
4. 到悬浮窗样式编辑器添加控件，保存方案。**修改控件或方案后必须重新生成并安装注入包**，已安装的包不会自动更新。
5. 工作台点「选择目标 APK 并自动注入」，选要包含的模块，生成包后在手机上确认安装。打开目标应用并允许悬浮窗权限，单击图标展开，打开顶部总开关。

自动注入当前只支持独立的 `arm64-v8a` APK，不处理 split APK / App Bundle。注入包会重签，可能无法覆盖安装异签名原应用，先在一份可丢弃的测试副本上操作。

## 1. 入口、输入与输出

### 1.1 最小模块

```cpp
#include <string>

int gg_user_entry(const std::string &input, std::string &output) {
    output = "hello from cpp module; input=" + input;
    return 0;
}
```

上面的核心代码与 [`hello.cpp`](../samples/cpp-script-tutorial/hello.cpp) 相同（示例文件顶部另有说明注释）。把它放进独立源码模块，编译并注入后打开总开关，悬浮窗的模块行会显示以 `hello from cpp module;` 开头、末尾带 `rc=0` 的一行结果。

几个约定：

- `input` 是运行器送来的原始字符串，不要假定它一定是 JSON：没有交互控件时它是 `"overlay-on"`。
- `output` 是给悬浮窗和日志看的结果，不是屏幕/终端标准输出。`std::cout`、`printf` 不会被工作台采集。
- 悬浮窗显示和 `GGToolOverlay` 的 `EXEC` 日志会先把换行压成空格，再只保留**前 220 个字符**（超出以 `…` 结束）。所以把最关键的状态放在最前面，不要输出大段日志或原始二进制。
- 入口应按成功返回 `0`，自定义失败可以返回非 0（例如定位失败 1、参数越界 2、写入失败 4）。包装层会把入口整数作为 ` rc=N` 附在结果文本后面。这是调试用返回码，**不是回滚机制**：已经完成的写入不会因为返回值改变而撤销；也不要只靠 `rc` 判断有没有成功，应检查 `output` 和写入后的读回。
- 可预期错误用 `if (!api(...)) { output = "...: " + lastError(); return N; }` 处理。未捕获异常会被桥接报告为模块执行失败，正常结果文本可能丢失，不要用异常做日常分支。
- 入口必须是上面的全局 C++ 签名，不能放进 namespace、加 `static`、改名或省掉 `output` 参数。辅助函数和常量可以放进自己的命名空间；不要给用户代码添加 `extern "C"` 导出或 JNI 符号。
- 编译器按 C++17 处理一个入口 `.cpp` 和项目 `include/` 下的共享 `.h/.hpp`。不支持的第三方库不要直接依赖；教程只使用标准库和随 SDK 安装的 `ggtool.h`、`ggmemory.h`、`ggsearch.h`、`ggui.h`（异步搜索另用 `gghost.h`）。

### 1.2 先用输出把输入看清楚

在接入内存 API 前，可以先让模块只做“回显”，确认 UI 的值和事件能到自己这里：

```cpp
#include <string>

#include "ggui.h"

int gg_user_entry(const std::string &input, std::string &output) {
    ggtool::ui::Input ui(input);
    if (!ui.valid()) {
        output = "ui echo: invalid input";
        return 1;
    }
    if (ui.legacy()) {
        output = "ui echo: legacy input (no interactive controls)";
        return 0;
    }
    output = "seq=" + std::to_string(ui.sequence())
            + " event=" + ui.event() + " id=" + ui.id()
            + " arm=" + (ui.boolean("arm", false) ? "1" : "0");
    return 0;
}
```

先验证回显，再接内存调用，排查问题时会容易得多。下一节先看不通过 UI 也能使用的内存库。

## 2. 使用 `ggmemory.h`

### 2.1 头文件、地址和值

```cpp
#include <cstdint>
#include <string>

#include "ggmemory.h"

// 常用位置：
using namespace ggtool::memory;
```

`ggmemory.h` 是 header-only C++17 库，命名空间是 `ggtool::memory`。约定：

- **地址**用 `std::uintptr_t`；模块加载基址、`resolveExport` 返回值、`hexString` 都按这个类型工作。
- **值**长度由你选择的类型决定。`readU32`/`writeU32` 操作 4 字节无符号值；`readU64`/`writeU64` 操作 8 字节；其他固定宽度类型用 `readValue<T>`/`writeValue<T>`。
- 读/写函数最后一个参数是输出引用，不能传表达式或字面量。例如应先写 `std::uint32_t value = 0;` 再 `readU32(address, value)`。
- 当前注入目标为 Android arm64 小端。写 64 位指针应使用 8 字节宽度；不要把地址格式化成字符串再写回内存。

### 2.2 先学读：按导出符号读一个 `uint32_t`

在自有靶场 `libvmpfixture.so` 里，`ggs_vmp_target` 是导出的 `uint32_t` 数组；第 0 项是数组起始地址。下面只读它：

```cpp
#include <cstdint>
#include <string>

#include "ggmemory.h"

int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    using namespace ggtool::memory;

    const std::uintptr_t address = resolveExport("libvmpfixture.so", "ggs_vmp_target");
    if (address == 0) {
        output = "read-demo: symbol failed: " + lastError();
        return 1;
    }
    std::uint32_t value = 0;
    if (!readU32(address, value)) {
        output = "read-demo: read failed: " + lastError();
        return 2;
    }
    output = "read-demo: T0=" + std::to_string(value) + " @ " + hexString(address);
    return 0;
}
```

`resolveExport(moduleName, symbol)` 会在**已经加载**的库上 `dlopen`/`dlsym`，成功返回地址，失败返回 `0`。它保留 `dlopen` 的引用直到进程结束，不会由 GGTool 调用 `dlclose` 减引用。

它只解析动态导出的符号：

- C 符号名用原名；C++ 函数/变量的符号名可能被名称修饰，需要提供实际符号名或改用基址加偏移。
- 静态函数、隐藏符号、被剥离的非动态符号无法靠它找到。
- `ggs_vmp_target` 能解析，是因为靶场确实把它导出；换成别的库前先用 `readelf` 等工具确认导出表，不要只凭源码变量名猜测。

### 2.3 按模块基址加偏移定位

如果目标没有导出，但你知道它属于哪个已加载库、以及相对加载基址的偏移，可以这样：

```cpp
#include <cstdint>
#include <string>

#include "ggmemory.h"

int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    using namespace ggtool::memory;

    Module module;
    if (!findModule("libvmpfixture.so", module) || !module.valid()) {
        output = "base-demo: findModule failed: " + lastError();
        return 1;
    }

    constexpr std::uintptr_t kOffset = 0x3B0Cu;  // 仅对这份 libvmpfixture.so 有效
    const std::uintptr_t target = module.base + kOffset;
    std::uint32_t value = 0;
    if (!readU32(target, value)) {
        output = "base-demo: target " + hexString(target) + " unreadable: " + lastError();
        return 2;
    }
    output = "base-demo: base=" + hexString(module.base) + " value=" + std::to_string(value);
    return 0;
}
```

`findModule("libvmpfixture.so", module)` 读取 `/proc/self/maps`，按库名匹配并汇总所有匹配到的映射：

| 字段 | 含义 |
| --- | --- |
| `module.base` | 库的加载基址；由最低的 `映射起点 - 文件偏移` 得到，就是 ELF `st_value` 的参照基准 |
| `module.end` | 这个库最高一个映射的结束地址（不含） |
| `module.path` | `/proc/self/maps` 中记录的完整路径 |
| `module.regions` | 每个映射段的 `start/end/permissions/path`；权限例如 `rw-p` |
| `module.valid()` | `base != 0` 且至少有一个映射段 |

匹配规则：参数含 `/` 时按完整路径精确匹配；只给文件名时按路径 basename 匹配。库还没加载、名字写错或进程看不到该映射时函数返回 `false`。

偏移的来源通常是 ELF 导出数据的 `st_value`、符号表或逆向分析结果。靶场的 `ggs_vmp_target` 符号起始偏移是 `0x3B00`，`uint32_t[6]` 的第 3 项是 `0x3B00 + 3 × 4 = 0x3B0C`。这要求库名、版本、ABI 和字段布局都对得上；换库/更新版本后必须重新确认，猜错偏移可能读到错误字段。

完整可编译的「基址 + 偏移写入」见内置模板 [`base_offset_write.cpp`](../app/src/main/assets/cpp_sdk/examples/base_offset_write.cpp)（或归档副本 [`templates/src/base_offset_write.cpp`](../samples/cpp-studio-verification/templates/src/base_offset_write.cpp)）。

### 2.4 读写固定宽度值并读回验证

基本写法是「读旧值 → 写 → 再读回」：

```cpp
std::uint32_t before = 0;
std::uint32_t after = 0;
constexpr std::uint32_t kNewValue = 12345u;

if (!readU32(target, before)) {
    output = "read-before failed: " + lastError();
    return 2;
}
if (!writeU32(target, kNewValue)) {
    output = "write failed: " + lastError();
    return 3;
}
if (!readU32(target, after)) {
    output = "verify read failed: " + lastError();
    return 4;
}
if (after != kNewValue) {
    output = "verify mismatch: wanted " + std::to_string(kNewValue)
            + ", got " + std::to_string(after);
    return 5;
}
output = "ok " + std::to_string(before) + " => " + std::to_string(after)
        + " @ " + hexString(target);
return 0;
```

可用的类型化接口：

| API | 说明 |
| --- | --- |
| `readU32(address, out)` / `writeU32(address, value)` | 读写 `std::uint32_t` |
| `readU64(address, out)` / `writeU64(address, value)` | 读写 `std::uint64_t` |
| `readValue<T>(address, out)` / `writeValue<T>(address, value)` | 任意可平凡复制（trivially copyable）的固定大小类型；有静态断言限制 |
| `readMemory(address, outPtr, size)` / `writeMemory(address, inPtr, size)` | 按原始字节传输，适合定长缓冲区或明确布局的结构体 |

`readValue` 是原始字节复制，不会帮你转换大小端、解压指针或处理结构体对齐。读目标结构体时先确认 ABI 布局、填充和版本；跨版本最稳妥的是按已知字段偏移读取固定宽度整数。不要把 `std::string`、`std::vector` 等非平凡类型当作 `T`。

`writeU32` 返回 `true` 只说明这次写入调用报告成功，仍要继续读回比较；它也不是“目标应用以后永远不会再改这个值”的承诺：目标线程仍可能并发覆盖。若你需要“锁定”，只能在周期模块里持续检查/重写并自行处理竞态。

### 2.5 按当前值搜索：优先用 `gg::memory`

只知道当前数值、要找唯一目标并修改时，不需要自己写 `scanValue32`、遍历和改善候选、再拼写入样板。工作台的默认整数 Eq 写入配方生成的就是便捷层 `gg::memory`。它由 `ggsearch.h` 提供，`gg` 仍是 `ggtool::script` 的常用别名；搜索 API 版本为 1，与 `ggtool.h` 的脚本 API v2 独立。项目的 `include/` 要有兼容搜索 API v1 的 `ggsearch.h`：保存需要搜索 SDK 的配方会自动补入，已有旧项目保留自己的头文件，不会静默覆盖。旧 `ggtool.h` 的 `findUniqueU32*` 是另一套兼容接口，不提供 `gg::memory`。

最简单的「找唯一整数并修改」完整模块如下，对应 [quick_memory.cpp](../samples/cpp-script-tutorial/quick_memory.cpp)：

```cpp
// 教程第 2.5 节：用 gg::memory 找唯一整数并受保护地修改。
// 仅针对 GGTool 自有 VMP 靶场 libvmpfixture.so；T0 初值为 1121。
#include <cstdint>
#include <string>

#include "ggsearch.h"

namespace gg = ggtool::script;

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(library, 1121u, 12648430u));
    return gg::ok("quick: updated T0 " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
```

在自有靶场初始状态下运行，输出 `quick: updated T0 1121 -> 12648430`，包装层再追加 ` rc=0`，只有 T0 改变。`replaceUnique` 默认只在库的可写映射里按自然对齐找 U32 的 Eq 1121，必须完整扫描且恰好一个命中；之后用实际匹配值复核旧值，写入并读回。再次运行会因 1121 已不存在而返回无候选错误（`rc=21`），不会写入；需要再次练习时让靶场进程恢复到初值，不要把这个 fixture 的专用复位函数带进普通模块。

| 常见需求 | 便捷入口与行为 |
| --- | --- |
| 找唯一整数并改掉它 | `gg::memory::replaceUnique<T>(library, expected, next)`。`T` 仅支持 8 种整数映射 `int8_t/uint8_t/int16_t/uint16_t/int32_t/uint32_t/int64_t/uint64_t`；`float/double` 会被编译期拒绝，不能自动改。 |
| 先拿唯一命中，再读值或按偏移改另一个字段 | `GG_TRY(hit, gg::memory::findUnique<T>(library, value));` 返回 `Found<T>`；`hit.value()` 是匹配时的快照，`hit.address()` 是绝对地址，`hit.read<U>([offset])` 读取，`hit.patch<U>(offset, expected, next)` 复核旧值后写入并读回。`T` 可为 10 种受支持数值类型，`Found::patch` 不限于整数。 |
| 用多个不同类型字段共同定位结构 | `gg::memory::findGroup<T>(library, {token...})`。`T` 是第一个 token（偏移必须为 0）的类型。构造器有 `eq/ne/lt/le/gt/ge/inRange/outOfRange/bitEq/bitNotEq<T>(offset, ...)`，也可用通用 `token<T>`。 |

例如，这份靶场的 T0/T1/T2 初值是 U32 `1121/555/79`，可以一次窗口扫描同时检查 `offset 0` 的 U32、`offset 4` 的低 16 位、`offset 8` 的 U32，再由组首地址按字节偏移改 T2。完整模块见 [quick_group_memory.cpp](../samples/cpp-script-tutorial/quick_group_memory.cpp)：

```cpp
// 教程第 2.5 节：用类型化值组定位 T0，再按偏移读取并修改 T2。
// 仅针对 GGTool 自有 VMP 靶场 libvmpfixture.so；T0/T1/T2 初值为 1121/555/79。
#include <cstdint>
#include <string>

#include "ggsearch.h"

namespace gg = ggtool::script;

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(hit, gg::memory::findGroup<std::uint32_t>(library, {
        gg::memory::eq<std::uint32_t>(0, 1121u),
        gg::memory::eq<std::uint16_t>(4, static_cast<std::uint16_t>(555)),
        gg::memory::eq<std::uint32_t>(8, 79u)
    }));
    GG_TRY(oldValue, hit.read<std::uint32_t>(8));
    GG_TRY(changed, hit.patch<std::uint32_t>(8, oldValue, 777u));
    return gg::ok("quick: updated T2 " + std::to_string(changed.before)
                  + " -> " + std::to_string(changed.after));
}

GG_MODULE(run)
```

在初始靶场上运行，输出 `quick: updated T2 79 -> 777` 和 `rc=0`，只改 T2；重复运行因值组不再匹配返回 `rc=21`。这里 `hit` 是组首 T0 的 `Found<uint32_t>`，`read<uint32_t>(8)` / `patch<uint32_t>(8, ...)` 的 8 是字节偏移。偏移和字段宽度必须完整落在命中的**同一个可写 region**内：非负、不能地址溢出、不能仅部分越界或跨映射。偏移越界会在访问前返回 `InvalidOffset`，它不是跟随指针的接口。两个教程示例都以靶场初值为前提，是两条独立路线；不要在同一初始状态上先后执行后仍期待第二个成功。

需要调候选起点对齐或限额时，给 `findUnique`、`replaceUnique`、`findGroup` 最后传同一个 `gg::memory::Options`：

```cpp
namespace gs = ggtool::search;

gg::memory::Options options;
options.alignment = gs::Alignment::Stride;  // Natural / Byte / Stride
options.stride = 2;                         // 仅 Stride 使用，按字节，必须为正
options.limits.maxHits = 4096;
options.limits.maxBytes = 256ull * 1024 * 1024;
options.limits.deadline = std::chrono::milliseconds(3000);
GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(
        library, 1121u, 12648430u, options));
```

便捷搜索始终只搜指定库的可写映射，没有“包含只读映射”选项，也不靠吞掉错误换取方便：不完整（候选上限、字节预算、截止时间、取消或读取失败等）返回 `PartialSession`，零候选返回 `NoCandidate`，多个候选返回 `Multiple`；这些失败都不会自动写入。`replaceUnique` 只对整数 Eq 自动写；需要浮点位型、范围/位比较、模糊/未知值、字节模式、只读枚举或多候选分页时，仍用 `gs::Session` 和 `gghost.h`，语义见 [C++ 内存搜索 API](cpp-memory-search-api.md)。`ggmemory.h::scanValue32` 仍保留给旧代码，但它只是有上限的 U32 浅扫描，达到上限或命中多个都不能证明唯一，新模块不应再手写那套写入条件。和 `Address::patch` 一样，写后读回失败时目标值可能已经改变，错误不是回滚承诺；失败后先读回确认现状。

### 2.6 指针链：每一步都用库函数读

如果静态分析得到的是“对象槽位 → 对象字段”，不要直接解引用任意地址；按宽度读取，并把 `0` 或读失败当作停止条件：

```cpp
constexpr std::uintptr_t kPointerSlot = 0x1234;  // 假设的静态地址，实际需确认
constexpr std::uintptr_t kHealthOffset = 0x18;  // 假设，必须匹配目标版本

std::uint64_t raw = 0;
if (!readU64(module.base + kPointerSlot, raw)) {
    output = "pointer read failed: " + lastError();
    return 3;
}
if (raw == 0) {
    output = "pointer is null; refuse to follow";
    return 3;
}
const std::uintptr_t object = static_cast<std::uintptr_t>(raw);
std::uint32_t health = 0;
if (!readU32(object + kHealthOffset, health)) {
    output = "health read failed at " + hexString(object + kHealthOffset)
            + ": " + lastError();
    return 4;
}
```

这段中 `kPointerSlot`、`0x18` 都只是**示意**，不是靶场实测偏移。`raw` 可能是空指针、过期对象、被加密/压缩的句柄或带标记位的值；`readU64`/`readU32` 能保护的是“映射范围和权限”，不能替你验证业务语义。每层都检查失败并停止，不要用 `reinterpret_cast` 直接读写未知指针。

### 2.7 `ggmemory.h` API 速查

命名空间 `ggtool::memory`；`kApiVersion == 1`。

| API | 返回与行为 |
| --- | --- |
| `findModule(name, outModule)` | `bool`。清空并重新填充所有匹配映射；找不到时返回 `false`。拒绝无效模块前通常再查 `outModule.valid()` |
| `resolveExport(name, symbol)` | 成功返回导出符号地址，失败返回 `0`；失败文本可用 `lastError()` 取。`symbol` 为空也失败 |
| `readMemory(address, output, length)` | `bool`。输出指针为空、范围跨映射或不可读时失败；`length == 0` 返回 `true` |
| `writeMemory(address, input, length)` | `bool`。可写映射直接写；只读映射尝试临时 `mprotect(+w)`，写完恢复原权限。`mprotect` 被 SELinux/Android 拒绝、跨映射或恢复失败时返回 `false` |
| `readValue<T>` / `writeValue<T>` | 要求 `T` 可平凡复制；内部转到 `readMemory`/`writeMemory` |
| `readU32` / `writeU32`、`readU64` / `writeU64` | `uint32_t` / `uint64_t` 的便捷包装 |
| `scanValue32(module, value, matches, limit = 64, writableOnly = true)` | `bool`。清空并追加 4 字节对齐命中，达到 `limit` 即停；至少一个命中时才返回 `true`。`limit == 0` 或模块无效会失败 |
| `lastError()` | 返回本模块最近一次失败调用写入的错误文本；成功调用不会清空它，只在 `false`/`0` 后读取 |
| `hexString(address)` | 返回 `0x` 开头的小写十六进制地址字符串 |

结构体 `Module` 的 `base/end/path/regions/valid()` 见表；`Region` 有 `start/end/permissions/path`。

写入边界要特别留意：`writeMemory` 在只读页上先改权限、写字节、再恢复。若恢复权限失败，它会返回 `false`，但底下的写入**可能已经发生**。所以失败后先读回确认现状，不要盲目重试，更不要把 `false` 直接当成“内存没变”。普通可写数据段通常不会遇到这一步；可执行/只读页受到的限制取决于目标当时的 Android/SELinux 策略。

## 3. 对接悬浮窗控件

### 3.1 在样式编辑器里先定义好协议

打开项目的「悬浮窗方案 / 自定义悬浮窗样式」编辑器，在「界面与控件」页：

1. 保留一个 `modules` 模块列表控件（默认就在「主页」）。它不进入 `values`，但让你在原位启用模块、切换单次/周期和查看最近结果。总开关始终独立显示在面板顶部。
2. 新建一页（例如「调参」），点「添加控件」。显示文字、标签、提示、滑杆范围等是给人看的；下面三项决定 C++ 怎么收到：
   - **C++ 键**：`id`，也是 `values` 里的键；
   - **事件名**：默认按钮为 `click`，其他可交互值为 `change`，可改成自己的名字；
   - **接收模块**：`auto` 或某个模块 id；只影响事件交给谁，`values` 始终包含所有页的值控件。
3. 键和事件名限制为 `[A-Za-z][A-Za-z0-9_]{0,23}`（最多 24 个字符），同一项目内键唯一。建议用小写英文加下划线，显示标签可自由用中文。
4. 点「保存方案」，然后重新注入安装。运行时控件值保存在目标应用的私有偏好中：折叠、重开、退出再进仍保留；卸载或清除目标应用数据才回到方案默认值。长按隐藏不等于清空值。

控件与 C++ 数据的对应关系：

| 类型 | 进入 `values` 吗 | 提交的事件与值 |
| --- | --- | --- |
| `text` 文字 | 否 | 纯显示，不发送事件 |
| `modules` 模块列表 | 否 | 原生模块开关/状态/周期列表 |
| `button` 按钮 | **否** | 点按发事件（默认 `click`），`value="1"`；用 `triggered()`/`changed()`/`id()` 判断，不要用 `text("按钮键")` 取它 |
| `toggle` 开关 / `checkbox` 复选框 | 是，`"true"` / `"false"` | 改变即发事件（默认 `change`）；用 `boolean()` 读 |
| `input` 输入框 | 是，解码后的原始字符串 | 键盘完成或失焦时发事件；最多 256 字符，`inputType` 只是输入法键盘提示，读取时仍按字符串处理 |
| `slider` 滑杆 | 是，按步长对齐的十进制整数字符串 | 松手发事件；范围可到负值，转成 `uint32_t` 前必须自己检查范围 |
| `radio` 单选项 | 是，选中项的**发送值**（不是显示文字） | 选中即发事件；用 `text()` 读 `"fast"`/`"stable"` 等，不要用显示标签匹配 |

对 `input`，运行时会随输入即时更新快照，但只在完成/失焦时发送一次提交事件；周期 tick 仍能读到当时已更新的输入内容。别把它当作逐字符事件源。事件带的是发生时的变化；**参数值一律从同一次调用的完整 `values` 快照读**，在 OFF 排队后尤其重要。

### 3.2 运行器实际送来的 `input`

只要方案里存在至少一个交互控件，每次调用（包括纯周期 tick）的 `input` 都是紧凑 JSON。例如点击 `apply` 按钮且当前开关、滑杆、输入框如下：

```json
{"ggui":2,"seq":7,"page":"page_tune","event":"click","id":"apply","value":"1","values":{"arm":"true","speed":"75","note":"ok"}}
```

同一个 `seq=7` 的纯周期 tick 则是：

```json
{"ggui":2,"seq":7,"page":"page_tune","event":"","id":"","value":"","values":{"arm":"true","speed":"75","note":"ok"}}
```

要点：

- `values` 是**当时全部页的所有值控件**的完整快照（不含 `button`、`text`、`modules`）。所有值在 JSON 里是字符串，用 `Input` 的类型化读取器转换。
- 控件交互会递增 `seq`；纯 tick 不递增，也不重复上一次的事件。`seq` 不是运行次数，也不保证每次 UI 改动只增 1（事件可能被合并）。
- 只有实际发生的事件调用才带非空的 `event`/`id`/`value`。纯 tick 三者都是空字符串。
- 若项目没有任何交互控件，`input` 保持旧格式 `"overlay-on"`。此时 `ui.valid()` 仍为 `true`，但 `ui.legacy()` 为 `true`、`ui.hasControls()` 为 `false`。旧脚本可以继续工作；想接控件就要在方案中至少放一个交互控件并重新注入。
- `event` 是控件配置的事件名而不是固定的 `"click"`/`"change"`；`id` 是 C++ 键，`value` 是提交值。`changed(key)` 只比较 `id`，不比较事件名；`triggered(name)` 只比较事件名，不比较哪一个控件。要精确匹配「`apply` 按钮被点击」，应写成 `ui.triggered("click") && ui.changed("apply")`。

### 3.3 `ggtool::ui::Input` API

每次需要时都用本次 `input` 构造一个局部对象，不要跨调用缓存它：

```cpp
#include "ggui.h"

ggtool::ui::Input ui(input);
if (!ui.valid()) { /* 输入不是受支持的协议，明确报错并返回 */ }
```

| 成员 | 含义 |
| --- | --- |
| `valid()` | 输入是 `overlay-on` 或语法有效的 `ggui=2` 文档时为 `true`；截断、版本不对、坏转义等为 `false`。缺失的可选字段由读取器的回退值处理 |
| `legacy()` | 输入是旧格式 `"overlay-on"`，即方案没有交互控件（或运行器退回旧格式）时为 `true` |
| `hasControls()` | `valid() && !legacy()`，即可以按控件键读取值 |
| `sequence()` | UI 交互序列，`long long`；纯 tick 保持上一次值 |
| `page()` | 本次调用携带的页面 id 字符串 |
| `event()` / `id()` / `value()` | 事件名 / 触发事件的控件键 / 提交值；纯 tick 均为 `""` |
| `triggered(eventName)` | 合法、带事件且 `event() == eventName` 时为 `true`；不检查控件键 |
| `changed(key)` | 合法、带事件且 `id() == key` 时为 `true`；不检查事件名 |
| `has(key)` / `values()` | 某个键是否在快照 / 只读的 `std::map<std::string,std::string>` 快照 |
| `text(key, fallback)` | 返回原始字符串；键不存在时用 `fallback` |
| `integer(key, fallback)` | 按十进制解析成 `long long`；空串、有额外字符或溢出时用 `fallback` |
| `number(key, fallback)` | 按十进制浮点解析成 `double`；非有限值或解析失败时用 `fallback` |
| `boolean(key, fallback)` | 接受大小写不敏感的 `true/1/on/yes` 和 `false/0/off/no`；其他内容用 `fallback` |

这些读取器**不会抛异常**，解析失败返回你传入的回退值。回退值要选安全的默认：权限开关应是 `false`，写入值应是明确的越界值（例如 `ui.integer("speed", -1)`），使后续范围检查能识别「没有读到」。不要写 `ui.boolean("arm")` 后假设键一定存在。

`values()` 包含所有页的所有值控件：切换页面、折叠面板、OFF 排队都不丢当前值。`event()`/`value()` 只描述本次事件，不适合作为长期状态；想要「当前是否允许写入」，每次都读 `ui.boolean("arm", false)`。

### 3.4 事件驱动与状态驱动

把控件脚本分为两类，代码会更可靠：

**一次性动作：按钮点击才执行。**

```cpp
if (ui.triggered("click") && ui.changed("apply")) {
    const bool arm = ui.boolean("arm", false);
    const long long speed = ui.integer("speed", -1);
    // 检查 arm/范围，读取当前参数，执行一次并读回。
}
```

不要忘了 `else`/默认分支里也要给 `output` 一个状态，例如 `"idle arm=0 speed=75"`。这样每次 tick 都能看出模块是否收到最新值。

**持续状态：每个 tick 都按最新快照决定。**

```cpp
if (ui.boolean("auto_apply", false)) {
    const long long value = ui.integer("speed", -1);
    // 每个 tick 都检查范围并幂等写入，直到用户关闭 auto_apply。
} else {
    output = "armed=0";
}
```

持续写入应做成幂等：写同样的值应该无害。若只在 `changed("auto_apply")` 的那个事件里写一次，之后的 tick 不会再重复；如果上一次写入被目标覆盖或失败，它也不会自动恢复。反过来，一次性「购买/消耗」类动作不要放进每 tick 都执行的分支。

OFF 或运行器正忙时到达的快速操作可能被合并（每个目标模块保留最新一条事件），所以事件分支应只完成一次幂等动作；不要实现「每收到一个 click 就累加 +1 并期待精确次数」。若模块处理慢，先缩短输出、减少扫描范围、降低周期频率，而不是在主线程之外自行起不受控的线程。

## 4. 组合实战：控件触发一次受保护的内存写入

这一节把上面的两部分接起来，完整源码是 [`ui_memory_demo.cpp`](../samples/cpp-script-tutorial/ui_memory_demo.cpp)。它只写自有靶场的 `libvmpfixture.so` 导出数组 `ggs_vmp_target[1]`（T1，默认初值 555）：

- 通过 `resolveExport` 找到数组起始地址，加一个 `uint32_t` 偏移到 T1；不依赖固定加载基址；
- 只有 `arm` 为真且 `apply` 按钮被点击时才写；
- 滑杆范围 0–100，步长 5，默认 75；输入值先检查范围，再转成 `uint32_t`；
- 读旧值 → 写 → 读回，确认相等才输出 `applied ... rc=0`；
- 周期 tick 仅回显 `arm/speed/note`，不会持续写内存。

### 4.1 在样式编辑器添加控件

在「界面与控件」页保留 `modules` 列表控件（放在「主页」即可），新增一页并添加四个交互控件。下表的显示标签和默认值要手动设置，事件名和键必须与源码一致：

| 类型 | 显示标签 | C++ 键 | 事件名 | 配置与默认值 |
| --- | --- | --- | --- | --- |
| `toggle` | 允许写入 | `arm` | `change` | 默认 **false**；接收模块 `auto` |
| `slider` | 写入值 | `speed` | `change` | 最小 0、最大 100、步长 5、默认 75；接收模块 `auto` |
| `input` | 备注 | `note` | `change` | 类型 text，默认空；接收模块 `auto` |
| `button` | 应用一次 | `apply` | `click` | 主按钮；接收模块 `auto` |

可以另加一个 `text` 控件作为说明，它不会进入 `values`。保存方案后，`modules` 列表里确保本模块开关开启，运行方式选「每 1000 ms 重复」（或单次也可以，事件仍能触发它；周期更容易看到快照回显）。重新注入并安装，打开目标应用后点图标展开，先打开总开关。

### 4.2 源码

```cpp
// 教程第 4 节的完整示例：悬浮窗控件 -> 一次受保护的内存写入。
// 只针对 GGTool 自有 VMP 靶场 libvmpfixture.so 的导出数组 ggs_vmp_target[1]。
#include <cstdint>
#include <string>

#include "ggmemory.h"
#include "ggui.h"

namespace tutorial_demo {
using namespace ggtool::memory;

constexpr const char *kModuleName = "libvmpfixture.so";
constexpr const char *kExportName = "ggs_vmp_target";
constexpr std::uintptr_t kFieldOffset = sizeof(std::uint32_t);  // [1]
constexpr long long kMinValue = 0;
constexpr long long kMaxValue = 100;

// 定位、保存旧值、写入并读回。成功才返回 true；失败原因写进 error。
bool applyValue(std::uint32_t value, std::uintptr_t &target,
                std::uint32_t &before, std::uint32_t &after,
                std::string &error) {
    const std::uintptr_t table = resolveExport(kModuleName, kExportName);
    if (table == 0) {
        error = "locate: " + lastError();
        return false;
    }
    target = table + kFieldOffset;
    if (!readU32(target, before)) {
        error = "read-before: " + lastError();
        return false;
    }
    if (!writeU32(target, value)) {
        error = "write: " + lastError();
        return false;
    }
    if (!readU32(target, after)) {
        error = "read-back: " + lastError();
        return false;
    }
    if (after != value) {
        error = "read-back mismatch";
        return false;
    }
    return true;
}
}  // namespace tutorial_demo

int gg_user_entry(const std::string &input, std::string &output) {
    ggtool::ui::Input ui(input);
    if (!ui.valid()) {
        output = "ui-demo: invalid ui input";
        return 1;
    }
    if (ui.legacy()) {
        output = "ui-demo: no interactive controls; add them and reinject";
        return 1;
    }

    // 每次都从完整快照读取。参数不从事件 value 或旧静态变量里拼凑。
    const bool arm = ui.boolean("arm", false);
    const long long speed = ui.integer("speed", -1);
    const std::string note = ui.text("note", "");
    if (speed < tutorial_demo::kMinValue || speed > tutorial_demo::kMaxValue) {
        output = "ui-demo: speed out of range (expected 0..100)";
        return 2;
    }

    // 只响应 apply 按钮的一次点击；滑杆或输入框的 change 只更新快照。
    if (ui.triggered("click") && ui.changed("apply")) {
        if (!arm) {
            output = "ui-demo: refused, arm is OFF";
            return 3;
        }
        std::uintptr_t target = 0;
        std::uint32_t before = 0;
        std::uint32_t after = 0;
        std::string error;
        if (!tutorial_demo::applyValue(static_cast<std::uint32_t>(speed),
                                       target, before, after, error)) {
            output = "ui-demo: FAIL " + error;
            return 4;
        }
        output = "ui-demo: applied T1 " + std::to_string(before) + " => "
                + std::to_string(after) + " @ " + ggtool::memory::hexString(target)
                + " note=" + note;
        return 0;
    }

    // 纯 tick、toggle/slider/input 的 change 事件都会走这里。
    output = "ui-demo: idle arm=" + std::string(arm ? "1" : "0")
            + " speed=" + std::to_string(speed) + " note=" + note;
    return 0;
}
```

### 4.3 按一次完整流程理解它

1. 刚开启总开关时是周期 tick，输入里的 `event/id/value` 为空。默认 `arm=false`、`speed=75`、`note=""`，输出 `ui-demo: idle arm=0 speed=75 note=`。
2. 打开「允许写入」开关，收到 `event="change", id="arm", value="true"`。它不满足 `triggered("click")`，走 idle，输出 `arm=1`；快照从此每次都带 `arm=true`。
3. 滑杆拖到 75 松手，收到 `event="change", id="speed", value="75"`，仍走 idle。这里没有写内存，也没有把参数存进静态变量。
4. 点「应用一次」，收到 `event="click", id="apply", value="1"`，同时 `values` 里仍是当前 `arm/speed/note`。两项条件都为真 → 范围检查通过 → 解析符号 → 读 T1 旧值 → 写 75 → 读回比对。若原来 T1 是 555，输出会是：

   ```text
   ui-demo: applied T1 555 => 75 @0x… note=  
   ```

   随后日志还会由包装层追加 ` rc=0`。地址随每次进程启动变化，实际值以现场读出的 hex 为准；若 T1 已被其他模块改过，`before` 就不是 555。
5. 关掉「允许写入」后再点按钮：输出 `ui-demo: refused, arm is OFF`，入口返回 `3`，没有调用内存 API。T1 保持原值。若按钮不是 `apply`（例如另一个按钮也叫 `click`），`changed("apply")` 为假，不会误触发。
6. 将 `speed` 改到 0–100 外（需先修改滑杆范围，代码会拒绝）：输出 `speed out of range`，返回 `2`。若符号解析/读/写失败，`output` 以 `ui-demo: FAIL` 开头，内存值按具体失败位置可能未变或需要读回确认。发生写入后读回不相等则返回 `4`。

总开关 OFF 后 T1 **不会自动恢复 555**。本示例没有自己的持久化状态；目标进程重启后，已写内存由新进程的初始化决定，控件值则仍从目标应用的私有偏好恢复。重新注入并重启目标进程后，加载的才是新版本模块。

验证范围：这份新示例已用 `aarch64-linux-android29-clang++ -std=c++17 -O2 -Wall -Wextra -Werror -fPIC` 严格编译通过，并通过主机侧协议分支测试（记录见 [`samples/cpp-script-tutorial/README.md`](../samples/cpp-script-tutorial/README.md)）。它是按已验证的 `ggmemory.h`、`ggui.h` 和运行器协议组合而成，但**没有重新生成一个包含本示例的注入包做新一轮真机运行**；上文的运行结果是流程示例。两个内置模板的真机原始日志和截图仍在 [`samples/cpp-studio-verification/templates/README.md`](../samples/cpp-studio-verification/templates/README.md)。

### 4.4 可选模拟测试：先预览分支，再接真机

工作台“工具 → 模拟测试 → 打开模拟页面（非真机结果）”提供一个独立页面。它用 M1 主机
测试同样的三个评审示例（`golden/ui.cpp`、`golden/base_offset.cpp`、`golden/unique.cpp`）
和隔离的 `review::Library` 测试替身，让你不用编译或注入就看报文怎样被解析、哪条保护
先拒绝、返回哪个 `rc` 和错误阶段。**它不运行你正在编辑的源码，也不是真机结果。**

1. 选“测试对象”：悬浮窗受保护写入、基址 + 偏移写入或搜索 + 唯一写入。
2. 对悬浮窗示例选“报文类型”：按钮事件、tick（无事件快照）、旧式 `overlay-on` 或损坏
   JSON。按钮事件可改 `id`/`event`；可改快照里的 `speed` 字符串，选择安全开关 `arm`
   为开（`true`）、关（`false`）、缺失或无效（`1`），也可取消“快照包含 speed 字段”。
   页面下方的“模拟报文”会即时显示将交给内置解析器的 JSON；`tick` 没有事件名，
   `overlay-on` 是合法旧格式而不是坏 JSON。
3. 在“故障或前置条件”下拉里选择要预览的分支。UI 示例可选无故障、读取失败、写入被拒、
   恢复失败、写后读回失败、读回不一致；基址示例另有旧值不符；搜索示例另有邻值读取失败、
   扫描失败、无候选、多候选和候选截断。
4. 点“运行模拟（不会执行真实模块）”。结果框显示模拟 `rc`（0 为成功）、输出文本、错误阶段、
   本次报文、业务函数调用次数、读取/写入/校验次数，以及本次调用内测试数组的变化。

例如默认选“悬浮窗受保护写入”，`id=apply`、`event=click`、`arm=true`、`speed=75`
会得到 `rc=0`、`applied 75`、错误阶段“无（成功）”、`word[1]: 555 → 75`；把 `arm` 改为
“关（false）”重跑，则是 `rc=50`、`refused: arm is OFF`、阶段“用户动作拒绝（refused）”，
业务函数调用 1 次但读写校验均为 0，数组无变化。若选择“恢复失败 · 值可能已变”，会得到
`rc=32`、`write: restore failed; value may have changed`、阶段“写入（write）”，
并显示 `word[1]: 555 → 75`——**模拟写入已经发生，失败文本不表示自动回滚**；真实目标上
同样需要自己读回确认。

边界：模拟页始终带“模拟测试 · 不是真机执行结果”和“仅模拟 · 非真机”标记，不编译、
不注入、不加载 SO、不读写真实进程，也不修改项目、导出包或 SDK 头。每次运行都从全新的
测试替身开始，不保存参数或结果。模拟库仅随 `arm64-v8a` 打包；其他 ABI 或删除该可选库时
页面会提示不可用，而编辑、编译、注入和导出不受影响。它只覆盖内置评审示例，不能据此
判断你修改后的源码或真实目标的行为；编译与真机验证仍走前面的流程。

## 5. 调试、边界与检查表

### 5.1 推荐的排错顺序

1. **先看状态，不要先写内存**：把 `output` 写成短回显（`seq/event/id/arm/speed`），确认控件键和事件名与设计器一致。
2. **再只读**：先 `findModule`/`resolveExport`/`readU32`，输出 `hexString(address)` 和当前值；确认数值合理后，才考虑加写分支。
3. **加默认关闭的闸门**：像示例一样要求 `arm=true`，并让 `apply` 是显式按钮事件；确认写值范围再转换类型。
4. **一次写入+读回**：先读旧值保存在 `output`，写后读回要求相等；不要只打印 `writeU32` 的返回值就宣称修改成功。
5. **周期与输出都要克制**：`output` 一行、短文本；模块应快速返回。运行器没有超时中断，死循环或长时间 `sleep` 会拖住后续模块。周期请用工作台的 500/1000/2000 ms 选项，不要自己起不受控的后台线程。

### 5.2 常见现象对照

| 现象 | 优先检查 |
| --- | --- |
| 无法编译，提示编译插件未就绪 | 安装与 GGtool **同签名**的 GGTool Clang `0.5.0+` 并打开一次；工作台只有插件状态正常才允许编译 |
| 连不上/找不到 `gg_user_entry`，或编译后的入口不符合预期 | 入口必须是全局的 `int gg_user_entry(const std::string &input, std::string &output)`，不要放到 namespace、不要 `static` |
| `ui.valid()` 为 false | 先确认本次 `input` 不是坏 JSON；没有交互控件时收到的是合法的 `"overlay-on"`，应走 `ui.legacy()` 而不是报 JSON 错 |
| `ui.legacy()` 为 true，但自己以为已经加了控件 | 保存方案后重新注入安装；旧注入包不会更新。只要方案里没有交互控件（仅有文字/模块列表），协议就是旧的 |
| 点了按钮没有写入 | 核对事件名（默认 `click`）、C++ 键（`apply`）和 `triggered("click") && changed("apply")`；检查滑杆/开关的接收模块是否指向它以及总开关是否 ON。OFF 时操作会排队，ON 后才投递最新一条 |
| 滑杆/开关显示变了，但参数还是旧值 | 每次调用读 `ui.boolean/integer/text` 的完整快照；不要把参数存在 `static` 里期待事件自动更新；OFF 期间可能只保留最新事件 |
| 只看到 `idle`，没有看到按钮事件 | 查看 `output` 中 `event=... id=...`；给按钮设置默认的 `click` 事件，或按你自定义的事件名匹配；`value` 并不是参数值 |
| `findModule` 失败 | 库名/完整路径是否和 `/proc/self/maps` 一致；目标进程是否已经加载它；不要用宿主机的库名猜目标库 |
| `resolveExport` 返回 0 | 符号是否真的动态导出（`readelf -Ws`）；是否被 C++ 名字修饰；库是否在 `dlopen` 时解析成功。隐藏符号改用基址+偏移，但必须确认版本 |
| `readU32` 失败 | 地址算错、映射已变、偏移落在未映射区、不能读或跨映射。检查 `lastError()` 和 `hexString(address)`；指针链每层都要检查 |
| `writeU32` 返回 false | 只读/可执行映射的 `mprotect` 被拒、权限或地址问题；恢复权限失败时写入可能已发生，先读回确认，不要盲目重试 |
| 写后读回不相等或值很快变回 | 偏移/字段宽度不对、目标应用自己在同一时刻改写，或选到了偶然命中。检查是否写对版本；持续写入只能用周期模块幂等重做，不能阻止目标覆盖 |
| `scanValue32` 找不到值 | 值在目标扫描时已经变化；库没有该映射；值不在允许的映射权限里。默认仅扫可写映射，可显式试 `writableOnly=false`，但之后仍要验证地址和权限 |
| `gg::memory` 报没有候选、多个候选或不完整 | 分别对应 `NoCandidate`、`Multiple`、`PartialSession`，三种情况都不会自动写。确认库/初值/对齐没有变化；多个候选要加独立的布局条件，Partial 要减小范围或调高有界预算，不能把部分结果当唯一。 |
| `Found::read/patch` 报 `InvalidOffset` | 偏移按字节，必须非负且整个字段宽度都落在命中的同一个可写 region 内；地址溢出、跨映射和只读映射都不会被隐式处理。 |
| `replaceUnique<float>` 编译失败，或便捷搜索找不到只读映射 | 自动写入只开放给 8 种整数；浮点搜索用 `findUnique<float>` 后在确需写入时显式 `Found::patch`。便捷层始终只搜可写映射，只读报告要用 `gs::Session`。 |
| 扫描命中很多，或不知道选哪个 | 绝不写第一个。加入独立条件（相邻字段布局、第二次搜索、改变目标状态后复扫等），要求唯一；注意 `matches.size() == limit` 是截断信号，应拒绝继续 |
| 悬浮窗结果以 `…` 结尾 | 显示/日志只保留前 220 个字符并折成一行；把关键输出缩短放前面。`std::cout`/`printf` 不显示在面板上 |
| 输出末尾 `rc=4` 但界面好像“运行中” | 入口非 0 是自定义返回码，不是异常分类；看 `output` 文本与读回结果。未捕获异常或包装层失败会显示为执行失败 |
| 改了代码/重新注入，运行行为没变 | 已加载的 `.so` 不会热替换。重新注入并安装后，先强制停止目标应用再启动（只切到后台不算），然后打开总开关。OFF 本身既不卸载库也不回滚内存 |
| OFF 再 ON 后，静态变量还是旧值 | 静态变量随已加载库驻留当前进程；重启目标进程才重置。不要把它当持久化存储 |
| 模块执行时卡住，后面的模块迟迟不运行 | 模块应在一次调用内快速返回；不要无限循环/长时间等待。运行器同一后台线程串行调用，一个不返回会拖住后面的任务 |

### 5.3 边界与安全

- 这是**当前目标进程内**的 API：`/proc/self/maps`、本进程映射、当前 UID/SELinux 权限。没有 root、ptrace、跨进程附加或绕过反作弊；换一个应用不会自动获得权限。只能对你有权测试的进程和已授权的自有靶场使用。
- `ggmemory.h` 的旧 `scanValue32` 只做精确 `uint32_t` 扫描；更完整的有界类型/范围/连续筛选由 `ggsearch.h` 提供，但两者仍不是通用 Cheat Engine：不提供跨进程搜索、指针扫描器、自动偏移推导、代码注入或内核驱动。所有候选都需要验证，Partial 不能用于唯一写入。
- `gg::memory` 的便利以保留安全条件为前提：只查可写映射、必须完整且唯一、旧值复核与写后读回都没有省略；`Options` 只调对齐和有界限额，不增加绕过选项。
- `ggmemory.h` 的读写会检查映射范围/权限，但这只是内存安全边界，不是业务正确性的证明。错误偏移可以成功读到另一个字段，正确地址也可能因目标重写而变回旧值。
- 当前自动注入只支持独立 APK 的 `arm64-v8a`；不处理 split/App Bundle。重新签名可能导致目标数据丢失，先在测试副本上做。不要用重新打包的 APK 绕过软件授权或访问授权范围之外的数据。
- 修改内存、注入和运行任意 `.so` 都有风险；本教程里的默认名称、地址、偏移、数值只用于本仓库自有 VMP fixture。把代码套用到其他目标前，先核对法律授权、库版本、ABI、偏移和权限，并保留只读验证/唯一性检查。

### 5.4 交付前检查表

- [ ] 入口是精确的全局函数签名，每条分支都设置了 `output`；关键信息在一行 220 字符内。
- [ ] `ui.valid()` 失败会报错；`ui.legacy()` 时说明没有交互控件，或优雅兼容。
- [ ] 每个会改变动作的条件使用当前 `values` 快照和明确的事件名/键；权限开关默认 false；数值先范围检查再转换。
- [ ] 模块名、库版本、符号/偏移、宽度都针对当前目标验证过；不把示例偏移复制到别的版本。
- [ ] 用 `gg::memory` 时只有返回成功才写入，`PartialSession / NoCandidate / Multiple` 均已拒绝；用旧 `scanValue32` 时 `limit` 截断、0 命中、多命中都不写。写入前均核对了旧值。
- [ ] 每次实际写入都读回比较；失败时保留 `lastError()` 摘要；未把 OFF 当作回滚。
- [ ] 改完源码重新编译；改完 UI 方案重新注入安装；需要重启目标让新库生效。
- [ ] 只对自有/已授权目标测试，先记录原值并准备恢复方法。

## 相关文件

- [脚本 SDK v2](../app/src/main/assets/cpp_sdk/ggtool.h) · [控件回显示例](../samples/cpp-authoring/ui_preview.cpp)

- [C++ 项目工作台与多模块注入（完整功能与验收）](cpp-project-studio.md)
- [内置搜索→改善→修改模板](../app/src/main/assets/cpp_sdk/examples/search_refine_write.cpp)
- [内置基址+偏移模板](../app/src/main/assets/cpp_sdk/examples/base_offset_write.cpp)
- [模板真机验收：截图、项目快照、原始日志](../samples/cpp-studio-verification/templates/README.md)
- [悬浮窗 v2 控件协议验收记录](../samples/cpp-studio-verification/overlay-v2/README.md)
- [教程示例与复现命令](../samples/cpp-script-tutorial/README.md)
- [`ggmemory.h` 源码](../app/src/main/assets/cpp_sdk/ggmemory.h) · [`ggui.h` 源码](../app/src/main/assets/cpp_sdk/ggui.h)
