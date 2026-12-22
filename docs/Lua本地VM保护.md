# Lua 本地 VM 保护 v1

这是一个离线导出原型，适用于本地计算、参数校验、交互式选择等脚本。接收方只需要兼容项目 GG 字节码的 GameGuardian。执行不依赖助手、网络服务、外置密钥或其他文件。

## 使用

1. 在 Lua 编辑器中打开项目入口，选择「导出字节码(.luac)」或「导出完整编译包」。
2. 打开「启用脚本加密」和「管理加密选项」，在「编译保护」中选中「本地 VM 保护」。也可以搜索 `local_vm`。
3. 点击「完成」，确认摘要只有「本地 VM 保护」后导出。单文件可交给 GG 直接运行。ZIP 请先解压，再运行 `protected_compiled.luac`。另外两个条目 `README.txt` 和 `encryption_info.txt` 是固定说明。
4. 先在目标 GG 版本上用非敏感输入验收，保留自己的原始项目。VM 文件不能当作工程备份或源码调试文件。

总开关默认关闭。VM 需要主动选择，可以另存命名方案或导入 `GGLUA/1:local_vm`，不会覆盖上次使用的普通加密项。选中 VM 会替换普通加密项，改选普通项会退出 VM。两种模式混写的配置拒绝导入。**关闭加密时，普通编译包仍然包含源码。**

## 从源码到解释执行

1. 助手用项目已有的 `LuaC.ggInstance` 分别编译入口和有效的 `modules/<名称>.lua`，检查所有子函数和模块。编译时不运行用户代码。检查失败时显示单元、可用的行号及原因，停止导出。
2. `VmImage` 将寄存器指令转换为自己的 29 种操作。比如移动与加载常量共用复制操作，算术与位运算使用操作子类型，跳转使用绝对目标，库成员读取合并为受限字段访问。寄存器和常量使用不同符号的索引，参数按变长整数编码。常量、闭包捕获关系和函数树按 VM 格式存储。格式里没有业务 Lua 原生指令字、局部变量调试名、注释、行号或源文件路径。
3. 程序按字节进行随机可逆编码，每个字节有一个随机掩码和一个异或结果。两者随文件一起分发。Adler-32 用于在业务执行前发现意外损坏，不提供防篡改认证。
4. `LocalLuaVm` 只将固定的纯 Lua 解释器编译为 GG 可加载的字节码。编码程序替换宿主的一个二进制字符串常量，再去除调试信息。不把业务源码拼入解释器，不在 ZIP 中使用原文件名。检查和编译成功后才通过 `NewOutput` 发布，遇到同名文件会拒绝覆盖。
5. GG 加载一次宿主。宿主在内存里解析 VM 数据，以自己的寄存器、捕获单元和指令分派循环执行。项目模块使用私有缓存。无需 `load`、`loadfile`、`dofile`、`string.dump`、外部 `require` 或 `package`。程序不会把业务代码重新提交给 GG 加载器。

## 支持范围

| 能力 | 当前范围 |
| --- | --- |
| Lua 语句 | 局部变量、项目内定义的全局变量与函数、条件、短路、循环、跳转、表、方法、闭包、递归、尾调用、可变参数和多返回值 |
| 运算 | 算术、比较、拼接、长度、整除及 GG 位运算。运算本身由运行时的 Lua 运算符执行，沿用项目编译器的数值字面量处理 |
| 项目模块 | 直接调用 `require("模块名")`。仅限项目内的有效模块，拒绝动态模块名、缺失模块和循环依赖。包括未引用的模块也要能通过检查 |
| 基础全局 | `assert error ipairs next pairs pcall print select tonumber tostring type xpcall _VERSION` |
| GG | `toast alert choice multiChoice prompt isVisible setVisible sleep VERSION VERSION_INT BUILD LANGUAGE TYPE_BYTE TYPE_WORD TYPE_DWORD` |
| math | `abs acos asin atan atan2 ceil cos cosh deg exp floor fmod frexp huge ldexp log max min modf pi pow rad random randomseed sin sinh sqrt tan tanh` |
| string | `byte char find format gmatch gsub len lower match rep reverse sub upper` |
| table | `concat insert pack remove sort unpack` |
| vmp | `searchGroup editAll decoyTransactions`（实验性抗还原原语，见下节） |

库字段应直接写为 `gg.toast`、`math.floor` 等。可以保存得到的函数。直接传递整个宿主库、动态查找库字段、重写内置全局、访问 `_ENV` 或 `_G`、动态加载、调试接口、协程、文件和系统接口均不在支持范围内。未列出的 GG 调用也会拒绝导出。宿主必须实际提供所用库成员。检查针对编译后的访问方式，不能静态判断所有动态值的类型和行为。

总源码与编码前的中间表示各限 512 KiB，最多 64 个项目模块、48 层嵌套函数、48,000 条输入指令。需要扩展指令字的超大表构造、无法直接寻址的库成员常量和非有限数字常量会被拒绝。普通脚本的运行和编辑器调试没有这些 VM 限制。

## 实验性抗日志还原原语 `vmp`

VM 宿主额外提供一个 **受保护脚本内部可调用**的 `vmp` 表，用于对 `searchNumber/editAll` 这类高价值日志做混淆。它**不是**对原 `gg` 表的透明替换：只有显式调用 `vmp.*` 的脚本才使用这些路径，普通 VM 脚本行为不变。当前仅在 JVM mock 中通过语义测试，尚未在官方 GG 真机上验收；依赖的 GG API、分组范围语法、临时页是否被搜索范围覆盖都需要真机校准。

```lua
-- 只支持无符号 Byte/Word/Dword；type 传 gg.TYPE_BYTE/WORD/DWORD。
local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
    {bucketBits = 8, maxResults = 2000})
-- hits 是 VM 私有表，每项 {address=起始地址, flags=类型}；原具体值不交给 GG。

vmp.decoyTransactions(3, {type = gg.TYPE_DWORD, tokens = 3})
-- 在临时页中真实执行 searchNumber→getResults→editAll；不会写入真实游戏内存。

local written = vmp.editAll(hits, 5, gg.TYPE_DWORD, {candidates = 4})
-- 通过 copyMemory 从临时页写入命中地址；调用 vmp.editAll 不会产生真实 editAll 日志。
```

### `vmp.searchGroup(pattern, type, options?)`

- `pattern` 是用 `;` 分隔的**精确非负整数**（1～16 个）：纯数字按十进制；`0x..`、数字加 `h` 后缀或含 `a-f` 的 token 按十六进制。例：`"1121;555;0x4f;888"`。不支持范围、通配、小数、负数、模糊/加密/分组后缀，也不支持 QWORD；不符合就报错，不会退回明文搜索。
- `options.bucketBits` 默认 `min(8, 类型位数)`，有效范围 1～位宽。每个真实值被替换成覆盖它的桶范围 `low~high`，例如 Dword 1121 在 8 位桶下是 `1024~1279`；GG 日志里只会出现桶范围，真实完整模式只留在 VM 程序里。
- 它先 `gg.clearResults()`，再调用真实 `gg.searchNumber(coarsePattern, type)`，通过 `gg.getResults(maxResults)` 拿候选，再 `gg.getValues` 读候选地址处的实际数字，由 VM 精确比对和按相邻宽度连接。返回通过精确筛选的私有 `hits`。
- **会泄露的内容：** 日志有桶范围、粗搜索结果数量/注释、`getValues` 的请求地址和条数。候选数量随桶宽迅速增长；实现会在候选数达到 `maxResults` 时直接报错（避免悄悄截断导致漏结果），此时应降低 `bucketBits` 或分块/提高上限后重试。真实设备需要测试性能与 GG 搜索结果上限。

### `vmp.editAll(hits, value, type, options?)`

- 仅支持无符号 Byte/Word/Dword 整数。`hits` 必须是 `vmp.searchGroup` 返回的私有表（或同形 `{address=…}` 表）；它会实际写入这些地址。
- 不调用真实 `gg.editAll("5", …)`，也不把 5 作为完整 Dword 写给目标。它先 `gg.allocatePage(PROT_READ|PROT_WRITE)` 得临时页，在其中准备 `options.candidates`（默认 4，1～16）个随机候选值，用 `gg.setValues` 按 `TYPE_BYTE` 把各候选的字节写入临时页；真正的值随机放在某一个候选槽位，再用 `gg.copyMemory(源槽位, 目标地址, 宽度)` 逐个搬到目标地址。
- **日志形态：** `allocatePage(...)`、若干 `setValues`（地址都在临时页，值是字节片段）、每个目标一条 `copyMemory(随机源地址,目标地址,宽度)`；不会出现目标上的完整整数写入或真实 `editAll` 调用行。直接看日志无法像 `editAll("5",TYPE_DWORD)` 那样一眼读出终值，需要追踪 `copyMemory` 的源缓冲区此前写入的字节。
- **不是保密：** 攻击者追到 `allocatePage` 返回地址（该返回值不打印在日志里但运行环境可知）、解析临时页的 `setValues`/`copyMemory` 来源，或直接读最终目标内存，都能得到终值；目标地址也会出现在 `copyMemory` 行中。它只增加人工/自动关联成本。
- 字节总数受每页假定 4096 字节的限制，不够会自动再申请；调用前应确认 `copyMemory` 可写目标（只读页等失败无法回滚，本原型不提供事务回滚）。`copyMemory` 失败时返回值/日志未做错误恢复，用于生产前需按目标环境验证。

### `vmp.decoyTransactions(count, options?)`

- `count` 为 1～32，`options.type` 默认 `gg.TYPE_DWORD`，`options.tokens`（2～8，默认随机 3 或 4）。用导出时从随机图片派生的私有 PRNG 生成随机模式，把它写到 arena 临时页，然后真实调用 `gg.clearResults()`、`gg.searchNumber(假模式,type)`、`gg.getResults(1024)`，仅在**全部命中地址都在已分配 arena 内且数量未触顶**时再调用 `gg.editAll(假替换值,type)`。
- 因此日志里会出现多组看起来完整、成功的假 `searchNumber`→`getResults`→`editAll`，且假 `editAll` 真实生效于临时页；若随机模式误中真实游戏内存或结果数量异常，会跳过该轮 `editAll` 并清空结果。`allocatePage` 调用本身仍在日志里，arena 返回地址不打印；熟悉实现者可以动态定位并过滤这些伪事务。
- **会覆盖 GG 当前搜索结果。** `vmp.searchGroup` 的 hits 是 VM 私有表，之后调用 `vmp.editAll` 不依赖 GG 当前结果集，因此本原语可用于保护管线中的任意位置；但同一脚本如果还混用原 `gg.searchNumber/refineNumber/editAll`，应把诱饵放在真实搜索前或所有真实 GG 搜索状态用完之后。不要把它当作对任意脚本无副作用的插入。
- 诱饵数量、随机种子来自本次导出的随机编码，重导会改变序列；对单个产物重跑保持确定。它主要干扰“按完整真实事务阅读日志”的自动/人工分析，不改变真实搜索、真实写入、最终内存仍可被动态确认的事实。

对抗日志的能力仅限：真实值不直接出现在 `searchNumber` 参数、真实 `editAll` 不出现、终值不直接出现在一条完整目标写入中，并混入真实成功但作用于临时页的假事务；**不能防内存差分、Hook、动态分析或完整 VM 逆向**。完整测试见 `LocalVmHardeningTest`（GG-shaped mock 的粗桶筛选/诱饵安全/只写临时页/`copyMemory` 写入/访客 RNG 不受污染），真机验收前不要把它当作已通过的 GG 行为保证。

## 保护边界

- 普通反汇编或截获加载文件会得到固定宿主和编码数据。原始业务指令表及常量池不会作为 GG 原生业务函数出现。宿主自身的数字、字符串、库名及操作符仍可见，可能与业务使用的通用字面量重合。
- 该模式提高直接静态还原和仅靠日志推导源码的成本。掩码与解释器公开，懂格式的人可以离线解码和分析中间表示。切勿在脚本中内置长期密钥、凭据或个人数据。
- 执行时内存中会出现解码后的指令、常量和中间值。无法防止内存转储、Hook、修改宿主、专门的动态分析或人工重建逻辑。
- 真实 GG 接口的名称、参数和行为仍可能被记录。输出、错误消息以及其他被环境记录的库调用也可能暴露数据。未显式调用 `vmp.*` 时不添加诱饵、不干预日志、不修改 GG 或脚本文件；主动使用 `vmp` 时的日志形态和边界见上节。
- 会增加体积、启动耗时和内存开销。错误位置指向去掉调试信息的宿主，不能依赖原始文件名、行号或堆栈字符串。表遍历顺序、带空洞表的长度和不同宿主的数值细节需另行测试。此模式不提供运行不可信脚本的安全沙箱。

## 验证方法

在项目根目录运行以下命令。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

- `LocalLuaVmTest` 对照原脚本与保护产物。检查闭包、开放参数与返回、跳转、二进制字符串、大整数位运算、模块缓存和 GG 模拟调用。重复调用同一产物，比较 130 组参数的分支结果和日志。
- 静态检查对比两段不同业务的输出，要求宿主函数树与指令序列一致，只有一个字符串常量发生变化。另检查标记字符串、独特数值常量、原指令段和完整业务 chunk 未直接出现。损坏编码数据时不得执行样例中的 GG 调用。
- `LocalVmExportTest` 在 Android 上点选现有导出弹窗，检查互斥、错误路径和 APK 运行库打包，并分别执行单文件和 ZIP 内的模块样例。
- 使用测试资源 `app/src/test/resources/gg_local_vm_probe.lua`。JVM 测试会在 `app/build/reports/local-vm/gg_local_vm_probe.luac` 生成一份保护产物。若产物已被清理，可给单测命令添加 `--rerun-tasks`。每次导出使用新的掩码，文件摘要会变化。
- 将该文件交给官方 GG 直接执行。样例只做本地计算并调用 `gg.toast` 和 `gg.alert`，不需要访问目标应用。以 `Local VM PASS` 和数值 135 为通过条件。弹窗直接拼接计算结果，保留宿主给出的数字文本。

### Mi 8 真机记录

用户在 GG 101.1 中运行由 `20665f4` 对应实现生成的 `ggtool_local_vm_135_a.luac`，反馈弹窗为 `Local VM PASS | 135.0 | GG 101.1`。该份文件的 SHA-256 为 `eae0b4a521f0115a1455c79c66a3bfcc7e7368dfe50d08deceaccf2e5f1cddf9`。

样例在弹窗前执行了 `assert(threshold == 135, "threshold")`。通过说明闭包、循环、带空位的多返回值、整除、位运算、字节字符串和阈值计算等样例断言均成立。本地 LuaJ 模拟的拼接结果为 `135`，真机为 `135.0`。本次未在同一台 GG 上对照未保护源码的输出，尚不能确定文本差异来自哪一步，也不能据此推断所有脚本的数值类型和文本输出都一致。
