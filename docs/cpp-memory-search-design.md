# GGTool C++ 模块内存搜索完善方案

> Round 6：公共 SDK 已收敛为 `ggtool.h`、`ggsearch.h`、`gghost.h`；删除 `ggui.h`、`ggmemory.h`、旧 `findUniqueU32*`/`scanValue32` 与 `value_search` 生成器，控件解析和受检内存底座合入 `ggtool.h`，配置统一为 `gg::SearchOptions`，公开别名统一为 `gg::search` / `gg::host`。以下为历史设计/验收记录，涉及旧接口的名称不代表当前公共 API。

> 状态：**已实现，并完成主机测试、Android 10（MI 8）与 Android 11（M2012K10C）双真机验收，以及 Pixel_10 API 37 x86_64 模拟器的补充内核/reader/基准回归**。两台真机的 reader、同源内核、host manager、作者工具 instrumentation、工作台 UI、M5 类型化值组及 64 MiB benchmark 均通过，跨版本性能数据已并列记录；Round 5 另补齐易用性便捷层 `gg::memory`（唯一搜索/修改、偏移读写、值组构造），默认写入配方从 58 行缩到 32 行。模拟器只作补充不替代真机。本文第 1～17 节保留为原设计与验收契约，实际落点与最终证据见第 18 节。
>
> 日期：2026-12-24
>
> 范围：GGTool C++ 项目工作台的进程内 SDK、模块运行时和工作台交互；不涉及 GG 本身的功能修改。

## 1. 摘要

当前 C++ 模块已经有可用的内存定位能力，但它本质上是一个指定库内、4 字节对齐、精确 Dword 搜索器。它可以服务自有靶场和结构明确的配方，无法覆盖“只记得当前数值”“值变了再筛选”“现在值是浮点数”“数据在堆或匿名映射里”等常见场景。

建议将其演进为四层：

1. **搜索内核**。按类型解码、按条件比较，支持分块读取、对齐、范围、预算、取消和安全读取器。
2. **进程内会话**。持有候选集、最近观测值和 generation，支持分页查看和连续筛选。每个会话由调用者拥有，不使用全局“当前结果”。
3. **宿主会话管理**。在需要跨悬浮窗事件的场景中管理有 TTL、数量上限和内存预算的 `SearchHandle`，把搜索任务移到独立 worker。
4. **作者工具**。手写 C++ API、保存并编译的生成配方、工作台表单和后续交互式搜索界面，共用同一套语义。

从 GG 逆向资料中只借鉴多类型、条件筛选、基线与模糊筛选、区域选择、结果分页这些用户可观察语义。GG 的全局结果集和隐式状态不进入新 SDK。

推荐顺序是：先修现有边界问题并验证安全读取器，再做单类型已知值搜索和完整/部分结果语义，随后做宿主持久化与连续筛选，之后做未知值搜索，最后做组搜索、字节模式和扩展工具。部分扫描结果不能直接用于“全范围唯一”判断，也不能自动生成写入。

## 2. 现状与依据

### 2.1 当前实现

现有低层搜索在 `ggmemory.h` 的 `scanValue32`（Round 6 已删除该公共头与接口）：

- 只看 `Module::regions`；`writableOnly=true` 时只取可读写且有读权限的 mapping。
- 固定从 region 起点开始、步长 4，只比较一个 `std::uint32_t` 是否等于目标值。
- 直接把 `/proc/self/maps` 快照中的地址当普通指针 `memcpy`；读到 `limit` 个后立即停止，不报告后面是否还有匹配。
- 返回 `bool`；没找到时会设置错误文本并返回 `false`。

高层的 `findUniqueU32` / `findUniqueU32AtOffsets` 在 [ggtool.h](../app/src/main/assets/cpp_sdk/ggtool.h)：

- 只接受 `U32` 和一个固定的目标值；可带若干“相对位置 = 期望 Dword”的条件。
- 只返回最终唯一候选的 `Address<u32>`；零命中、多命中、截断均是错误。
- 初始扫描达到 `limit` 就报 `Truncated`，即使恰好只有 `limit` 个候选且已经扫完。
- 邻值读取失败会让整次搜索失败，而不是仅淘汰该候选。
- 参数约束校验发生在初始全量扫描之后。

工作台旧值搜索配方在 `CppValueSearchRecipe.java`（Round 6 已删除）：

- 只生成 Dword（无符号 32 位）的固定搜索值，硬编码只搜可读写映射。
- 只允许单次或控件事件触发，禁止周期执行。
- 要求初筛唯一或经邻值过滤后唯一，才生成一次 `patch`；多候选只报错。

这组实现的优点是写入门槛低、不会把未确认的候选当成唯一目标；缺点是能表达的问题非常窄。现有文档也明确说它不提供未知值、通用模式搜索等能力，见 [C++ 脚本 SDK 手册](cpp-scripting-tutorial.md)。

### 2.2 对 GG 101.1 的借鉴

本机 `C:\临时` 中保留了对 GG 101.1 的静态逆向资料。以下是可确认的 API 表面和交互语义，不依赖其未掌握的原生实现细节。

| GG 的机制 | 逆向可见的事实 | 对 GGTool 的启发 |
| --- | --- | --- |
| 多类型数字 | `TYPE_BYTE/WORD/DWORD/XOR/FLOAT/QWORD/DOUBLE`；`TYPE_AUTO` 是整数枚举别名 | 数据类型必须是一等模型，不能用 `bool` 包装单一类型 |
| 条件搜索 | `searchNumber` 有类型、加密、符号、`memoryFrom/memoryTo`、`limit` 参数 | 已知值不只有相等，还应支持范围、顺序和明确的内存范围 |
| 连续改善 | `refineNumber` 与 `searchNumber` 共用同一路径；`searchFuzzy` 相对已有值判断未变、改变、变大、变小 | 搜索是有状态的连续过程，首次筛选和后续筛选应共享扫描/比较逻辑 |
| 未知值搜索 | `startFuzzy` 建基线，`searchFuzzy` 按变化量或变化范围筛选 | 需要每个候选的基线和独立的结果生命周期，不能只返回地址数组 |
| 范围分类 | Java heap、C heap/alloc/data/BSS、匿名、栈、ashmem、video、代码段等位掩码；还可列具体映射 | 范围是用户明确选择的搜索空间，不仅是“一个库” |
| 结果不只是地址 | `getResults` 支持分页以及地址、值、类型、小数部分、指针类型过滤 | 搜索得到的结果集可以非破坏性地查看、分页和再查询 |
| 扩展搜索方式 | 还有地址掩码、组搜索/通配、文本/AoB、指针搜索 | 统一值匹配内核后，这些是同层或上层能力；但应按需求逐项加入 |

可核对的位置：

- GG 类型、符号和区域常量：`C:\临时\gg101_jadx\sources\android\ext\Script.java` 第 344–374 行。
- `searchNumber`、`refineNumber`、`startFuzzy`、`searchFuzzy`：同文件第 2346–2515 行。
- `getResults`、`clearResults`、`loadResults`：同文件第 2703–3103 行。
- `getRangesList`：同文件第 4297–4348 行。
- 内置说明：`C:\临时\gg101_decoded\res\values\strings.xml` 中 `help_exact_search`、`help_range_search`、`help_fuzzy_search`、`help_group_search`、`help_search_filter` 等。

只借鉴语义与分层，不复制实现。尤其不沿用 GG 的全局“当前结果集”：它的 `getResults` 会改变脚本状态，随后 `editAll` 才被允许操作；这种耦合在本 SDK 中会重新引入旧 `MemoryTools.h` 的所有权与并发问题。

### 2.3 旧 MemoryTools.h 的教训

`C:\临时\memorytool-probe\AUDIT.md` 记录了旧 `MemoryTools.h` 的真实问题，这个方案必须显式避开：

- **不要复制粘贴类型分支。** 旧 FLOAT/BYTE 搜索跳过最后一个映射，BYTE 实际按 32 位比较。应只有一个分块扫描器，类型只决定解码和比较策略。
- **不要裸生命周期。** 旧结果链表有空悬、漏释放、重复清空；新设计使用会话对象和 RAII，清空和析构都只有一个释放路径。
- **不要把读取失败当值不匹配或成功。** 旧 `pread` 未检查返回值和初始化缓冲区；新设计要返回明确的覆盖范围、读取错误和停止原因。
- **不要用有符号机器整数承载所有数值。** 旧接口用 `atoi`/`int` 导致高半区 Dword 和文本解析不可靠；新设计在类型层固定宽度和有/无符号。
- **不要用全局链表、全局计数和隐式“当前结果”。** 新会话各自持有结果，默认单线程使用；取消标志是唯一明确的跨线程输入。

## 3. 目标、非目标与约束

### 3.1 目标

| 编号 | 目标 |
| --- | --- |
| G1 | 可对字节、16/32/64 位有符号/无符号整数、32/64 位浮点做搜索，语义有文档和测试。 |
| G2 | 已知值支持相等、不等、顺序、范围和区间外，对齐可显式指定。 |
| G3 | 可选择模块映射、进程内可识别的区域类别、显式地址区间，并可排除指定范围。 |
| G4 | 得到有类型的候选集，可计数、分页、按条件查看和连续筛选，任何搜索都不隐式写内存。 |
| G5 | 未知值搜索支持先取基线，再按未变、改变、变大、变小和变化量范围筛选。 |
| G6 | 支持组/模式匹配和带掩码的字节模式，为后续文本/AoB 搜索提供同一内核。 |
| G7 | 大范围扫描有资源上限、超时、取消和覆盖率报告，不因单个坏页或候选弄崩溃或丢整批结果。 |
| G8 | 工作台生成的代码与手写模块使用同一语义，旧 `findUniqueU32*` 源码继续可编译运行。 |
| G9 | 任何候选集都明确标记 `Complete` 或 `Partial`。只有完整覆盖的会话才可在默认策略下推断全范围唯一。 |
| G10 | 需要跨入口操作时，由宿主显式管理 `SearchHandle` 的生命周期、取消、TTL 和内存预算。 |

### 3.2 非目标

- 不搜索其他应用的进程。C++ 模块运行在目标进程内，搜索范围是自身可见映射。跨进程需要 root、ptrace、注入或其他边界，不属于本 SDK。
- 不绕过 SELinux，不打开或改写不可读页，不修改页保护来“能读就行”。搜索只读，写内存仍由明确的写入 API 完成。
- 不提供自动偏移推导、指针链求解、未知目标自动识别、反作弊绕过或冻结器。
- 不猜测加密算法、XOR 距离或结构体布局。XOR、地址掩码、指针扫描可以另做独立设计。
- M1 不支持一个 session 内的多类型混合扫描。UI 的多类型选择要么拆成多个 session，要么等后续定义明确的 `ValueTypeSet`。
- M1 不提供跨悬浮窗事件的持久化搜索句柄。该能力在宿主会话里程碑完成后开放。
- 不追求逐函数复刻 GG 的字符串语法。C++ API 使用显式类型和结构，解析人类文本只属于 UI 层。
- 第一版不提供跨模块调用仍常驻的全局搜索服务。会话先由调用者拥有，宿主管理句柄另有明确的归属和清理规则。

### 3.3 术语

- **Region / 映射**。内核 `/proc/self/maps` 中一条 `start-end permissions ... pathname`。
- **SearchSpace / 搜索空间**。已排序、去重、应用包含/排除规则后的区域快照。
- **Predicate / 条件**。对某个地址上按 `ValueType` 解码的值做判断的规则。
- **Session / 会话**。一次搜索及其候选集、最近观测值和统计，显式创建、显式释放。
- **SearchHandle / 宿主句柄**。宿主为跨事件或异步任务保存的受管理会话引用，不等于全局结果集。
- **Generation / 代**。每轮 `begin` 或 `refine` 产生的新候选集版本。
- **Hit / 命中**。地址、值类型、扫描时值、所属区域和会话内序号。
- **Completeness / 覆盖完整性**。`Complete` 表示选定搜索空间已按预算完成扫描，`Partial` 表示受命中上限、字节预算、截止时间、取消或读取失败影响，不能推断未扫描部分没有命中。
- **Refine / 改善搜索**。只在上一代候选中重读、判断并保留，不重新全盘扫描。
- **Fuzzy / 未知值搜索**。没有已知目标值，以首次观测为基线，只比较变化关系。

## 4. 总体架构

```text
┌─────────────────────────────────────────────────────────────┐
│ 工作台表单 / 生成配方 / 手写 C++ 模块                     │
│ SearchSpec（单类型、条件、范围、对齐、限额）               │
└───────────────────────────┬─────────────────────────────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│ SearchSession                                               │
│ begin → refine → page/view → snapshot → clear              │
│ 候选 Hit + 最近观测值 + generation + completeness           │
└───────────────────────────┬─────────────────────────────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│ SearchCore（纯 C++17，不依赖 Android UI）                    │
│ MapSnapshot → region planner → block reader → matcher       │
│ predicate evaluation / budget / cancellation / result store │
└───────────────────────────┬─────────────────────────────────┘
                            │
          ┌─────────────────┴────────────────┐
          ▼                                  ▼
┌──────────────────────┐         ┌───────────────────────────┐
│ Android 适配层       │         │ 宿主测试适配层             │
│ /proc/self/maps      │         │ 合成映射、合成字节、       │
│ 安全块读取器         │         │ 故障注入                   │
└──────────────────────┘         └───────────────────────────┘

交互式调用：
工作台 → HostSearchManager → SearchHandle/worker → SearchSession

搜索会话（纯读） ──── 显式写入计划 ────▶ 现有 patch / writeVerified
```

设计约束：

- 搜索核心只依赖“列映射”和“按块读字节”两个接口，因此主机可以用合成内存做确定性测试。真实 Android 适配器才访问 `/proc` 和原生内存。
- 算法层不读悬浮窗、不依赖 UI、不自动写。UI 负责构造规格、展示结果和决定是否生成或执行写入。
- 一个 `Session` 由调用者拥有，SDK 不保存“最后一组结果”。没有全局 `Res/ResCount`。
- `HostSearchManager` 是后续宿主能力。它可以保存句柄，但必须有模块归属、TTL、数量上限、内存预算和重注入清理逻辑。
- 一个 session 在 M1 中只绑定一种 `ValueType`。多类型搜索需要多个 session，避免不同位宽在同一地址上的结果身份混淆。
- 对现有代码先做兼容包装，不要求用户重写已保存配方。新能力走独立搜索 API 和新配方格式。

## 5. 值类型与匹配语义

### 5.1 类型

建议的公开枚举：

```cpp
namespace ggtool::search {

enum class ValueType : std::uint8_t {
    I8, U8, I16, U16, I32, U32, I64, U64, F32, F64
};

} // namespace ggtool::search
```

| 类型 | 字节数 | 默认对齐 | 数值语义 |
| --- | ---: | ---: | --- |
| I8 / U8 | 1 | 1 | 有符号 / 无符号 8 位整数 |
| I16 / U16 | 2 | 2 | 有符号 / 无符号 16 位整数 |
| I32 / U32 | 4 | 4 | 有符号 / 无符号 32 位整数 |
| I64 / U64 | 8 | 8 | 有符号 / 无符号 64 位整数 |
| F32 / F64 | 4 / 8 | 4 / 8 | IEEE-754 binary32 / binary64 |

规则：

- 当前目标只有 AArch64 小端。字节序按小端解码。将来支持其他 ABI 时必须进入类型/环境校验，不能静默假设。
- 默认自然对齐指**绝对地址**是类型宽度的整数倍。`Alignment::Byte` 从每个字节起点尝试，`Alignment::Stride(n)` 供确知结构跨度的用户使用。对齐是查询的一部分，显示在预览和统计中。
- 整数比较按声明的类型进行。I 类型的顺序比较是有符号，U 类型是无符号。精确相等比较该宽度的原始位模式，符号性不影响相等与否。
- 浮点 `Eq/Ne` 使用 IEEE 数值语义。NaN 不等于任何值，`+0.0 == -0.0`，顺序条件对 NaN 为假。若必须区分 NaN 位型或正负零，使用字节模式或显式 `BitEqual` 条件。
- 近似浮点比较必须显式给容差。容差使用绝对值还是相对值、NaN/Inf 如何计入必须在构造查询时校验并显示。
- `Auto` 不是运行时 `ValueType`，而是 UI/查询层依次尝试若干类型的便捷选项。M1 不在同一个 session 中混合保存多类型命中。需要 Auto 时由宿主创建多个独立 session，并单独记录每个 session 的类型和覆盖状态。

### 5.2 已知值条件

第一层谓词建议覆盖：

- `Eq`：按类型解码后等于给定值。
- `Ne`、`Lt`、`Le`、`Gt`、`Ge`：顺序比较。
- `InRange`：闭区间 `[low, high]`；`OutOfRange`：区间外。上下界都必须与目标类型相同，不能拿浮点边界比整数或反向转换。
- 后续可加数值绝对/相对容差条件，但不得偷偷改变 `Eq` 的含义。
- 对字节模式使用独立的 `BytePattern`，里面有 `bytes` 和等长的 `mask`；`mask` 为 1 的位必须相同，为 0 的位是通配。文本搜索属于模式层的编码便利，不进入数值比较器。

人类输入格式由作者层处理：UI 可以接受十进制、`0x` 十六进制、八进制位模式、浮点文本等，但必须先解析成上面固定宽度的值。C++ API 接收类型化值，不接收字符串。负数、超出 `INT_MAX` 的 Dword、`0xFFFFFFFFFFFFFFFF`、NaN 和高精度浮点都必须有独立解析测试。

### 5.3 改善条件与未知值条件

会话保存上一代每个命中在该地址上观测到的值。`refine` 支持同一个 `KnownCondition`，也支持相对上一代的 `ChangeCondition`：

| 条件 | 定义 |
| --- | --- |
| `Unchanged` | 当前值按该类型的 `Eq` 与上一代相等 |
| `Changed` | 与上一代不等，浮点 NaN 的“不等”语义单独规定并测试 |
| `Increased` / `Decreased` | 按 I/U 类型的声明顺序或浮点正常顺序比较新旧值 |
| `DeltaInRange` / `DeltaOutsideRange` | 新值与旧值的数值差落在指定闭区间或区间外 |
| `Equal to / not equal to / above / below literal` | 当前值直接与调用者给出的常量比较，不依赖旧值 |

未知值搜索不需要第二套扫描器。`beginUnknown(type, space, limits)` 以所有对齐位置都可成为候选开始，记录每个候选的首个值，随后调用 `refine(ChangeCondition)`。

未知值首轮通常会覆盖大量地址。它必须受候选上限、读取字节预算和截止时间约束。若首轮没有完成整个搜索空间，会话标记为 `Partial`，后续 refine 只能被当作“部分候选上的筛选”，默认不能生成唯一写入。要获得完整未知值基线，需要缩小搜索空间、提高预算，或使用后续的分区/续扫能力。

边界语义必须写死并测试：

- “变大/变小”对回绕（如 U32 从 `0xFFFFFFFF` 到 0）按声明的整数类型比较，不把回绕误报为巨幅增长。若需要模差，提供单独条件并明确宽度。
- 增量计算不得溢出。用足够宽的中间整数或明确的有符号/无符号规则计算后再与边界比较。F32/F64 的增量必须考虑精度和 NaN/Inf。
- 默认与**上一代接受的值**比较。若需始终与第一代比较，快照显式保留初始值，不把两种基线混称“旧值”。
- 没有基线、类型不相容或会话覆盖不完整时，Change 条件必须返回明确错误或要求显式允许部分会话，不能静默改变语义。

### 5.4 组条件与字节模式

当前邻值条件只是“相对目标地址的 Dword 等值校验”。把它泛化为独立的模式：

```cpp
struct PatternToken {
    std::uint32_t byteOffset; // 相对组起始地址，按升序且不重叠
    ValueType type;
    Compare compare;
    Value first;
    std::optional<Value> second;
};

struct Pattern {
    std::uint32_t spanBytes; // 1..65536，必须覆盖所有 token
    std::vector<PatternToken> tokens;
};
```

- token 自带类型与条件；组并不要求所有元素同类型。
- 未写 token 的位置即通配。等价的连续条件可直接计算字节偏移：`{0,U32,Eq,1121}, {4,U32,Eq,555}, {8,U32,Eq,79}`。
- 命中地址默认是组起始地址（第一个 token），也可根据 UI 需要换算回用户选择的字段；结果始终记录组起始地址和组布局版本，避免混淆。
- token 数、`spanBytes`、重叠、字节偏移溢出、最终跨度超出原始搜索空间都必须在扫描前验证。
- 组搜索需要一个扫描阶段同时匹配所有 token；不得为每个 token 分别构建大候选集后做昂贵笛卡尔过滤。
- AOB/HEX 文本最终编译为 `BytePattern`；UTF-8、UTF-16LE 只负责把文本转成字节序列。通配符和掩码必须只写一次解析器，C++ SDK 不解析 UI 文本。

指针扫描、地址掩码搜索、XOR 加密值可以复用块读取和候选会话，但它们的误报率、性能规则和写入门槛不同，独立成后续工具，不把它们塞进 `ValueType`。

## 6. 搜索空间与映射

### 6.1 Region 模型

每个 region 至少保存：

```cpp
struct Region {
    std::uintptr_t start, end; // [start, end)
    std::uintptr_t fileOffset;
    std::string permissions;   // r/w/x/p/s 原样保留
    std::string path;           // 空表示匿名映射
    std::uint64_t inode;
    RegionKind kind;
    std::uint32_t id;           // 本次快照内稳定序号
};
```

分类只根据内核实际给出的 maps 字段和本地可用信息。路径、权限、文件 offset、`/dev/zero`、`/dev/ashmem`、启动栈区间等可以支撑一部分分类。不能凭可写就断言“这是 C heap”。结果中必须同时保留原始权限和路径。

M1 只开放证据较充分的分类：

- `ModuleImage`
- `Anonymous`
- `Stack`
- `Ashmem`
- `Readable`
- `Writable`
- `Executable`
- `Other`

`CHeap`、`CAlloc`、`CData`、`CBss`、`JavaHeap` 可以作为后续启发式标签。若没有可靠证据，显示为 `Estimated` 或 `Other`，不能把启发式名称当成精确区域保证。

第一版 `RegionKind` 的过滤只影响搜索空间选择，命中结果仍保留原始 permissions、path、fileOffset 和 regionId。

### 6.2 如何指定

公开构造器不必最终叫这些名字，但能力必须等价：

- `SearchSpace::module(library)`：从现有 `Library` 的已加载映射开始。默认仍取可读且可写的库内区段，作为安全默认。可以接受 `ggtool::script::Library` 的只读适配器，但 SearchCore 不直接依赖 script 命名空间。
- `SearchSpace::module(library).includeReadOnly()`：明确加入该库可读的只读/代码映射。
- `SearchSpace::process(regionMask)`：目标进程内按类别选择，例如匿名+栈；M1 只使用可证明的分类，启发式堆分类在后续开放。仍受进程自身权限约束。
- `SearchSpace::addresses({{begin,end}, ...})`：显式区间，供固定地址/自有缓冲区/测试用。
- `SearchSpace::exclude(...)`：从最终集合去掉指定 region、类别或子区间；排除优先于包含。

规则：

1. 解析后按地址排序，按 `[start,end)` 取交集并合并重叠；不同权限的相邻 mapping 可以共享页缓存但仍是不同 region，因为其可用性和身份不同。
2. 同名模块被加载两次时保留两个实例。当前 `findModule` 按 basename 汇总会合并它们；新搜索可以选择精确路径/实例，若按短名匹配不唯一则返回 `AmbiguousModule`，不扩大成一个混合范围。
3. 扩大范围必须是显式的。生成配方默认仍选指定的模块可读写段；只有用户在高级选项里选择“全进程/只读/匿名/堆/栈”等才扩大。
4. UI 在选择后显示 region 数量、总字节数和权限分布；空空间、包含不可读权限的区间、重叠或全被排除均属参数错误，错误发生在扫描前。
5. 每次 `begin` 只取一次 maps 快照；`refine` 时重新取 maps 校验每个候选仍属于同一有效 region。路径/offset/权限发生替换时按候选失效处理并计数，不能继续把新映射当旧对象。内核地址可以在释放后重用，因此任何“同一地址”都不能单独保证仍是同一对象；最终写入仍按旧值校验。

范围计算全部使用 `[start,end)`，位于 `end - sizeof(T)` 之后的窗口不读；相邻 mapping 之间无重叠时不能把跨映射间隙当成连续可读。跨越合法相邻映射的组搜索默认拒绝；如果确实要允许，必须是显式选项并在读取时逐段校验，不能先读成一块缓冲区再判断。

## 7. SearchSession、命中与状态

### 7.1 生命周期

`SearchSession` 是只由调用者持有的 move-only 对象或带句柄的值类型。实现可以隐藏 vector，但不能有进度或结果全局单例。

```text
              begin(SearchSpec)
                    │
                    ▼
 generation 1 ─── page/view（只读访问，不改变候选）
                    │
                    ├── refine(KnownCondition / ChangeCondition)
                    │           │
                    │           ▼
                    │     generation 2 ...
                    │
                    ├── snapshot() 取只读视图
                    └── clear() / 析构 → 失效并释放
```

- `begin` 是唯一会做全范围扫描的操作。初次按初始条件筛选，未知值首次是宽搜并保存基线。
- `refine` 不改原区域扫描结果，只遍历当前候选，读当前值，按条件过滤。每成功一轮 `generation++`。
- `page`/`view` 只读某一代。持有旧快照时发生 `refine`，旧快照仍可读旧数据但必须带自己的 generation，不能引用被修改的 vector 元素。
- `clear` 后会话为空且不可再 refine，再次 begin 是新会话。拷贝被禁止或为独立深拷贝，移动只转移所有权，析构不抛异常。
- M1 的 session 默认单线程使用。跨事件和异步调用由宿主 `SearchHandle` 管理，不能在头文件里使用隐藏的 `static vector` 代替。

### 7.2 Hit 记录

每个 `Hit` 至少包含：

| 字段 | 说明 |
| --- | --- |
| `address` | `std::uintptr_t`，进程内虚拟地址 |
| `type` | 该命中的具体 `ValueType` |
| `value` | 本代读取时按类型保存的值/位模式 |
| `previousValue` | refine 前一代的观测值，首代为空；用于变化筛选展示 |
| `regionId`、`regionKind` | 本轮 maps 快照里的来源，便于展示和失效判断 |
| `serial` | 会话内稳定序号，只用于选择/可访问性，不是地址身份 |

如果未来加入模式，hit 还可以带整体模式匹配信息，但默认不得把整块捕获字节复制进每个结果；只保存判定所需值或明确请求的额外数据。

### 7.3 结果状态，不再使用一个 `bool`

建议返回一个 `SearchSummary`，字段语义至少包括：

| 字段 | 含义 |
| --- | --- |
| `currentCount` | 当前保留候选数 |
| `stopReason` | `Complete`、`HitLimit`、`ByteLimit`、`Deadline`、`Cancelled`、`ReadError` |
| `completeness` | `Complete` 或 `Partial` |
| `moreMatches` | `No`、`Yes`、`Unknown`。预算中止时通常是 `Unknown` |
| `regionsSelected/Scanned/Skipped`、`bytesRead` | 可解释的性能和覆盖 |
| `readErrors`、`removedUnreadable`、`removedMismatch` | 失败和淘汰原因计数 |
| `elapsed`、`generation` | 统计与版本 |

必须满足的规则：

- 没有匹配不是错误。正常扫完时返回成功结果和计数 0。
- 恰好达到上限不是截断。扫描器要继续探测第 N+1 个。确实看到第 N+1 个才置 `moreMatches=Yes` 并使用 `HitLimit`。如果扫描完整结束且没有第 N+1 个，结果是 `Complete`。
- `ByteLimit`、`Deadline`、`Cancelled`、`ReadError` 是带部分结果的停止状态。此时 `completeness=Partial`，`moreMatches` 不能伪装成 `No`。
- 如果若干 region 失败但另一些成功，结果带 `completeness=Partial` 和计数。不能让一个不可读页令整次搜索崩溃，也不能静默把部分结果当完整结果。
- `refine` 默认拒绝 `Partial` 会话，避免从前 N 个地址中得到“全范围唯一”的错误结论。若后续提供显式 `allowPartial`，结果和 UI 必须持续显示部分状态，自动写入仍然拒绝。
- `findUniqueU32*` 兼容包装只有在初扫和改善筛选均完整时才允许返回唯一目标。旧接口的 `Truncated` 继续保留，内部由新状态映射得到。
- `InvalidQuery`、`InvalidScope`、`AmbiguousModule`、`AllRegionsFailed`、`OutOfMemory` 等才是 `ResultValue` 的错误。零命中和可解释的部分停止状态属于成功结果。

## 8. SDK 公共接口草案

下面是公开层形状。名称和细节仍需在 M1 之前冻结，代码不保证可以直接编译。M1 先保持一个 session 对应一种 `ValueType`，不把多类型、模式和宿主句柄混进最小接口。

```cpp
namespace ggtool::search {

inline constexpr int kSearchApiVersion = 1;

enum class ValueType : std::uint8_t { I8, U8, I16, U16, I32, U32, I64, U64, F32, F64 };
enum class Compare { Eq, Ne, Lt, Le, Gt, Ge, InRange, OutOfRange };
enum class ChangeKind { Unchanged, Changed, Increased, Decreased,
                        DeltaInRange, DeltaOutsideRange };
enum class Alignment { Natural, Byte, Stride };
enum class StopReason { Complete, HitLimit, ByteLimit, Deadline, Cancelled, ReadError };
enum class Completeness { Complete, Partial };
enum class MoreMatches { No, Yes, Unknown };

using Value = std::variant<std::int8_t, std::uint8_t, std::int16_t, std::uint16_t,
                           std::int32_t, std::uint32_t, std::int64_t, std::uint64_t,
                           float, double>;

struct Condition {
    Compare compare;
    Value first;
    std::optional<Value> second;
};

struct ChangeCondition {
    ChangeKind kind;
    std::optional<Value> first;
    std::optional<Value> second;
};

struct Limits {
    std::size_t maxHits = 4096;
    std::uint64_t maxBytes = 0;              // 0 表示使用宿主默认上限
    std::chrono::milliseconds deadline{0};   // 0 表示使用宿主默认截止时间
};

struct SearchSpec {
    ValueType type = ValueType::U32;
    Condition condition;
    Alignment alignment = Alignment::Natural;
    std::uint32_t stride = 1;                // 仅 Alignment::Stride 使用
    Limits limits;
};

enum class RefinePolicy { CompleteOnly, AllowPartialReadOnly };

struct SearchSummary {
    StopReason stopReason;
    Completeness completeness;
    MoreMatches moreMatches;
    std::size_t currentCount;
    std::size_t regionsSelected, regionsScanned, regionsSkipped;
    std::uint64_t bytesRead;
    std::size_t readErrors, removedUnreadable, removedMismatch;
    std::uint64_t elapsedMicros;
    std::uint32_t generation;
};

struct Hit {
    std::uintptr_t address;
    ValueType type;
    Value value;
    std::uint32_t regionId;
    std::uint64_t serial;
};

class Session {
public:
    static ResultValue<Session> begin(SearchSpace space, const SearchSpec& spec);
    static ResultValue<Session> beginUnknown(SearchSpace space, ValueType type,
                                              Alignment alignment, const Limits& limits);

    ResultValue<SearchSummary> refine(const Condition& condition,
                                      RefinePolicy policy = RefinePolicy::CompleteOnly);
    ResultValue<SearchSummary> refine(const ChangeCondition& condition,
                                      RefinePolicy policy = RefinePolicy::CompleteOnly);

    ResultValue<Page> page(std::size_t offset, std::size_t count) const;
    ResultValue<Page> view(const ViewFilter& filter, std::size_t offset,
                           std::size_t count) const;
    ResultValue<Snapshot> snapshot() const;
    SearchSummary summary() const;
    void clear() noexcept;
};

} // namespace ggtool::search
```

说明：

- `Value` 采用固定宽度 variant，避免公开 API 用 `double` 承载 U64 导致精度丢失。构造 `Condition` 时必须检查 `ValueType` 与 variant 成员相容。
- `SearchSpec` 的 `maxHits`、`maxBytes` 和 deadline 必须有强制上限与默认值。默认值应在 M1 基准后确定，不能出现用户没见过的大值把进程拖入 OOM。
- `refine` 默认只接受 `Completeness::Complete` 的会话。`AllowPartialReadOnly` 只允许继续观察或显示，不允许自动生成写入。
- `Page`、`Snapshot` 和 `ViewFilter` 的定义要带 generation。过期游标由调用者按 generation 判断，API 也可以返回显式 `StaleGeneration`。
- `SearchSpace`、`MapSource`、`BlockReader` 的测试接口优先保留在内部层。公共层只暴露稳定的搜索空间构造方式，避免把 Android 适配细节锁死。
- 组搜索后续使用 `Pattern` 构造 `Session::beginPattern(...)`，不改变 session 的 page/refine 结构。

## 9. 扫描内核设计

### 9.1 初扫步骤

1. **先验证输入**。类型、值宽度、比较两端的类型、上下界顺序、对齐/步长、maxHits 非零、区间合法、预算合法。无效输入不触碰内存，也不为大范围结果分配空间。
2. **先验证 Reader 能力**。确认当前 Android 环境存在经过探针验证的安全块读取器。能力不足时返回明确错误或限制搜索空间，不回退到大范围裸指针解引用。
3. 取得一次 maps 快照，选定并排序 regions，计算 `workBytes`。若空或权限全不符合，直接返回范围错误。
4. 为候选预分配至多 `maxHits + 1` 个槽。`+1` 只用于探测 `moreMatches=Yes`，不向调用者返回第 N+1 个。
5. 对每个 region：
   - 从起点到 `end` 计算合法窗口，只读权限 `r`。不可由调用者通过搜索去改权限。
   - 按约 64 KiB 或页大小整数倍分块读取。末尾与下一块之间重叠 `max(sizeof(T), pattern span)-1` 字节，保证跨块候选不被漏掉。
   - 在缓冲区内按类型和对齐枚举窗口，用平台无关的字节解码或 `memcpy` 到类型对象比较，禁止对任意地址做未对齐的强制指针转换。
   - 每读一块更新字节数、耗时，检查候选上限、字节预算、deadline 和取消标志。
6. 读完所有选定 regions 后，结果为 `Completeness::Complete`。遇到命中上限、字节预算、截止时间、取消或影响覆盖的读取失败时，结果为 `Partial`。
7. 所有 region 完成后统一按地址和类型排序/去重。部分结果也要保留已知统计，但 `moreMatches` 在无法证明时必须是 `Unknown`。

### 9.2 改善搜索步骤

1. 默认要求上一代 `Completeness::Complete`。部分会话只有在调用者明确选择 `AllowPartialReadOnly` 时才能 refine。
2. 验证 `ChangeCondition` 是否适用于现存候选的类型。
3. 重新取得 maps 快照。为每个候选检查地址仍在选定的可读映射、权限未降低、路径/offset 身份相容。不再有效的直接淘汰并计入 `removedUnreadable` 或 `removedMismatch`。
4. 读取当前值。失败或类型对齐不再成立按淘汰处理。未知值只统计变化关系。
5. 只保留命中新条件的候选，更新 `value` 为本次观测值，`generation++`。旧值在比较期间只读使用，决策完成后再替换。
6. 如果输入会话已经是 `Partial`，refine 的结果继续标记为 `Partial`。这种结果只用于观察和继续缩小当前已覆盖的候选，不能生成“全范围唯一”结论。单个候选在两轮之间失效不等于 refine 不完整，只要本轮已经尝试处理上一代的全部候选，并把失效数量记入统计。
7. 若所有候选都因系统级错误无法读取，返回 `AllRegionsFailed` 或 `SearchIoFailed`。若只是各自地址失效，则成功得到一个空集合。

目标进程并发写值可能导致读取时队列变化，这是正常候选淘汰。任何写入仍要再次核对旧值。搜索无法提供跨线程原子快照，不能宣称命中时值必然保持。

### 9.3 读取安全

当前“maps 说可读 → 直接解引用”有 TOCTOU。另一个线程 `munmap` 或重映射可能令进程崩溃。搜索是自动扫描大范围，必须使用能把这类情况转成错误状态的读取器。

- **优先候选**。自己进程的 `/proc/self/mem` 以只读 fd 打开，按块 `pread64`。对有效映射返回字节，对已失效地址返回错误而不是 SIGSEGV。读写 fd 权限分离，扫描路径不复用写入 fd。
- **备选候选**。`process_vm_readv(getpid(), ...)` 或逐页 `pread`/`mincore` 组合。是否受目标 Android 版本、SELinux、厂商内核或 seccomp 限制，必须通过设备探针确认。
- **能力探针是 M1 前置条件**。在 Android 10、Android 11 和当前主要测试设备上确认安全 reader 对模块可读段、匿名映射、只读映射、短读和映射失效的行为。没有通过探针时，新引擎不能开放对应搜索范围。
- reader 一次读整块并返回实际字节数和错误码。部分成功按页或子块标记，不用“全块 memset 成 0 再比较”。
- 把 mmap 变化造成的错误与真正的 I/O 失败区分。旧映射消失时可以淘汰候选，无法取得 maps 或 reader 系统性失败时才报告全局错误。
- 即便 reader 安全，写前仍要读回并验证旧值。地址重用无法从 maps 完全排除 ABA。

## 10. 写入边界

搜索会话的唯一副作用是内存占用；`begin`、`refine`、`page`、`view` 不写目标进程。写入时从不可变快照明确选择：

1. 单个选中 hit：转成现有 `Address<T>` 或新 typed write，保留 expected-old 检查与写后读回。
2. 批量写入：调用者显式构造 write plan，每个条目是 `(address, type, expectedCurrent, next)`；逐条检查，不进行“把所有候选直接改成同值”的隐式 `editAll`。
3. 批量结果报告每项成功/失败/旧值变化/读回不符，明确部分成功可能存在；不承诺事务或自动回滚。
4. 简易配方的保护策略不降低：默认只有确认唯一才自动生成写入；多候选只能展示、继续筛选或由用户显式选择，不因新增结果列表就放开批量写。
5. 周期写入的幂等、旧值不符拒绝及读回逻辑沿用已有 `patch`/`writeVerified`，不要让搜索层自己复制一套写内存实现。

这样搜索的读路径可以独立测试和取消，写失败也不会污染或释放候选状态。

## 11. 工作台、作者体验与运行时

### 11.1 分阶段开放的用户界面

当前“值搜索”页面只显示 Dword 和固定搜索值。建议按里程碑拆成清楚的分区：

| 分区 | M1 开放内容 | 后续内容 |
| --- | --- | --- |
| 搜索对象 | 指定库、可读/可写映射、显示 region 数量和总字节数 | 匿名、栈、ashmem、显式地址区间和排除规则 |
| 数据类型 | 每次一个 I/U8、I/U16、I/U32、I/U64、F32 或 F64 | Auto 作为多个独立 session 的便利入口 |
| 初始条件 | 精确值、顺序关系、闭区间、区间外 | 近似浮点、组条件和字节模式 |
| 结果控制 | 候选上限、最大读取字节、截止时间、完整/部分状态 | 分区、续扫和更细的分页过滤 |
| 筛选步骤 | 同一次 run 内的已知值 refine | 跨事件 refine、未知值基线和变化筛选 |
| 最终动作 | 仅完整且明确选择的候选可以生成写入计划 | 批量计划、宿主异步任务和交互式结果页 |

预览必须显示将要执行的确切类型、比较符、边界、对齐、搜索空间大小和预算。部分结果要在 UI 中持续标记，不能只显示候选数量。

### 11.2 生成配方

- 新配方使用独立搜索 API 的结构化 `SearchSpec`，不再生成一堆硬编码的 `kNeighbors` 字符串或无限长大的模板。
- 原 Dword 唯一搜索继续作为“按已知值定位并安全修改”的快捷预设。默认只扫指定模块的可读写段、自然对齐、完整扫描后才允许唯一写入。
- 生成代码必须检查 `completeness`、`moreMatches` 和候选数量。只要覆盖不完整，配方可以展示结果或返回诊断，不能直接调用写入。
- 支持周期触发时区分搜索和写入。固定值周期写入已经改变后，重复搜索可能零命中。周期性重新定位需要显式设计并带预算，不能悄悄改变原配方语义。
- 生成代码保持可读。复杂状态机和交互会话不塞进普通短配方，跨事件操作交给宿主 `SearchHandle`。

### 11.3 交互式搜索与宿主职责

“输入当前值搜索 → 回游戏改值 → 切回来按变化筛选”的多轮交互需要宿主保留会话引用。当前 `InjectionOverlay.java` 使用单一 scheduled executor，同步调用 `ModuleRuntime.invoke`，因此不能把会话对象只放在一次 `run` 的栈上。

交付顺序建议如下：

- **M1**。搜索核心和同步 API。一次 `run` 中可以完成 begin、已知条件 refine 和明确写入计划，适合生成配方和测试靶场。
- **M2**。宿主 `HostSearchManager` 和 `SearchHandle`。模块用显式 handle、generation 调用 begin/refine/page/cancel。句柄有归属模块、活动状态、TTL、最大数量和内存预算。
- **M3**。工作台跨事件 refine。大范围搜索移到专门 worker，不占唯一的模块调度线程。UI 只发起请求并轮询摘要，取消使用原子标志或等价机制。
- **M4**。未知值搜索。只有在 handle、进度、预算和部分结果语义已经稳定后开放，以避免首轮宽搜阻塞或产生误导性的唯一结果。

进程退出、重注入或模块卸载时清除全部句柄。活动句柄超时自动释放并报告。句柄不能把进程地址持久化到 next run 或磁盘。

## 12. 版本、打包与兼容

- 现有 `ggtool.h` 的脚本 API 继续是 v2。新增搜索能力使用独立的 `ggsearch.h` 和 `ggtool::search::kSearchApiVersion = 1`，不因为搜索 API 进入就改变旧脚本版本。
- 新搜索实现建议放在独立 `ggsearch.h`。由 `ggtool.h` 选择性导出便捷入口，但通用引擎不要揉进现有 monolithic 头文件。若头文件实现造成编译体积明显增长，再评估运行时库实现。
- SDK 升级器要同时管理 `ggsearch.h` 及其版本。生成源码出现 `#include "ggsearch.h"` 或 `ggtool::search::` 时，保存前要求搜索 API 版本满足，不覆盖用户手改的旧头文件。
- 旧 `findUniqueU32*` 保留名字、返回类型和错误码，内部逐步改为通用会话的兼容包装。修复“恰好 limit 被报 Truncated”和边界候选让整批失败等缺陷时要有单独回归。
- 旧函数只返回 `ResultValue<Address<u32>>`，无法承载完整统计，不往旧返回类型里硬塞字段。完整性、覆盖率和读取错误通过新 API 提供。
- API 文档、App 内教程、`api_manifest.json`、自动补全符号、生成模板和示例同步更新。未实现阶段只在设计稿标记，不进入对外“已支持”列表。

## 13. 非功能要求

### 13.1 正确性

- 所有多字节读取通过类型宽度解码，遵循小端和目标 ABI；缓冲区边界、地址加法、`[start,end)` 和整数范围不能有符号溢出 UB。
- 候选地址严格去重，顺序确定；同一输入、同一合成内存快照产生同一结果。
- 条件在开始前验证；扫描中途不改写候选类型；refine 只减不增，除非开始新会话。
- 对并发修改是“尽力读取、写前复验”，不是强一致快照；文档与错误信息不得承诺冻结值。

### 13.2 资源与实时性

- `maxHits` 默认由 API 明确设置，有硬上限。`maxBytes` 和 deadline 按块检查。预算耗尽返回可解释的部分结果，不抛内存异常把整个模块崩掉。
- 预计复杂度为被扫描字节数乘以允许的对齐/类型组合数。refine 是上一代候选数的线性操作，未知值第二轮不能重新全盘扫。
- 不一次 mmap 或复制整个进程。固定大小缓冲加重叠，候选存储量由 `maxHits` 上界估计并预留控制。
- `Partial` 会话不能被上层当作完整结果。未知值首轮默认需要更窄搜索空间和更严格预算，避免只保存地址排序靠前的一小段候选。
- 目标性能数字在 MI 8 Android 10 和 M2012K10C Android 11 上实测后确定。初版验收报告记录范围大小、类型、命中密度、耗时、字节/秒和峰值内存，不预先写“毫秒级”之类空泛指标。

### 13.3 安全与隐私

- 只读自身可访问映射；不调用 `mprotect` 来读，不尝试提权或绕过 SELinux。
- 选中只读区域只影响读取，不等于允许写入。搜索结果可能包含敏感运行数据，默认不写入 logcat、不随错误文本倾倒候选值/地址。
- 会话不持久化；快照仅进程内内存；应用/目标退出即释放。用于导出的只是用户显式选择的数据，并沿用已有明确操作。

### 13.4 可测试性

- 内核通过 `MapSource`、`BlockReader` 与 Android 隔离；`/proc` 解析器另有固定样例测试。
- 测试替身可以构造空洞、不同权限、相邻/重叠/重用地址、部分读失败和指定延迟；不把生产全局状态替换成测试用的静态钩子。
- 主机测试可配合 ASan/UBSan；Android 真机用自有进程/独立测试库验证权限、映射和读取器，不依赖其他应用。

## 14. 测试与验收矩阵

### 14.1 纯内核/主机测试

| 组 | 必须覆盖 |
| --- | --- |
| 类型 | 10 种类型，最小/最大有符号值、无符号高半区、U64 高低位、F32/F64 正常值/负数/±0/Inf/NaN/次正规数、不同对齐起点 |
| 条件 | Eq/Ne/各顺序、闭区间边界内/边界/外、上下界反序拒绝、浮点容差、类型不相容拒绝 |
| 映射 | 单区、多区相同值、最后映射、末 1–7 字节尾巴、块边界重叠、空区、零权限、只读排除/显式包含、重叠区间并集、排除子区间 |
| 读取 | 全成功、部分 region 错误、短读、某候选 unmap、全部区域失败、reader 能力不可用；验证不会读未映射地址、不把错误数据当 0 命中 |
| 限额 | 0/1/N 命中、恰好 maxHits、maxHits+1、maxBytes 截断、deadline/取消在块之间生效、候选内存预算 |
| 完整性 | `Complete`、`Partial`、`moreMatches=Yes/No/Unknown` 的组合语义，部分结果无法生成唯一写入 |
| 会话 | 多次 refine 单调缩小、旧 generation 视图自洽、Partial 默认拒绝 refine、clear 后不可用、析构/移动无泄漏、重复创建/销毁、多 session 互不影响 |
| 变化 | 未变/改变/变大/变小、回绕、负增量、范围边界、NaN、缺失候选、没有基线时拒绝 Change 条件 |
| 模式 | token 跨块、通配、不同宽度组合、重叠/越界/span 拒绝、掩码字节、组命中地址定义 |
| 兼容 | 旧 `findUniqueU32`/`AtOffsets` 的全量现有用例、错误码和消息回归、旧配方源码逐字不变或按版本明确迁移 |

### 14.2 真机验收

1. 先运行安全 reader 能力探针，记录 Android 版本、厂商、内核行为和允许的搜索范围。没有通过探针的范围不进入默认搜索选项。
2. 在自有测试进程中准备多个可识别 region（库数据段、匿名映射、相邻但不同权限映射），用独立探针写入边界值、浮点和 64 位值。搜索器与探针不共享写路径。
3. M1 至少验证模块范围内各类型的命中、计数、完整/部分状态和边界读取。
4. M2/M3 验证真实“多候选同值 → 按已知条件筛到唯一”的跨事件链路。只有完整覆盖的候选才允许进入自动写入测试。
5. M4 验证未知值基线、未变、改变、增减和变化量范围。首轮 Partial 时必须显示并阻止全范围唯一结论。
6. 对整进程、只读、匿名范围分别测，核对 region 清单、权限与计数。不可读页只进入 skipped 或错误统计，绝不当成 0。
7. 强制取消、极短 deadline、预算用尽和映射失效。模块进程不崩溃，悬浮窗其他模块仍可响应。长扫描不阻塞其他模块属于异步里程碑验收。
8. 所有拒绝、截断、部分覆盖都不写目标内存。独立 JNI 或探针 DUMP 验证基线和未选字段不变。批量写入成功、部分失败、旧值变化另走写测试。
9. 记录每种类型/范围的耗时、字节/秒、候选数、完整性、内存占用和测试机型号。未达到约定预算不能宣称完成。

### 14.3 文档验收

- SDK 手册写清每种类型的宽度、对齐、浮点/NaN/容差、回绕、上下界包含性。
- 新 API 有可编译示例和 API 清单；旧 API 标为兼容/窄用途，不把旧 `scanValue32` 说成完整搜索。
- 设计稿状态与已实现清单分开；真机、主机、未验证项分别说明。

## 15. 分阶段交付

| 阶段 | 内容 | 退出条件 |
| --- | --- | --- |
| **P0 现有路径加固** | 初扫多取一个元素判断截断，约束先校验，边界/邻值读失败按候选淘汰，补充旧 API 回归。并完成安全 reader 能力探针。 | 旧 API 调用方式不变，新增边界回归，已知设备上明确哪些 reader 能力可用。 |
| **M1 核心已知值搜索** | 独立 `ggsearch.h`、单类型 `ValueType`、已知值条件、对齐、模块 `SearchSpace`、安全分块 reader、`Session::begin/refine/page/view`、完整/部分状态和预算。 | 主机矩阵通过，至少 Android 10/11 自有靶场各类型命中/计数一致，无写操作，Partial 不会被当作完整。 |
| **M2 宿主会话管理** | `HostSearchManager`、`SearchHandle`、TTL、取消、模块归属、数量和内存上限。 | 重注入、卸载、进程退出和超时都能清理句柄，多个会话互不影响。 |
| **M3 连续筛选** | 已知条件 refine、generation、映射复核、失效计数、分页 API、跨悬浮窗事件的 worker 和轮询。 | 真机多候选筛到唯一，Partial 默认不能写，单个候选失效只淘汰并计数，系统级 reader 失败保留 Partial，长扫描不阻塞其他模块。 |
| **M4 未知值** | `beginUnknown`、基线值、ChangeCondition、回绕/浮点规则、资源门槛和 UI 提示。 | 变更、未变、增减、范围均与设备独立探针一致。首轮不完整时，UI 和 API 都保留 Partial 语义。 |
| **M5 模式/字节** | PatternToken、组搜索、BytePattern/mask、文本转字节模式的作者层。 | 跨块和跨多种类型的组匹配、掩码边界测试通过，不为 token 重复全盘扫描。 |
| **M6 扩展工具** | 指针扫描、地址掩码、XOR/加密值、指针链辅助等独立课题。 | 各自有误报说明、上限和真机证据，不混入基础搜索的完成承诺。 |

P0 和 M1 解决可靠的单次已知值搜索。M2 和 M3 让工作台真正支持跨事件筛选。M4 才是未知值搜索的起点。M5/M6 继续保持独立，不作为基础搜索完成的前置条件。

## 16. 风险与需要实测的决定

| 风险/待定项 | 影响 | 处理方向 |
| --- | --- | --- |
| `/proc/self/mem` 等安全 reader 在目标 Android/厂商内核不可用或被拒绝 | 大范围扫描可能只能回到有崩溃风险的直读 | 先做能力探针。没有安全 reader 时禁用对应范围，不以“现有函数能跑”作证。 |
| Partial 结果被误当作完整候选集 | 前 N 个候选可能被错误判断为全范围唯一并写入 | `Completeness` 与 `MoreMatches` 进入 summary。Partial 默认拒绝 refine 和自动写入。 |
| 全进程/全类型候选爆炸 | 悬浮窗卡顿、OOM、结果偏向地址靠前区域 | M1 单类型、默认窄范围，maxHits/bytes/deadline 设硬上限。未知值要求完整覆盖或明确分区。 |
| 跨事件搜索仍运行在同步模块调度线程 | UI 卡顿，下一轮筛选无法保留会话 | M2 提前加入宿主 handle，M3 使用独立 worker 和取消。 |
| 浮点、回绕、增量语义与用户直觉不一致 | 筛选出错误值或漏值 | 文档写清，UI 显示类型和单位，逐类型主机/真机案例，不把不同语义混成“变大”。 |
| RegionKind 无法从 maps 精确推断 | 用户误以为 CHeap/JavaHeap 是精确区域 | M1 只开放可证明分类，启发式分类标记 Estimated 或延后。 |
| 地址重用/并发修改造成 ABA | 旧候选可能命中新对象 | maps 身份复核、每轮重读、写前 expected-old，并承认无法完全消除。 |
| 公开 API 一次设计过大 | 头文件、SDK 更新与学习成本上升 | 先冻结单类型 M1 API。模式、模糊、指针逐层加入，宿主句柄独立管理。 |
| 头文件实现的编译体积或二进制增长 | 每个模块编译变慢、包变大 | 独立 `ggsearch.h`，基准后决定是否转入运行时实现，不在 M1 过早优化。 |
| 现有运行时有全局结果链表的旧路诱惑 | UAF、泄漏、状态串扰卷土重来 | 新 API 强制 Session/RAII。旧 `MemoryTools.h` 不接线、不复用其容器和全局变量。 |

以下数值留到 M1 基准后确定：默认候选上限、硬上限、单次最大扫描字节、默认 deadline、缓冲区块大小、未知值的最小搜索空间。原则是显式、可显示、可配置且始终有硬边界。

## 17. 完成定义

当且仅当以下都成立，才能宣告“C++ 内存搜索明显完善”：

1. 用户能选类型、已知条件和范围，得到可靠计数与有类型候选，而非只能求唯一 `u32`。
2. 会话能分页、继续筛选、处理失效候选和限额。完整结果和部分结果在 API、UI、日志和配方生成中保持一致。
3. 新搜索在主机和真实 Android 目标上通过多类型、多映射、边界、预算和并发异常测试，有独立读写证据。
4. 宿主能保存、取消和清理跨事件会话。长扫描不会占住唯一的模块调度线程。
5. 未知值至少能完成基线到未变、改变、变大、变小和范围筛选。Partial 基线不会被伪装成全范围结果。
6. 组/字节模式按 M5 单独验收，不把它们冒充基础搜索能力。
7. 工作台生成源码、预览、文档和 API 清单与实际 SDK 能力逐项一致。旧项目仍能编译，迁移有明确版本提示。
8. 所有搜索默认只读、候选有界、可取消。任何写入必须从明确快照另行发起，并保留旧值检查和读回校验。

## 18. 实现落点与验收记录

以下为本次实现后的实际结果，与上面的目标/契约分开记录。完整命令、原始日志、屏幕捕获和哈希见 [内存搜索验收记录](../samples/cpp-studio-verification/memory-search/README.md)。

- **P0**：`ggtool.h` 的 `findUniqueU32*` 保持原签名，多取一个候选判断实际截断，约束在扫描前校验，邻值读取失败作为候选淘汰；`ggmemory.h` 的 Region 补充 file offset/inode 供映射身份复核。Android 11 的只读 `/proc/self/mem` + `pread` 探针覆盖匿名映射、只读页、`munmap` 后返回错误而不崩溃。
- **M1**：新增 `ggsearch.h`（搜索 API v1）。10 种类型、全部比较/闭区间/位条件、Natural/Byte/Stride、模块/进程/显式地址空间、分块重叠、完整/部分/停止原因、`page/view/snapshot`、已知/变化 refine、取消/预算/读错误；同步 API 为 `ggtool::search::Session`。主机合成矩阵和 Android NDK/ARM 同源测试通过，设备真机通过的有类型写入仅对完整且唯一的整数 Eq 开放。
- **M2/M3**：`host_search.cpp/.h` 链接进 `libggtool_runtime.so`，`gghost.h` 提供不跨 DSO 传 C++ 对象的 C ABI v1 与模块端包装。loader 用 TLS 记录模块路径+load id；显式 token/generation；独立 worker+sweeper；TTL、数量/内存预留、取消、release、owner revoke、shutdown hooks；主调度线程只入队。宿主同进程 C++ 测试 11 组通过；Android 11 standalone 真机探针通过独立模块解析 runtime 的 begin/refine/release/未知基线流程。工作台 OFF 取消/撤销当前所有模块的宿主句柄。
- **M4**：`Session::beginUnknown`、`ChangeCondition` 六种变化与 delta 边界，主机和设备同源测试覆盖未变/改变/增大/减小/区间/回绕/NaN。工作台新增 `unknown_search`，宿主 worker 异步建立基线，Partial 基线只报告不继续筛选不写入；真机实测基线 1024 个候选，独立写者只改 T0 后 `Changed` 第 2 代恰剩 1 个，全部其他字段不变。
- **M5**：`Pattern/PatternToken` 与 `BytePattern/mask` 已加入 `ggsearch.h`，一次窗口扫描匹配全部 token（非逐 token 全盘扫描），跨块、跨类型、通配掩码测试通过。修复了模式启动把 stride 写死为 1 的问题：`beginPattern/beginBytes` 新增显式 stride 重载，主机和 Android 同源测试证明 Stride 跳过非步长地址且 stride=0 拒绝。作者侧 `CppBytePatternParser` 支持 AOB/HEX 字节/半字节通配、UTF-8/UTF-16LE 精确编码、长度/非法输入校验、输出 `BytePattern` 的 C++ 初始化。工作台已新增只读 `byte_pattern`“字节模式”表单：HEX/UTF-8/UTF-16LE、多行模式、Natural/Byte/Stride、只读范围与限额、预览精确/通配计数、草稿/重建/持久化/保存编译；C++ 只接收 bytes/mask 不解析 UI 文本。Android 11 真机由插件编译并用真实 `beginBytes` 找到靶场 16 字节窗口（candidates 1、只读不变），UI 自动化验证了表单/恢复/保存/编译。手工多类型 `PatternToken` 组除 C++ SDK 外，现已新增只读 `pattern_group`“值组模式”表单/生成器：每行 `偏移:类型 比较 值 [第二值]` 在作者层解析成 10 种强类型 `ValueType`、10 种 `Compare` 的 `std::variant::emplace<T>` initializer，生成 C++ 不嵌入或解析表单文本；支持整数范围/十六进制、浮点十进制/十六进制/NaN/Inf、不重叠递增与首项0/span检查、注释、Natural/Byte/Stride、只读范围和预算，回调用一次 `Session::beginPattern`，只读报告且不支持周期或数值控件源。对应 `CppPatternGroupRecipe`、`pattern_group.cpp` golden、7 项 JVM 测试及新增 UI/真机 smoke 流程。
- **M6**：按第 15 节独立课题保留，不纳入基础搜索完成声明。

验证结论：JVM 最终 383 项通过（52 个测试类；含字节模式配方 10 项、解析器 6 项）；主机 C++ 回归与 NDK strict 编译通过（新增四个 `byte_pattern*.cpp` golden）；Android 11 作者工具 instrumentation 的既有配方和新增 `memory_search`、`unknown_search`、`byte_pattern` 全部 PASS，最终 `SDK CHECK PASS`；工作台 UI 自动化（含新版值搜索、未知值、字节模式表单的草稿/重建/保存/编译）`RECIPE UI PASS`。Android 11 自进程 64 MiB 实测（`logs/benchmark-android11.txt`）：Natural U32 213.53 MiB/s / 299.7 ms、Byte U32 160.88 MiB/s / 397.8 ms、掩码字节窗口 501.63 MiB/s / 127.6 ms，均 1 命中、0 读错、无预算截断，进程 VmHWM 约 69 MiB（含测试自身数组）。**未完成项**：本次唯一连接的设备是 M2012K10C / Android 11，原 MI 8 / Android 10 未在线，因此没有伪称已做 Android 10 复验和跨机型性能达标报告。以上为 Round 2 历史状态；typed Pattern 组的可视 `pattern_group` 作者层已由下方 Round 3 补齐，Android 10 与双机性能报告已由下方 Round 4 补齐，最终结论以 Round 4 为准。

**Round 3 增补（无手机阶段 + Android 11 真机补验）**：新增上述 `pattern_group` 可视值组，JVM 现为 **390 tests / 53 classes，0 failures/errors/skipped**；`pattern_group.cpp` 已通过 NDK Android29 strict 编译，全量 `samples/cpp-authoring/check.ps1` exit 0；`CppAuthoringShareTest` 覆盖该新配方分享/复制重开。在用户建议下启动本机已有 **Pixel_10 AVD，Android 17 / API 37 / x86_64 / 16 KiB page**：同源 `search.cpp` 交叉编译为 x86_64 后整套 `SEARCH CORE TESTS PASS`（含 numeric boundaries、patterns/bytes）；`reader_probe` 输出 anon/read_only/stale pre+post munmap/maps 全 PASS；64 MiB benchmark 三项 complete、1 命中、0 读错，仅作模拟器补充记录，不与 Android11 真机数字或跨机型达标混用。模拟器正常 App 可启动，`authoring-check` 的 bundled NDK/process backend 阶段 PASS；插件的 ARM native-bridge 运行 `libclang_driver.so` 时因 `libclang-cpp.so` 解析失败，未能在模拟器完成插件编译或新 UI 自动化。用户重新连接后，2026-12-24 16:06 只有 M2012K10C / Android11 在线（MI8 仍不在线）。已在该真机安装插件 0.5.0 与重建 APK 并补跑：`AuthoringCheck` 输出 `pattern_group COMPILE OK 732304 bytes`、`pattern group complete: candidates 1; report only, not written rc=0`、`pattern_group real beginPattern matched five typed tokens; read-only PASS`，最终 `SDK CHECK PASS`；`RecipeUiCheck` 输出 `pattern_group typed draft, summary, recreate, save and compile PASS`、`RECIPE UI PASS`，新增真机截图 `screens/pattern-group.png` 与 `screens/pattern-group-preview.png`，日志 `logs/authoring-android11.txt`、`logs/recipe-ui-android11.txt` 已更新为本次通过记录。该时点的未完成项是 Android10 MI8 复验与双机性能报告；没有把模拟器写成 Android10，也没有把 Android11 新值组真机通过写成 Android10 通过。这两项已在下方 Round 4 补齐。

**Round 4 最终验收（MI8 / Android 10）**：用户于 2026-12-24 16:18 接入 MI 8（serial `e848a359`，MIUI 12.5.2 / Android 10 / API 29 / arm64-v8a / 4096-byte page，内核4.9.186 aarch64），本轮已在它上面运行新引擎并全 PASS。`core-android10.txt`：同源 `search.cpp` 15组全 PASS（末行 `SEARCH CORE TESTS PASS`）；`reader-android10.txt`：真实自进程 `/proc/self/mem` + `pread` 的匿名页/只读页/`munmap` 前后/maps探针全 PASS（页4096，errno5）；`host-manager-android10.txt`：真实 runtime + probe/driver `begin/refine/release/unknown` 全rc0，generation/page/count/observed expected正确；`benchmark-android10.txt`：64 MiB三项 complete、1候选、67,111,933 bytes、0读错，Natural U32 226.447ms/282.64MiB/s、Byte U32 805.489ms/79.46MiB/s、掩码字节 194.078ms/329.78MiB/s，VmHWM 68168→68716KiB。`authoring-android10.txt`：MI8安装本轮作者工具APK并启动已有插件0.5.0后，220s完整栈最终 `SDK CHECK PASS`，含 `memory_search`读改写、`unknown_search`异步baseline→独立writer→Changed generation2唯一候选、`byte_pattern`真实beginBytes命中并只读、`pattern_group`真实编译732304bytes并`pattern group complete: candidates 1; report only, not written rc=0`且仅读。`recipe-ui-android10.txt`：89s全量UI自动化最终`RECIPE UI PASS`，含强类型值组表单/重建/保存/编译；Android10截图另存`screens/pattern-group-android10.png`和`pattern-group-preview-android10.png`。MI8首次UI超时定位为测试harness在较早套件未滚动到列表顶，仅修改`RecipeUiCheck`在相关套件前`scrollToPosition(0)`；最终UI测试APK SHA-256 `298D38666A0EEFFBAAB1C4E7FEA620F2F7D9F640E8490B452C48CCE425FDB919`，未改生产代码，正常APK仍42,909,445bytes/SHA-256 `4B17D7F8433556E44B26BD84D876E104C433DA9F2033374186D2978CA3ED3A0C`。**最终结论**：设计§14主机/真机矩阵及§17纳入的P0、M1–M5完成定义已有Android10+Android11+主机+补充模拟器证据，Android10/11双机性能范围、类型、命中密度、耗时、吞吐、内存与完整性记录均已补齐，不再有Android10/Android11验收阻塞；M6仍按§3.2/§15为独立后续课题。所有测试包已从两台手机清理，MI8预存插件0.5.0保留，原应用未替换，改动未提交。

**Round 5 易用性增补（不改变 §17 的功能完成范围）**：依据使用反馈，在 `ggsearch.h` 增加增量命名空间 `gg::memory`（底层 `gs::Session` 保留；search API 仍 v1）。`findUnique<T>` 仅搜库可写映射，要求完整唯一，否则返回 `PartialSession/NoCandidate/Multiple`，成功返回 `Found<T>`；`Found::address/value/read<U>(offset)/patch<U>(offset,expected,next)`，字节偏移须在同一命中可写 region 内、防溢出，`patch` 仍由 Address 复核旧值并读回。`replaceUnique<T>` 仅允许 8 种整数类型（static_assert 拒绝 float/double 自动写），一行完成查找与安全检查后 patch。`findGroup<T>` 接受 `eq/ne/lt/le/gt/ge/inRange/outOfRange/bitEq/bitNotEq` 或 `token<T>` 构造的 typed tokens，按 byteOffset 排序并复用核心 Pattern 校验，只返回完整唯一组首的 Found。`CppMemorySearchRecipe` 的默认整数 Eq 写入配方已改为生成 `gg::memory::Options` + `replaceUnique`，golden `memory_search.cpp` 从58行缩到32行；只读/浮点/范围/位比较等报告仍保留底层完整接口。API manifest/补全新增便捷符号并支持 `gg::memory::` 别名。主机 `search.cpp` 新增 `easy memory facade: PASS`，覆盖十种 T 映射、只读映射排除、NoCandidate/Multiple/PartialSession、偏移读/写、越界与溢出拒绝、旧值失效拒绝、group 自动排序和整数约束；完整 host+Android29 strict check exit0。JVM 仍 **390 tests / 53 classes**（调整了写入模板和生成器断言，未加测试类）；正常 APK 42,957,905 bytes，SHA-256 `BDACCC676D3800F5775D7B6BACEAA352D267740696AF95A53DD30F4BB19B9E38`。教程同步后再次强制重跑 390 项 JVM 测试并重建正常 APK：**42,925,829 bytes，SHA-256 `7CB427561455472B29DFDF16C4B0669F6CF6A27C87114A9971DDB596FDA578E9`**；该次只更新教程、示例和内置手册。在唯一在线的 MI8 / Android10 真机重建并运行 `AuthoringCheck`：默认 compact `memory_search` 仍通过完整唯一→写入→重复rc21→reset；新增 `quick_facade` 模块真实编译758496 bytes并调用公共 `findUnique`、`findGroup`、`Found::read/patch(8)`，输出 `quick group updated 79 -> 777 rc=0`，仅 T2 改变、重复rc21、读回与 reset PASS，最终 `SDK CHECK PASS`；重建 UI test APK 后 `RecipeUiCheck` 仍 `RECIPE UI PASS`，证明工作台预览/保存/插件编译 compact 源码通过。证据日志 `logs/facade-instrument-mi8.txt`、`logs/facade-ui-mi8.txt`、`logs/facade-cpp-host-android29.txt`，汇总见验收 README Round5。M2012K10C/Android11 此轮未在线，因此 Round5 新增便捷层未在 Android11 重跑；其既有底层/作者/UI证据属于前一轮源码，不冒充本轮结果。
