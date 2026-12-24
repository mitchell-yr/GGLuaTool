# Lua 本地 VM 保护 v1

这是一个离线导出原型，适用于本地计算、参数校验、交互选择、内存搜索/读写以及 GG 提供的其他接口。接收方只需要兼容项目 GG 字节码的 GameGuardian。执行不依赖助手、网络服务、外置密钥或其他文件。

## 使用

1. 在 Lua 编辑器中打开项目入口，选择「导出字节码(.luac)」或「导出完整编译包」。
2. 打开「启用脚本加密」和「管理加密选项」，在「编译保护」中选中「本地 VM 保护」。也可以搜索 `local_vm`。
3. 点击「完成」，确认摘要只有「本地 VM 保护」后导出。单文件可交给 GG 直接运行。ZIP 请先解压，再运行 `protected_compiled.luac`。另外两个条目 `README.txt` 和 `encryption_info.txt` 是固定说明。
4. 先在目标 GG 版本上用非敏感输入验收，保留自己的原始项目。VM 文件不能当作工程备份或源码调试文件。

总开关默认关闭。VM 需要主动选择，可以另存命名方案或导入 `GGLUA/1:local_vm`，不会覆盖上次使用的普通加密项。选中 VM 会替换普通加密项，改选普通项会退出 VM。两种模式混写的配置拒绝导入。**关闭加密时，普通编译包仍然包含源码。**

## 从源码到解释执行

1. 助手用项目已有的 `LuaC.ggInstance` 分别编译入口和有效的 `modules/<名称>.lua`，检查所有子函数和模块。编译时不运行用户代码。检查失败时显示单元、可用的行号及原因，停止导出。
2. `VmImage` 将寄存器指令转换为自己的操作。比如移动与加载常量共用复制操作，算术与位运算使用操作子类型，跳转使用绝对目标。全局变量、`_G`、库表及其成员都按普通 Lua 表读取处理，不再使用编译期库成员白名单。寄存器和常量使用不同符号的索引，参数按变长整数编码。常量、闭包捕获关系和函数树按 VM 格式存储。格式里没有业务 Lua 原生指令字、局部变量调试名、注释、行号或源文件路径。
3. 程序按字节进行随机可逆编码，每个字节有一个随机掩码和一个异或结果。两者随文件一起分发。Adler-32 用于在业务执行前发现意外损坏，不提供防篡改认证。
4. `LocalLuaVm` 只将固定的纯 Lua 解释器编译为 GG 可加载的字节码。编码程序替换宿主的一个二进制字符串常量，再去除调试信息。不把业务源码拼入解释器，不在 ZIP 中使用原文件名。检查和编译成功后才通过 `NewOutput` 发布，遇到同名文件会拒绝覆盖。
5. GG 加载一次宿主。宿主在内存里解析 VM 数据，以自己的寄存器、捕获单元和指令分派循环执行。宿主从实际 GG 的全局表复制出访客环境：所有标准库表、全局函数和 `gg` 原样可见，`_G` 指向访客自己的全局表；全局读写留在访客环境，库表仍是真实活对象。项目模块使用私有缓存并同步写入 `package.loaded`；未命中的 `require` 下沉到 GG 原始 `require`。VM 的执行循环从不把解码后的访客程序交给 `load`；标准库的 `load/loadfile/dofile` 则按 GG 真实能力开放，脚本主动加载的动态代码属于宿主原生执行，不受 VM 保护。

## 支持范围

| 能力 | 当前范围 |
| --- | --- |
| Lua 语句 | 局部变量、项目内定义的全局变量与函数、条件、短路、循环、跳转、表、方法、闭包、递归、尾调用、可变参数和多返回值 |
| 运算 | 算术、比较、拼接、长度、整除及 GG 位运算。运算本身由运行时的 Lua 运算符执行，沿用项目编译器的数值字面量处理 |
| 项目模块 | `require` 支持动态模块名、项目内模块、标准库模块和宿主原始 `require` 回退。项目模块有私有加载缓存并写入 `package.loaded`，运行时检测循环加载；未使用的项目模块同样会被检查/打包 |
| 基础全局 | 完整 36 项：`_G _VERSION assert assert2 bit32 collectgarbage debug dofile error getmetatable gg io ipairs load loadfile math next os package pairs pcall print rawequal rawget rawlen rawset require select setmetatable string table tonumber tostring type utf8 xpcall` |
| GG | **GG 101.1 注册的完整 `gg` 表**：73 个可调用入口和 69 个常量/环境字段，共 142 个成员；包括搜索/筛选、结果与内存读写、列表、进程/速度、界面交互、目标信息、网络请求和全部公开常量 |
| math（34） | `abs acos asin atan atan2 ceil cos cosh deg exp floor fmod frexp huge ldexp log max maxinteger min mininteger modf pi pow rad random randomseed sin sinh sqrt tan tanh tointeger type ult` |
| string（17） | `byte char dump find format gmatch gsub len lower match pack packsize rep reverse sub unpack upper` |
| table（7） | `concat insert move pack remove sort unpack` |
| io（13） | `close flush input lines open output popen read stderr stdout tmpfile type write`，是 GG 实际提供的安全包装表 |
| os（11） | `clock date difftime execute exit getenv remove rename setlocale time tmpname`，权限与拦截规则由 GG 的 `OsLibSafe` 决定 |
| debug（16） | `debug gethook getinfo getlocal getmetatable getregistry getupvalue getuservalue sethook setlocal setmetatable setupvalue setuservalue traceback upvalueid upvaluejoin`；栈/闭包内省看到的是 VM 宿主闭包，不等同原始访客源码位置 |
| bit32（12） | `arshift band bnot bor btest bxor extract lrotate lshift replace rrotate rshift` |
| utf8（6） | `char charpattern codepoint codes len offset` |
| package（7） | `config loaded loadlib path preload searchers searchpath`，与真实 GG 的包系统共享表 |
| vmp | `searchGroup editAll decoyTransactions`（实验性抗还原原语，见下节） |

所有标准库都是**完整、可当值传递的真实表**：可以 `local s=string`、`local f=math.floor`、`math[name](x)`、把库表/函数作为参数或返回值、改写全局变量和库表成员；未知 `gg` 字段与普通 Lua 一样返回 `nil`，不再在导出时被拒绝。全局和库成员清单由真机官方 GG 101.1 的实际环境枚举得到，测试资源 `app/src/test/resources/gg_101_1_lua_env.txt` 保存独立清单；`gg` 注册表快照在 `gg_101_1_gg_members.txt`，但它只作覆盖审计，不再是限制成员访问的白名单。**官方 101.1 没有 `coroutine` 全局**，所以不额外注入；若宿主实际提供，环境复制会按真实表暴露。`LANGUAGE` 同样不在 101.1 实际表中。

`load/loadstring/loadfile/dofile` 中官方 101.1 实际注册的是 `load/loadfile/dofile`（没有 `loadstring`）。VM 包装 `load/loadfile/dofile`，默认把访客环境传给加载器，使动态代码能看到同样的全局/库；这保证兼容性，但动态编译的代码由宿主原生 Lua 执行，不再具备 VM 的指令级保护，也可能被 GG 的 Disassemble/加载转储记录。发布脚本不要用它加载核心保密代码。`io/os/debug/package` 的行为与权限取决于官方 GG 的原始库：VM 不增加也不放宽其沙箱，直接调用文件/系统/调试功能的风险由脚本自行承担。

### GG 接口覆盖

- **调用原样转发**：`gg` 是实际 GG 的 `gg` 表，VM 不再做编译期成员白名单；动态字段、未知字段（正常返回 nil）、传递整表和重新赋值都按普通 Lua 语义处理。调用、参数和返回值走宿主 Lua 的正常路径。搜索筛选（`searchNumber/refineNumber/searchAddress/refineAddress/startFuzzy/searchFuzzy/searchPointer`）、结果与内存（`getResults/getSelectedResults/setValues/getValues/getValuesRange/editAll/clearResults/removeResults/loadResults`）、范围、列表、页面/UI 按钮、进程与速度、`dumpMemory/copyMemory/allocatePage`、`makeRequest/saveVariable/bytes/disasm` 等全部可调用。
- **常量和环境字段**：全部 `TYPE_*`、`SIGN_*`、`REGION_*`、`LOAD_*`、`SAVE_*`、`POINTER_*`、`PROT_*`、`TAB_*`、`ASM_*`、`DUMP_SKIP_SYSTEM_LIBS`、`FREEZE_*`，以及 `VERSION/VERSION_INT/BUILD/PACKAGE/ANDROID_SDK_INT/FILES_DIR/CACHE_DIR/EXT_*` 都可直接读取。当前 101.1 表没有 `LANGUAGE`，因此不再把它列为支持成员。
- **别名和遗留入口**：`getSelectedPackage`、`getResultCount`、`internal1/internal2/internal3` 也按 GG 实际注册表开放，分别与 `getTargetPackage/getResultsCount/searchPointer` 等原入口同义或保持官方行为。`internal*` 是未承诺稳定的入口，不建议业务脚本依赖；`internal2` 作用在 VM 闭包上只能 dump 到 VM 宿主闭包，不能用来取回原业务指令。
- **调试定位接口**：`getFile/getLine` 保持可调用，但位置反映外层宿主执行，不再对应原源码文件/行号；这是需要剥离调试信息和 VM 执行的预期结果。
- **能力不是保证**：注册表覆盖表示成员可经 VM 取到并调用实际 GG API。API 能否成功仍由真机上的 GG 版本、root/框架、目标进程、权限、参数和返回错误决定；桥接失败会按原 GG API/Lua 错误传播，不伪造返回值。

总源码与编码前的中间表示各限 512 KiB，最多 64 个项目模块、48 层嵌套函数、48,000 条输入指令。仍未支持自定义 `_ENV`、需要扩展指令字的超大表构造（源码中的 25,600 项单次构造会触发该限制；数百项的表和分段初始化可正常使用）和非有限数字常量，遇到会停止导出。普通脚本的运行和编辑器调试没有这些 VM 限制。

## 抗日志还原原语 `vmp`（实验性）

VM 宿主额外提供一个 **受保护脚本内部可调用**的 `vmp` 表，用于对 `searchNumber/editAll` 这类高价值日志做混淆。它**不是**对原 `gg` 表的透明替换：只有显式调用 `vmp.*` 的脚本才使用这些路径，普通 VM 脚本行为不变。已在官方 GG 101.1（MI 8、Android 10、x64）上用独立靶场 App 和受保护脚本完成端到端验证，见下节“真机校准记录”；其他 GG 版本、ROM、目标内存布局仍需复测。

```lua
-- 只支持无符号 Byte/Word/Dword；type 传 gg.TYPE_BYTE/WORD/DWORD。
local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
    {bucketBits = 8, maxResults = 100000})
-- hits 是 VM 私有表，每项 {address=起始地址, flags=类型}，只含可写匹配。

vmp.decoyTransactions(3, {type = gg.TYPE_DWORD, tokens = 3})
-- 在临时页中真实执行 searchNumber→getResults→editAll；不会写入真实游戏内存。

local written = vmp.editAll(hits, 5, gg.TYPE_DWORD, {candidates = 4})
-- 通过 copyMemory 从临时页写入命中地址；调用 vmp.editAll 不会产生真实 editAll 日志。
```

### 普通打包的编译期自动降级

`vmp.*` 只在本地 VM 宿主注入。如果脚本引用了全局 `vmp`，打包时却未启用“本地 VM 保护”（包括不加密、只做普通字节码导出，以及选择字符串加密/变量混淆等普通选项），点击导出后会先显示与编辑器相同的 `SheetBuilder` 底部确认弹层：

- **取消导出**：不生成任何文件。
- **同意并降级**：只对本次编译输入做临时处理，原 `.lua` 和模块文件不会写回、不会被改写。

检测使用 LuaJ 编译后的字节码，只识别真正的全局 `vmp` 引用：注释、字符串、局部变量或普通表字段恰好叫 `vmp` 不会误触发。主脚本和项目模块使用与正式导出相同的打包输入，因此只在模块中调用 `vmp.*` 也会被识别。

同意后的普通产物不再包含 VM 的私有实现，而是在编译输入前临时加入普通 GG 适配层（行号不变）；未加密完整包里的 `_source.lua` 仍是未改动的原文。降级对应关系：

| 原调用 | 普通打包下的行为 |
| --- | --- |
| `vmp.searchGroup(pattern, type, options)` | `gg.searchNumber(pattern, type)` + `gg.getResults(maxResults)`，按 GG 返回的记录筛出首 token、去重并按可写范围过滤，返回同样形状的 `{address, flags}` 表。完整 pattern 会出现在 GG 日志中。 |
| `vmp.editAll(hits, value, type, options)` | 对 `hits` 中的地址逐个准备 `{address, flags, value}`，用普通 `gg.setValues` 写入并返回写入数量；不再使用 arena、随机候选或 `copyMemory`。 |
| `vmp.decoyTransactions(count, options)` | 不执行假搜索/假编辑，直接返回请求的 `count` 以保持脚本原有控制流。 |

降级产物没有任何抗日志还原效果，`gg.searchNumber` 的完整模式、`gg.setValues` 的目标和值都会出现在普通调用日志中。`gg.searchNumber` 原样透传的普通调用、编辑器“仅编译检查”和普通运行不在此流程内。编译入口也要求显式同意标志；未同意时直接拒绝普通导出，不会静默生成运行时会因 `vmp` 为 nil 而失败的产物。

### `vmp.searchGroup(pattern, type, options?)`

- `pattern` 是用 `;` 分隔的**精确非负整数**（1～16 个）：纯数字按十进制；`0x..`、数字加 `h` 后缀或含 `a-f` 的 token 按十六进制。例：`"1121;555;0x4f;888"`。不支持范围、通配、小数、负数、模糊/加密/分组后缀，也不支持 QWORD；不符合就报错，不会退回明文搜索。
- `options.bucketBits` 默认 `min(8, 类型位数)`，有效范围 1～位宽。每个真实值被替换成覆盖它的桶范围 `low~high`，例如 Dword 1121 在 8 位桶下是 `1024~1279`；GG 日志里只会出现桶范围，真实完整模式只留在 VM 程序里。
- 它先 `gg.clearResults()`，再调用真实 `gg.searchNumber(coarsePattern, type)`，通过 `gg.getResults(maxResults)` 拿候选，再 `gg.getValues` 读候选地址处的实际数字，由 VM 精确比对和按相邻宽度连接。返回通过精确筛选的私有 `hits`。**真机 GG 的分组搜索结果是逐值记录，不是每组一条**：精确查 6 个值得到 18 条地址记录（3 份副本 × 6 个值）。实现只把 `value` 等于首个 token 的记录当作起始候选；没有 `value` 的 mock/分组头形态则整条保留，以兼容两种接口形态。
- **只返回可写命中。** 真机进程里同一初始序列会同时出现在 ELF 文件映射的 `r--p`、`r-xp` 页和真正的 `rw-p` 数据页；后者的值才对应活变量。`searchGroup` 使用 `gg.getRangesList()` 的 `type` 是否含 `w` 过滤，本机把 3 个精确候选收窄为 1 个。mock 没有 `getRangesList()` 时不做范围过滤。不要手写只读地址绕过这层过滤：本机看到 `gg.copyMemory` 对只读文件页也返回 `true`（只改私有 COW 副本），不会改变活变量。
- **会泄露的内容：** 日志有桶范围、粗搜索原始记录数/注释、`getValues` 的请求地址和条数。`options.maxResults` 默认 **100000**（1～100000），限制的是 GG 返回的原始逐值记录数；实现会在取到的记录数达到该上限时直接报错（避免悄悄截断导致漏结果），此时应降低 `bucketBits` 或提高上限后重试。实测 6 个 DWORD、8 位桶、全范围搜索得到约 1.88 万条原始记录，粗搜索约 10 秒；过滤后仅为首个 token 的 7 个候选各发 6 个 `getValues` 请求（共 42 个），不是对上万条逐一读取。其他进程/桶宽的性能和上限需复测。

### `vmp.editAll(hits, value, type, options?)`

- 仅支持无符号 Byte/Word/Dword 整数。`hits` 必须是 `vmp.searchGroup` 返回的私有表（或同形 `{address=…}` 表）；它会实际写入这些地址。经 `searchGroup` 返回的表已过滤为可写映射；手写 `hits` 时没有这层保护，可能只改到只读页的私有副本。
- 不调用真实 `gg.editAll("5", …)`，也不把 5 作为完整 Dword 写给目标。它先 `gg.allocatePage(PROT_READ|PROT_WRITE)` 得临时页，在其中准备 `options.candidates`（默认 4，1～16）个随机候选值，用 `gg.setValues` 按 `TYPE_BYTE` 把各候选的字节写入临时页；真正的值随机放在某一个候选槽位，再用 `gg.copyMemory(源槽位, 目标地址, 宽度)` 逐个搬到目标地址。
- **日志形态：** `allocatePage(...)`、若干 `setValues`（地址都在临时页，值是字节片段）、每个目标一条 `copyMemory(随机源地址,目标地址,宽度)`；不会出现目标上的完整整数写入或真实 `editAll` 调用行。直接看日志无法像 `editAll("5",TYPE_DWORD)` 那样一眼读出终值，需要追踪 `copyMemory` 的源缓冲区此前写入的字节。
- **不是保密：** 攻击者追到 `allocatePage` 返回地址（该返回值不打印在日志里但运行环境可知）、解析临时页的 `setValues`/`copyMemory` 来源，或直接读最终目标内存，都能得到终值；目标地址也会出现在 `copyMemory` 行中。它只增加人工/自动关联成本。
- 字节总数受每页假定 4096 字节的限制，不够会自动再申请；本原型不检查 `copyMemory` 返回值、不提供失败恢复或事务回滚。自动命中表的可写过滤不能为手写地址、进程并发退出或保护属性变化兜底。

### `vmp.decoyTransactions(count, options?)`

- `count` 为 1～32，`options.type` 默认 `gg.TYPE_DWORD`，`options.tokens`（2～8，默认随机 3 或 4）。用导出时从随机图片派生的私有 PRNG 生成随机模式，把它写到 arena 临时页，然后真实调用 `gg.clearResults()`、`gg.searchNumber(假模式,type)`、`gg.getResults(1024)`，仅在**全部命中地址都在已分配 arena 内且数量未触顶**时再调用 `gg.editAll(假替换值,type)`。
- 因此日志里会出现多组看起来完整、成功的假 `searchNumber`→`getResults`→`editAll`，且假 `editAll` 真实生效于临时页；若随机模式误中真实游戏内存或结果数量异常，会跳过该轮 `editAll` 并清空结果。`allocatePage` 调用本身仍在日志里，arena 返回地址不打印；熟悉实现者可以动态定位并过滤这些伪事务。
- **调用者需让搜索范围覆盖临时页。** 真机默认 `gg.getRanges()` 为 `262207`，`allocatePage` 新页不在其中时假模式会搜到 0 条并被安全检查跳过。样例先保存旧值，再临时 `gg.setRanges(0x7FFFFFFF)`，结束后 `gg.clearResults()` 并恢复旧值；本原语自身不修改调用者的 ranges 设置。真机全范围下两轮假搜索各找到 3 条、均只位于 arena，`decoyTransactions` 返回 2。
- **会覆盖 GG 当前搜索结果。** `vmp.searchGroup` 的 hits 是 VM 私有表，之后调用 `vmp.editAll` 不依赖 GG 当前结果集，因此本原语可用于保护管线中的任意位置；但同一脚本如果还混用原 `gg.searchNumber/refineNumber/editAll`，应把诱饵放在真实搜索前或所有真实 GG 搜索状态用完之后。不要把它当作对任意脚本无副作用的插入。
- 诱饵数量、随机种子来自本次导出的随机编码，重导会改变序列；对单个产物重跑保持确定。私有的整数 Park-Miller 缩放避免依赖宿主浮点/整除差异，真机曾出现 `vmp_rng / 2147483647` 被截断为 0（详见下节）。它主要干扰“按完整真实事务阅读日志”的自动/人工分析，不改变真实搜索、真实写入、最终内存仍可被动态确认的事实。

对抗日志的能力仅限：真实值不直接出现在 `searchNumber` 参数、真实 `editAll` 不出现、终值不直接出现在一条完整目标写入中，并混入真实成功但作用于临时页的假事务；**不能防内存差分、Hook、动态分析或完整 VM 逆向**。它只保护 `vmp.*` 内部发起的调用；脚本自己的 `print`/`gg.alert`/错误文本/返回值若输出真实值，GG 的调用日志或 logcat 仍会记录这些文本。样例脚本特意只打印 `readBackMatches=true`，不打印替换值或完整模式。解析 `copyMemory` 临时页源字节、动态读最终内存仍可还原真实写入。

### 真机校准记录（2026-12-22）

独立样例在 [samples/vmp-real-check](../samples/vmp-real-check/README.md)：一个无第三方依赖的 Android 靶场 App 把目标序列 `1121;555;79;888;2468;1357` 和同 8 位桶但不应命中的对照序列 `1100;600;100;900;2500;1400` 放在本机库 `.data`，界面每 250 ms 读原生数组。脚本用真实 `LocalLuaVm.compile` 导出为 VM `.luac`，通过官方 GG 101.1（BUILD 16142、x64）浮窗执行，目标为 `com.ggtool.vmpfixture`（PID 9807）。

最终运行结果：`hits=1`、`hitAddress=0x76B5ACCB00`、`decoys=2`、`written=1`、`readBackMatches=true`、`RESULT=PASS`；搜索范围 `262207 → 2147483647 → 262207`。App 独立日志和截图确认 `target[0]` 由 1121 变为 `12648430`，其余五个 target 值和六个同桶 shadow 值全部不变。开启 GG 自带 “Log most script calls” 后拉取的原始调用日志（[out/05-gg-most-script-calls.log.txt](../samples/vmp-real-check/out/05-gg-most-script-calls.log.txt)）显示：

- `gg.searchNumber("1024~1279;512~767;0~255;768~1023;2304~2559;1280~1535", gg.TYPE_DWORD)`，`found: 18834`；后续 `getValues` 共 42 个请求。日志不含完整真实模式，真实 `gg.editAll` 也只出现在两轮假事务里。
- 两轮假事务分别 `setValues` 三个 DWORD 到 `0x77a169e000` 开始的 arena、搜索假模式 `found: 3`、`getResults count: 3`、再 `editAll("假随机值", gg.TYPE_DWORD)`；真实目标上没有真实 `editAll`。
- 正式写入是一次 `setValues`：16 个 `TYPE_BYTE` 条目都在 arena（`0x77a169e018..0x77a169e027`）；真实值所在槽位 `0x77a169e018` 的四个字节是 `238,255,192,0`（按小端组成 `0x00C0FFEE`），随后唯一一条 `gg.copyMemory(0x77a169e018, 0x76b5accb00, 4)`。日志中没有 `12648430` 或完整终值；样例的诊断文本也未输出它。

真机首轮暴露并修复了 JVM LuaJ mock 看不出的差异，均有对应回归测试或真机复测：

1. **数值文本格式不同。** GG 会把整数输出成 `1024.0`，并拒绝该搜索语法；桌面 LuaJ 的 `string.format("%.0f",1024)` 也返回 `1024.0`。`vmp_number` 改为纯整数逐位生成十进制字符串（覆盖到 `4294967295`）。
2. **分组结果展开为逐值记录。** 真机 `getResults` 对 6 个值的精确查询返回 18 条而非 3 条；粗查返回约 1.88 万条。`searchGroup` 增加首 token 记录筛选、原始上限默认调为 100000，并加入 GG-shaped mock 的 `realShape` 回归用例。
3. **同一初值存在只读/可执行副本。** `getRangesList` 确认 3 个精确起始地址分别位于 `Cd/r--p`、`Xa/r-xp`、`Cd/rw-p`，只有第三个是活数据；`copyMemory` 对前两者也报告 `true`。因此按可写范围过滤，并新增只读副本回归用例。
4. **宿主整除会截断私有随机比例。** 真机 `vmp_rng / 2147483647` 得到 0，导致假模式退化到 `1;1;1`、安全判断跳过全部诱饵（首轮 `decoys=0`）。私有 PRNG 改为纯整数缩放后，同一真机产物重跑得到 `decoys=2`，两轮假模式均为独立随机值。

验证边界：这是一个固定版本、单台设备、单轮主路径的端到端验收；没有覆盖其他 GG 版本、32 位目标、ROM、高并发内存变化或长时间压力。GG 的 “Log most script calls” 等调试选项会记录调用实参；样例自身不输出终值，因此最终值只出现在独立靶场 App 中。真机验收产物、截图和原始日志均保存在样例目录。单元测试 `LocalVmHardeningTest` 现为 9 项（原 6 项 + 3 项真机形态/边界回归），全量 **22 套件、165 项测试，0 失败**。

## 保护边界

- 普通反汇编或截获加载文件会得到固定宿主和编码数据。原始业务指令表及常量池不会作为 GG 原生业务函数出现。宿主自身的数字、字符串、库名及操作符仍可见，可能与业务使用的通用字面量重合。
- 该模式提高直接静态还原和仅靠日志推导源码的成本。掩码与解释器公开，懂格式的人可以离线解码和分析中间表示。切勿在脚本中内置长期密钥、凭据或个人数据。
- 执行时内存中会出现解码后的指令、常量和中间值。无法防止内存转储、Hook、修改宿主、专门的动态分析或人工重建逻辑。
- 真实 GG 接口的名称、参数和行为仍可能被记录。输出、错误消息以及其他被环境记录的库调用也可能暴露数据。未显式调用 `vmp.*` 时不添加诱饵、不干预日志、不修改 GG 或脚本文件；主动使用 `vmp` 时的日志形态和边界见上节。
- `io/os/package/debug` 已按真实 GG 表开放，不能把该 VM 当作不可信脚本的安全沙箱。`debug.getinfo/getlocal/traceback` 等内省会看到 VM 宿主的闭包与调用帧，不保证还原原 Lua 行号；`string.dump` 作用于 VM 函数得到的是宿主闭包字节码，不是业务原型。恶意使用 `debug.setlocal/setupvalue/sethook` 或改写宿主库可能破坏本次执行结果。
- 会增加体积、启动耗时和内存开销。错误位置指向去掉调试信息的宿主，不能依赖原始文件名、行号或堆栈字符串。表遍历顺序、带空洞表的长度和不同宿主的数值细节需另行测试。

## 验证方法

在项目根目录运行以下命令。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

- `LocalLuaVmTest` 对照原脚本与保护产物。检查闭包、开放参数与返回、跳转、二进制字符串、大整数位运算、模块缓存和 GG 模拟调用。重复调用同一产物，比较 130 组参数的分支结果和日志。
- GG 覆盖测试：独立清单逐项对照 142 个成员；对全部 73 个可调用入口检查 VM 调用分派；另有带状态的 GG 模拟器执行 `searchNumber → refineNumber → getResults → getValues → setValues → addListItems/getListItems` 的完整内存读写流程，校验返回值和调用记录与未保护源码一致。
- Lua 环境覆盖测试：真机采集的 `app/src/test/resources/gg_101_1_lua_env.txt` 清单逐项核对基础全局与 `string/table/math/io/os/debug/bit32/utf8/package` 成员类型；桌面 JVM 缺少的 Android 端 `utf8` 成员以同类型占位符核对桥接，真实函数行为由真机测试验证。行为用例覆盖库表当值传递、动态成员下标、全局读写、`raw*/setmetatable`、随机种子、`string.pack/unpack`、`table.move/pack`、`bit32`、`utf8`、`debug.getinfo/traceback`，以及用 `io.open → write → read → close` 和 `os.remove` 读写临时文件；另验证 `load`、标准库 `require` 回退、项目模块 `package.loaded` 和运行时循环加载报错。
- 静态检查对比两段不同业务的输出，要求宿主函数树与指令序列一致，只有一个字符串常量发生变化。另检查标记字符串、独特数值常量、原指令段和完整业务 chunk 未直接出现。损坏编码数据时不得执行样例中的 GG 调用。
- `LocalVmExportTest` 在 Android 上点选现有导出弹窗，检查互斥、错误路径和 APK 运行库打包，并分别执行单文件和 ZIP 内的模块样例。
- 使用测试资源 `app/src/test/resources/gg_local_vm_probe.lua`。JVM 测试会在 `app/build/reports/local-vm/gg_local_vm_probe.luac` 生成一份保护产物。若产物已被清理，可给单测命令添加 `--rerun-tasks`。每次导出使用新的掩码，文件摘要会变化。
- 将该文件交给官方 GG 直接执行。样例只做本地计算并调用 `gg.toast` 和 `gg.alert`，不需要访问目标应用。以 `Local VM PASS` 和数值 135 为通过条件。弹窗直接拼接计算结果，保留宿主给出的数字文本。

### Mi 8 真机记录

用户在 GG 101.1 中运行由 `20665f4` 对应实现生成的 `ggtool_local_vm_135_a.luac`，反馈弹窗为 `Local VM PASS | 135.0 | GG 101.1`。该份文件的 SHA-256 为 `eae0b4a521f0115a1455c79c66a3bfcc7e7368dfe50d08deceaccf2e5f1cddf9`。

样例在弹窗前执行了 `assert(threshold == 135, "threshold")`。通过说明闭包、循环、带空位的多返回值、整除、位运算、字节字符串和阈值计算等样例断言均成立。本地 LuaJ 模拟的拼接结果为 `135`，真机为 `135.0`。本次未在同一台 GG 上对照未保护源码的输出，尚不能确定文本差异来自哪一步，也不能据此推断所有脚本的数值类型和文本输出都一致。

### 完整 `gg` 接口补齐后的真机复测（2026-12-22）

- 环境：MI 8、Android 10（SDK 29）、官方 GameGuardian 101.1（BUILD 16142），使用当前工作区代码生成并由 GG 直接执行的 VM `.luac`。为避免碰第三方数据，GG 的目标进程选为测试用的悠然GG助手自身（`mituran.gglua.tool`）；测试结束后已切回原先的微信目标、停止助手并清理临时文件。
- 只读/环境接口：VM 成功读到 `VERSION=101.1`、`VERSION_INT=10101`、`BUILD=16142`、`ANDROID_SDK_INT=29`、`TYPE_DWORD=4`、`getRanges()=262207`、`getRangesList()` 2234 项、`getTargetInfo().packageName` 与 `getTargetPackage()`、`getSpeed()=1.0`、`isVisible()=true`、`isProcessPaused()=false`、`bytes("ABC")={65,66,67}`、`getLocale()="zh_CN"`、`numberToLocale(1234)="1234"`、`isPackageInstalled("catch_.me_.if_.you_.can_")=true`；`getFile/getLine` 可调用且分别返回 string/number。
- 内存与搜索：对 `gg.allocatePage(PROT_READ | PROT_WRITE)` 返回的测试进程自有页执行 `setValues` 写入 `0x11223344`、`getValues` 读回 `287454020`、`copyMemory` 复制后副本读回同值；`searchNumber` 命中占用页内唯一哨兵 `0x13572468`，`getResultsCount/getResults/getResultCount` 均得到 1 条，`getSelectedResults` 返回 1 条，`refineNumber` 后仍为 1 条，`editAll` 后读回 `0x24681357`（`610800471`），脚本结束前恢复了原范围并清空结果。搜索时使用完整正值范围掩码才能让 GG 搜索到该 mmap 页；只把页地址传给 `searchNumber` 而范围掩码不含该页时 `return=true` 但 `count=0`，属于 GG 的范围筛选语义。`gg.editAll` 之前必须重新调用 `gg.getResults`，否则 GG 自身报 “You must call gg.getResults before calling gg.editAll.”；按真实 API 约束修正探针后通过。
- 列表/范围/保存：`getValuesRange` 返回表；`getActiveTab()=1`、`getSelectedElements()` 为空表；在列表原本为空时 `addListItems` 加入两条临时项后 `getListItems` 为 2 条、`getSelectedListItems` 返回表，`removeListItems` 后为 1 条，`clearList` 后为 0；`saveVariable` 成功在 `/sdcard/Download` 写出可拉取的文本，脚本结果弹窗和 logcat 也分别验证了汇总。
- 范围：真机覆盖的是无破坏性的代表性 API（检索/筛选、读取/写入/复制、结果计数/别名/选中结果、列表全流程、范围查询、环境信息等）；未在真机调用会终止进程、变速、跳转时间、联网、内存转储或需要人工交互的接口。完整的 142 个成员可读性和 73 个入口分派由 JVM 覆盖测试逐项验证，不能把本次真机抽测写成全部 73 个接口都已逐一在真机成功调用。

### 完整 Lua 标准库补齐后的真机复测（2026-12-22）

- 同一台 MI 8、Android 10、官方 GG 101.1 上，VM 版 `05_stdlib_env.lua` 枚举出的 36 个全局、`string` 17、`table` 7、`math` 34、`io` 13、`os` 11、`debug` 16、`bit32` 12、`utf8` 6、`package` 7，以及 `package.loaded` 和 142 个 `gg` 成员的名称/类型，与未保护的普通 Lua 脚本在相同真机枚举的结果逐项一致（普通脚本额外打印 `[coroutine]=nil`，VM 环境没有该键；官方 GG 本来就没有 coroutine）。
- VM 版 `06_stdlib_behavior.lua` 真实执行并写出：`string` 全部成员出现且 `string.pack("<I4",0x12345678)` 长度/定点长度/解包值为 `4:4:305419896`，`string.dump(function)` 返回 string；`table.move` 可用、`table.pack(1,nil,3)` 保留 `n=3` 和 nil 洞、`table.sort` 正常；`math.type(1)="integer"`、`math.ult(1,2)=true`、`math.tointeger("12")=12`、最大/最小整数为 64 位；`math.randomseed(123)` 后两次首值一致；`bit32` 全部代表性结果正确；`utf8.len/codepoint/char/codes/offset/charpattern` 全部成功（`utf8.len("中A")=2`、`codepoint=20013`、`utf8.offset=4`）。
- 基础/元表/全局：`_G._G==_G` 为 true、`_VERSION` 为 `Lua 5.3 (with Luaj 3.0.1)`、`assert2` 是 function；`rawget/rawset/rawequal/rawlen/setmetatable/getmetatable` 行为正确；可新建并在 `_G` 中读取普通全局，`math["floor"]` 动态访问成功，`collectgarbage("count")` 返回 number。
- 调试/包/IO/OS/动态加载：`debug.getinfo/getlocal/sethook/upvaluejoin` 等均为 function，`debug.getinfo(function...,"S")` 返回 `table:Lua`，`debug.traceback` 返回 string；`package.loaded.string==string`，`require("string")` 返回库表且 `require("string").upper("req")="REQ"`；VM 内 `io.open("/sdcard/Download/vm_io_probe.txt","w")` 成功，写入 `io-bridge-ok` 后重新读取一致，`io.type` 显示 `userdata`，关闭后返回 `closed file`，`io.stdout/stderr` 均非 nil，`os.remove` 返回 true；`os.time/clock/difftime/date/getenv/tmpname` 可调用；`load("return 6*7")` 返回函数并得到 42。
- 未在真机执行有破坏性的 `os.execute/os.exit`、`io.popen`、`package.loadlib`、`processKill` 等；其函数成员可访问性已由环境清单核对。上条“完整 gg 接口”真机记录见前一节；本次新增的标准库补齐未改变日志边界：真实 `gg`/`io` 等调用仍可能被运行环境记录，`load/loadfile/dofile` 主动加载的动态代码由宿主原生执行，不在 VM 指令保护内。
