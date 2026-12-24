# C++ 项目工作台与多模块注入

GGtool 里的“标准 C++ 项目”现在打开的是模块化工作台。一个项目可以保存多个互相独立的
内存修改模块；每个模块有自己的 `.cpp`（或导入的 `.so`）和项目内产物，并可单独编译、
启停、导出和注入。旧项目第一次打开时会自动把 `code.cpp` 迁移成 `src/main.cpp`。

想从零写一个模块，先看 [C++ 模块编写教程：入口、内存与悬浮窗](cpp-scripting-tutorial.md)（也内置在 App 的「社区 → 教程」中，可离线阅读）：它按“最小入口 → `ggmemory.h` 定位/读写 → `ggsearch.h` 的 `gg::memory` 便捷搜索/值组 → `ggui.h` 控件协议 → 完整示例”的顺序讲解，并有配套源码和常见问题对照。本文侧重工作台功能与验收记录。

## 用户流程

1. 在项目页新建“标准 C++ 项目”并打开。
2. “源码模块”创建一个入口 `.cpp` 和独立模块；“头文件”维护项目共享的
   `include/*.h|hpp`，每次编译都会随入口源码一起放入源码包。
3. 安装与 GGtool 同签名、版本 `0.5.0+` 的 GGTool Clang 编译插件并打开一次。
   工作台只有在 `pluginState == 2`（插件版本、同签名）时才允许编译。
   每个模块调用单独的 Binder 编译任务，产物只在校验成功后替换
   `artifacts/libggm_<module-id>.so`；失败时保留上次成功产物并显示错误。
4. “导入 SO”先检查 ELF64 小端、EM_AARCH64、`gg_module_run_v1` 和
   `gg_module_free_v1`。可以导入为独立模块，也可以关联到已有源码模块并替换它的当前
   产物。关联只是“来源记录”，不证明该 SO 确由该源码生成；源码随后改变会显示
   “源码已变更”。独立导入的模块可以后再关联或取消关联。
5. “导出全部 C++”写 `sources/` 与 `cpp_export.json`，只包含存在的源码并列出缺失来源；
   “导出全部 SO”写 `libraries/` 和 `cpp_libraries.json`（模块名、ABI、SHA-256、来源）。
   两个 ZIP 写到 `GGtool/export/`。
6. 可先在工具页点“悬浮窗方案”摘要块，打开带实时预览的样式编辑器：在“界面与控件”
   里编排分页和控件，在“外观与布局”里设置配色、图标、尺寸与信息量，再点“保存方案”。
   选项和控件见下面的“每项目悬浮窗样式”。
7. 自动注入选择目标 APK 和要包含的模块，生成的 APK 也写到 `GGtool/export/`。项目里的
   `overlay` 方案会写进注入包的 `assets/ggtool_inject.json`；改动需要重新注入才生效。
8. 注入后，在目标进程可见 Activity 的上层出现同一个悬浮窗：
   * 初始是一个 **48dp 可见圆形图标、56dp 触控热区**；所有项目、字号和配色都使用同一
     尺寸常量，放大面板字体不会放大或缩小图标。
   * **单击**图标展开，单击面板标题栏折叠；**拖动**图标整体可以移动，展开后用顶部带
     `⋮⋮` 的标题栏拖动。按住标题栏不松开可拖动，移动超过触控阈值会取消长按；开关和
     滚动区保留自己的操作，不把整块面板当拖动区。
   * **长按**图标或面板标题栏隐藏悬浮窗并提示恢复方式。隐藏只收起窗口，不停止已经运行的
     周期模块；离开目标应用再进入（或重新打开目标）后恢复为图标态，总开关回到 OFF。
   * 拖动位置按横/竖屏分别保存到目标应用私有存储 `ggtool_overlay_ui`；重新进入和进程
     重建后沿用最后位置。项目“初始位置”只在该方向尚无运行记录时使用，屏幕旋转/越界时
     会重新限制在系统栏以内。
   * 总开关初始 OFF；OFF 不初始化运行器、不映射任何模块库。
   * 默认预设只有“主页 → 模块列表”。模块行包含模块开关、单次/周期方式、当前状态与
     最近一次返回。折叠/展开不销毁运行状态；可在编辑器里增加菜单页和调试控件。
   * ON 后按项目顺序在同一个后台线程串行调用；单次模块只执行一次，周期模块按设置
     间隔（500/1000/2000 ms 可选）重复。不同模块异常互不影响。
   * OFF 只取消后续调度；Android 不卸载已映射库，已应用的内存修改也不会撤销。
     重新 ON 会从计数 1 开始；改 SO 后要重新注入并重启目标，已加载库不能热替换。
   * 目标全部 Activity 停止时自动 OFF 并移除窗口；返回后窗口重新挂载且总开关为 OFF。

当前限制：一个编译模块的入口是一个 `.cpp`，可带项目共享头文件；暂不支持在一个编译
任务里写多个 `.cpp`。导入的无源码模块可导出/注入，但不会被伪装成源码导出的一部分。
工作台对新编译的模块比较入口和全部随包头文件。只改共享头文件也会提示“源码已变更”，包括未直接引用该头的模块。历史记录只保存了入口摘要，第一次重新编译前可能显示“头文件未校验，建议重编”。导入 SO 的关联仍只比较入口源码。

## 新建源码模块

「工程文件 → 新建模块」提供简易、脚本、专业三种起点。简易模式也可从「工具 → 新建功能模块」进入。填写参数后先查看文件变化和完整源码，确认后打开普通编辑器。脚本模式创建引用 `ggtool.h` 的最小函数，专业模式保留原始入口。三种模块共用 schema 1、编译、导出和分享流程。

简易模式默认启用时执行一次。基址偏移、导出符号和指针链还可配置悬浮窗事件或 500/1000/2000 ms 周期，支持安全开关和数值控件来源。旧版 `value_search` 保持原有 Dword 行为；新默认 `value_search_v2` 使用 `ggsearch.h`，每次会话选择一个 I8/U8、I16/U16、I32/U32、I64/U64、F32/F64 类型，可用 Eq/Ne/Lt/Le/Gt/Ge/InRange/OutOfRange/BitEqual/BitNotEqual，以及自然/逐字节/步长对齐。它支持固定新值、单次或控件事件触发与安全开关，不读取控件数值，也不提供周期选项，因为第一次修改后原搜索值通常不再匹配。只有完整且唯一的整数 Eq 命中才自动写入；Partial 始终只报告。“未知值搜索”使用宿主 worker 建立基线后按变化条件筛选，只读报告；“字节模式”把 AOB/HEX 或 UTF-8/UTF-16LE 文本转成带通配掩码的 `BytePattern` 并调用 `beginBytes`，只读报告、不写内存；“值组模式”把 `偏移:类型 比较 值 [第二值]` 行解析为强类型 `PatternToken`，一次 `beginPattern` 窗口扫描同时验证全部条件，默认 Natural/只读报告，支持 Byte/Stride、只读范围和同套限额。四种生成侧配方都不写入，只有 `value_search_v2` 的完整唯一整数 Eq 才可选择自动写入。下面是选择配方的依据。

自行编写 C++ 时，`gg::memory::replaceUnique<T>` 封装了完整唯一检查、旧值复核和写后读回，仅整数 T 可用于自动写入；`findUnique<T>/findGroup<T>` 返回的 `Found<T>` 支持 `read<U>(offset)` 与 `patch<U>(offset, expected, next)`，偏移须在同一可写区内。工作台默认整数 Eq 写入配方现在也改为生成这个便捷调用，预览源码由 58 行缩短为 32 行，安全条件仍由 SDK 统一维护；只读枚举、范围/位比较、未知值、字节/值组、异步句柄继续使用完整底层接口。详见 [C++ 内存搜索 API](cpp-memory-search-api.md) 的便捷层一节。

| 已知信息 | 配方 | 行为 |
| --- | --- | --- |
| 库名和字节偏移 | 基址 + 偏移 | 修改指定字段，可加附加偏移 |
| 库名、类型和条件 | 值搜索 | 新版可搜 10 种数值类型和比较/闭区间；默认指定库可读写段，也可显式包含只读映射做只读报告。完整唯一且可写时才修改；旧 `value_search` 仍可打开并保留相对 Dword 筛选 |
| 导出数据名 | 导出符号 | 从数组下标和字节偏移定位，默认只读 |
| 明确的逐层偏移 | 指针链 | 从导出符号或模块偏移开始，默认只读 |

四份表单各自保留本次输入。勾选「修改数值」后可填固定新值，所有修改都需写后读回。项目只保存生成的源码。重新生成前请留意整份覆盖提示。[教程](cpp-scripting-tutorial.md#新建模块--从表单生成第一份源码)包含字段示例、纠错和重编练习。

## 试用控件回显示例

1. 点工作台顶部的编译环境状态，选择“添加 ggtool.h”。这会为当前项目添加一个共享头文件。已有副本会保留，超出编译包限制时不写入。
2. 在添加成功的提示里选择“创建回显示例”。若项目已有 `ggtool.h`，在编译环境里可以直接创建。确认名称后，编辑器会打开包含 [ui_preview.cpp](../samples/cpp-authoring/ui_preview.cpp) 完整内容的独立模块。取消不会新建模块。
3. 点击编译。这个示例仅回显控件输入，没有交互控件时返回 `ready`。可按自己的方案修改按钮 ID、事件名、开关键和数值范围。

当前 `ggtool.h` 提供 `GG_MODULE`、`GG_TRY`、`Result` 和 `Context`。示例中的 `arm` 初始值应设为关，重新打开可能恢复上次保存的值。项目沿用自己的 `ggui.h`，旧副本可能缺少新版对协议版本和重复字段的严格校验。[契约测试与使用说明](../samples/cpp-authoring/README.md) 列出了错误码和示例输出。

## 项目数据

```
<project>/
  cpp_project.json              # schema=1，overlay{}，modules[]，全部使用相对路径
  src/<name>.cpp                # 每个源码模块一个入口
  include/**/*.h|hpp            # 共享头文件
  artifacts/libggm_<id>.so      # 每个模块当前最后一次成功产物
  .cpp-editor/drafts/           # 隐藏的自动恢复草稿（退出保存或丢弃后删除）
  .cpp-editor/backups/          # 隐藏的自动/手动版本备份（最多 20 份自动备份）
```

`cpp_project.json` 每项包含：稳定 `id`（`m_` + 8 位十六进制）、显示名称、可选 `source`、
`origin`（`none|built|imported`）、产物 SHA-256、构建输入摘要或关联源码 SHA-256、
`builtAt`、最近错误、`intervalMs`（0 为单次）。项目复制、分享/备份已包含这些目录；
分享不会包含隐藏的编辑历史与回收站。

## 每项目悬浮窗样式

工作台“自动注入”卡片里的“自定义悬浮窗样式”打开 `CppOverlaySettingsActivity`。它是
一个与更新后的 C++ 工作台一致的双页签设计器：顶部按实际 dp 实时预览图标/展开两种
状态，使用项目的真实模块名、当前页与模拟运行状态（不会执行模块）；预览里的控件可
拖动、选中、输入，只响应本地草稿。下方分段切换“界面与控件 / 外观与布局”，切换时
自动把预览收为图标态，避免高预览遮住目标编辑区。

* “界面与控件”管理页面菜单和当前页控件。页面行显示序号、标题与控件数，右侧 ⋮ 可
  重命名、上移、下移、删除；控件行显示类型、显示名、C++ 键/事件/接收模块，点行编辑，
  ⋮ 可复制、上移、下移、删除。底部“添加控件”只展示合法类型；整个方案只允许一个
  模块列表控件。页面最多 8 个，每页最多 24 个控件。
* “外观与布局”使用带真实色块的配色卡，保留配色、不透明度、字符图标、状态点、宽度、
  字号、初始角落、标题、详情和总览行，并新增自定义位图图标。图片经系统选择器读取，
  透明底居中缩放为 160×160 PNG 后内嵌到项目 JSON，编辑器提供缩略图、更换、移除。
* 各控件用底部样式表单编辑：显示文字、按钮主/次样式、文字正文/说明/小标题、开关或
  复选框默认值、输入类型/提示/默认值、滑杆范围/步长/单位/默认值、单选项显示值/发送值、
  C++ 键、事件名、接收模块。键与事件名限 `[A-Za-z][A-Za-z0-9_]{0,23}`，同一项目内键
  唯一。滑杆、单选项等所有字段都做边界校验并即时更新预览。

底部“恢复推荐默认”先确认，只重置草稿；点“保存方案”后才以原子替换写入本项目的
`cpp_project.json`。有未保存修改时返回会询问保存/放弃/继续编辑；屏幕旋转/后台重建
由实例状态保留未保存草稿。工作台入口显示当前摘要，例如
`极光青 · 标准 · 右下 · 3 页` / `6 个交互控件 · 1 个模块`。

| 分组 | 自定义项 | 可选值 | 默认 | 说明 |
| --- | --- | --- | --- | --- |
| 外观 | 配色方案 | 琥珀工程 / 极光青 / 高对比黑 / 晴空浅色 | 琥珀工程 | 每套同时定义背景、文字、边框、成功/错误和开关色；不开放任意十六进制颜色，避免低对比 |
| 外观 | 面板不透明度 | 85%–100% | 100% | 只调展开面板背景，文字、开关和图标保持不透明 |
| 外观 | 图标字符 | 2 个英文字母/数字或 1 个宽字符 | `G` | 字符经规范化后仍放在同一个 48dp 圆形里；适合在多个注入包间识别项目 |
| 外观 | 运行状态点 | 显示 / 隐藏 | 显示 | 图标右下角：待机灰、运行中青绿、有失败红；隐藏后图标更简洁 |
| 布局 | 展开面板宽度 | 紧凑 276dp / 标准 312dp / 宽屏 360dp | 标准 | 屏幕更窄时自动收缩，保留边距 |
| 布局 | 字体大小 | 小号 / 标准 / 大号（0.90× / 1× / 1.18×） | 标准 | 调整标题、模块名、状态；开关等触控区不缩小 |
| 布局 | 初始位置 | 左上 / 右上 / 左下 / 右下 | 左上 | 尚无该方向拖动记录时的落点；之后优先用保存的运行位置 |
| 内容 | 面板标题 | 最多 12 个字符；留空用项目名 | 项目名 | 实时预览和注入配置都使用解析后的标题 |
| 内容 | 信息详略 | 标准 / 简洁 | 标准 | 简洁收起常规返回值和次数；**失败行和完整错误始终保留**，不会被简洁模式隐藏 |
| 内容 | 顶部总览行 | 显示 / 隐藏 | 显示 | 显示“运行中 · 已选择 x/y”等；隐藏后总开关和模块列表仍在 |

原项目没有 `overlay` 字段时按上表默认值打开；未知枚举、越界不透明度、控制字符、过长
标题/图标会在 `CppOverlaySettings.normalized()` 中逐项规范化，避免坏配置让工作台无法
打开。项目保存的标题为空时，`CppInjector` 用项目名解析成注入包里的非空标题；自定义值
随项目 JSON 保存，因此复制/备份项目也会保留同一方案。改方案后旧注入包不会自动更新，
需要再次注入安装。

目标应用私有存储里的拖动位置、临时隐藏和展开状态是运行态，不回写 GGtool 项目。
同一目标包重新注入另一套方案时，如果旧包的私有数据没有清除，仍会优先沿用之前保存的
位置；换用新包或清除目标数据后才重新应用项目“初始位置”。长按隐藏也不等同于关闭
总开关。

### 页面与控件

`overlay.version=2` 在保留上述十项的同时加入 `pages[]`；旧项目没有该字段时自动得到
一个只含 `modules` 控件的“主页”，外观和行为不变。每页有稳定 ASCII `id`、最多 16
字符标题、控件列表；运行时在总览下显示可横向滚动的页面标签，只有一页时不显示标签。
内置 `modules` 控件可在任意页，显示原生模块开关、完整状态/错误和周期；顶部总开关始终
独立存在，所以把模块列表放到第二页仍然可以随时停用。

| 控件 `type` | 可配置项 | 运行时显示 / C++ 输入 |
| --- | --- | --- |
| `text` | 最多 600 字、可换行；正文/说明/小标题 | 纯显示，不进入 `values`、不发事件 |
| `modules` | 仅位置；整个方案一个 | 原生模块列表；不进入 `values` |
| `button` | 显示文字、主/次样式、事件名、接收模块 | 一次点按发事件，`value="1"`，可单独触发指定模块 |
| `toggle` | 显示文字、初始 true/false、事件名、接收模块 | 原生开关；状态改变即发事件，快照为 `"true" / "false"` |
| `checkbox` | 显示文字、初始勾选、事件名、接收模块 | 原生复选项；改变即发事件，值规则同开关 |
| `input` | 显示文字、提示、初始值；文本/数字/密码；事件、模块 | 悬浮窗内可聚焦输入，键盘完成或失焦提交；最多 256 字符 |
| `slider` | 显示文字、最小值、最大值、步长、单位、初始值、事件、模块 | ±1,000,000 内整数、跨度≤1,000,000、步长≥1；松手发事件，值按步长对齐 |
| `radio` | 显示文字、2–12 项（显示文字=发送值）、默认项、事件、模块 | 原生互斥单选；选中发事件，C++ 收到的是发送值而非显示文字 |

“接收模块”默认自动（首个已开启的模块，否则首个模块），也可以指定本项目的模块 id。
事件交给指定目标时不需要该模块的周期开关开启，但仍受总开关约束。值控件默认事件名
`change`，按钮默认 `click`，都可在编辑器修改。`target` 仅决定事件送给谁；每次模块调用
的 `values` 都包含方案所有页的值控件。

运行值存在目标应用私有偏好 `ggtool_overlay_ui` 的 `value_<键>`，折叠、重开、重进后
保留，不写回项目默认值。清除目标应用数据/卸载才恢复默认。长按隐藏只隐藏当前前台
会话；重新进入仍回到图标态并关闭总开关，但已保存的控件值仍保留供下一次 ON 读取。

### C++ 接收：`ggui.h` 与 ggui=2

没有任何交互控件时，运行器继续传原始 `"overlay-on"`，v1 模块完全兼容。只要有至少
一个交互控件，`input` 改为紧凑 JSON：

```json
{"ggui":2,"seq":7,"page":"page_controls","event":"note","id":"note","value":"12345",
 "values":{"arm":"true","write_memory":"true","note":"12345","speed":"75","mode":"stable"}}
```

* 每次调用（含周期 tick）都有完整 `values` 快照；纯 tick 的 `event/id/value` 为空，
  不会重复旧事件。`seq` 只在 UI 交互时递增，纯 tick 保持当前序号。
* 事件包含按钮 `click`、开关/复选框改变、滑杆松手、单选项选中、输入框完成/失焦。
  输入过程中值和快照即时更新，但事件只在提交时发一次，避免逐字符触发。
* 总开关 OFF 时不调用 native；交互值仍可修改并保存，每个目标模块只保留最新一条待投递
  事件，ON 时先投递它再进入周期。周期很短或 OFF 时的连续快速交互不会重放每个中间事件，
  但下一次调用总能读到最新完整快照。
* `ggui.h` 为 header-only C++17，和 `ggmemory.h` 一样自动安装在项目 `include/`，不依赖
  Android/JSON 第三方库。`ggtool::ui::Input ui(input)` 的 `valid()/legacy()/hasControls()`、
  `triggered(event)/changed(key)`、`text/boolean/integer/number(key, fallback)`、`values()`
  等 API 可直接读取；字符串完整解码转义、UTF-8 与 `\uXXXX` 代理对。`input` 不合法时
  `valid()` 为 false，模块可返回清晰错误。源码编辑器“插入代码模板”还提供读取控件的
  当前 ABI 模板。

例如：

```cpp
#include "ggui.h"
if (ui.triggered("click")) {
    bool arm = ui.boolean("arm", false);
    long long speed = ui.integer("speed", 50);
    std::string mode = ui.text("mode", "fast");
    // 在此执行模块自己的受信任操作
}
```

不能将 `ggui.h` 当成安全边界：它只读调用方给的字符串；模块本身仍会被注入目标进程并
拥有目标 UID 的权限。自定义图片只支持静态 PNG/WebP/JPG，App 缩放居中内嵌；不支持
SVG/动画或任意 hex 配色。尚未提供页面嵌套、条件联动脚本、手势拖拽排序（用菜单上移/
下移）、I18n 或逐字符事件。更完整的协议、限制、真机步骤和原始日志见
[`samples/cpp-studio-verification/overlay-v2/README.md`](../samples/cpp-studio-verification/overlay-v2/README.md)。

## 源码编辑器

在新工作台里点“编辑源码”/项目头文件，打开的是项目内的 Sora + TextMate C++ 编辑器，
定位和旧版 C++ 编辑器相当，并接入了新工作台的逐模块编译：

* `src/<module>.cpp` 有 C++ 语法高亮、行号、当前行和括号配对；顶栏保存、保存并编译，
  以及撤销/重做/复制/粘贴/查找替换。头文件用同一编辑器，但不会显示没有意义的编译按钮。
* 旧版 `EditorSettings` 的字号（12–24）、行号、自动换行、主题（工程蓝图 / Solarized
  Light / Quiet light / Monokai）、自动保存、自动备份开关和偏好键全部保留。切换主题
  会重建 C++ TextMate 语言并重新分析，避免从深色主题切回蓝图时残留旧标记。
* 编辑菜单：全选、跳转到行、函数与类型大纲、`//` 注释切换、复制/删除/上移/下移当前行。
  符号栏有运算符、`//`、Tab、方向键、缩进/反缩进，`(`/`[`/`{` 自动补对并把光标留在中间。
* “插入代码模板”提供当前 `gg_user_entry` ABI 的最小入口、读取悬浮窗控件（`ggui.h`）、
  读/写 `uint32`（`ggmemory.h`）和头文件起始模板；同时读取共享目录
  `GGtool/templates/cpp/`，旧版模板标注“旧版参考”，不保证能直接按当前进程内 ABI 编译。
* 点击“保存并编译”把当前模块源码原子保存后返回工作台，由 GGTool Clang 插件编译该模块。
  保存采用 `SafeFileWriter` 的临时文件+原子替换，同时更新 `project_info.json.lastModified`；
  写入失败保留编辑内容，并允许复制代码或重试。源码读取失败、路径越界、文件不存在不会
  被静默当成空文件覆盖。

手机编辑安全网：

* 修改后标题显示 `•`、状态栏“未保存”；返回时询问“保存并退出 / 放弃更改 / 取消”。
  在后台按 Home 或进程意外结束，最后一次输入停顿约 1.2 秒或页面 `onPause` 时保存到
  `.cpp-editor/drafts/`。再次打开同一文件时会给出当前文件与草稿的差异，可选择丢弃或恢复；
  恢复仍需保存。原文未写入前，磁盘上的源码不会被草稿覆盖。
* 手动备份、自动备份与历史版本位于 `.cpp-editor/backups/`，文件按源文件路径哈希隔离，
  不进入模块列表、导出源码 ZIP 或编译包。自动备份只在内容变化时创建，最多保留 20 份
  自动版本，手动备份不参与淘汰；历史列表可看差异摘要、全文，或把快照恢复到编辑器再撤销/保存。
* 自动保存与自动备份共用 30 秒周期；开启自动保存时，成功的保存会清掉恢复草稿并显示
  “已自动保存”。自动备份保留的是触发时的编辑缓冲区，因此即使稍后撤销，历史中仍可找到
  那个中间版本。

边界：这是 TextMate 着色和基于文本的结构导航，另提供 SDK 清单驱动的轻量 API / 控件常量补全，不具备 Clang 语义补全。函数/类型大纲识别
常见函数、模板、class/struct，不覆盖宏展开、C++ 运算符重载或构造/析构；源码超过
1 MiB 时大纲跳过扫描但正文仍可编辑。另存为独立副本和系统文件选择器不在本轮范围。
真机验收截图、源码/产物快照和逐步观测记录见
[`samples/cpp-studio-verification/editor/`](../samples/cpp-studio-verification/editor/README.md)。

## 可选 C++ 控件绑定与诊断

悬浮窗样式页右上角的 **C++接口** 按钮会预览 `include/ggui_bindings.h` 新增或更新的行数。确认后只写这个头文件，采用临时文件原子替换，不改 `.cpp`。生成常量包括 `ggui_bindings::id_<键>`、`event_<键>` 和单选值，源字符串保持原样。标识符清洗稳定，C++ 关键字加后缀，项目中清洗后仍冲突时拒绝生成。控件重命名或删除前会列出引用它的源码模块。

源码编辑器菜单的 **API / 控件补全** 读取版本化 `api_manifest.json`，并加入当前项目生成头中真实存在的控件常量。接受补全只替换光标前的标识符片段，已有命名空间和表达式保留。SDK 缺失、API 版本不匹配或清单损坏时只停用补全，不影响编辑和保存。**检查悬浮窗引用** 会对明确的字符串式 API 调用提示缺失控件、事件、数字输入类型或接收模块不一致，这些提示不代替实际 Clang 编译。

编译失败时，工作台可浏览最多 32 条规范化错误，并按文件、行、列跳转。日志路径只允许当前模块入口或项目 `include/` 下存在的文件。SDK 头错误若伴随 Clang 用户调用注记，会优先跳回当前模块调用位置；无法映射的情况仍保留头文件定位和完整原始日志。绑定头按普通项目头文件参与编译包、复制、分享与源码导出。MI 8 联合验收记录见 [`M3 控件绑定验证`](../samples/cpp-studio-verification/m3-bindings/README.md)。

## 多模块 ABI（GGTool Clang 0.5.0）

0.4.0 每个库都把同一 `NativeBridge.run(String)` 注册成 JNI native，同时加载多个库会
互相覆盖。0.5.0 保留旧 `JNI_OnLoad` 兼容路径，并新增普通 C 接口：

```cpp
extern "C" int gg_module_run_v1(const char *input, char **output);
extern "C" void gg_module_free_v1(char *output);
```

成功时返回 0，结果里包含用户函数返回的 ` rc=N`；参数错误为 1，用户抛出 C++ 异常
为 2，内存不足为 3。插件为每个编译任务生成新的 `DT_SONAME`（`libggm_<hash>.so`），
v2 `getCapabilities()` 增加 `moduleAbi=ggmodule-c-v1`。`ElfVerifier` 仅允许同时导出
旧 JNI 入口和这两个模块符号。导入检查不替代对用户代码的信任判断：`.so` 会在目标
进程中执行。

注入包使用 `lib/arm64-v8a/libggtool_runtime.so` 作为共同的 `dlopen/dlsym` 加载器；
模块文件为 `lib/arm64-v8a/libggm_<id>.so`，`assets/ggtool_inject.json` 记录显示名、
启停配置和周期。未导出的 `com.ggtool.inject.InjectionOverlayProvider` 在目标启动时
安装 Activity 生命周期观察者；它不会自动调用任何模块 native。

## 进程内内存 API 与真实修改样例

工作台打开项目时会把内置的 `assets/cpp_sdk/ggmemory.h` 安装到
`include/ggmemory.h`（已存在则保留用户版本）。这是一个 header-only、C++17 的
进程内内存访问辅助库，模块直接 `#include "ggmemory.h"`，每次编译随头文件一起进包：

| API | 用途 |
| --- | --- |
| `findModule("libxxx.so", Module&)` | 解析 `/proc/self/maps`，得到已加载库的 load bias、地址区间和各段权限 |
| `resolveExport("libxxx.so", "symbol")` | 对该已加载库 `dlopen`/`dlsym`，解析导出的函数/数据符号地址 |
| `readMemory(addr, out, size)` / `writeMemory(addr, data, size)` | 带映射边界和读权限检查的字节读写；写只读页时临时 `mprotect(+w)` 后恢复原权限 |
| `readValue<T>` / `writeValue<T>`、`readU32` / `writeU32`、`readU64` / `writeU64` | 类型化读写（如写入 `uint32_t` 生命值、金币或结构体字段） |
| `scanValue32(module, value, hits, limit, writableOnly)` | 在模块的可读（默认仅可写）映射中扫描 4 字节对齐的 uint32 候选地址；需要调用者校验候选是否唯一/正确 |
| `lastError()` / `hexString(addr)` | 最近错误文本和十六进制地址格式化 |

这是**当前目标进程内**的 API：运行在注入的模块里，以目标应用自己的 UID/SELinux 权限
访问自己的内存，不需要 root，也不提供跨进程附加、ptrace 或 GameGuardian 功能。
修改只读/可执行段需要 `mprotect`，可能被某些 Android/SELinux 策略拒绝；扫描结果可能
不唯一，解析导出符号只适用于目标实际导出的符号。指针/偏移需要调用者自己确认。

工具页“内存修改模板”卡片提供 **载入模板**，一次加入两个可编辑、可编译、会做真实验证
写入的 C++17 单次模板（源码位于 `assets/cpp_sdk/examples/`）：

1. **模板1 · 搜索改善修改**（`search_refine_write.cpp`）
   * **普通搜索**：`scanValue32(module, kInitialValue, plain, limit)` 按目标当前值找到
     所有候选地址。
   * **改善搜索**：模板中的 `improveSearch()` 逐个检查候选地址后连续两个 u32 是否等于
     `kNeighbor1/kNeighbor2`，滤掉同值重复或偶然命中。只有改善后 **恰好一个**地址才继续，
     否则返回候选数并拒绝写入。
   * **修改**：核对旧值后 `writeU32(target, kNewValue)`，再 `readU32` 读回验证。
   * 默认参数：`libvmpfixture.so`、初始值 1121、相邻值 555/79、新值 `0x00C0FFEE`。
     靶场中 1121 的精确搜索已经唯一，所以实机返回 `plain=1 improved=1`；改善阶段仍执行
     相邻值验证。参数区注释写明换成其他目标时改库名/数值/相邻值。
2. **模板2 · 基址偏移修改**（`base_offset_write.cpp`）
   * `findModule(kModuleName, module)` 得到 `module.base`（模块加载基址）。
   * 目标地址 = `module.base + kOffset`，不依赖搜索当前值；先读旧值，再写入并读回。
   * 默认 `libvmpfixture.so`，`ggs_vmp_target` 的 ELF `st_value = 0x3B00`，
     目标 `ggs_vmp_target[3]` 偏移 `0x3B0C`，写入 `0x12345678`。模板顶部注释说明换目标
     时用 readelf/IDA 等确认模块名、字段偏移与写入宽度。

两个模板载入后是普通源码模块，可点开编辑、另存自己的参数、重新编译；不会在“载入模板”
时自动执行。默认参数只针对自有 VMP 靶场，不保证对任意目标模块/偏移有效。

模板轮真机（MI 8/Android 10，模板轮构建 `2e074825…dd374`，现为历史包）实际载入并分别编译成功，
注入后两个单次模块由总开关一起执行，原始日志：

```
template-search: plain=1 improved=1 -> 0x76b3ae6b00 1121 => 12648430 (verified) rc=0
template-base: base=0x76b3ae3000 + offset=0x3b0c -> 0x76b3ae6b0c 888 => 305419896 (verified) rc=0
```

同时用靶场自己的 `com.ggtool.vmpfixture.DUMP` 独立通道读回：
`target=12648430,555,79,305419896,2468,1357`，`shadow` 未变，证明 T0 与 T3 被分别
修改且 `module.base + 0x3B0C` 恰好指向 T3。载入界面、编译结果、运行输出与目标数值见
[`samples/cpp-studio-verification/templates/README.md`](../samples/cpp-studio-verification/templates/README.md)。
较早的符号改写/扫描冻结演示保留在 `samples/cpp-memory-modules/` 作历史资料，不再由
当前工具页的按钮载入。

## 可选模拟测试（M4A）

工具页新增“模拟测试”卡片（徽标“不接触真实进程”）和“打开模拟页面（非真机结果）”按钮。
模拟页面是独立的 `CppSimulationActivity`，不读取项目路径，也不调用项目文件、编译、注入或
导出代码。页面顶部固定显示“模拟测试 · 不是真机执行结果”，结果卡带“仅模拟 · 非真机”
徽标，底部再次说明没有编译、注入、加载 SO 或访问真实进程内存。

* **测试对象**：悬浮窗受保护写入、基址 + 偏移写入、搜索 + 唯一写入。它们直接复用 M1
  主机拒绝测试的 `golden/*.cpp` 评审逻辑和 `review::Library` 隔离测试替身；并非运行
  用户刚编辑的源码。
* **报文与快照**：UI 示例可选择按钮事件、tick（无事件快照）、旧式 `overlay-on` 或损坏
  JSON；可编辑 `id`、`event`、`speed`，选择安全开关 `arm` 为开（`true`）、关（`false`）、
  缺失或无效（`1`），也可取消“快照包含 speed 字段”。页面实时显示构造出的 `ggui=2`
  报文，不发送给任何目标。
* **故障或前置条件**：无故障、读取失败、写入被拒、恢复失败、写后读回失败、写后读回不一致、
  旧值不符、邻值读取失败、扫描失败、无候选、多候选、候选截断。每种示例只显示其 M1 测试
  覆盖的选项；故障只改本次调用新建的测试数据。
* **结果**：显示模拟返回值 `rc`、输出文本、错误阶段（输入/参数/定位/读取/写入/验证/拒绝等）、
  实际模拟报文、业务函数调用次数、读写校验次数，以及本次调用内测试数组的变化。
  `restore`、`verify`、`mismatch` 等会显示“值可能已变”的模拟数据变化，不承诺回滚。
* **实现与隔离**：`tools/build_cpp_simulation.ps1` 用 NDK 27.3 将重命名后的三个 golden
  `evaluate`、JNI 桥和 `sim_engine.h` 编译为 `app/src/main/jniLibs/arm64-v8a/libggtool_sim.so`
  （612,424 bytes，SHA-256 `8D08E49BE76027081387468CA575BAC844E365870BBB67507AD6FFDECAAB7622`）。
  该库只在用户打开模拟页并点运行时通过 `System.loadLibrary("ggtool_sim")` 加载，不进入
  `src/plugin.cpp` 编译包、注入运行器或源码/SO 导出 ZIP；其他 ABI 缺少该库时页面提示
  不可用，其余编辑、编译、注入和导出流程不受影响。`CppSimulationTest` 另以静态检查确认
  模拟源码不引用项目/构建/注入/导出类且模拟库不在 `assets/cpp_sdk`。

M4A 验收：新增 6 项 JVM 测试后全量为 45 suites / 282 tests，0 失败 0 错误 0 跳过；
`samples/cpp-authoring/check.ps1` 主机新增 `M4A simulation cases: PASS (46)`，并重新通过
全部原主机、严格编译和 `aarch64-linux-android29` NDK 编译（30 个单元）。MI 8 上
`CppSimulationDeviceTest` 通过（`OK (1 test)`，0.023 s），实际加载 arm64 模拟库并核对
三种示例正常路径、参数/输入/拒绝、11 类故障和阶段映射。用手工操作在 MI 8 的模拟页实测：
默认 `arm=true, speed=75` 点击按钮得到 `rc=0 成功 / applied 75 / 无（成功） /
word[1]: 555 → 75`；将 `arm` 选为 `false` 后得到 `rc=50 失败 / refused: arm is OFF /
用户动作拒绝（refused）`，调用 1 次、读写校验均为 0、数组无变化；选择“恢复失败 · 值可能已变”
后得到 `rc=32 失败 / write: restore failed; value may have changed / 写入（write）`；
模拟显示写入 1 次、校验 0 次、数组 `word[1]: 555 → 75`。截图、原始 dump、日志、哈希和边界见
[`samples/cpp-studio-verification/m4a-simulation/README.md`](../samples/cpp-studio-verification/m4a-simulation/README.md)。
模拟页控件路径由手工操作核对；MIUI 12 会拦截 instrumentation 从后台进程用
`FLAG_ACTIVITY_CLEAR_TASK` 启动 Activity，因此设备自动化只覆盖原生库，不把未执行的 UI
自动化写成通过。该功能只证明内置评审分支可预览，不替代真实编译与注入；首次使用者真人实测已按用户指示移出本期验收范围。

## 内置 C++ 教程

「社区 → 教程」的离线卡片新增 **C++ 模块编写教程**（`bp_filecode` 图标）；「全部教程」弹窗的
「开发文档」也新增 `C++ 模块编写教程 · 8 章`。它把上面的 [C++ 模块编写教程](cpp-scripting-tutorial.md)
做成 App 内可离线阅读的手册，不依赖网络或外部浏览器。

* `CppTutorialActivity` 使用 Markwon 和 `TablePlugin.create(this)` 渲染正文：标题、列表、行内代码、
  围栏代码块和表格都能显示；页面继续支持章节目录搜索、章内查找/上一处/下一处、上一章/下一章。
  它调用 `TutorialReader(..., allowPractice=false)`，因此工具栏**没有「运行器」**，不会被误当成
  Lua 练习页；旧 `GG 使用教程` 等调用不传该参数，原「运行器」行为保持不变。
* `CppTutorialManual` 从 `assets/GGtutorial/cpp/manual.md` 读取正文，在每个**围栏代码块之外**的
  `## ` 标题处切章，共 8 章：开始之前；先看懂一次调用；入口、输入与输出；使用 ggmemory.h；
  对接悬浮窗控件；组合实战：控件触发一次受保护的内存写入；调试、边界与检查表；相关文件。
  标题去掉序号和 Markdown 反引号；
  代码块中的 `##` 不会被误切。切章与长围栏关闭有独立单测 `CppTutorialManualTest`。
* 正文资产由 [`tools/sync_cpp_tutorial.py`](../tools/sync_cpp_tutorial.py) 从仓库版教程生成：
  仓库相对链接改成纯文本，文末保留源码路径清单，正文、表格与代码不变。资产 45,382 bytes，
  SHA-256 `06048b1d…119d5`；重复生成前后哈希一致。
* 验证：MI 8 模板轮既有证据未改。本轮新增的是教程 UI：`32 suites / 211 tests` 全通过；在
  M2012K10C（Android 11/API 30）上以仅变更 `applicationId` 的临时调试包实测新增卡片、8 章目录、
  表格/代码渲染、章内搜索 `1/2`、目录搜索 `8→6 章`、「全部教程」入口，以及旧教程仍保留运行器。
  原安装使用不同调试签名，最终为让手机上的正式包号也更新，先备份仅含首次启动与协议偏好的
  `AppPreferences.xml`（173 bytes，外部文件目录为空），再卸载旧调试签名包、安装最终 APK、恢复偏好；
  回读设备 APK 的 SHA-256 与交付包一致，并在 `mituran.gglua.tool` 本体中再次确认教程入口、
  8 章目录和 `ggmemory.h` 章节。重装后存储权限提示会重新出现（取消也可阅读教程），临时包已卸载。
  完整截图、UI 树和限制见 [`samples/cpp-tutorial-builtin/README.md`](../samples/cpp-tutorial-builtin/README.md)。

## 手机内自动注入

旧电脑脚本是独立样例；App 内实现直接使用 Android 库完成同一流程：

1. `CppInjector` 读取目标 base APK，拒绝已含注入层、缺 `classes.dex`、没有 arm64 但
   含其他 ABI 原生库的包；不处理 split/App Bundle。
2. ARSCLib 解析二进制 `AndroidManifest.xml`，加入 `SYSTEM_ALERT_WINDOW`，设置
   `extractNativeLibs=true`，追加非导出的 Provider 并回读校验包名、权限和节点。
3. 重新打包保留原条目并移除旧 `META-INF` 签名；选择下一个空闲 `classesN.dex` 放桥接
   dex；加入共同运行器、选中的模块库和配置。已有 stored 条目保留 stored，并对本地
   数据头补对齐 extra；新条目使用 deflate。写完后用 apksig 以 BKS 测试证书重签，
   `ApkVerifier` 校验通过才发布。
4. `C:\ggtool\tools\build_cpp_runtime.ps1` 从 `app/src/main/inject-bridge/java` 和
   `app/src/main/cpp/inject_runtime.c` 生成
   `app/src/main/assets/inject/{bridge.dex,libggtool_runtime.so}`。`test.keystore` 是
   BKS 格式的内置测试证书（SHA-256 `e8e6bacf15ff9f625c6596d0285d3094334b57aa39ddc1a86ebf3a0018921e7c`），
   不可当作发行密钥；正式发布必须替换并使用自己的签名流程。

自动注入的产品限制：

* 重签后的 APK 通常无法覆盖安装异签名原应用；需卸载原应用（丢失应用数据）。工作台
  明确提示，不自动卸载。
* 只支持独立 APK 和 arm64-v8a；有 split APK/App Bundle、只有 32 位原生库、存在冲突
  Provider/库名或加固导致清单不可编辑时会拒绝。
* 注入后由用户确认安装；需要为目标应用授予“显示在其他应用上层”。MIUI 的 AppOp
  UID mode 可能需要通过系统设置或测试机上的特权命令授权。
* 运行器不提供反向卸载 native 的能力；异常可能导致目标进程崩溃。用户应只注入可信
  模块。内存 API 只影响当前目标进程且受目标权限约束；本次真实写内存样例针对自有
  VMP 靶场的两个导出全局变量，不代表对任意应用或反作弊环境的兼容。

## 复现与验收

```powershell
# GGtool App（Windows JDK 17+、SDK 35）
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --offline

# 编译插件 0.5.0
cd C:\ggtool-clang
.\gradlew.bat :plugin:assembleDebug :plugin:testDebugUnitTest --offline
```

MI 8（`e848a359`，Android 10/API 29，arm64）上的验收覆盖了：

* 新建旧版 C++ 项目后自动迁移；添加第二个源码模块；两个模块各自编译成功，ELF 具有
  不同 SONAME 和要求的三个导出符号；
* 修改源码后显示“源码已变更”，重新编译恢复为“已编译”；失败保留上次产物的路径由
  单元测试覆盖；
* 导入已编译库为独立模块，产物字节和 SHA-256 与原库一致；关联/取消关联、源码变化
  标记和路径拒绝由单元测试覆盖；
* 分别导出源码 ZIP、SO ZIP 并保存到设备 `GGtool/export/`；
* App 内选择两个编译模块和一个导入模块注入目标；`apksigner` 校验签名；安装后
  运行器显示三行，依次输出 `MODULE_A:overlay-on rc=0`、`MODULE_B:overlay-on rc=3`
  以及导入模块同样的 `MODULE_B:overlay-on rc=3`；周期模块按约 500 ms 重复；
* 关闭周期模块开关后不再出现该模块 `EXEC`；总开关 OFF 后执行数不再增长，且所有模块
  仍留在 `/proc/<pid>/maps`（不卸载）；HOME 后 `STATE enabled=false`
  与 `OVERLAY_DETACHED`，返回后 `OVERLAY_ATTACHED active=false`；
* 早期内存 API 验收（旧符号改写/扫描冻结演示）：示例 A 用符号解析写 T0，示例 B 首次扫描命中后周期冻结 T1；
  `DUMP` 通道确认 `12648430,777777`，shadow 值不变；运行中 RESET 后 B 自动恢复冻结，
  OFF/ON 后 A 和 B 再次生效（详细日志见 `samples/cpp-studio-verification/`）；
* 前四轮悬浮窗：默认方案为左上 `G` 图标，展开为标准 312dp、完整状态与返回；自定义的
  MemoryLab 方案同时在同一个注入包里验证了极光青、90% 背景、`M1`、无状态点、276dp、
  大号、右下初始位置、自定义标题、简洁状态、隐藏总览行。图标拖动、展开标题栏拖动、
  单击展开/标题栏折叠、长按图标或标题栏隐藏、位置跨重进/进程保留、横竖屏恢复、
  隐藏后周期模块继续 EXEC 且重进后图标/总开关 OFF 均已实测；日志与逐步清单见
  `samples/cpp-studio-verification/overlay/README.md`；
* 第五轮（overlay-v2）在工作台工具页重排后，用 `UILab` 项目实测三页分页菜单、自制图片
  图标、文字/按钮/开关/复选框/输入框/滑杆/单选项全部控件，并在 C++ 模块内用 `ggui.h`
  读取；OFF 排队/ON 投递、周期完整快照、输入法聚焦与完成后失焦、真实写 T1=50→75、
  长按隐藏后周期继续以及重进回图标 OFF 都有原始 logcat。209 项 App 单测全通过；新
  `ggui.h` 有独立 g++17 `-Wall -Wextra -Werror` 主机测试。逐项见
  `samples/cpp-studio-verification/overlay-v2/README.md`。
* 模板轮（templates）：在干净 `TemplateLab` 项目点击“载入模板”，确认生成两个具名源码
  模板与两个头文件；逐一点击编译成功（SO 646,760 / 643,944 bytes），由最终 App 注入、
  安装、开启后两个单次模块各执行一次：模板1 `1121 => 12648430 (verified)`，模板2
  `base+0x3b0c` 得 T3 `888 => 305419896 (verified)`；靶场独立 `DUMP` 读回
  `target=12648430,555,79,305419896,2468,1357`、shadow 不变。`.cpp`、SO、配置与
  原始日志见 `samples/cpp-studio-verification/templates/`。
* G3 全链路（2026-12-23，M3 调试构建 `0C98F6B1…866950`）：独立项目 `chainqa` 用简易模式
  生成基址+偏移的固定值单次模块 `m_12a32103`，由 GGTool Clang 0.5.0 编译成功（6,380 ms，
  SO 682,968 bytes），设备内注入自有靶场 APK 并安装。展开悬浮窗开启注入后得到
  `updated 888 -> 195948557 rc=0`，靶场独立 `DUMP` 读回 T3=195948557 / `0x0BADF00D`，
  其余值和 shadow 未变；源码 ZIP、SO ZIP 均成功导出并回拉核对，随后 `RESET` 恢复初值。
  源码、目标包、截图、原始日志和验证边界见
  `samples/cpp-studio-verification/g3-full-chain/README.md`。App 内“安装”按钮进入 MIUI
  小米帐号验证分支后未继续，最终用 `adb install` 安装同一个生成包。
* M4A 模拟测试（2026-12-23）：工具页“模拟测试”独立页面支持三种 M1 评审示例的 UI 报文、
  tick、快照和 11 类故障/前置条件；结果明确标记“模拟测试 / 非真机”并显示 `rc`、输出、错误阶段、
  调用计数和模拟数组变化。主机 46 个模拟用例、JVM 45 suites / 282 tests、MI 8 设备 JNI
  用例通过；独立 `libggtool_sim.so` 只随 `arm64-v8a` 打包，不进入编译/导出路径。
  截图、日志与边界见 `samples/cpp-studio-verification/m4a-simulation/README.md`。
* 证据见 `samples/cpp-studio-verification/`。目标 APK 原始 SHA-256：
  `7bb8dbb0917bd3c9c25e34035db690f280db7f70261a8a76df3ceae86c3c6cd1`。

当前内存/注入验收以设备内安装的调试构建、内置测试签名与自有 VMP 靶场为主；内置教程的入口、
正文、渲染与搜索已在 M2012K10C Android 11 上最终安装到正式包名 `mituran.gglua.tool` 后实测。
未声称验证任意真实应用、SELinux Enforcing 或 16 KB 页设备。

最终回归（内置教程 + 项目列表权限修复）：App 单元测试 **213 项 / 33 suites，0 失败 0 错误
0 跳过**；权限修复新增 `ProjectStorageAccessTest` 2 项，内置教程轮新增的
`CppTutorialManualTest` 2 项以及更早的模板轮/悬浮窗测试继续通过。两个模板仍在 NDK Clang++
`-std=c++17 -O2 -Wall -Wextra -Werror` 下零警告并在设备内由 GGTool Clang 插件分别编译成功；
`ggui.h` 主机严格测试和插件单元测试 9 项继续通过。

### 项目列表权限修复（最终 App）

M2012K10C Android 11 重装后，“所有文件访问权限”未恢复：项目目录实际有 10 个且 `1` 已存在，
但读取 `project_info.json` 抛 `AccessDeniedException`，旧扫描器把失败吞成空列表，创建时
`target.exists()` 又给出“同名项目已存在”。修复后未授权时项目页明确提示“需要存储权限才能读取
项目”并提供“前往授权”，直接进入本应用的系统授权页，返回后自动刷新；新建/导入/批量管理也
不再越过授权检查。已通过系统开关实际授权并在手机上验证 10 个原项目全部恢复可见、可新建临时
项目，随后仅清理该临时测试项；未卸载 App、未删除或改写原有项目。最终交付包与设备回读一致：
**41,323,180 bytes**，SHA-256
`6d2ea587c36df53521ad8cc4fb4cdd200607044ad7e3db37bb530c97d470b1f5`。根因证据、逐步截图、
原始日志和复验命令见 `samples/project-permission-fix/README.md`。内置教程轮的原始记录与当时
构建身份见 `samples/cpp-tutorial-builtin/`（该目录的旧哈希为权限修复前的历史构建）。
