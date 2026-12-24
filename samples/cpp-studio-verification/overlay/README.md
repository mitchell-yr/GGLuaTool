# 悬浮窗交互与每个项目的自定义样式 — MI 8 真机验收

日期：2026-12-22。设备：小米 8 `e848a359`，Android 10 / API 29 / arm64-v8a，
显示密度 440 dpi（1dp = 2.75px），物理屏幕 1080×2248。

最终 App：`ggtool-cpp-studio-debug.apk`，41,185,482 bytes，SHA-256
`b42dc88d895df04af53bf66d0ad6078d6194d26dd97388a709e17821d1906b37`。
从设备拉回的已安装 `base.apk` 与本地最终 APK 哈希一致。GGTool Clang 插件本轮未改。

测试对象是自有 `com.ggtool.vmpfixture` 靶场：

* 自定义方案来自 `MemoryLab`：最终注入包 `MemoryLab-injected-custom.apk` 422,749 bytes，
  SHA-256 `9af0331fb132ce0420908a41756473726c3228cc6e654e48f6fd0817d8b798e6`。
  从设备拉回的当前目标 APK 与它哈希一致。注入包内嵌
  `assets/ggtool_inject.json` 的 `overlay` 见 [`injected-custom-config.json`](injected-custom-config.json)，
  项目源配置见 [`device-project/cpp_project.json`](device-project/cpp_project.json)。
* 默认方案来自 `EditorLab`：`EditorLab-injected-default.apk` 135,949 bytes，SHA-256
  `f7055f22944b2aa2a91bd8c3dadf9823aef712a3fb7348de18317aca817509f3`。
  内嵌 `overlay` 见 [`injected-default-config.json`](injected-default-config.json)。
* 原始靶场仍是前几轮使用的 `vmp-fixture-original.apk`；本轮不改它的包名、签名校验流程或模块 ABI。

## 验收结果

| 检查 | 最终观测 |
| --- | --- |
| 项目入口 | `MemoryLab` 工作台注入卡片新增“自定义悬浮窗样式”，下面显示摘要“极光青 · 紧凑 · 右下 · 2 个模块”。见 [01](01-workbench-overlay-entry.png)、[06](06-workbench-custom-summary.png) |
| 一页式编辑与实时预览 | 默认预览是左上琥珀色 `G` 图标；切“展开”后显示真实模块名“示例A…/示例B…”和模拟运行/失败状态。预览注明“不会执行模块”。见 [02](02-style-editor-default.png)、[03](03-preview-expanded-default.png) |
| 10 个自定义项均可修改 | 实机把全部 10 项改成非默认值，见下表；预览随每次点击/滑杆/输入刷新。见 [04](04-preview-custom-expanded.png)、[05](05-preview-custom-icon.png) |
| 每项目保存 | 点“保存方案”后 `cpp_project.json` 出现 `overlay` 对象且值与 UI 一致；重新进入样式页仍显示 `90%`、图标 `M1` 等所选值。`EditorLab` 仍显示“琥珀工程 · 标准 · 左上 · 1 个模块”，其 JSON 没有 `overlay`，按默认加载。见 [16](16-reset-default-preview.png)、[17](17-other-project-default-preset.png) |
| 默认恢复/退出保护 | “恢复推荐默认”只复位预览到 `G/100%/琥珀`；返回弹“保存/放弃/继续编辑”，点放弃后磁盘项目仍是自定义方案。见 [16](16-reset-default-preview.png) |
| 注入配置隔离 | 两个项目生成的 APK 各自带不同 `overlay`；重新注入后在目标日志的 `CONFIG ... overlay=...` 逐字段读到所选方案和默认方案。 |
| 图标统一为图标大小 | 折叠窗口 `mAttrs=(898,1920)(154x154)`、`Requested w=154 h=154`，即 56dp 热区，内部圆形徽标固定 48dp；`dumpsys window windows` 见 [11-window-collapsed.txt](logs/11-window-collapsed.txt)。默认与自定义方案共用同一常量，改字体/图标字符/主题不改变图标尺寸。见 [07](07-injected-custom-icon.png)、[19](19-default-runtime-icon-top-left.png) |
| 单击展开/标题栏折叠 | 点击右下角 `M1` 后日志 `OVERLAY_EXPANDED x=310 y=1435 width=759 height=683`；759px÷2.75=276dp，等于“紧凑”预设。点标题栏后 `OVERLAY_COLLAPSED x=310 y=824`。默认方案展开 `width=858`（312dp）。见 [08](08-injected-custom-expanded.png)、[10](10-collapsed-after-header-tap.png)、[20](20-default-runtime-expanded.png) |
| 图标拖动 | 折叠态从右下拖到屏幕中部，最终日志 `OVERLAY_DRAG x=523 y=824 expanded=false`；之后单击展开 `OVERLAY_EXPANDED x=310 y=824 width=759 height=683`，再点标题栏折叠 `OVERLAY_COLLAPSED x=310 y=824`。见 [11](11-icon-dragged.png)、[12](12-relaunch-position-restored.png)、[02-collapsed-drag-expand.log](logs/02-collapsed-drag-expand.log)、[03-header-collapse-active.log](logs/03-header-collapse-active.log) |
| 展开后拖动 | 从展开标题栏拖动，日志 `OVERLAY_DRAG x=60 y=736 expanded=true`；截图中的面板跟随移动，开关仍可点击。见 [09](09-expanded-dragged.png)、[05-expanded-drag.log](logs/05-expanded-drag.log)。拖动只绑定标题栏，不抢开关/滚动区的手势。 |
| 长按隐藏（运行中） | 展开运行中在标题栏长按：`OVERLAY_HIDDEN active=true`，随后周期模块仍按约 0.5s 执行（计数 n23→n24→n25→n26→n27）；目标 T0/T1 内存修改与实际 UI 保持一致。见 [14](14-hidden-module-still-running.png)、[06-hide-while-running.log](logs/06-hide-while-running.log) |
| 隐藏后恢复与安全 | 从隐藏态返回：`STATE enabled=false`、`OVERLAY_DETACHED`，重新进入 `OVERLAY_ATTACHED ... expanded=false x=60 y=736`，显示图标且总开关 OFF。见 [15](15-hidden-recovered-as-icon-off.png)、[07-recover-after-running-hide.log](logs/07-recover-after-running-hide.log) |
| 长按隐藏（折叠图标） | 直接在图标长按也隐藏：`OVERLAY_HIDDEN active=false x=310 y=824`；离开并重新进入后 `OVERLAY_ATTACHED ... expanded=false x=310 y=824`。见 [08-hide-collapsed-icon.log](logs/08-hide-collapsed-icon.log)、[09-recover-after-icon-hide.log](logs/09-recover-after-icon-hide.log) |
| 位置记忆 | 拖动后按 Home 再回到目标，`OVERLAY_ATTACHED ... x=623 y=422` 与拖动后的坐标一致；杀进程重进也读取到已保存位置。展开/折叠后的新位置也会持久化。见 [12](12-relaunch-position-restored.png) 及上述最终日志。运行位置在目标应用私有 `SharedPreferences`，不回写项目。 |
| 横竖屏 | 转横屏时先重新夹紧，随后目标 Activity 重建并重新挂载到右下角新落点 `x=2066 y=752`；转回竖屏回到之前保存的 `x=623 y=422`，未越出系统栏。见 [18a](18a-landscape-reanchored.png)、[18](18-rotated-back-portrait.png)。 |
| 默认方案与状态点 | 默认包初始为左上 `G`、灰点；展开为完整“已停止 · 已选择 1/1 · OFF…”状态、模块名和标题 `EditorLab`。开启后状态增加完整返回 `editor:overlay-on:3 rc=0 · 单次`，折叠后圆点变青绿。见 [19](19-default-runtime-icon-top-left.png)、[20](20-default-runtime-expanded.png)、[21](21-default-runtime-running.png)、[22](22-default-runtime-running-dot.png) |
| 自动单测 | 最终 `:app:testDebugUnitTest`：29 suites / 200 tests / 0 failure / 0 error / 0 skipped；本轮新增 `CppOverlaySettingsTest` 5 项。见 [unit-tests.txt](unit-tests.txt)。 |

### 实际改过的自定义值

`MemoryLab/cpp_project.json` 的最终 `overlay`：

```json
{
  "version": 1,
  "palette": "aurora",
  "opacity": 90,
  "icon": "M1",
  "stateDot": false,
  "width": "compact",
  "fontSize": "large",
  "anchor": "bottomRight",
  "title": "MEMqA",
  "detail": "concise",
  "summary": false
}
```

对应含义：极光青、面板背景 90% 不透明、徽标 `M1`、隐藏状态点、面板 276dp、大号字体、
初始右下、自定义标题、简洁信息、隐藏顶部总览行。实机截图 [04](04-preview-custom-expanded.png)
和 [08](08-injected-custom-expanded.png) 可看到紧凑宽度、大号字、青绿色主题、无总览行；
[13](13-injected-running-aurora.png) 中模块以“运行中 · 第 n 次 · 单次/每 500 ms”单行显示，
没有常规返回值和次数详述。默认方案则是琥珀、100%、`G`、显示状态点、312dp、标准字、
左上、标题取项目名、标准信息、显示总览行；见 [19](19-default-runtime-icon-top-left.png)、
[20](20-default-runtime-expanded.png)。

## 最终复测中发现并修复的问题

第一次默认方案运行时发现：展开时模块还处于“待运行 · 单次”一行，标准信息在开启后增加
返回行，固定的 ScrollView 高度把第二行裁切了。[20](20-default-runtime-expanded.png) 与
[21](21-default-runtime-running.png) 是修复后的最终图，后者能看到完整返回行。

修复方式：`updateRow()` 只在状态文字实际变化时重新测量模块列表，`fitModuleListHeight()`
把列表高度更新到内容高度（仍以 300dp 为上限），`keepExpandedInsideScreen()` 在展开态
重新夹紧窗口 y，避免在屏幕下方变高后越界。修复后重新构建 `bridge.dex` 与 APK，再分别
重新注入默认和自定义两个包；最终日志见 [10-default-full-detail.log](logs/10-default-full-detail.log)
与 [01-fresh-attach.log](logs/01-fresh-attach.log)。这也验证了简洁模式不会保留一整行空白。

另外，迭代中发现的注意点：重新给同一目标包注入另一套方案时，如果不卸载/清除目标数据，
Android 仍保留上一方案拖动后的位置；这符合“初始位置只在没有运行记录时使用”的规则。
清除目标数据后最终干净实例位于右下角 `x=898 y=1920`，见 [01-fresh-attach.log](logs/01-fresh-attach.log)。

## 单测覆盖

`CppOverlaySettingsTest` 在 `:app:testDebugUnitTest` 中覆盖：

1. 旧项目无 `overlay` 时默认 10 项；10 项写入 `cpp_project.json` 后重新打开逐项一致。
2. 未知枚举、越界透明度、空/控制字符图标、过长/换行标题逐项安全回落。
3. 图标字符为一个宽字符或最多两个 ASCII；`A\nB` 归一化为 `AB`，空值回到 `G`。
4. JSON 类型损坏时回退默认；项目保存的空标题不改写，注入时解析为项目名；自定义标题保留。
5. 工作台摘要文案、面板宽度预设和字体倍率与产品说明一致。

结果原文：[unit-tests.txt](unit-tests.txt)。前几轮的源码编辑器/内存测试也包含在 200 项内，
GGTool Clang 插件单测保持 9 项通过、源码本轮未改。

## 范围与边界

* 真机结论只覆盖 MI 8 / Android 10 / API 29 / arm64 与自有 VMP fixture；未声称在 Android
  11+、异形屏、分屏、横屏所有 Activity 或任意第三方应用上兼容。横竖屏验证覆盖了该靶场
  Activity 的旋转/重建路径。
* 样式是**项目预设**，在注入时写入 APK 的 assets，不在已安装包里实时下发；修改后需重新
  注入。复制/备份项目会保留 `overlay`；已经安装的旧注入包不会改变。
* 折叠图标尺寸不可自定义（固定 48dp 可见、56dp 热区）；配色是四套完整预设，不是任意色
  选择器；图标字符会按容量裁剪，不支持图片上传。没有自动开启注入，初始总开关仍为 OFF。
* 隐藏是当前前台会话内的临时收起：隐藏后周期调用继续，离开目标应用触发 detach 时按既有
  安全逻辑停用并移除，下次进入重新显示图标。不提供会把图标永久藏到无法恢复的开关。
* 失败红点与失败完整错误路径由代码/预览样式覆盖；本轮真机实际观察到的状态点是灰色待机
  和青绿色运行中，没有人为制造 native 模块执行失败来产生真机红点。
* 展开拖动把手是标题栏；内容区的开关、滚动和按钮保持原作用。单击标题栏折叠，不把点击
  开关误判为拖动。长按 500ms 左右触发并在移动超过触控阈值时取消。
