# GGTool C++ 内存搜索 API

本文说明 `ggsearch.h` 的同步搜索会话和 `gghost.h` 的宿主异步句柄。两者共用同一套类型、条件、完整性和结果语义。旧的 `ggtool.h::findUniqueU32*` 与 `ggmemory.h::scanValue32` 已在 Round 6 删除，不再提供兼容层。

## 1. 头文件和命名空间

- `ggsearch.h` 包含 `ggtool.h`，提供 `gg::search`（实际命名空间 `ggtool::search`，`namespace gg = ggtool::script`），当前 `kSearchApiVersion = 1`。
- `gghost.h` 提供 `gg::host`（实际命名空间 `ggtool::host`），供已注入模块在多次 `run` 之间向目标进程内的 runtime 管理会话。
- `ggtool.h` 的脚本 API 仍是 v2。搜索 API 版本独立，不把两者混为一个版本。

一个常见别名是：

```cpp
#include "ggsearch.h"
namespace gg = ggtool::script;
namespace gg = ggtool::script;
```

## 2. 类型、值与条件

`gg::search::ValueType`：`I8 U8 I16 U16 I32 U32 I64 U64 F32 F64`。默认小端，宽度和自然对齐与类型相同。

`gg::search::Value` 是固定宽度的 `std::variant`，顺序与 `ValueType` 相同。C++ 可直接构造 `gg::search::Value{std::uint32_t(1121)}`；`Hit.value` 可用 `std::get<std::uint32_t>(hit.value)` 取出。兼容和浮点代码必须保持类型一致，不能把 `int` 字面量随手当一个宽度不确定的变体。

`gg::search::Compare`：

| 条件 | 含义 |
| --- | --- |
| `Eq`, `Ne` | 数值相等/不等；浮点遵循 IEEE：NaN 不等于任何值，`+0.0 == -0.0` |
| `Lt`, `Le`, `Gt`, `Ge` | 按声明类型比较；有符号/无符号整数不混用，NaN 使顺序条件为假 |
| `InRange`, `OutOfRange` | 闭区间内/外，必须提供同类型的 second；NaN 不属于任何有序区间，区间外也为假 |
| `BitEqual`, `BitNotEqual` | 位模式比较；可区分正负零或 NaN payload，整数等同 Eq/Ne |

`Condition { compare, first, second }`。`second` 只用于 `InRange/OutOfRange`。错类型、缺上界、上下界反序或多余 second 在扫描前返回 `InvalidQuery`，不访问内存。

“原来是什么类型”由 `SearchSpec.type` 决定。一个会话只保存一种 `ValueType`；要搜索多种类型，为每种类型建立独立会话并分别保存其完整性，不能把一个会话的 Complete 覆盖另一个未完成类型。

## 3. 对齐与限额

`gg::search::SearchSpec`：

```cpp
gg::search::SearchSpec spec;
spec.type = gg::search::ValueType::U32;
spec.condition.compare = gg::search::Compare::Eq;
spec.condition.first = gg::search::Value{std::uint32_t(1121)};
spec.alignment = gg::Alignment::Natural;
spec.limits.maxHits = 4096;
spec.limits.maxBytes = 256ull * 1024 * 1024;
spec.limits.deadline = std::chrono::milliseconds(3000);
```

- `Natural`：命中起点的绝对地址是该类型宽度的整数倍。
- `Byte`：每个字节起点都尝试（较慢）。
- `Stride`：只尝试绝对地址能被 `stride` 整除的位置；`stride` 不可为 0。高级选项使用字节，不是元素个数。
- 扫描按约 64 KiB 核心块读取，并重叠窗口长度减一；跨块窗口不会漏。重叠也计入 `bytesRead` 和 `maxBytes`。
- `maxHits` 默认 4096，硬上限 65536；`maxBytes` 默认 256 MiB，硬上限 2 GiB；`deadline` 默认 3000 ms，硬上限 60000 ms。`0` 表示使用默认，不是无限制；超出硬上限是 `InvalidQuery`。
- 正好有 `maxHits` 个且已扫完是 **Complete**；只有在扫到第 N+1 个时才标记 `HitLimit/Partial/MoreMatches::Yes`。

## 4. 搜索空间

`gg::search::SearchSpace` 是排序、去重后的映射快照。

- `gg::search::SearchSpace::module(library)`：默认只取该库可读且可写的映射。
- `…includeReadOnly()`：把该库所有可读映射加入（只读映射或可执行映射也可以读，但写入仍要谨慎）。用于配方的只读报告。
- `…exclude(mask)`：按 `kRegion*` 类别或权限位排除。`excludeRange(begin,end)` 排除 `[begin,end)`，必要时拆分 region。
- Android 上 `gg::search::SearchSpace::moduleNamed(name)`：按短名匹配，若不同完整路径同名返回 `AmbiguousModule`；如已知路径建议直接用现有 `Library` 或完整路径。
- Android 上 `gg::search::SearchSpace::process(mask)`：在自身进程映射中按 `kRegionAnonymous/kRegionStack/kRegionAshmem/kRegionReadable/kRegionWritable/kRegionExecutable/kRegionModule/kRegionOther` 选择。
- Android 上 `gg::search::SearchSpace::addresses({{begin,end}, …})`：显式地址集合；必须全部由可读映射覆盖。

分类是对 `/proc/self/maps` 的保守标签，不是权限或对象身份的保证。`RegionKind::Executable` 只表示有执行权限；匿名/可读/可写筛选同时检查原始 permissions。空范围、不可读范围和不存在的范围都是 `InvalidScope`。`refine` 会重新取得 maps，比较路径、inode、权限和 file offset；地址身份失配只淘汰该候选并计数。

## 5. 同步会话

```cpp
GG_TRY(library, gg::Library::find("libvmpfixture.so"));
auto space = gg::search::SearchSpace::module(library); // 需要时 space.includeReadOnly()
gg::search::SearchSpec spec;
spec.type = gg::search::ValueType::U32;
spec.condition.compare = gg::search::Compare::Eq;
spec.condition.first = gg::search::Value{std::uint32_t(1121)};
GG_TRY(search, gg::search::Session::begin(std::move(space), spec));
const gg::search::SearchSummary summary = search.summary();
```

`Session` 是只读搜索的 move-only 所有者，没有全局结果集。`clear()` 后 `page/view/refine/snapshot` 返回 `SessionClosed`；析构释放内存。

### 5.1 Summary 和停止原因

- `completeness`：`Complete` 或 `Partial`。
- `moreMatches`：`No`、`Yes`、`Unknown`。只有 `HitLimit` 已确定还有更多时是 `Yes`；预算、取消、超时和读错截断通常是 `Unknown`。
- `stopReason`：`Complete`、`HitLimit`、`ByteLimit`、`Deadline`、`Cancelled`、`ReadError`。
- `currentCount`：当前保留候选数。零命中是成功结果，不是错误。
- `regionsSelected/Scanned/Skipped`、`bytesRead`、`readErrors`、`removedUnreadable`、`removedMismatch`、`elapsedMicros`、`generation`。

只有 `completeness == Complete && moreMatches == No && stopReason == Complete` 才是可用来推断“全范围唯一”的完整结果。任何 Partial 都不能自动化为唯一写入；默认 `refine` 会以 `PartialSession` 拒绝。`AllowPartialReadOnly` 只在观察/继续缩小已覆盖候选时使用，返回仍保持 Partial，`moreMatches=Unknown`。调用者不能把它保存成完整结果。

`readErrors` 是会话累计的读取失败；`removedUnreadable/removedMismatch` 是最近一轮 refine 的淘汰计数。

### 5.2 分页、视图和快照

`page(offset,count)` 返回带 `generation`、`offset`、`total` 的副本；`count` 最大 65536，超出返回 `InvalidQuery`。`view(ViewFilter, offset,count)` 可在当前代按地址闭区间、值闭区间、类型过滤，但类型必须等于会话类型。过滤值边界类型必须匹配且不能反序。`snapshot()` 是整份不可变副本。refine 会产生新的 generation；已有 Page/Snapshot 保留旧值，不会悬空。

`Hit`：`address`、`type`、`value`、`previousValue`（首代无；refine 后为上一代值）、`regionId`、`serial`。只对 `Complete` 且明确选中的 `Hit` 另行发起写入；搜索 API 不写目标内存。

### 5.3 refine：已知条件

`search.refine(condition)` 只在当前候选地址上重读并按新条件过滤。没有新候选，也不会全盘复扫。若候选不再映射/读失败，它被淘汰并计数，不会使其他候选失败；如果所有仍映射的候选都读取失败，返回 `AllRegionsFailed`，原会话保持。

每轮 `refine` 复用会话的 `maxBytes` 和 `deadline` 作为本轮预算。预算耗尽时返回 `PartialSession`，原代次保持不变，调用者可以缩小候选集或提高预算后重新发起筛选。

### 5.4 未知值搜索和变化条件

同步 API：`gg::search::Session::beginUnknown(space, type, alignment, limits, cancel)`；`refine(ChangeCondition)`：

| ChangeKind | 语义 |
| --- | --- |
| `Unchanged` / `Changed` | 与上一代接受值按该类型的 Eq/Ne；NaN 的 Eq 为假、Ne 为真 |
| `Increased` / `Decreased` | 与上一代按声明类型顺序比较；无符号回绕不报成增长 |
| `DeltaInRange` / `DeltaOutsideRange` | 当前减上一代，闭区间内/外；整数使用足够宽的中间值，浮点考虑 NaN/Inf |

`ChangeCondition.first/second` 只用于 Delta 两种，边界必须与会话类型相同；其余必须不带值。未知值首轮就是所有对齐候选，常会达到 `maxHits` 而 Partial。只有在已明确缩小范围并获得完整覆盖后，才可依据其唯一候选自动写入。

### 5.5 模式与字节

`Pattern { spanBytes, tokens }`：token 有 `byteOffset/type/compare/first/second`。`spanBytes` 1..65536，token 1..64 个，必须升序不重叠，第一个 token 的 offset 必须为 0，窗口命中地址就是组起点。允许不同宽度和通配位置。全部 token 在一个扫描阶段匹配，`Hit.type/value` 记录第一个 token。

`BytePattern { bytes, mask }`：长度相同、非空、最多 65536。`mask` 为 1 的位必须与 `bytes` 相同，0 的位通配；`Hit.type=U8`，`value` 是窗口首字节。`Session::beginPattern(space,pattern,alignment,limits)` 与 `Session::beginBytes(space,pattern,alignment,limits)` 返回同样的 Session/Summary/Hit；不自动写。需要固定步长时使用显式 stride 重载 `beginPattern(space,pattern,Alignment::Stride,stride,limits)` / `beginBytes(space,pattern,Alignment::Stride,stride,limits)`；Natural/Byte 模式默认 step1。stride=0 在访问内存前拒绝。

作者侧（Java 工作台源码）由 `CppBytePatternParser` 把 AOB/HEX 文本转成同一对 `bytes/mask`：空白分隔字节，`??`/`?` 整字节通配，`A?`/`?F` 按半字节通配；UTF-8、UTF-16LE 文本只做精确字节编码（掩码全 FF），空模式、非法十六进制或超过 65536 字节在进入 C++ 前拒绝。C++ SDK 不解析 UI 文本，避免出现第二套通配语义。工作台 `byte_pattern`“字节模式”表单：输入模式 hex/utf8/utf16le、多行模式文本、库、includeReadOnly、Natural/Byte/Stride（Stride 显式步长）、maxHits/maxBytes/deadline；允许一次/事件/安全开关，不允许周期或悬浮窗数值源。预览显示精确/通配字节与半字节数；生成代码只读调用 `beginBytes`，Partial 只报告不写。

工作台另提供 **`pattern_group`“值组模式”**，对应强类型 `PatternToken` 组。每行 `偏移:类型 比较 值 [第二值]`（`#` 或 `//` 后可写注释），例如 `0:U32 = 1121`、`4:U16 = 555`、`8:F32 in 1.0 10.0`。偏移为字节偏移，支持非负十进制或 `0x` 十六进制；类型为 `i8/u8/i16/u16/i32/u32/i64/u64/f32/f64`；比较符为 `= == != <> < <= > >= in out bit_eq bit_ne`（`in/out` 必须有上下两个边界）。整数可写十进制或 `0x`，浮点可写十进制、C 风格十六进制浮点、`inf`/`-inf`/`nan`。最多 64 项，第一项偏移必须为 0，后续偏移严格递增且不重叠；span 自动取最后一项末尾，不能超过 65536 字节。整数按类型范围校验，浮点使用二进制舍入结果；NaN 不能作区间边界，范围下界不能大于上界。

`CppPatternGroupRecipe` 把这些输入直接转成 `gg::search::ValueType`、`gg::search::Compare` 和 `std::variant::emplace<T>` 的强类型 initializer，生成 C++ 不含/不解析表单文本，不拼接表达式或宏。默认库 `libvmpfixture.so`，默认 Natural 对齐，可切 Byte/Stride（显式 stride 重载）、包含只读映射、设置 maxHits/maxBytes/deadline；和字节模式一样只允许一次/事件/安全开关，不允许周期和悬浮窗数值源。预览显示 token 数、span 和首 token 类型；生成代码只读调用一次 `Session::beginPattern`，`spec.type` 与命中值类型为首 token 的类型，不提供写入入口。Partial（候选上限/字节预算/截止/取消/读错）只报告候选数，不继续筛选或写入。

**已知值、未知值、字节模式和类型化值组**现在都能从工作台生成；`BytePattern` 的字节/掩码与 `PatternToken` 的强类型语法彼此独立，不互相猜格式。

### 5.6 便捷层 `gg::memory`（search API v1 的增量接口）

底层 `gg::search::Session` 保留全部能力和细节；只做常见“找一个、改一个、按偏移读写”时使用 `gg::memory`。它由 `ggsearch.h` 提供，`gg` 仍是 `ggtool::script` 的常用别名，search API 版本仍为 1；`api_manifest.json` 和补全已加入这些名字；公开 API 统一从 `gg` 别名进入。

```cpp
GG_TRY(library, gg::Library::find("libvmpfixture.so"));

// 三行式：在可写映射找唯一的 U32 1121，完整唯一才操作。
// replaceUnique 仅允许 8 种整数 T（float/double 在编译期拒绝自动改）。
GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(
        library, 1121u, 12648430u));
return gg::ok("updated " + std::to_string(change.before)
        + " -> " + std::to_string(change.after));
```

- `gg::SearchOptions`：`alignment`（Natural/Byte/Stride）、`stride`、`limits.maxHits/maxBytes/deadline`。默认 Natural 与底层限额一致；便捷搜索始终只选 `SearchSpace::module(library)` 的**可写映射**，不提供 includeReadOnly。
- `findUnique<T>(library, value [, options])`：只读搜索 `T == value`（T 是十种受支持数值类型之一）。只接受完整、唯一结果：不完整返回 `PartialSession`，零个 `NoCandidate`，多个 `Multiple`；不写内存。`Found<T>` 提供 `address()`（命中绝对地址）和 `value()`（匹配时的类型化值，值快照不随后续写入变化）。
- `Found<T>::read<U>([byteOffset])`：在命中地址加非负字节偏移后读取 U，默认偏移0。`Found<T>::patch<U>(byteOffset, expected, next)`：在同一地址复核 expected、写入并读回；另有 `patch(expected, next)` 改命中字段自身。偏移和 `sizeof(U)` 必须完整落在命中的同一个可写 region，越界或地址溢出在访问前返回 `InvalidOffset`；不跨映射链式写入。
- `replaceUnique<T>`：仅 8 种整数类型可实例化，等价于 `findUnique<T>` 后以实际旧值 `patch`；内部仍要求完整、唯一，并保留旧值复核和写后读回。默认写入工作台配方现在直接生成这一便捷调用（32 行，原来是 58 行），读/范围/浮点报告仍用底层完整接口。
- `findGroup<T>(library, { token... } [, options])`：固定偏移的便捷联合搜索。类型化构造器有 `eq/ne/lt/le/gt/ge/inRange/outOfRange/bitEq/bitNotEq<T>(offset, ...)`，也可用通用 `token<T>(offset, compare, first [, second])`。token 按 byteOffset 自动排序，首 token 必须偏移0且类型为 T；其余顺序/不重叠/64 token/65536 span 仍由核心 `validatePattern` 检查。只接受完整且唯一的组窗口，返回首地址的 `Found<T>`；可继续 `read<U>/patch<U>` 访问同区偏移字段。多个候选或 Partial 不返回可写句柄。GG 的 `值;值:范围` 语法用 5.7 节的 `parseGroup` + `Session::beginGroup`。

```cpp
gg::SearchOptions options;
options.alignment = gg::Alignment::Stride;
options.stride = 2;
GG_TRY(hit, gg::memory::findGroup<std::uint32_t>(library, {
        gg::memory::eq<std::uint32_t>(0, 1121u),
        gg::memory::eq<std::uint16_t>(4, static_cast<std::uint16_t>(555)),
        gg::memory::inRange<float>(8, 1.0f, 2.0f)
}, options));
GG_TRY(old, hit.read<std::uint16_t>(16));            // hit.address() + 16
GG_TRY(done, hit.patch<std::uint16_t>(16, old, 888)); // 复核旧值、写入、读回
```

### 5.7 GG 式联合搜索（group search）

`gg::search::parseGroup(text, defaultType = ValueType::U32)` 把 GameGuardian
的联合搜索文本解析为强类型 `GroupPattern { groupSize, ordered,
std::vector<GroupToken> }`，不访问内存。`Session::beginGroup(space, group
[, alignment [, stride]] , limits, cancel)` 执行只读搜索；`GroupPattern`
也可以直接构造（每个 `GroupToken` 有 `type/compare/first/second/any`）。
语义和 GG 101.1 的 `firstGroupSearch/firstOrderedGroupSearch` 对齐：

- **语法**：`值1;值2;...;值N[:组大小]` 无序；`值1;值2;...;值N::组大小`
  有序（`::` 即按顺序）。2–64 个值；组大小 2–65536，省略为 512。
- **组大小是地址跨度上界（左闭右开）**：任意两个命中值的起始地址之差必须
  严格小于 `groupSize`。相邻 DWORD 的地址差是 4，因此 GG 101.1 要写
  `80;120:5` 才能命中（`:4` 命中 0 个）；本实现按实测行为实现，而不是把组大小
  当作字节窗口长度。字段本身不要求完整落在 `[min, min+groupSize)` 内。
- **类型后缀**：`B→U8`、`W→U16`、`D→U32`、`Q→U64`、`F→F32`、`E→F64`；
  无后缀和 `A` 使用 `defaultType`。`X`（GG 的 XOR 类型）不支持并返回
  `InvalidQuery`。范围两端可以带类型后缀，但两端必须一致。
- **每项谓词**：精确值；`a~b` 闭区间（含两端）；`a~~b` 区间外；
  `0~~0` 是任意值通配（占一个槽位，取值仍按该项类型对齐）。整数支持
  十进制、`0x`、`h`（普通十六进制值，`11223344h == 0x11223344`）和
  `r`（字节反向写法，`44332211r == 0x11223344`）；浮点支持十进制、指数、
  `0x` 十六进制位模式加 `h/r`。
- **无序**：每个 token 必须由不同的命中地址满足（`80;80` 需要两个 80 值），
  token 的顺序无关。**有序**：命中地址按 token 输入顺序严格递增，允许中间
  夹杂其它值；`0~~0` 在两种模式都能用作任意槽位。
- **命中集合**与 GG 一致：对每个满足的地址窗口，输出窗口内**所有**满足任一
  token 的值地址（并集、按地址升序、去重），不是只返回窗口起点。`Hit.type /
  Hit.value` 是该地址实际匹配到的 token 类型和值；同一地址被多个 token
  匹配时只保留一条。
- **对齐作用于每个命中值地址**：`Natural` 要求该值绝对地址按其自身类型宽度
  对齐（与 GG 默认 DWORD 搜索只命中原生对齐地址一致）；`Byte` 任意字节；
  `Stride` 要求地址能被 `stride` 整除。默认 `Natural`。`SearchSpace` 仍可
  `includeReadOnly()` 等。
- `summary/page/snapshot`、`Alignment`、限额、取消及 Partial 语义和其它
  `Session` 相同；`HitLimit` 时恰好保留 `maxHits` 条，状态为 Partial 且
  `moreMatches=Yes`。组搜索的命中可能是混合类型，所以该会话的 `refine(...)`
  和带 type/value 过滤的 `view(...)` 返回 `InvalidQuery`；`page/snapshot`
  和仅按地址过滤的 `view` 正常。搜索仍不写内存。

```cpp
GG_TRY(group, gg::search::parseGroup("1121D;555W::17",
                                     gg::search::ValueType::U32));
auto space = gg::search::SearchSpace::module(library);
GG_TRY(search, gg::search::Session::beginGroup(std::move(space), group.value()));
const auto summary = search.summary();
GG_TRY(page, search.page(0, summary.currentCount));
for (const auto& hit : page.value().hits) {
    // hit.address 是参与本次联合命中的成员地址；hit.type / hit.value 是该处匹配值
}
```

工作台已有的 `pattern_group`“值组模式”仍是固定 `byteOffset` 的强类型
`Pattern` 语法；GG 文本解析由 C++ 模块运行时调用 `parseGroup` 完成，两者并存。
异步 `gghost.h` 目前仍没有 group 入口。

### 5.8 进程内搜索的自匹配防护（2026-12-26）

`Session::start` 与 `Session::startGroup` 在 `__ANDROID__` 真机上把扫描缓冲放在选好
`SearchSpace` 之后新建的 `mmap` 区，不再借用已被选中的 `libc_malloc` 堆内存。扫描
期间 `Hit::value` 是不匹配占位符，真实值编码暂存在 `Hit::serial`；扫描结束、group
排序后再恢复类型化 `value` 和连续 `serial`。`Session` 析构和 `clear()` 会清零自己的
命中缓冲；生命周期更长的调用方（例如 GGLua 兼容运行时的 `candidates_` / `loaded_`）
应在下一次全内存扫描前清零旧 `Hit` 存储。GGLua `gglua_runtime.h` 还会在解析 group
后把 tokens 的地址区间从扫描空间中排除，因为 tokens 自己在进程堆里且包含查询明文。

API 形状没有变化，正常返回的 `Hit.value`、页和快照与之前相同。该防护覆盖单值/未知
值初扫和 group 初扫；字节/模式窗口扫描虽然也换用了新映射缓冲，但命中值仍是扫描中
的立即数，未纳入本次真机验收。主机合成后端回归与 MI 8 真机结果见
[`cpp-authoring/tests/gglua_runtime.cpp`](../samples/cpp-authoring/tests/gglua_runtime.cpp)
和 [`device-results/README.md`](../samples/gglua-to-cpp/device-results/README.md)。

## 6. 取消、超时与错误

- `gg::search::CancellationToken` 是共享原子标志；`begin/refine` 可传入，取消在分块之间检查。取消/超时/预算在初扫中表现为带部分结果的 Summary（`Completeness::Partial`），不是成功完整结果。
- `ReaderUnavailable`：平台安全块读取器不可用。没有经过验证的 reader 不开放对应搜索范围，不回退到大范围裸指针读取。
- `SearchIoFailed`：无法取得 maps 或系统级 I/O 错误；`AllRegionsFailed`：本轮所有仍映射候选的读取都失败。
- `InvalidQuery` 包含值/边界/对齐/步长/模式/分页过滤非法；这些错误在访问内存前返回。
- `gg::search::SearchCancelled` 在 refine 开始前已取消时使用；`SessionClosed`、`StaleGeneration` 等用于生命周期。

## 7. 已删除的旧搜索入口

Round 6 不再考虑旧项目源码兼容，已从公共 SDK 删除 `ggtool.h` 的 `U32Neighbor`、`U32SearchResult`、`findUniqueU32`、`findUniqueU32AtOffsets`，以及 `ggmemory.h::scanValue32`。旧的 `value_search` 配方生成器与对应 golden/模板也已删除，只保留类型化的 `value_search_v2`。

唯一整数修改用 `gg::memory::replaceUnique<T>`，需要值组或多字段布局时用 `findGroup<T>`；需要完整候选、只读映射、范围/位比较、未知值或字节模式时用 `gg::search::Session`。不再维护只支持 U32、邻值规则不同的兼容包装，也不再有第二套 `bool` + `lastError()` 错误接口。

## 8. 宿主异步会话（gghost.h）

同步 `Session` 适合在一次 `run` 内完成；需要跨悬浮窗事件等待目标值变化或长时间扫描时，模块使用 `gghost.h`。状态和线程只在目标进程的 `libggtool_runtime.so` 中，不跨 DSO 传 C++ 对象，也不持久化到磁盘。

```cpp
#include "ggsearch.h"
#include "gghost.h"
namespace gg = ggtool::script;


auto space = gg::host::SpaceSpec::moduleNamed("libvmpfixture.so");
auto opened = gg::host::beginKnown(space, spec); // 立即返回，带 token 的 Handle
if (!opened) return gg::fail(gg::Code::Internal, opened.error().message);
gg::host::Handle handle = opened.value();
// summary().value().state: Queued -> Running -> Ready/Failed/Cancelled/Expired/Released
// summary().value().generation 是该已提交候选集的代次
```

- `beginKnown(SpaceSpec, SearchSpec)`、`beginUnknown(SpaceSpec, ValueType, Alignment, Limits)` 只做静态校验、预留额度并入队，`summary()` 非阻塞查看状态。
- `Handle::summary()` 返回 `State`、`Code errorCode/error`、`generation` 和完整 `SearchSummary`。`Queued/Running` 不是结果；`Ready` 只表示上一操作已提交，仍要看 `summary.search.completeness/moreMatches`。
- `page(expectedGeneration, offset, count)` 返回该代的拷贝；generation 过期返回 `StaleGeneration`。`refineKnown(expectedGeneration, Condition, policy)` 和 `refineChange(expectedGeneration, ChangeCondition, policy)` 只在当前已提交代次匹配且没有挂起操作时入队，正在运行返回 `Busy`。refine 不改已发布旧快照。
- `cancel()` 是立即原子取消、不等待 worker；已完成/排队/运行中都有明确状态。`release()` 移除句柄并使旧 token 失效；释放后继续访问得到 tombstone 错误。TTL 到期、所属模块 load 被撤销/重载后同样无效。
- `SpaceSpec` 支持 `moduleNamed`、`process(mask)`、`addresses`，可 `includeReadOnlyRegions()`、`excludeMaskRegions()`、`excludeAddressRange()`；`exclude` 优先。范围/类型/条件非法在宿主入队前或 worker 内以明确 Code 返回。
- 默认宿主资源上限（可按 runtime 配置）：每模块 4 个活句柄、全局 16 个、每模块 32 MiB、全局 64 MiB 预留；idle TTL 60 秒、绝对 TTL 10 分钟、清扫间隔 200 毫秒。内存按最坏结果预留而不是实际使用后补算；超限返回 `LimitExceeded/OutOfMemory`，不会逐出仍在使用的句柄。
- 句柄归属由 loader 的当前调用作用域（模块路径 + load id）决定，不信任调用者自报。其他模块使用同一 token 返回 `Forbidden`；重载/重注入得到新的 load id，旧 token 不复活。管理器状态只在当前目标进程存活，目标退出即释放。
- 工作线程完全位于 runtime，不回调模块代码、不调用 JNI；取消/超时由核心在块间检查。工作台的轮询请求和 UI 自身运行在另一进程/线程，不占用模块的单一调度线程去做长扫描。

## 9. 最小真机验证方法

仓库的 `samples/cpp-authoring/tests/search.cpp` 是主机合成后端测试；`device/reader_probe.cpp` 是安全 reader 探针。真机验证应记录设备型号、Android API、region/字节统计和退出码，不把合成结果当真机或把模拟器当手机。最终已在 **MI 8 / Android 10 / API 29 / 4 KiB page** 和 **M2012K10C / Android 11 / API 30** 两台真机分别运行本轮同源内核、真实 `/proc/self/mem` reader、host manager、作者工具 instrumentation、工作台 UI 自动化和 64 MiB benchmark；各设备原始日志/截图在 `samples/cpp-studio-verification/memory-search/`。API 37 x86_64 的 Pixel_10 AVD 另完成同源内核、reader、64 MiB 基准的补充回归；其 ARM native-bridge 不能加载编译器插件的 `libclang-cpp.so`，所以模拟器没有替代两台手机上的插件编译验收。
