# GGtool C++ 项目工作台 — 真机验收证据

验收机：小米 8（e848a359），Android 10 / API 29 / arm64-v8a，GGtool 与 GGTool Clang 插件
为同调试签名的 debug 构建。测试项目：`CPPstudioQa.`；目标：自有 VMP fixture。

## 结果

| 项目 | 证据 |
| --- | --- |
| 旧 C++ 项目升级为模块工作台 | 01-workbench-top.png；项目配置见 evidence/cpp_project.json |
| 模块 1 和模块 2 分别通过插件编译 | evidence/module-a.so、module-b.so；哈希写入 cpp_project.json |
| 独立导入第三模块 | evidence/module-imported.so；`origin=imported`，字节哈希与模块 B 相同；源码缺失在源码导出中明确列出 |
| 源码和 SO 导出 | evidence/exports-cpp.zip、exports-so.zip（3 个模块与清单） |
| 手机内注入与重签 | injected-fixture-3-modules.apk；apksigner 验证 v3，签名证书 SHA-256=e8e6...；带 3 个模块与运行器 |
| 3 个模块独立调用 | overlay-session.log：A=`MODULE_A:overlay-on rc=0`，B 与导入模块=`MODULE_B:overlay-on rc=3`；B 按约 500ms 重复 |
| 逐模块/总开关 | 04-injected-multi-running.png、05-injected-stopped.png；之前同一构建的测试中关闭 B 后 B 不再 EXEC，OFF 后总 EXEC 数不变 |
| OFF 不卸载库 | maps-after-first-load.txt 与 maps-after-off.txt 均含 3 个 libggm_*.so 和 libggtool_runtime.so |
| 单元测试 | 最终 `:app:testDebugUnitTest` 200 项全通过（前三轮 195 项，含编辑器新增 15；第四轮悬浮窗配置新增 5 项）；`:plugin:testDebugUnitTest` 9 项全通过 |

## 第二轮：真实内存修改验收（memory/）

测试项目：`MemoryLab`；目标仍是 `com.ggtool.vmpfixture`。两个模块由 GGtool 工作台通过
GGTool Clang 0.5.0 编译，核心源文件位于 `samples/cpp-memory-modules/`，使用工作台内置
`ggmemory.h`。

| 检查 | 实际观测（由靶场 `NativeFixture.snapshot()` 独立读取原生数组，不是模块自报） |
| --- | --- |
| 修改前 | `target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400` |
| 总开关 ON 后 | A 写 `ggs_vmp_target[0]=0x00C0FFEE`，B 首次扫描 555 命中并写 `target[1]=777777` |
| 目标原生内存读回 | `target=12648430,777777,79,888,2468,1357 shadow=1100,600,100,900,2500,1400` |
| 靶场 UI | T0 绿色“命中成功：T0 已变为 12648430 (0x00C0FFEE)”；04-after-real-memory-write.png |
| 运行中 RESET | 先回到初始值；约 0.8s 后读回 `target=1121,777777,79,...`。周期 B 自动把 T1 重新冻结，A 是单次所以 T0 保持 RESET 后的 1121 |
| 总开关 OFF/ON | 读回再次为 `12648430,777777,79,...`，A 和 B 的计数从 1 重新开始 |
| 模块 ELF | A 642752 bytes，B 645632 bytes；两者均按 module ABI 编译并独立加载成功 |

关键日志在 `memory/initial.log`、`memory/running.log`、
`memory/reset-while-on.log`、`memory/off-on-reapply.log` 与 `memory/full-session.log`；
截图在 `memory/01-workbench-memory-samples.png` 到 `04-after-real-memory-write.png`。
注入包、两个编译产物和编译后的项目配置也保存在 `memory/`。

这证明本次 API 对自有靶场的两个已导出全局变量完成了真实写入、回读和周期冻结；它不代表
对任意目标、任意内存保护、反作弊或跨进程场景都已兼容。

## 第三轮：新 C++ 项目编辑器升级（editor/）

测试项目：`EditorLab`，入口 `src/editor_lab.cpp`（模块 `m_ed170001`）和头文件
`include/editor_helpers.h`。把原先只有 EditText、保存和 onPause 自动写回的页面升级为
Sora + TextMate C++ 编辑器，覆盖旧版 C++ 编辑器的语法高亮、四主题、字号、行号、换行、
撤销/重做/复制/粘贴、查找替换、跳转行、符号栏、模板、自动保存/备份和退出保护，并参考
Lua 编辑器加入函数/类型大纲、行操作、括号补对、草稿恢复与历史版本。

| 实机检查 | 观测结果 |
| --- | --- |
| 高亮与项目入口 | 工作台“编辑源码”打开 `editor_lab.cpp`；蓝图配色、行号、当前行、C++17 状态正常，见 `editor/01-editor-default.png` |
| 大纲与跳转 | 识别 `Probe`、`mixsum`、`Label`、`render`、`gg_user_entry`；点 `gg_user_entry` 跳到第 19 行、状态“行 19 列 1”，见 02、03 |
| 查找替换 | 查 `checksum` 命中 2；替换当前匹配后 `0/1`；确认“全部替换”中的 1 处后 `0/0`；保存后设备文件第 9、21 行为 `mixsum`，SHA-256 `63c25f8e…8e21`，见 05 |
| 保存并编译 | 编辑器顶部三角形保存并交回工作台；最终包日志“编译成功 · 309656 bytes · 3003 ms”，产物 SHA-256 `cd2cbe53…b9b6a`，与最终 `cpp_project.json` 的 `sha256` 一致，见 06；头文件页无编译按钮（22） |
| 设置 | Monokai 深色（08）、字号 20（09）、自动换行（10）、隐藏行号（11）实机生效并写入旧 `EditorSettings` 键；最终恢复蓝图/16/显示行号/不换行。修复了从深色切回蓝图残留旧标记的问题，17 为往返后的蓝图 |
| 行操作与符号 | “复制当前行”显示未保存，`//` 注释变灰，撤销两次恢复、重做恢复副本、再撤销回原文；符号 `(` 补成 `()` 并把光标放中间，输入得到 `(foo)`，撤销回 541 字节原文（18、19、24） |
| 退出与草稿 | 追加 `qaMarker` 后 1.2 秒内生成含标记的草稿而源文件无标记；杀进程重开出现差异对话框（12）；恢复后“未保存”（13）；返回出现保存/放弃/取消（14）；放弃后草稿删除、源文件仍无标记 |
| 自动保存与自动备份 | 开两个开关（15）；追加 `autook` 后一个周期内 21:29:35 创建自动备份，21:30:04 检查磁盘源码含 `autook` 1 次、草稿清空、底栏“已自动保存”（16）。撤销并保存后最终有效源码的 `autook` 为 0，备份快照保留测试中间版本 |
| 模板与头文件 | 模板列表含 4 个当前 ABI 模板和标明“旧版参考”的旧模板（20）；插入 uint32 模板使文本 541→1056 字节，撤销回 541 且已保存（21）。头文件高亮与大纲可正常打开，手动备份生成 `.h` 并提示时间（22、23） |
| 自动单测 | 第三轮结束时 195 项 0 失败；本轮新增 15 项（`CppOutlineTest` 5、`CppEditorTextTest` 5、`CppEditorStorageTest` 5）。逐项见 `editor/unit-tests.txt` |

第三轮结束时 App：41,185,482 bytes，SHA-256
`34726bffd7d616db3f4fb7322bca94f567dd1034cbd5a5fbeeb7e196b610ba44`。最终
`EditorLab` 源文件、编译产物、配置和隐藏的自动/手动备份保存在 `editor/device-project/`；
截图 01–24、逐步观测和边界见 [`editor/README.md`](editor/README.md)。

这轮没有实现或宣称 LSP/Clang 语义补全、GG API 语义诊断、参数提示，也未把旧版 C4droid
日志窗口照搬到新工作台：编译仍由 GGTool Clang 插件在新工作台完成。另存为副本和系统
文件选择器仍不在范围；旧版另存为本就只是“待实现”提示。大纲为文本级导航，不解析宏展开、
构造/析构和运算符重载，超过 1 MiB 的源跳过大纲扫描。

## 第四轮：可拖动图标悬浮窗与每项目自定义样式（overlay/）

把原来的 310dp 固定卡片改为一个统一尺寸的可交互悬浮窗，并在项目里加入带实时预览的
“自定义悬浮窗样式”页面。测试项目仍是 `MemoryLab`（2 个真实内存模块、自定义全部 10 项）
与 `EditorLab`（1 个模块、保留默认，验证项目隔离）；目标仍是自有
`com.ggtool.vmpfixture`。最终 App SHA-256 为
`b42dc88d895df04af53bf66d0ad6078d6194d26dd97388a709e17821d1906b37`。

| 实机检查 | 最终观测 |
| --- | --- |
| 统一图标态 | 默认与自定义包都先显示一个 48dp 可见、56dp 热区的圆形图标；`dumpsys window` 实际窗口 154×154px @440dpi=56dp。自定义可换 1 个宽字符或 2 个 ASCII、配色与状态点，不改变尺寸 |
| 单击展开/折叠 | 点 `M1` 图标：`OVERLAY_EXPANDED ... width=759 height=683`（276dp 紧凑）；点面板标题栏：`OVERLAY_COLLAPSED`。默认方案 `width=858`（312dp 标准） |
| 图标拖动与记忆 | 折叠态从 `(898,1920)` 拖到 `(523,824)`，日志确认 `expanded=false`；离开/重进、进程重建后沿用保存位置；旋转横屏重新落位、转回竖屏恢复记下的竖屏坐标 |
| 展开后拖动 | 从带 `⋮⋮` 的顶部标题栏把面板从 `(310,1435)` 拖到 `(60,736)`，日志 `expanded=true`；模块开关与状态仍可正常点击 |
| 长按隐藏 | 图标和展开标题栏都能长按隐藏，目标屏幕恢复无遮挡；`OVERLAY_HIDDEN active=true` 后周期 B 仍从 n23 执行到 n24–n27，目标 T0/T1 已在隐藏前被真实改写。离开重进后 `STATE enabled=false`、`OVERLAY_DETACHED`、`OVERLAY_ATTACHED ... expanded=false`，总开关 OFF |
| 10 项项目级自定义 | 在 MemoryLab 实改极光青、90%、图标 `M1`、关闭状态点、紧凑 276dp、大号、右下初始角、标题 MEMqA、简洁信息、隐藏总览行；保存进 `cpp_project.json` 并打包进注入配置。EditorLab 仍为琥珀/标准/左上的全套默认，证明不是全局设置 |
| 默认方案回归 | 默认 `G` 左上图标带灰色待机点；展开有标题 EditorLab、总览行和完整状态；开启后显示 `editor:overlay-on:3 rc=0 · 单次` 且圆点变青绿 |
| 最终缺陷修复 | 首次默认方案开启后，标准信息从一行变两行时旧列表高度会裁切返回行；改为状态文本变化时动态测量 ScrollView 高度并在展开态重新夹紧。重修 bridge.dex 后重新注入两次并复测，最终截图完整显示返回行 |
| 自动单测 | 最终 200 项全通过、0 失败；本轮 `CppOverlaySettingsTest` 5 项覆盖默认/往返、字段规范化、图标字符、注入标题解析和摘要/布局标签。见 `overlay/unit-tests.txt` |

可交付的最终构建、两个真实注入包、内嵌/项目配置、逐项截图、最终日志和上述边界见
[`overlay/README.md`](overlay/README.md)。示例结果图：
自定义方案折叠态 `overlay/07-injected-custom-icon.png`、实际运行态
`overlay/13-injected-running-aurora.png`、展开拖动 `overlay/09-expanded-dragged.png`、
隐藏后目标仍写入 `overlay/14-hidden-module-still-running.png`、默认/状态点
`overlay/22-default-runtime-running-dot.png`。本轮只在 MI 8 / Android 10 的该 fixture 上
验证；自定义修改在重新注入后生效，不实时下发到已安装的旧注入包。

## 第五轮：工作台整洁化与可编程分页悬浮窗（overlay-v2/）

保留用户刚改好的工作台文件列表、编辑器与配色风格，继续收拾“工具”页，并把旧单页样式
编辑器重做成“界面与控件 / 外观与布局”双页签设计器。新建 `UILab` 项目，在设备内用
GGTool Clang 0.5.0 编译带 `ggui.h` 的 C++ 模块，注入最终 built bridge，逐项验证。

| 实机检查 | 最终观测 |
| --- | --- |
| 工具页与编辑器整洁度 | 两张工具卡片，一个实心主按钮；当前方案变成可点亮的摘要块（配色/布局/页数/控件数/模块数）。编辑器白卡片、色块主题选择、分段页签、控件类型徽标列表；截图 `overlay-v2/screenshots/01–06` |
| 分页和全部控件 | 从编辑器实际添加文字/按钮/开关/复选框/输入框/滑杆/单选项并保存；最终 UILab 为 3 页（模块/控件/说明）7 项。运行时切页日志 `OVERLAY_PAGE id=page_controls/ page_about/ page_main`；控件列表、预览、运行截图见 `03–04, 08–10,16–17` |
| 替换图标 | 选择自制 256px 透明渐变滑杆图，保存为 160×160 RGBA PNG、base64 7948 字符内嵌；运行器折叠态实际显示位图图标，仍为 48dp 可见/56dp 热区、右下、灰待机点（`06–07,19`） |
| C++ 接收全部控件 | `ggui.h` 严格编译；最终日志逐条显示 arm→`ui event=arm:true`、write_memory→`T1=50@…`、speed=75→`T1=75@…`、mode=stable、button→`ui action=button`（由 `ui.triggered("click")` 分支产生）、input `12345`→`note=12345`。输入框 `mInputShown=true`、`EditText` 被 IME 服务，完成后失焦发一次事件，面板回到屏幕内 |
| OFF/ON、周期与真实写入 | OFF 点按钮只记录 `UI_EVENT ... active=false`，无 EXEC；ON 后先以同一个 click/seq 调用返回，然后 29 次 1 秒 tick 都带完整 `values`。只有 arm+write 都开时 C++ 才写自有靶场 T1，独立目标界面从 555→50→75；每个周期重写最新值。截图 `09–13,17`、`logs/final-runtime-session.log` |
| 隐藏/重进与兼容 | 运行中长按标题栏 `OVERLAY_HIDDEN active=true`，n57–n66 继续执行且值保留；Home 重进 `STATE enabled=false`/`OVERLAY_ATTACHED expanded=false`、图标 OFF。EditorLab v1 方案在新 bridge 下 `controls=0`，没有 JSON 请求，仍返回 `editor:overlay-on:3 rc=0`（`18–20`、`logs/legacy-regression.log`） |
| 单测与 SDK | App **31 suites / 209 tests，0 失败/错误/跳过**；`CppOverlayDesignTest` 新增 6 项，`CppOverlaySettingsTest` 5 项继续通过。主机 g++17 对 `ggui.h` 的严格编译测试通过，`logs/ggui-parser-test.txt` |

第五轮 App（后续模板轮继续更新了 App，overlay bridge 未再改）：40,878,026 bytes，SHA-256
`40ffec355032f52620a1e93bd8531135133de8b5511de1e7c9cb669321de55ce`。周期示例
`UILab-periodic-injected.apk` SHA-256 `2d372a4b4cc2ef790a18f6116d90480c5c7c2fabfb47bd4513aba550b4434196`
（一次性版本 `9cfa17cf…6455d`、新 bridge 兼容包 `9f473ea5…c01e`）。所有代码、控件语义、
测量、协议、截图说明和边界见 [`overlay-v2/README.md`](overlay-v2/README.md)。结果图：
[`05-editor-appearance.png`](overlay-v2/screenshots/05-editor-appearance.png)、
[`03-editor-widgets-all-types.png`](overlay-v2/screenshots/03-editor-widgets-all-types.png)、
[`07-runtime-icon.png`](overlay-v2/screenshots/07-runtime-icon.png)、
[`13-runtime-radio-button.png`](overlay-v2/screenshots/13-runtime-radio-button.png)、
[`15-runtime-input-committed.png`](overlay-v2/screenshots/15-runtime-input-committed.png)。

本轮只在同一 MI 8 / Android 10 的 VMP fixture 上验收。未开放任意颜色/嵌套联动/拖拽排序/
SVG 图标；文本输入依赖系统 IME，输入事件为完成/失焦时提交；事件不重放所有中间值，只保留
每目标模块最新一条和完整快照。旧注入包不会自动获得新界面，需用最终 App 重新注入。

## 模板轮：工具页“载入示例”改为“载入模板”（templates/）

把工具卡片“内存修改示例 / 载入示例”改为“内存修改模板 / 载入模板”，新增两个可编辑的
C++17 单次源码模板。用干净 `TemplateLab` 项目在最终 App 上实测：

| 实机检查 | 最终观测 |
| --- | --- |
| 载入入口 | 工具页显示“2 个模板”，摘要两行说明；点“载入模板”弹窗解释两条路线，确认后自动新增两个具名模块并安装 `ggmemory.h`、`ggui.h`。截图 `templates/screenshots/01–03` |
| 模板1：普通搜索→改善搜索→修改 | `search_refine_write.cpp` 用 `scanValue32` 初筛当前值，再用 `address+4/+8` 相邻值 555/79 过滤，只有恰好一个候选才写入 `0x00C0FFEE`。设备编译成功；最终日志 `template-search: plain=1 improved=1 -> 0x76b3ae6b00 1121 => 12648430 (verified) rc=0`（靶场初筛已唯一，所以1→1；非唯一保护未用多候选真机路径验证） |
| 模板2：基址+偏移修改 | `base_offset_write.cpp` 用 `findModule().base + 0x3B0C` 定位 `ggs_vmp_target[3]`，写入 `0x12345678` 并读回。设备编译成功；日志 `base=0x76b3ae3000 + offset=0x3b0c -> 0x76b3ae6b0c 888 => 305419896 (verified) rc=0`，地址差与数组索引一致 |
| 独立目标读回 | 两单次模块 ON 后各执行一次，隐藏/移开窗口后 `com.ggtool.vmpfixture.DUMP` 返回 `target=12648430,555,79,305419896,2468,1357 shadow=1100,600,100,900,2500,1400`；T0、T3变化，余项与 shadow 不变，截图 `templates/screenshots/05–07` |
| 构建与项目快照 | 最终 App 40,878,199 bytes，SHA-256 `2e074825ee216c138cf303e546c6e5f7cdc4bb6011c688e819b82344031dd374`；两个模板在 NDK Clang++ `-std=c++17 -O2 -Wall -Wextra -Werror` 零警告；设备生成 SO SHA `f6af8d96…97e7b3` / `d0edc370…6768b5`。`templates/TemplateLab-project/` 含完整源码、SO、配置与头文件；注入示例 SHA `93a98934…e3cf4`；App 单测仍 31 suites / 209 tests 全通过 |

源码、参数解释、截图、原始 logcat 与边界见 [`templates/README.md`](templates/README.md)。

## G3 全链路：新项目生成 → 编译 → 注入 → 安装 → 写入 → 导出（g3-full-chain/）

2026-12-23 用 M3 调试构建（`app-debug.apk` 41,206,556 bytes，SHA-256
`0C98F6B13A51606ED51716770BAE6A013B52B4D7F08E7446557F70E615866950`）在 MI 8 上完成
独立测试项目 `chainqa`：简易模式生成基址+偏移固定值单次源码 `src/m_12a32103.cpp`，
GGTool Clang 0.5.0 编译成功（6,380 ms，SO 682,968 bytes）；设备内注入原始自有 VMP 靶场
APK 并安装。展开悬浮窗并开启总开关后日志得到
`EXEC module=m_12a32103 n=1 result=updated 888 -> 195948557 rc=0`，靶场独立 `DUMP`
读回 `target=1121,555,79,195948557,2468,1357 shadow=1100,600,100,900,2500,1400`，
收起窗口的目标界面显示 T3=`0x0BADF00D`；随后源码 ZIP 和 SO ZIP 均导出并回拉核对，
再用 `RESET` 恢复数组初值。重启 App 后原 `M3iBndQA` 项目仍可打开。

App 内注入完成对话框的“安装”按钮会进入 MIUI 安装器，安全确认之后系统要求小米帐号
密码；本轮未输入凭据，而是取消该分支并用 `adb install` 安装同一个由 App 生成的注入包，
返回 `Success`，已安装 `base.apk` 的 SHA-256 与生成包一致。完整截图、项目快照、注入包、
两个导出 ZIP、原始 logcat 和边界见 [`g3-full-chain/README.md`](g3-full-chain/README.md)。
本轮只有一个生成模块经真实注入链路执行，不替代 G2a 新手实测或 G2b 的五类配方发布验收。

## M4A 可选模拟页面（m4a-simulation/）

> 已移除（2026-12-26）：按用户要求，工作台入口、`CppSimulation` 页面与逻辑、JNI 库、
> 打包的 `libggtool_sim.so`、重建脚本及专用测试均已删除。以下为当时的验收记录；
> 文中提到的实现文件、测试和构建脚本不再存在。

2026-12-23 完成独立模拟页与 arm64 JNI 模拟库。工具页“模拟测试”卡片进入
`CppSimulationActivity`：页面顶部固定显示“模拟测试 · 不是真机执行结果”，可对内置的
悬浮窗受保护写入、基址+偏移、搜索+唯一三个 M1 评审示例构造按钮事件/tick/旧式
`overlay-on`/损坏 JSON、`arm` 开/关/缺失/无效、`speed` 与缺省字段，并从 11 类故障或
前置条件中选择；结果显示模拟 `rc`、输出文本、错误阶段、调用/读写/校验次数及测试数组
变化。它不读取项目路径，不调用编译/注入/导出，真实靶场进程在操作期间未运行，项目与
导出目录时间戳未变。

`libggtool_sim.so`（612,424 bytes，SHA-256
`8D08E49BE76027081387468CA575BAC844E365870BBB67507AD6FFDECAAB7622`）由
`tools/build_cpp_simulation.ps1` 生成，直接链接主机拒绝测试使用的 `golden/*.cpp` 与
`review::Library` 测试替身；只随 `arm64-v8a` 打包，不在 `assets/cpp_sdk`、编译包或导出包。
最终 App 调试包 42,019,652 bytes，SHA-256
`267D3A58E19D443E97174779CCB182096DD5C7483A96024F62AF0C83F1CE56AD`。

验证：`samples/cpp-authoring/check.ps1` 输出 `M4A simulation cases: PASS (46)` 并保持全部
主机/NDK 严格编译通过；JVM 45 suites / 282 tests 全通过（新增 6 项 `CppSimulationTest`）；
MI 8 设备 `CppSimulationDeviceTest` 的 JNI 用例 `OK (1 test)`。真机手工操作结果：
默认 `rc=0 · 成功 / applied 75 / 无（成功） / word[1]: 555 → 75`；`arm=false` 为
`rc=50 · 失败 / refused: arm is OFF / 用户动作拒绝（refused）` 且读写校验为 0；
“恢复失败 · 值可能已变”为 `rc=32 · 失败 / write: restore failed; value may have changed /
写入（write）` 且模拟数组显示已写入。Activity 自动化受 MIUI 12 后台启动限制未跑通，
设备自动化只覆盖 JNI，UI 由真机手工截图与 uiautomator dump 验证。截图、原始日志、哈希和
边界见 [`m4a-simulation/README.md`](m4a-simulation/README.md)。

## M2b UI 原生示例与控件配方真机消息级回归（m2b-ui-device/）

2026-12-23 扩展 `AuthoringCheck`，在 MI 8 上以 GGTool Clang 0.5.0 编译、由未修改的
`libggtool_runtime.so` 执行三个新增模块：生产 UI 示例 `native/ui.cpp` 和
`CppControlRecipe` 生成的独立事件型/周期型源码。原生 UI 的 15 条报文覆盖坏 JSON、旧式
`overlay-on`、纯 tick、ID/事件过滤、`arm` 缺失/关闭/`1`/`TRUE`、缺参、空值、非数字、尾随、
越界与有效写入；有效调用得到 `applied 75 rc=0`，原生 JNI 读回只把 T1 从 555 改为 75，其他
目标值和 shadow 不变，拒绝/参数错误均未改数组。控件事件型 10 条、周期型 5 条覆盖精确
事件匹配、安全开关、参数错误与回显/拒绝分支，且生成源码与仓库基准逐字一致。

测试 APK 485,351 bytes，SHA-256
`405E0E2BB1A909DD8392BF45976527DA07D9E20ABFF6630545DAD4E0C0EE59D5`；已安装 base.apk
摘要一致。最终设备日志 `SDK CHECK PASS` / `INSTRUMENTATION_CODE: -1`，原有 17 个和新增
3 个编译模块均通过；主机/NDK 脚本退出码 0（30 个严格编译单元、`M4A simulation cases:
PASS (46)`），JVM 45 suites / 283 tests 全通过。顺带修正陈旧的搜索输出设备断言，并新增
对照两份控件基准的 JVM 单测。测试包已卸载，靶场进程未运行。

本轮只做消息级真机回归，没有用真实悬浮窗点击触发事件，不覆盖历史开关持久化、真实周期
节拍、总开关 OFF、重新注入重启或完整注入后的 UI 流程；G2a 新手实测仍为 0 人，G2a/G2b
仍未通过。完整日志和边界见 [`m2b-ui-device/README.md`](m2b-ui-device/README.md)。

## 真实悬浮窗：历史安全开关恢复、OFF 停止调度与点击写入（overlay-history/）

2026-12-23 用当前 `bridge.dex` / `libggtool_runtime.so` 的相同哈希资产组成专用验收包，
模块是本轮 `AuthoringCheck` 经 GGTool Clang 0.5.0 重新编译的 `native/ui.cpp`，然后通过
`adb shell input tap` 向真实悬浮窗投递触摸。清数据后默认 `arm=false`；点 `arm` 在 OFF
时只排队，ON 后先投递同一个 `change` 事件，之后为纯 tick，不写 T1。OFF 后在最后执行之后
等待 3.75 秒到 JNI DUMP，没有新的请求或执行，目标仍为 `target=1121,555,...`。

保存 `arm=true,speed=80` 后强停重启（新 PID 21852）：总开关 ON 的首条请求为
`seq=0,event="",id="",value=""`，`values` 已是 `arm=true,speed=80`；四次 tick 都 `idle`，
0 条 `UI_EVENT`，T1 仍为 555。真实点“发送到 C++”才出现
`UI_EVENT key=apply event=click ... seq=1` → `applied 80 rc=0`，JNI 读回
`target=1121,80,79,888,2468,1357`，shadow 不变。随后 OFF 并在最后执行后等待 3.63 秒，
0 条新请求/执行且 T1 保持 80（OFF 不回滚已经发生的写）。再次点 `arm` 关闭、强停重启
（新 PID 23629）后，真实点击得到 `refused: arm is OFF rc=50`，JNI 数组保持完整基线。

同一轮记录单模块 1000 ms 周期的 17 条纯 tick：排除 click 占用的周期，间隔 1.055～1.064 秒，
每条 EXEC 在下一条请求前完成且都在同一后台线程。**没有**覆盖多模块同项目串行、全部间隔
组合、执行中切换总开关、重新注入重启或同项目旧式+高级模块。验收包 SHA-256
`b4cf255c80d584d9ca10182c07c1990f128482b83f0a2566feaf03326b203510`；验收后已卸载，
并恢复本轮开始前的靶场 APK（回读 SHA-256 `66f1f624…e3a0b`）、悬浮窗权限和未运行状态。
G2a 仍为 0 人，G2b 仍未通过，M4B 暂缓。完整原始日志、偏好、截图和脚本见
[`overlay-history/README.md`](overlay-history/README.md)。

## M4B 持久化配方：schema 2 与真实工作台冷启动（m4b-recipes/）

2026-12-24 按用户“完成全部内容并验收”的要求重新立项 M4B。已实现并在 MI 8 验证：默认模式 A
和普通项目仍为 schema 1；显式勾选保存配方参数才升级 schema 2，先保留原 schema 1 备份；
保存 recipe/version/参数/generatedSha256，重开表单恢复参数；源码被手工修改时项目和表单
警告，预览明确覆盖提示且按钮要求确认；脱离保留当前源码、头文件、已编译 `.so` 与 schema 2。
项目复制、分享、备份、源码/库导出、删除、回收恢复与导入源清理由 JVM 测试覆盖，未知配方
版本与未来字段原样保留，原只接受 schema 1 的旧读取守卫契约测试明确拒绝 schema 2 且不改字节。

真机新增自测 `M4bUiCheck` / `M4bResumeCheck`：首进程经 GGTool Clang 0.5.0 编译实际 `.so`，
重开保存的参数由 `0x12345678→0x12345679` 后确认覆盖，生成源码逐字匹配生成器且旧 `.so`
保留为“源码已变更”；instrumentation 结束后停进程，再由新 PID 打开同一项目并改为
`0x1234567A`，追加手改 marker 后验证警告和放弃保留，再脱离并确认源码字节、`.so` 哈希及
schema 仍保留。自动化曾抓到真实 UI 缺陷：说明和 `setItems` 同设导致配方选项不渲染，
已改为明确的说明+三按钮布局并重跑通过。最终该轮 JVM **46 suites / 297 tests** 全通过；
最终调试包 41,342,297 bytes，SHA-256 `1ea41e893c755cb009c01248d41e9dd278d677fbf2e01f7e013d568e98d42223`，
设备安装回读一致；自测包已卸载。完整步骤、原始测试输出、工程快照和截图见
[`m4b-recipes/README.md`](m4b-recipes/README.md)。

## 周期写入幂等修复（periodic-idempotence/）

审计发现旧生成器的周期固定值写入启用旧值保护时，第二轮把当前已是新值误判为旧值不符。
2026-12-24 修复：周期固定写入先读，当前等于目标时返回 `already <值> rc=0` 且不写；其他
非旧值仍拒绝，复位回旧值后可再写；控件数值来源不再套用固定旧值常量，改用写后读回，并在
预览中说明。普通单次/事件固定写入的严格 `patch` 语义保持不变。JVM **46 suites / 299
tests** 全过；主机与 NDK 严格编译通过（含新增 `base_offset_periodic.cpp`）；MI 8 用正式插件
编译新周期模块，原运行器实际执行 `updated 888 -> 305419896 rc=0` →
`already 305419896 rc=0` → 复位 → 再次更新成功，并由 JNI 快照核对，完整设备套件现为 **21**
个模块。最终 App 41,974,856 bytes，SHA-256
`f94ed397b22d34248ad4c9a41f8fe9295917ec602b1fd19a3ec07ae7dae3389c`，安装回读一致。完整
证据与范围见 [`periodic-idempotence/README.md`](periodic-idempotence/README.md)。

## UI 绑定标识符与原子保存回归（binding-safety/）

审计清理绑定验收时发现：单选值常量用 `value_` 拼接清洗后的控件名和选项名，若控件名被清洗为
以 `_` 结尾（例如关键字 `class` → `class_`，或中文被替换成下划线），会生成含 `__` 的
保留标识符。现已对完整单选常量名折叠下划线，普通名称保持不变；绑定写入另加 4 MiB 上限，
通过原有 `SafeFileWriter` 受限流式路径在超限时保留旧文件并清理临时文件。
`CppBindingsTest` 从 4 项增至 11 项，覆盖关键字/Unicode/前导字符/空串回退/转义、控件 ID
与单选值的清洗碰撞硬拒绝、稳定声明顺序，以及真实超限写入后的旧文件字节恢复。全量 JVM
**46 suites / 306 tests** 全过，主机与 NDK 严格编译退出码 0。最终 App **41,975,024 bytes**，
SHA-256 `4d091ba2543ec6c025da6910ca76688bda0d71cfc5e0a804ac7312073b31ebc3`，MI 8 安装回读
一致。详见 [`binding-safety/README.md`](binding-safety/README.md)。

## 重新注入与强制重启提醒（restart-notices/）

审计发现编译、注入成功界面缺少动作提醒。现编译成功控制台明确要求重新注入并安装，注入
完成控制台和对话框都要求安装后强制停止并重新启动目标应用，并注明仅返回后台或重展浮窗
不会加载新库、不支持热替换。新增 `CppRunNotices` 与两项 JVM 契约测试；全量 JVM
**47 suites / 308 tests** 全过，严格编译退出码 0。新调试包 **42,126,488 bytes**，SHA-256
`6003f5fcb771f05fb839603858597f4de5c0a1b244abd117bce79fe4eebe065e`。本轮期间原 MI 8 从
ADB 下线，当前仅连接另一台 Android 11 设备，故提醒的真实界面点验及新包安装未完成，不作
设备通过声明。详见 [`restart-notices/README.md`](restart-notices/README.md)。

## 真机多模块调度、执行中 OFF 与重注入（scheduler-queues/）

原 MI 8 下线后，在本轮唯一在线的小米 **M2012K10C**（Android 11 / API 30，arm64-v8a）上补齐：
通过 GGTool Clang 0.5.0 真实编译调度探针并注入自有测试壳/靶场。同一进程同时运行
500 ms 高级 SDK、1000 ms 旧式手写 `gg_user_entry`、2000 ms 高级 SDK 三个模块，共 55 条
请求/55 条 EXEC，全部同一 TID 串行且完成后到下次请求间隔不低于各自配置；确认旧式手写与
高级入口共存、三种可选间隔及排队。执行体 1500 ms 中途关闭总开关，OFF 后不再调度，被穿越
调用运行完成后库内计数在下一次 ON 的返回中为 `n=2`。同一模块 id 覆盖安装 v2 后旧 PID
消失，新 PID 启动返回 `version=v2`。测试包/工具/插件已卸载。证据与范围见
[`scheduler-queues/README.md`](scheduler-queues/README.md)；设备与 MI 8 不同，不冒充旧设备结果。

## 真机值搜索拒绝路径（search-rejections/）

生产值搜索配方生成并经插件编译三个探针，在 M2012K10C 自有靶场真实悬浮窗执行：零命中
`rc=21`（0 候选）、多命中 `rc=22`（560 候选）、limit 2 截断 `rc=23`；显式 JNI DUMP 回读
target=`1121,555,79,888,2468,1357`、shadow 全部基线，未写入。见
[`search-rejections/README.md`](search-rejections/README.md)。

## 显式 SDK 副本更新（sdk-copy-update/）

`CppMemorySdk` 新增只读差异/备份计划与确认后的原子更新；“编译环境”新增“更新 SDK 副本”
入口，仅替换 `include/ggtool.h`，先保留 `ggtool.h.v<旧版本>.bak`，不碰 `ggui.h`、
`ggmemory.h` 或源码，备份名冲突时拒绝。配方保存因 SDK 过低失败时也提供明确“更新 SDK 副本”
按钮，确认更新后不自动保存半成品。新增两项 JVM 单测通过，全量 **48 suites / 310 tests** 全过。
M2012K10C API 30 上 `SdkUpdateUiCheck` 与 `RecipeSdkActionCheck` 真机点验均通过（差异对话框、
旧字节备份、21,944 字节新头、其他头与未保存模块不变）。最终调试包 **41,358,681 bytes**，
SHA-256 `f6eecbc9970ff985b15483cde58391c08fd7e4105ecc7a7a44d5b5e0a9d0eaff`。见
[`sdk-copy-update/README.md`](sdk-copy-update/README.md)。

## SDK `/proc/self/maps` 读取成本（sdk-maps-cost/）

按当前生产 SDK 调用链逐路径静态计量单次执行的映射读取次数：基址偏移成功 4、周期 `already`
提前返回 2、值搜索唯一成功 4、搜索拒绝 1、导出符号读取 3/写入 5、两级指针链只读 4/写入 7、
纯控件回显 0。同时记录 `resolveExport` 额外一次 findModule 的重复定位，未改算法或宣称性能
提升。见 [`sdk-maps-cost/README.md`](sdk-maps-cost/README.md)。

## 预览复用 Sora + TextMate 高亮（preview-highlight/）

解锁后的小米 M2012K10C（Android 11 / API 30）上，`PreviewHighlightCheck` 通过真实界面进入
简易模式预览，确认只读 Sora 编辑器可见、含 880 字符完整源码且使用 `TextMateColorScheme`。
实际截图与原始输出见 [`preview-highlight/README.md`](preview-highlight/README.md)。设计“预览
语法高亮与当前 C++ 编辑器一致”已勾选；未单独录制嵌套滚动手势。

## 真机 SDK 更新 UI 补充

解锁后的 M2012K10C API 30 上 `SdkUpdateUiCheck` 通过：真实对话框显示旧 v0 用户副本→内置 v2、
新增 410/移除 3 行及 `ggtool.h.v0.bak`；确认前无备份，点“备份并更新”后 81 字节旧副本完整
保留、目标变为 21,944 字节内置版本，`ggui.h/ggmemory.h` 不变。见
[`sdk-copy-update/README.md`](sdk-copy-update/README.md)。

## 注意

- 测试密钥 BKS 的证书 SHA-256：`e8e6bacf15ff9f625c6596d0285d3094334b57aa39ddc1a86ebf3a0018921e7c`，仅测试。
- 原目标 SHA-256：`7bb8dbb0917bd3c9c25e34035db690f280db7f70261a8a76df3ceae86c3c6cd1`。
- 最终 App SHA-256：`2e074825ee216c138cf303e546c6e5f7cdc4bb6011c688e819b82344031dd374`（40,878,199 bytes，模板轮最终构建）。第五轮包 `40ffec35…5ce`（40,878,026 bytes）、第四轮包 `b42dc88d…06b37`（41,185,482 bytes）为历史证据；第三轮历史包为 `34726bff…0ba44`。
- 最终插件 SHA-256：`446aca5abf0dc03f50c846c1f09476853a8ba5fc68c60f0e624c33051e247aa3`。
- 模板轮最终示例注入包：`templates/TemplateLab-injected-example.apk`，SHA-256 `93a989348dd18140c66b42f84b207879a3e33563fef6cb2f76e34191b4f73cf4`（435,037 bytes）。
- 前三轮的三模块 fixture 注入包 SHA-256：`279f1d90de4b38194877a9686f23bb76eb04ee98ecc54a64e52efcba14da8d53`。第四轮最终注入包：自定义 MemoryLab `9af0331f…98e6`（422,749 bytes）、默认 EditorLab `f7055f22…09f3`（135,949 bytes），完整值见 `overlay/README.md`。
- 三个模块的返回字符串和返回码用于证明多库独立调用/调度；未把它们声称为真实内存修改。正式发布前必须替换内置测试签名。
- 最终 App 移除了验收用直接 extra 入口；上述注入包使用同版本桥接资源制作，重装目标后可直接启动验证。
