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

所有标准库都是**完整、可当值传递的真实表**：可以 `local s=string`、`local f=math.floor`、`math[name](x)`、把库表/函数作为参数或返回值、改写全局变量和库表成员；未知 `gg` 字段与普通 Lua 一样返回 `nil`，不再在导出时被拒绝。全局和库成员清单由真机官方 GG 101.1 的实际环境枚举得到，测试资源 `app/src/test/resources/gg_101_1_lua_env.txt` 保存独立清单；`gg` 注册表快照在 `gg_101_1_gg_members.txt`，但它只作覆盖审计，不再是限制成员访问的白名单。**官方 101.1 没有 `coroutine` 全局**，所以不额外注入；若宿主实际提供，环境复制会按真实表暴露。`LANGUAGE` 同样不在 101.1 实际表中。

`load/loadstring/loadfile/dofile` 中官方 101.1 实际注册的是 `load/loadfile/dofile`（没有 `loadstring`）。VM 包装 `load/loadfile/dofile`，默认把访客环境传给加载器，使动态代码能看到同样的全局/库；这保证兼容性，但动态编译的代码由宿主原生 Lua 执行，不再具备 VM 的指令级保护，也可能被 GG 的 Disassemble/加载转储记录。发布脚本不要用它加载核心保密代码。`io/os/debug/package` 的行为与权限取决于官方 GG 的原始库：VM 不增加也不放宽其沙箱，直接调用文件/系统/调试功能的风险由脚本自行承担。

### GG 接口覆盖

- **调用原样转发**：`gg` 是实际 GG 的 `gg` 表，VM 不再做编译期成员白名单；动态字段、未知字段（正常返回 nil）、传递整表和重新赋值都按普通 Lua 语义处理。调用、参数和返回值走宿主 Lua 的正常路径。搜索筛选（`searchNumber/refineNumber/searchAddress/refineAddress/startFuzzy/searchFuzzy/searchPointer`）、结果与内存（`getResults/getSelectedResults/setValues/getValues/getValuesRange/editAll/clearResults/removeResults/loadResults`）、范围、列表、页面/UI 按钮、进程与速度、`dumpMemory/copyMemory/allocatePage`、`makeRequest/saveVariable/bytes/disasm` 等全部可调用。
- **常量和环境字段**：全部 `TYPE_*`、`SIGN_*`、`REGION_*`、`LOAD_*`、`SAVE_*`、`POINTER_*`、`PROT_*`、`TAB_*`、`ASM_*`、`DUMP_SKIP_SYSTEM_LIBS`、`FREEZE_*`，以及 `VERSION/VERSION_INT/BUILD/PACKAGE/ANDROID_SDK_INT/FILES_DIR/CACHE_DIR/EXT_*` 都可直接读取。当前 101.1 表没有 `LANGUAGE`，因此不再把它列为支持成员。
- **别名和遗留入口**：`getSelectedPackage`、`getResultCount`、`internal1/internal2/internal3` 也按 GG 实际注册表开放，分别与 `getTargetPackage/getResultsCount/searchPointer` 等原入口同义或保持官方行为。`internal*` 是未承诺稳定的入口，不建议业务脚本依赖；`internal2` 作用在 VM 闭包上只能 dump 到 VM 宿主闭包，不能用来取回原业务指令。
- **调试定位接口**：`getFile/getLine` 保持可调用，但位置反映外层宿主执行，不再对应原源码文件/行号；这是需要剥离调试信息和 VM 执行的预期结果。
- **能力不是保证**：注册表覆盖表示成员可经 VM 取到并调用实际 GG API。API 能否成功仍由真机上的 GG 版本、root/框架、目标进程、权限、参数和返回错误决定；桥接失败会按原 GG API/Lua 错误传播，不伪造返回值。

总源码与编码前的中间表示各限 512 KiB，最多 64 个项目模块、48 层嵌套函数、48,000 条输入指令。仍未支持自定义 `_ENV`、需要扩展指令字的超大表构造（源码中的 25,600 项单次构造会触发该限制；数百项的表和分段初始化可正常使用）和非有限数字常量，遇到会停止导出。普通脚本的运行和编辑器调试没有这些 VM 限制。

## 保护边界

- 普通反汇编或截获加载文件会得到固定宿主和编码数据。原始业务指令表及常量池不会作为 GG 原生业务函数出现。宿主自身的数字、字符串、库名及操作符仍可见，可能与业务使用的通用字面量重合。
- 该模式提高直接静态还原和仅靠日志推导源码的成本。掩码与解释器公开，懂格式的人可以离线解码和分析中间表示。切勿在脚本中内置长期密钥、凭据或个人数据。
- 执行时内存中会出现解码后的指令、常量和中间值。无法防止内存转储、Hook、修改宿主、专门的动态分析或人工重建逻辑。
- 真实 GG 接口的名称、参数和行为仍可能被记录。输出、错误消息以及其他被环境记录的库调用也可能暴露数据。不添加诱饵、不干预日志、不修改 GG 或脚本文件。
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
