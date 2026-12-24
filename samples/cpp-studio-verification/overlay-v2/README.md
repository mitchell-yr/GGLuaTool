# C++ 工作台与可编程分页悬浮窗 v2 — 第五轮验收记录

> 后续补证：[真实悬浮窗历史恢复与调度](../overlay-history/README.md)（2026-12-23）在此前已
> 验证的注入包壳上换入当前插件编译的生产 UI 示例，以真实悬浮窗触摸和冷启动补测安全开关
> 存开/存关恢复、恢复为开不触发按钮、OFF 停止后续调度和单模块 1000 ms 周期。本目录保留
> 第五轮原始记录与当时包哈希，未改写旧结果。

> 后续模板轮把工具页“载入示例”改为“载入模板”，最新 App 为 40,878,199 bytes / SHA-256 `2e074825ee216c138cf303e546c6e5f7cdc4bb6011c688e819b82344031dd374`，见 [`../templates/README.md`](../templates/README.md)。本目录冻结第五轮证据；其 overlay bridge、控件 SDK、UILab 注入包均未受模板轮影响。下文所说的“最终 App”指第五轮构建 `40ffec35…de55ce`。

本轮针对用户新改的 C++ 工作台（蓝色强调、白卡片、圆角单选块、安静的说明文字）重新整理了“工具”页和“悬浮窗样式”编辑器，并把悬浮窗从 10 个外观项扩展成**每项目可编程的页面 / 控件系统**。最终 App、bridge.dex 与 native 运行器都重新构建；本目录的截图、日志、项目快照和注入包都来自最终构建的 MI 8 真机流程。

## 最终交付

| 文件 | SHA-256 / 大小 | 说明 |
| --- | --- | --- |
| 第五轮 GGtool 构建（历史记录；`dist` 已由模板轮构建替代） | `40ffec355032f52620a1e93bd8531135133de8b5511de1e7c9cb669321de55ce` · 40,878,026 bytes | 第五轮 App；其 overlay-v2 功能后来原样进入模板轮最终构建 |
| `UILab-periodic-injected.apk` | `2d372a4b4cc2ef790a18f6116d90480c5c7c2fabfb47bd4513aba550b4434196` · 258,829 bytes | 最终示例，1 秒周期，真正接收控件的 C++ 模块；仅用于自有 VMP fixture |
| `UILab-injected-v2.apk` | `9cfa17cfb79d00cee11854f5f855360e5e1f992db9610a2daad03e8fe4e6455d` · 258,829 bytes | 同一预设的一次性版本（只差 `intervalMs`，验证了 OFF 时事件排队、ON 后投递） |
| `EditorLab-v2bridge-legacy.apk` | `9f473ea594be7f5909b7a8ed5c9e4c5d920461756a9542271732251348cec01e` · 148,237 bytes | v1 项目 / 无控件方案 + 新 bridge 的兼容回归；输入仍是原始 `"overlay-on"` |
| `UILab-project/` | 源文件 SHA `0ec4e02a…5c9c6a`，SO SHA `dd82b810…56dd0f` | 从设备拉回的完整项目快照，含源码、`ggui.h`、实测编译的 `artifacts/libggm_m_0a11ab01.so`、保存后的配置与 160px 图标内嵌数据 |
| `uilab-injected-config.json` | — | 从最终周期注入包 `assets/ggtool_inject.json` 原样提取，供检查内嵌配置 |
| `logs/final-runtime-session.log` | 157 行 | 最终一次从安装、展开、OFF 排队、ON 投递、各控件事件到隐藏/重进的完整时间线 |
| `logs/legacy-regression.log` | — | 新 bridge 加载 v1 预设并执行 `overlay-on` 兼容模块的原始 logcat |

最终 APK 来源是 `app/build/outputs/apk/debug/app-debug.apk`，同步到 `dist/cpp-studio/` 后哈希相同。`ggui.h` 的安装版头文件在 `app/src/main/assets/cpp_sdk/ggui.h`，项目快照的 `include/ggui.h` 与最终 App 内置头文件逐字一致。

## 界面变化

### 工具页

- 两块清晰的卡片：“内存修改示例”和“悬浮窗与注入”；主操作 `选择目标 APK 并自动注入` 是唯一实心蓝按钮。
- 当前方案是一条可点击的浅蓝摘要块，两行显示配色/宽度/角落/页数，以及交互控件数/模块数；箭头在右，点击打开编辑器。截图 [01](screenshots/01-tools-redesigned.png)。
- 示例卡片不再用一个巨大的软蓝按钮占满，而是“标题 + 数量徽标 + 用途说明 + 紧凑按钮”。

### 悬浮窗样式编辑器

- 沿用用户新工作台的白卡片、`#F5F7FB` 背景、`#073FFD` 强调色、圆角、弱说明文字；顶栏标题/副标题/保存与用户改后的工作台一致。底部只留“恢复推荐默认”和“保存方案”两个等宽动作。
- 实时预览是实际 dp 绘制，图标 48dp / 热区 56dp；展开后包含真实项目模块名、模拟运行成功/失败行、页面标签和所有控件。控件可在预览里点击、勾选、拖动、输入，只改变“草稿预览值”，不会执行 C++；草稿里的标题、图标、配色、字体、宽度、透明度实时反馈。
- 预览下是分段控制器“界面与控件 / 外观与布局”；切换时会自动把预览收成图标态，避免高预览把目标页藏到屏幕外。
- “界面与控件”：页面菜单卡片显示 `3 / 8`、每页的控件数和交互数；选中的页用浅蓝底/描边，右侧 ⋮ 可重命名、上移、下移、删除；下方“某页的控件”卡片列出每个控件的类型徽标、显示名、C++ 键/事件/接收模块等；点行编辑、⋮ 菜单复制/排序/删除、底部 `＋ 添加控件`。截图 [02](screenshots/02-editor-preview-modules.png)、[03](screenshots/03-editor-widgets-all-types.png)、[04](screenshots/04-editor-preview-controls.png)。
- “外观与布局”：真实调色板色块的四张配色卡、不透明度滑杆、字符图标 + 可选图片、宽度/字体/角落、标题/信息详略/状态点/总览行。截图 [05](screenshots/05-editor-appearance.png)。图片选择通过系统 DocumentsUI，在真机选择了自制透明梯度滑杆图标，缩为 160×160 RGBA PNG（5,961 bytes，7,948 base64 字符）并显示缩略图/替换/移除，截图 [06](screenshots/06-editor-icon-picked.png)；`logs/icon-processing.txt` 记录尺寸。原图 [uilab-icon-original.png](uilab-icon-original.png)，压缩结果 [uilab-icon-stored.png](uilab-icon-stored.png)。

## 自定义模型

项目 JSON：`schema=1` 不变，`overlay.version=2`。旧 v1 文件没有 `pages` 时迁移为一个默认“主页”，其中只有内置 `modules` 控件，外观十项原样保留。

```json
{
  "version": 2,
  "palette": "aurora", "opacity": 94, "icon": "U", "iconImage": "<base64 PNG>",
  "stateDot": true, "width": "standard", "fontSize": "standard",
  "anchor": "bottomRight", "title": "UI 实验室", "detail": "standard", "summary": true,
  "pages": [
    {"id": "page_main", "title": "模块", "widgets": [{"id": "modules", "type": "modules"}]},
    {"id": "page_controls", "title": "控件", "widgets": [
      {"id": "heading", "type": "text", "text": "实时调参", "style": "section"},
      {"id": "arm", "type": "toggle", "label": "允许 C++ 操作", "value": "false", "eventName": "change", "target": "auto"},
      {"id": "write_memory", "type": "checkbox", "label": "写入靶场 T1", "value": "false", "eventName": "change", "target": "auto"},
      {"id": "note", "type": "input", "label": "备注信息", "hint": "输入后按完成", "inputType": "text", "value": "", "eventName": "change", "target": "auto"},
      {"id": "speed", "type": "slider", "label": "写入值", "min": 0, "max": 100, "step": 5, "unit": "", "value": "50", "eventName": "change", "target": "auto"},
      {"id": "mode", "type": "radio", "label": "运行模式", "options": [{"label": "快速", "value": "fast"}, {"label": "稳定", "value": "stable"}], "value": "fast", "eventName": "change", "target": "auto"},
      {"id": "button", "type": "button", "label": "发送到 C++", "style": "primary", "eventName": "click", "target": "auto"}
    ]},
    {"id": "page_about", "title": "说明", "widgets": [{"id": "about", "type": "text", "text": "…", "style": "body"}]}
  ]
}
```

实际内嵌的完整内容见 [uilab-injected-config.json](uilab-injected-config.json)。编辑器的全部限制同时由 `CppOverlaySettings.normalized()` 和运行时 `OverlayOptions` 双重规范化：

| 内容 | 规格 |
| --- | --- |
| 页面 | 1–8 页；每页 16 字符标题、独立 ASCII `id`，稳定的创建/重命名/复制；无限嵌套不支持 |
| 控件 | 每页最多 24 个；全项目只允许一个内置 `modules`；键与事件名 `[A-Za-z][A-Za-z0-9_]{0,23}`，跨项目唯一；`target=auto` 或指定模块 id |
| `text` | 最多 600 字、保留换行；样式正文 / 说明 / 小标题；不发送事件 |
| `modules` | 原生模块列表中一类控件；显示模块开关、状态、错误与周期；总开关仍在所有页面顶部 |
| `button` | 主/次样式；点按发送 `event=<eventName>, id=<键>, value=1`；还可单独触发指定模块 |
| `toggle` | 原生开关，值 `"true"`/`"false"`；改变就发事件 |
| `checkbox` | 独立原生复选项；默认未选；改变发事件 |
| `input` | 单行文本 / 数字 / 密码；最多 256 字；提示、默认值；键盘完成或失焦提交事件 |
| `slider` | 整数最小/最大 ±1,000,000、跨度 ≤1,000,000、步长≥1；值自动按步长对齐；可带单位；松手发事件、拖动中实时预览 |
| `radio` | 2–12 项（每行 `显示文字=发送值`）；默认值必须是其中一项；选中发事件；发送的是 `value` 而非显示文字 |
| 图标图片 | PNG/WebP/JPG 由 App 解码，保持比例居中放入正方形透明底，逐级缩到 ≤160px，要求 base64 ≤180000；运行器只接受有效 base64、≤140000 字节解码内容、尺寸≤1024，失败则回退字符图标；图片放入项目 JSON 和新注入包，不联网 |

推荐默认是“琥珀工程 / 100% / G / 显示状态点 / 312dp / 标准字号 / 左上 / 标题用项目名 / 标准详情 / 显示总览 / 单页主页(模块列表)”。恢复默认先弹确认，只改草稿；保存前退出仍会询问保存/放弃/继续编辑。应用重启/旋转由 `onSaveInstanceState` 保留草稿文字与结构，图片以 base64 进入同一状态。

## C++ 接收协议

无交互控件的方案（含旧项目）仍然调用 `ModuleRuntime.invoke(path, "overlay-on")`，完全保留 v1 行为。只要有至少一个交互控件，`input` 是紧凑 JSON：

```json
{"ggui":2,"seq":7,"page":"page_controls","event":"note","id":"note","value":"12345",
 "values":{"arm":"true","write_memory":"true","note":"12345","speed":"75","mode":"stable"}}
```

- `values` 是**所有页所有值控件**的完整当前快照：toggle/checkbox 为 `"true"|"false"`，slider 为步长对齐的十进制整数，input 是输入字符串，radio 是选项 `value`。button 不进入 values。
- 周期 tick 时 `event="" id="" value=""`，但 `values` 和 `seq` 仍为最新；一次纯 tick 不会重复发送旧事件。
- 按钮/控件改变携带 `event`、`id`、`value`。`seq` 只在 UI 交互时递增，tick 保持当前值。事件交给 `target`：先找指定模块，否则首个已开启模块，否则首个模块；事件触发不要求目标模块的周期开关已开，但仍受顶部总开关约束。
- 总开关 OFF 不调用任何 native；此时控件值仍在本地更新和保存，事件保留每个模块最新一条，ON 时首先投递，再进入周期。ON 前连续多次改值只保证最新事件和完整快照，不承诺逐次重放所有中间事件。
- 值保存在目标应用私有 `ggtool_overlay_ui` 的 `value_<键>`，折叠/重开/重进仍保留；卸载或清除目标数据恢复方案默认值。换预设但继续用同键时，旧运行值会按新定义重新规范化（如非法 radio 值回第一项）。

`ggui.h` 是 header-only C++17，App 打开项目时自动和 `ggmemory.h` 一起安装；源码编辑器模板也新增“读取悬浮窗控件（ggui.h）”。示例：

```cpp
#include "ggui.h"
int gg_user_entry(const std::string &input, std::string &output) {
    ggtool::ui::Input ui(input);
    if (!ui.valid()) { output = "bad input"; return 1; }
    if (ui.triggered("click")) {
        bool arm = ui.boolean("arm", false);
        long long speed = ui.integer("speed", 50);
        std::string mode = ui.text("mode", "fast");
        output = "click arm=" + std::to_string(arm);
    } else if (ui.changed("speed")) {
        output = "speed=" + std::to_string(ui.integer("speed"));
    } else {
        output = "tick note=" + ui.text("note", "");
    }
    return 0;
}
```

API：`valid() / legacy() / hasControls() / sequence() / page() / event() / id() / value() / triggered(name) / changed(key) / has(key) / values() / text(key, fallback) / boolean(key, fallback) / integer(key, fallback) / number(key, fallback)`。字符串完整解码 JSON 转义、UTF-8 与 `\uXXXX`/代理对；未知字段可跳过；非法/截断 JSON `valid()==false`。原生 `ggui_parser_test.cpp` 覆盖 legacy、事件、转义、代理对、类型转换、未知字段、非法输入；本机 MinGW g++ `-std=c++17 -Wall -Wextra -Werror` 结果 [logs/ggui-parser-test.txt](logs/ggui-parser-test.txt)。设备上同一头文件由 GGTool Clang 与 `ui_lab.cpp` 一起编译成功并通过下列真实交互。

## 真机验收（最终 session）

环境：MI 8 `e848a359`，Android 10/API 29，arm64-v8a，1080×2248 @440dpi，自有 `com.ggtool.vmpfixture`。`UILab` 项目在设备内用 GGTool Clang 0.5.0 编译：`编译成功 · 5856 ms`，产物 666,408 bytes，SHA-256 `dd82b810…56dd0f`，与最终项目 JSON 的 `sha256` 一致；注入后包内配置回读为 `version=2, palette=aurora, iconImage=true, pages=3, controls=6`。

| 环节 | 截图 / 原始观测 |
| --- | --- |
| 工具页与编辑器 | 最终版 `01–05`；从 UILab 工具摘要进入编辑器，选“控件”页实时预览包含标题、开关、复选框、输入框、滑杆、单选、按钮；展开预览只响应本地草稿，不调用 native。 |
| 自定义编辑器实际建控件 | 在“cpp测试”项目里用 UI 从空页逐一添加文字、按钮、开关、复选框、输入框、滑杆、单选项，表单校验通过并保存：`cpp_project.json` 里出现 `version=2`、`pages[1].title="T"`、7 个控件/6 个交互控件（类型、键、事件、默认值均落盘）。最终 UILab 快照进一步包括 3 页、自定义图片、中文标签与参数，工具摘要 `极光青 · 标准 · 右下 · 3 页 / 6 个交互控件 · 1 个模块`。 |
| 图片替换 | 系统 DocumentsUI 选择 256×256 RGBA 原图；编辑器图片处理和保存得到 160×160、5961 bytes PNG，base64 7948 字符；最终注入资产 `imageIcon=true`；运行器折叠显示该图而不是字符 U，尺寸仍为 48dp/56dp（`07`）。 |
| 展开与分页 | 点图标：`OVERLAY_EXPANDED x=211 y=1453 width=858 height=665 page=page_main`；点“控件”：`OVERLAY_PAGE id=page_controls index=1`，面板重夹到 `y=654`；随后可切“说明”与回到“模块”。截图 `08–10,16–17`。 |
| 周期 + 完整快照 | 主开关 ON：`STATE enabled=true`；在 `intervalMs=1000` 下日志 29 次 `ui tick seq=7`，输入都带所有六个控件的当前值；间隔约 1.06–1.1s。每次 tick `output` 回显 `arm/write/speed/mode/note`。 |
| C++ 开关 | 点允许 C++ 操作：`UI_EVENT key=arm event=change value=true seq=2 active=true`；C++ 返回 `ui event=arm:true ... arm=1 write=0 speed=50 ... rc=0`。 |
| C++ 复选框 + 真实写入 | 点写入靶场 T1：`UI_EVENT ... write_memory:true seq=3`；C++ 输出 `ui event=write_memory:true ... arm=1 write=1 speed=50 ... T1=50@0x76b3ab0b04 rc=0`。目标界面同时从 555 变 50（`11` 背景）；说明不是只打日志。 |
| C++ 滑杆 | 拖到 75：`UI_EVENT key=speed ... value=75 seq=4`；C++ 输出 `... speed=75 ... T1=75@0x76b3ab0b04 rc=0`，目标 T1 显示 75（`12`）。 |
| C++ 单选与按钮 | 选稳定：`... mode:stable seq=5`；点主按钮：`UI_EVENT key=button event=click value=1 seq=6`，C++ 的 `ui.triggered("click")` 分支返回 `ui action=button seq=6 arm=1 write=1 speed=75 mode=stable note= T1=75@... rc=0`。`13`。 |
| C++ 输入框 | 点输入框：`OVERLAY_INPUT_FOCUS focusable=true`，`dumpsys input_method mInputShown=true`，`mServedView=android.widget.EditText`；输入 `12345` 可见；按键盘完成：`focusable=false`、`UI_EVENT key=note ... value=12345 seq=7`，C++ 在同一秒返回 `... note=12345 T1=75@... rc=0`，键盘隐藏后面板回到屏幕内（`14–15`）。 |
| OFF 排队、ON 投递 | 首次打开时主开关 OFF，点按钮：日志 `UI_EVENT key=button ... seq=1 active=false`，无 `EXEC`；随后 ON，同一个 `seq=1` 的 click 输入首先执行并返回 `action=button seq=1 arm=0 ...`，之后开始 tick。之后所有交互日志都持续可见（`09–10`、完整日志）。 |
| 状态持久化 | 折叠再展开（同一进程）后，`note=12345, speed=75, mode=stable, arm=true, write_memory=true` 在 UI 和后续 ticks 中保留；上述最终 session 的 29 次 ticks 都保持该状态。 |
| 长按隐藏与重进 | 周期运行中长按标题栏：`OVERLAY_HIDDEN active=true x=211 y=654`；隐藏后 n57–n66 仍继续 tick，输入仍包含 arm/write/speed/mode/note，目标 T1=75 不变；截图 `18` 无窗口。Home 再进入：`STATE enabled=false`、`OVERLAY_DETACHED`、`OVERLAY_ATTACHED ... expanded=false x=898 y=1920`；`19` 为右下图片图标、灰色待机点。 |
| 旧 v1 兼容 | 新 bridge + EditorLab 的 v1 项目/无 `pages`：`CONFIG ... imageIcon=false ... pages=1 controls=0`；日志中**没有** `UI_REQUEST` JSON，模块结果仍是 `editor:overlay-on:3 rc=0`。`20` 与 [logs/legacy-regression.log](logs/legacy-regression.log)。 |

### 源码里的验收模块

[UILab-project/src/ui_lab.cpp](UILab-project/src/ui_lab.cpp) 是实际注入的 C++17 源码：用 `ggtool::ui::Input` 读开关/复选/文本/数字/模式；只有 `arm && write_memory` 时才通过 `ggmemory.h` 的 `resolveExport`/`writeU32`/`readU32` 写 `libvmpfixture.so` 的 `ggs_vmp_target[1]` 并读回。它是接收与执行证据，不依赖读取 UI 日志；`T1=50→75` 同时出现在独立目标界面和模块读回输出里。测试只写自有靶场，未尝试 cross-process/ptrace/root。

## 自动单测与构建

- 最终 `:app:testDebugUnitTest :app:assembleDebug --offline --no-daemon` 成功。
- **31 suites / 209 tests / 0 failures / 0 errors / 0 skipped**；新增 `CppOverlayDesignTest` 6 项：默认页与三层往返、非法字段规范化、唯一 ID 与单模块列表、页/控件/文本上限与图片格式、负范围滑杆对齐、v1 JSON 迁移；原有 `CppOverlaySettingsTest` 5 项继续通过。摘要见 [logs/unit-tests.txt](logs/unit-tests.txt)。
- `tools/build_cpp_runtime.ps1` 已修正为容忍 javac 的无害 deprecation stderr 提示（显式检查 `$LASTEXITCODE`），重新生成 `app/src/main/assets/inject/bridge.dex`（63,792 bytes，SHA-256 `b477daf01b8aec556d6ba6321f8913e51cc06fc1ef5b03039fa8f551643843ee`）与 `libggtool_runtime.so`（8248 bytes，SHA-256 `a2332e8c305c5a3077803eff0ee628e8cd34d42a03c16ee1ae1153ea3b77f4c9`）。native C ABI 未变，源码 `inject_runtime.c` 未改。
- 最终注入包由更新后的 App 在设备上生成、安装、运行，日志是原始 `adb logcat -v threadtime -s GGToolOverlay:I`；没有把早期轮次或手写控制台输出当成本轮日志。

## 明确边界

- 修改只对所有新注入包生效；已安装旧包不会实时收到新样式。值控件运行状态保存在目标应用私有偏好中，清除目标数据/卸载才重新回到方案默认值；长按隐藏和主开关 OFF 不等于撤销已产生的内存修改。
- 仅 MI 8 / Android 10 API 29 / arm64 的该 fixture 实测。未验证任意 target、Android 11+、16KB 页、SELinux 强制或跨进程。向目标进程注入和运行任意 SO 本身是高风险操作，样例仅用于自有靶场。
- 输入框通过将 overlay 暂时设为可聚焦窗口来调用系统 IME；普通状态仍为 `FLAG_NOT_FOCUSABLE`。在 MIUI 10/自带上滑键盘下验证为自动上移使输入框可见，提交后恢复原布局；其他 IME 的遮挡行为没有逐一验证。事件提交时机为键盘完成/失焦，非逐字符发事件（值快照随字符更新，tick 可读当前输入）。
- 操作类控件的事件合并：OFF 或模块执行期间的快速连续交互保留每个目标模块最新一条事件与最新完整快照，不保证重放每一个中间事件。周期 tick 与事件在同一后台线程串行执行。
- 编辑器是原生 Android View 程序化 UI；支持键盘操作/可见文本，但没有做过 TalkBack 完整审计，也没有手势拖拽排序（用菜单上移/下移）。自定义颜色、任意布局嵌套、条件脚本/联动尚未开放；图标支持字符或静态位图，不支持 SVG/动画。图片会重采样/可能损失细节；复杂图片压不到阈值时提示换图。
- 本轮保留仓库中原有大量未提交修改，不清理、不提交、不回滚用户已改的工作台/编辑器。测试用 BKS 证书与示例 APK 仅用于自有靶场调试，不可作发行签名。

## 复现

```powershell
$env:ANDROID_HOME='C:\Users\21851\AppData\Local\Android\Sdk'
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
cd C:\ggtool
.\tools\build_cpp_runtime.ps1
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain --no-daemon --offline
# 设备
adb install -r .\samples\cpp-studio-verification\overlay-v2\UILab-periodic-injected.apk
adb shell pm clear com.ggtool.vmpfixture
adb shell monkey -p com.ggtool.vmpfixture -c android.intent.category.LAUNCHER 1
# 在目标页点右下自定义图标，切到“控件”；先点按钮（OFF 排队）再开总开关
adb logcat -v threadtime -s GGToolOverlay:I
# 主机协议测试
g++ -std=c++17 -O2 -Wall -Wextra -Werror -I app/src/main/assets/cpp_sdk `
  samples/cpp-studio-verification/overlay-v2/ggui_parser_test.cpp -o build/ggui_parser_test.exe
.\build\ggui_parser_test.exe
```
