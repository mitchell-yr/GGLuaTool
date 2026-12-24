# M4B 持久化配方：schema 2、备份、重开、手工修改保护与脱离

2026-12-24 在 MI 8（`e848a359`，Android 10 / API 29，arm64-v8a）上，用真实工作台
Activity、真实 GGTool Clang 0.5.0 编译插件和一次强停后的新进程完成了持久化配方验收。
本轮按用户“完成方案全部内容并验收”的指令将 M4B 重新立项，不再处于暂缓状态；未修改
运行器、编译插件、注入协议或 SDK。

## 最终产物

- [最终 App 调试包](../../../app/build/outputs/apk/debug/app-debug.apk)：41,342,297 bytes，
  SHA-256 `1ea41e893c755cb009c01248d41e9dd278d677fbf2e01f7e013d568e98d42223`。安装后设备
  `base.apk` 回读同一哈希，是包含真机反馈修复的最终包。
- 自测包 `com.ggtool.authoring.check`（仅测试）：SHA-256
  `ce1fd8bbe21a605524671891cfa2c18316d5b0d2966e9820be506e30eb30cdc8`。它由正式 App
  源与 [M4B 测试用 Gradle 配置](../../cpp-authoring/ui/m4b.gradle) / [清单](../../cpp-authoring/ui/m4b-AndroidManifest.xml)
  打包成自测应用，不是发行包；验收后已卸载。
- JVM：**46 suites / 297 tests，0 失败、0 错误、0 跳过**。其中
  [CppAuthoringTest](../../../app/src/test/java/mituran/gglua/tool/cppstudio/CppAuthoringTest.java)
  12 项，[CppAuthoringShareTest](../../../app/src/test/java/mituran/gglua/tool/CppAuthoringShareTest.java)
  3 项。[摘要](logs/jvm-summary.txt) · [完整 Gradle 输出](logs/gradle-final.txt)。
- 取证后原始工程快照见 [project-snapshot/](project-snapshot/)，包含 schema 2 配置、原
  schema 1 备份、手改后的生成源码、SDK 头和保留的已编译 `.so`；最终 SHA-256 清单见
  [logs/sha256.txt](logs/sha256.txt)。

## 产品行为

- 普通源码模块和未勾选的配方继续保存为 **schema 1**，没有全局升级。
- 在配方预览前显式勾选“同时保存配方参数”才升级为 **schema 2**；配置写入配方标识、版本、
  完整参数和本次生成源码的 SHA-256。第一次升级在替换配置前把原 schema 1 原样保留为
  `cpp_project.schema1.bak`；旧备份不随再次保存被覆盖。
- 更新已有配方时参数和生成摘要随源码一起更新；若配置保存失败，恢复原源码与原关联。
- 外部修改检测只比较 `generatedSha256` 与当前 `.cpp`；修改头文件只影响构建摘要，不会
  误报“生成源码被手工修改”。
- 打开已有配方时表单恢复原值，不允许静默切换为其他配方类型。发现源码与生成摘要不同，
  表单、预览和按钮均明确警告；保存只有在作者确认“确认覆盖手工修改并保存”后才覆盖。
- 工作台可“脱离配方”。脱离保留当前源码、头文件、已编译 `.so` 和 schema 2，仅把关联标为
  `detached=true`；不再允许重新生成，也不会伪装成从未关联。
- 源码/库导出清单携带配方关联；复制、分享、备份和回收站保留配方数据，分享不泄露本地
  迁移备份。导入或关联 SO 的模块不携带 recipe authoring。
- 参数有独立边界：序列化 UTF-8 ≤64 KiB、嵌套 ≤8、对象 ≤64 键、数组 ≤64 项、键 ≤64 字符、
  字符串 ≤4096 字符。未知配方版本、未来字段、损坏或不合法关联不会被强行解释或覆盖。

## 真机执行

新增的 [M4bUiCheck](../../cpp-authoring/ui/src/M4bUiCheck.java) 与
[M4bResumeCheck](../../cpp-authoring/ui/src/M4bResumeCheck.java) 复用现有
[WorkbenchCheck](../../cpp-authoring/ui/shared/WorkbenchCheck.java) 在应用自己的 Activity/View
上点击。目标包使用私有缓存目录，不访问用户项目；两个 instrumentation 之间由宿主执行
`adb shell am force-stop com.ggtool.authoring.check`。检查只操作测试包并最终卸载。

### 1. 首次保存：schema 2、风险提示和备份（PID 17533）

1. 新项目是 schema 1、只有默认主模块。由“新建模块 → 简易模式”进入基址偏移表单。
2. 展开安全选项并关闭旧值保护，界面出现红色风险说明（“当前值可能已被其他操作改变，
   写入会直接覆盖它”）；重新打开后确认保护仍可用，见[风险提示截图](screenshots/m4b-01-old-value-risk.png)。
3. 勾选“同时保存配方参数”，预览明确显示升级 schema 2、原配置备份和可重新打开修改。
4. 保存后重新打开磁盘工程：schema 2、两个模块；新模块 `authoring.recipe=base_offset`、
   `recipeVersion=1`、`parameters.newValue=0x12345678`、生成的源码摘要等于当前 `.cpp` 的
   SHA-256；源码与 `CppBaseOffsetRecipe.generate` 默认结果逐字相同；备份存在且内容为
   schema 1。
5. 编译成功（`build PASS`，`.so` 682,968 bytes）；旧产物哈希记入后续断言。
6. 从模块详情进入“配方选项 → 编辑配方参数”，表单恢复 `0x12345678`；改为 `0x12345679`，
   预览后确认覆盖。重新读盘：模块 ID 未变、参数为 `0x12345679`、生成源码与更新参数的
   生成器输出逐字一致、摘要匹配；旧 `.so` 字节未变但状态变为“源码已变更”，待用户重新编译。

[第一阶段完整输出](logs/mi8-first-run.txt)。此轮还在自动化中抓到并修复一个真实界面缺陷：
最初 `showRecipeOptions` 在同一个 `SheetBuilder` 上同时设置说明和 `setItems`，实际窗口只
显示说明而两个选项未渲染，无法打开已保存配方。改为带说明的“编辑配方参数 / 脱离配方 /
取消”按钮后，重跑上述全流程和冷启动流程均通过。

### 2. 强停后新进程：恢复参数、手工修改与脱离（PID 18380）

第一阶段 instrumentation 结束后进程已不存在，宿主再执行 force-stop 并检查没有残留 PID；
启动新进程的 `M4bResumeCheck`：

- 从磁盘冷读仍为 schema 2、配方参数 `0x12345679`、摘要匹配、已编译 `.so` 仍在。
- 通过真实界面重新打开配方表单，恢复 `0x12345679`；改为 `0x1234567A`，预览确认后重新
  生成，生成摘要与参数再次一致，旧 `.so` 仍保留且标为“源码已变更”。
- 在设备上向生成源码追加 `// M4B_HAND_EDIT_KEEP_THIS`，工程和模块详情的状态显示
  “源码已手工修改（与上次生成摘要不同）”。从真实界面再次打开配方，红色条幅说明摘要
  不一致；预览仍显示“⚠ 源码已手工修改…确认保存会覆盖”，主按钮变为“确认覆盖手工修改并
  保存”；未点保存，返回并放弃后源码 marker 完整保留，见[手改提示表单](screenshots/m4b-04-manual-edit-form.png)、
  [手改覆盖警告预览](screenshots/m4b-05-manual-edit-preview.png)。
- 从“配方选项 → 脱离配方 → 确认”完成脱离。重新读盘：schema 仍为 2，`authoring.detached=true`
  且 `supported=false`，手改后的源码逐字保留，`.so` 字节与哈希保持原编译产物；项目详情显示
  “已脱离配方；保留当前普通源码、头文件和产物”，不再提供“配方选项”，只保留普通覆盖/编辑
  路径。

[第二阶段完整输出](logs/mi8-resume-after-force-stop.txt)。快照中的最终参数为
`0x1234567A`、`detached=true`、手改 marker 保留；此时 `generatedSha256` 自然不再等于文件
摘要，这是手工修改保护生效的结果，不是摘要损坏。

## 自动化边界

- 本轮真机 Device 入口实际走了“基址偏移”这一类的表单保存、重开、修改、告警和脱离；
  schema/参数模型与解析函数为五类配方共用。搜索/控件/地址类在其他轮已有生成与编译测试，
  但本轮没有逐个在设备 UI 打开它们的持久化表单；若后续发现类型特定字段遗漏需继续补。
- 本轮真机未把新生成的 `0x12345679/7A` 再次交给插件编译或写入靶场；首次编译验证的是
  持久化初始生成版本。生成器与摘要的更新一致性由读盘和逐字回归确认。
- `M4B-07` 的旧版本兼容采用升级前只接受 schema 1 的读取守卫契约测试：schema 2 被明确
  拒绝、配方数据仍在、原文件字节不变；没有把未修改的旧安装包重新装回手机做跨版本点击。
- 未进行首次使用者实测，G2a 仍为 0 人，G2b 仍不通过。
- 设备收尾：[最终安装状态](logs/device-after.txt)确认 `mituran.gglua.tool` 的已装 APK 与本轮
  最终哈希一致，自测包已卸载，靶场进程未运行。
