# GGtool C++ 简易脚本编写：产品与工程设计

> 文档状态：**G1、G3、G4（M4A 可选模拟页面）已通过。M2a、M2b、M3 编辑器增强、M4A 与 M4B（模式 B 持久化配方）的工程内容均已完成；M2b 的 UI 原生示例与独立事件/周期控件配方已补做插件/运行器消息级真机回归，并用真实悬浮窗触摸和冷启动补齐安全开关历史恢复、OFF 停止调度及真实点击写入证据。M4B 已按用户 2026-12-24 指令重新立项并完成 schema 2、迁移备份、参数恢复、手工修改保护和脱离的真机流程。2026-12-24 用户明确指示将首次使用者实测从本期验收范围移除，G2a/G2b 的真人样本、新手任务记录与相关发布门槛不再适用；其余工程项按清单核对。**
> 适用对象：产品、Android 客户端、C++ SDK、运行器、测试与文档维护者  
> 设计范围：C++ 项目工作台、内置 C++ SDK、悬浮窗控件绑定、参数化模板与开发体验  
> 实施顺序：先用三个手写示例验证最小 SDK，再用首个配方验证生成、编译、预览和受保护执行流程。通过后扩展到五类配方。
>
> 当前可在“编译环境”添加 [ggtool.h](../app/src/main/assets/cpp_sdk/ggtool.h) 并创建[控件回显示例](../samples/cpp-authoring/ui_preview.cpp)。[离线教程的源文档](cpp-scripting-tutorial.md)含 SDK 速查、排错与模拟测试用法。MI 8 上已通过插件编译、SO 校验、内置示例、正式后端与旧运行器回归，以及 G3 生成→编译→注入→导出的全链路验收，详见[验证记录](../samples/cpp-authoring/README.md)与[G3 记录](../samples/cpp-studio-verification/g3-full-chain/README.md)。UI 原生示例与事件/周期控件配方的 30 条消息级真机回归见[M2b UI 记录](../samples/cpp-studio-verification/m2b-ui-device/README.md)。真实悬浮窗点击、控制值跨进程恢复、总开关 OFF 和周期节拍见[悬浮窗历史恢复与调度记录](../samples/cpp-studio-verification/overlay-history/README.md)。工具页的 M4A 模拟测试只使用内置评审示例与隔离测试替身，不接触真实进程，见[模拟测试验收记录](../samples/cpp-studio-verification/m4a-simulation/README.md)。

---

## 0. 文档使用方式与决策记录

### 0.1 勾选规则

- [x] 每个任务完成后，将对应 `[ ]` 改为 `[x]`，并在任务后补充提交号、测试结果或验收记录链接。本次收尾已逐项以测试、真机输出或证据总览替换空勾，不再保留“仅代码已写”的完成声明。
- [x] 涉及多个交付物的任务，必须全部完成才能勾选，不以“代码已写”为完成标准。已按代码、JVM、主机/NDK、插件/真机、文档多点证据核对；如预览高亮同时具备代码、编译、JVM 与 API30 仪器截图后才勾选。
- [x] 验收任务必须附实际测试输出；真机任务必须注明设备、系统、包版本和测试目标。各项证据注明 MI 8 `e848a359` API29 或 M2012K10C API30、目标测试包、插件/哈希与原始日志路径。
- [x] 若设计发生变化，先更新本文和“决策记录”，再继续实现，避免代码与文档分叉。M4B 重新立项、周期幂等、预览/更新等落档；本次用户去除真人实测已新增 D-17 并同步范围。
- [x] 被暂缓的事项保持未勾选，并标注“暂缓原因”和重新评估条件，不直接删除。Clangd/多 `.cpp`/热更新仍在 9.4 明示后置，未计入本期工程范围。
- [x] 若任务被阻塞，保持未勾选，并记录阻塞项、责任方和解除条件。先前设备锁屏、G2a 外部条件与解除过程均记录；G2a 真人项已由用户移出范围，剩余负责人签认仍未伪勾。

### 0.2 推荐决策

| 编号 | 决策 | 推荐结论 |
| --- | --- | --- |
| D-01 | 是否改变底层 ABI | 不改变，继续使用 `gg_user_entry` 与 `ggmodule-c-v1` |
| D-02 | 高级 SDK 是否替代旧 SDK | 不替代；`ggmemory.h`、`ggui.h` 长期保留 |
| D-03 | 参数化模板生成什么 | 生成可读、可编译的普通 C++17 源码，不生成私有字节码 |
| D-04 | 是否引入自研 DSL | 本期不引入 |
| D-05 | 是否默认自动改写用户源码 | 不自动改写；生成、覆盖、脱离配方均需明确操作 |
| D-06 | 配置如何保存 | 默认使用模式 A，生成普通源码并沿用 schema 1。模式 B 于 2026-12-24 按用户“全部内容并完全验收”要求重新立项，作为显式选择的持久化配方；未保存配方关联的普通项目不升级 |
| D-07 | 是否一次引入完整 Clangd | 不引入；先提供 SDK 清单驱动的轻量补全 |
| D-08 | 高级 API 的命名空间 | 正式名称为 `ggtool::script`；示例可自行设置 `namespace gg = ggtool::script` |
| D-09 | 是否缓存跨调用地址 | 默认不缓存；最多做单次入口调用内的模块解析复用 |
| D-10 | 写后读回失败是否自动回滚 | 不承诺事务或自动回滚；明确报告当前状态，保留恢复能力由具体配方处理 |
| D-11 | 作者从哪里开始 | 简易、脚本、专业三个入口共用项目、编辑器和编译流程 |
| D-12 | 如何处理无效输入 | 高级入口先校验输入，损坏报文返回输入错误。只有合法调用才能进入业务函数 |
| D-13 | 安全开关何时关闭 | 配方要求初始值为关，缺失或无效时拒绝动作。沿用运行器恢复历史值的行为 |
| D-14 | 如何判断需要重编 | 已编译模块按入口及随包头文件的内容和路径判断，导入 SO 保留独立语义 |
| D-15 | 哪些功能可独立交付 | M1 提供主机测试所需的最小接口，M3 提供可选绑定，M4A 只扩展模拟体验 |
| D-16 | 周期写入如何保持幂等 | 固定值周期写入启用旧值保护时，当前已等于新值返回成功且不重写；其他非旧值仍拒绝。控件数值来源不套用固定旧值保护，按本次控件值写后读回 |
| D-17 | 是否把首次使用者真人实测作为本期验收 | 不纳入。2026-12-24 用户明确要求去除真人实测；G2a/G2b 新手样本、M2-15 任务、11.7 任务卡与记录均移出本期范围，不以真人数量/熟练度阻塞工程验收。工程行为继续由自动化、严格编译、插件编译和自有靶场真机记录验证，不冒充真人可用性结论 |

### 0.3 开工前确认

- [ ] 产品确认三种创作入口和首个配方。
- [ ] SDK 负责人确认 `Result`、`Context`、类型化地址和错误传播契约。
- [ ] Android 负责人确认 schema 1 兼容策略、构建摘要与旧项目按需安装高级头的行为。
- [ ] 测试负责人确认主机测试、严格编译、真机靶场三级验收方案。
- [ ] 确认本期不修改编译插件协议、注入器协议和悬浮窗输入协议。
- [ ] 确认所有示例仍只使用仓库自有或明确授权的测试目标。

---

## 1. 背景与现状基线

### 1.1 当前调用链

```text
项目中的一个入口 .cpp + include/ 下的共享头文件
                    │
                    ▼
          GGTool Clang 0.5.0+ 编译
                    │
                    ▼
          artifacts/libggm_<module-id>.so
                    │
                    ▼
              自动注入目标 APK
                    │
                    ▼
目标进程中的运行器调用 gg_user_entry(input, output)
                    │
          ┌─────────┴─────────┐
          ▼                   ▼
       ggui.h              ggmemory.h
   解析控件事件与快照       定位、搜索、读取、写入
          │                   │
          └─────────┬─────────┘
                    ▼
             output 与整数返回码
```

### 1.2 当前必须保留的工程约束

1. 每个源码编译模块目前只有一个入口 `.cpp`，共享代码放在 `include/**/*.h|hpp`。
2. 编译器使用 C++17，目标为 `aarch64-linux-android29`。
3. 编译包继续受现有 ZIP、展开大小、条目数、源码大小和输出大小限制约束。当前上限为 128 个条目，入口也占一个条目。
4. 当前 ABI 要求全局函数：

   ```cpp
   int gg_user_entry(const std::string &input, std::string &output);
   ```

5. 悬浮窗交互输入为 `ggui=2`；没有交互控件时仍可能收到 `overlay-on`。
6. 同一项目模块在同一个后台线程串行执行；单次与周期模块语义不变。
7. 已加载 `.so` 不能热替换；重新注入后仍需重启目标进程。
8. 运行器只保留有限长度的单行结果；高级 SDK 的输出必须短小且把关键信息放在前面。
9. 内存访问只作用于当前目标进程，不新增 root、跨进程附加或权限绕过能力。
10. 当前 SDK 安装策略会保留项目里已经存在的用户头文件，新增 SDK 文件不能覆盖用户修改。
11. 旧版工作台只比较入口源码。当前实现对新构建同时比较入口和全部随包头文件，历史摘要按第 10.1 节处理。
12. 当前普通开关新建时默认开启。运行器优先恢复同一控件 ID 的历史值，没有历史值才使用方案初始值。

### 1.3 当前示例复杂度基线

| 示例 | 当前总行数 | 主要重复内容 |
| --- | ---: | --- |
| `search_refine_write.cpp` | 95 | 初搜、邻值过滤、唯一性、旧值核对、写入、读回、错误码 |
| `base_offset_write.cpp` | 54 | 模块定位、地址计算、读写、校验、输出 |
| `ui_control.cpp` | 41 | 输入验证、事件匹配、控件读取、字符串拼接 |
| `ui_memory_demo.cpp` | 93 | UI 参数、事件、安全开关、内存写入和错误处理 |

这些行数只作为设计基线，不作为单纯删除代码的指标。优化的核心是减少重复决策和出错机会，而不是用宏把代码隐藏起来。

### 1.4 现状参考文件

- `app/src/main/assets/cpp_sdk/ggmemory.h`
- `app/src/main/assets/cpp_sdk/ggui.h`
- `app/src/main/assets/cpp_sdk/examples/`
- `app/src/main/java/mituran/gglua/tool/cppstudio/CppSnippets.java`
- `app/src/main/java/mituran/gglua/tool/cppstudio/CppBuilder.java`
- `app/src/main/java/mituran/gglua/tool/cppstudio/CppProject.java`
- `app/src/main/java/mituran/gglua/tool/cppstudio/CppOverlaySettings.java`
- `app/src/main/java/mituran/gglua/tool/cppstudio/CppProjectActivity.java`
- `app/src/main/java/mituran/gglua/tool/cppstudio/CppMemorySdk.java`
- `app/src/main/java/com/ggtool/clang/plugin/api/CompilerApi.java`
- `app/src/main/inject-bridge/java/com/ggtool/inject/InjectionOverlay.java`
- `docs/cpp-scripting-tutorial.md`
- `docs/cpp-project-studio.md`

---

## 2. 产品定义

### 2.1 目标用户

#### A. 新手作者

- 能填写库名、偏移、数据类型和目标值。
- 不熟悉 `uintptr_t`、错误码、读回校验和 `ggui=2`。
- 希望从表单得到可以编译的模块，并能查看生成代码。

#### B. 普通脚本作者

- 能写基础 C++，但不愿反复编写入口、UI、错误处理和内存校验样板。
- 希望常用功能缩短到十几行，同时保留底层 API 作为退路。

#### C. 高级作者

- 需要自定义过滤、复杂指针链、共享头和特殊业务逻辑。
- 不接受被配方限制，也不希望高级封装改变现有底层语义。

### 2.2 核心用户故事

- [x] 作者可以选择“基址+偏移修改”，填写参数并生成可编译源码；M2a 工程回归、golden 与真机插件编译记录见 [cpp-authoring](../samples/cpp-authoring/README.md)。
- [x] 生成前可看到旧值检查、唯一性检查和写后验证是否开启；预览截图、生成 golden 与周期/搜索测试覆盖。
- [x] 只编写业务函数，由入口封装处理 `input/output`；`GG_MODULE(run)` 和模板经主机/NDK/插件真机编译验证。
- [x] 可以用有名称的错误阶段替代手工分配返回码；`Result/Error` 契约与拒绝测试覆盖。
- [x] 可以主动生成控件 ID 常量避免复制字符串出错；[M3 绑定验证](../samples/cpp-studio-verification/m3-bindings/README.md)与 [binding-safety](../samples/cpp-studio-verification/binding-safety/README.md)覆盖。
- [x] 可以直接编辑生成的普通 C++ 并随时调用旧 API；模式 A 生成普通 `src/*.cpp`，M3 编辑器与混合 API 严格编译验证。
- [x] 可以在不修改运行器和编译插件的前提下使用高级 SDK；真机继续使用同一 GGTool Clang 0.5.0 和既有运行器，SDK 为头文件封装。
- [x] 旧项目和旧示例不需要手工迁移即可继续编译运行；`hello.cpp` 迁移/插件编译与 `check.ps1` 原模板回归通过。

### 2.3 产品目标

1. **少写**：常见功能只保留目标参数、事件和业务动作。
2. **少错**：危险或易漏步骤由公共实现默认完成。
3. **看得懂**：生成代码可读，错误能定位到具体阶段和字段。
4. **可退出**：任何配方都能转为普通源码，不形成私有格式锁定。
5. **可渐进采用**：同一个项目可以同时存在旧式模块、高级 SDK 模块和配方模块。

### 2.4 非目标

本期不做：

- 自研脚本语言、表达式解析器或可视化 DSL 执行器。
- 完整 Clangd、跨文件语义索引或大型 IDE 重构能力。
- 多 `.cpp` 编译任务改造。
- 运行器热加载、热卸载或热替换已经加载的 `.so`。
- 自动推导任意目标偏移、通用指针扫描器或未知值搜索引擎。
- 自动绕过目标权限、SELinux、签名校验或软件授权。
- 在悬浮窗方案保存时静默重写用户源码。
- 用返回值或非零错误码暗示已经发生的写入会自动回滚。

### 2.5 可衡量目标

以下均为验收目标，不是当前已经达成的数据：

- [x] 基址+偏移、无 UI 的写入示例，业务代码目标为 10～15 行。生产生成 [base_offset.cpp](../samples/cpp-authoring/recipe/base_offset.cpp) 全文件 27 行（含参数常量/头文件），`run` 业务体 9 行；主机评审版 [golden/base_offset.cpp](../samples/cpp-authoring/golden/base_offset.cpp) 全文件 16 行。LOC 仅作编写成本辅助，不计空行注释达成硬指标。
- [x] 搜索+邻值过滤+唯一写入示例，业务代码目标为 15～25 行。生产生成 [value_search.cpp](../samples/cpp-authoring/recipe/value_search.cpp) 全文件 25 行（含常量/头文件），使用 `findUniqueU32AtOffsets` 邻值过滤、唯一性和写后读回；完整教学版 `search_refine_write.cpp` 因逐步讲解较长，不冒充短配方。
- [x] UI 按钮触发一次受保护写入，不再出现手写 `gg_user_entry` 参数和逐阶段返回码。生成 [control_event.cpp](../samples/cpp-authoring/recipe/control_event.cpp) 全 27 行、业务体 9 行，入口由 `GG_MODULE(run)` 生成，业务只使用事件/arm/requireInt 与 Result；真机消息矩阵与 screenshot 通过。
- [x] M2a 首个配方能在新建项目中生成模块并通过严格 C++17 编译。M2b 已将同一标准应用于全部五类配方。
- [x] 默认配方包含适用的旧值、唯一性和写后读回保护。基址/地址固定写有旧值保护与写后读回，值搜索要求唯一命中后 patch；周期固定写已通过幂等修复保持外部漂移拒绝。[周期写入记录](../samples/cpp-studio-verification/periodic-idempotence/README.md)
- [x] 现有两个内置模板和教程完整示例在不修改源码的情况下继续通过原测试。`samples/cpp-authoring/check.ps1` 持续编译运行内置 golden、教程 `hello.cpp` 与界面流程；全量回归日志见 [绑定轮主机/NDK检查](../samples/cpp-studio-verification/binding-safety/logs/host-and-ndk-strict.txt)。
- [x] 不增加编译插件协议版本，不要求用户更新运行器才能使用纯 SDK 新功能。高级 SDK 仍是头文件封装与现有 `gg_user_entry`/`gg_module_run_v1` 兼容入口，真机使用同一 GGTool Clang 0.5.0（哈希 `446a…f2aa3`）与既有 bridge/runtime 资产。

### 2.6 三种创作入口

| 入口 | 适合谁 | 选择后看到什么 | 交付时间 |
| --- | --- | --- | --- |
| 简易模式 | 第一次接触 C++ 的作者 | 选择配方，填写参数，预览完整源码，确认后打开编辑器 | M2a 先提供一个配方 |
| 脚本模式 | 能写基础 C++ 的作者 | 带 `ggtool.h` 的最小业务函数示例，可直接修改和编译 | M1 提供示例，M2a 接入新建页 |
| 专业模式 | 需要完整控制的作者 | 现有手写入口模板、共享头文件和底层 API | 沿用现有流程 |

三个入口只决定起点，共用同一项目结构、源码编辑器、编译器和导出流程。项目不保存“用户等级”或“创作模式”。打开已有模块直接进入源码，切换入口不会转换或重写既有文件。第 6.1 节的模式 A/B 只描述配方参数是否持久化。

---

## 3. 总体设计

### 3.1 分层结构

```text
┌──────────────────────────────────────────────┐
│ 产品层                                       │
│ 简易 / 脚本 / 专业 → 普通源码与共享编辑器    │
├──────────────────────────────────────────────┤
│ 绑定与编辑器层                               │
│ 控件常量生成 / SDK 补全 / 诊断跳转 / 模拟输入 │
├──────────────────────────────────────────────┤
│ 高级 SDK：ggtool.h                           │
│ Context / Result / Address<T> / Patch / Scan │
├──────────────────────────────────────────────┤
│ 现有 SDK：ggui.h + ggmemory.h                │
├──────────────────────────────────────────────┤
│ 不变的平台层                                 │
│ gg_user_entry / Clang 插件 / 注入器 / 运行器 │
└──────────────────────────────────────────────┘
```

### 3.2 设计原则

1. **底层不变**：高级 SDK 最终仍编译成当前 ABI，不改变导入 SO 检查规则。
2. **显式优于隐式**：不自动执行、不自动覆盖、不自动切换周期写入。
3. **安全默认但可解释**：安全校验应出现在生成代码或公共 API 文档中。
4. **错误保留上下文**：至少区分输入、参数、定位、读取、写入、验证和候选不唯一。
5. **少量宏**：只考虑入口与错误传播两个宏，不用宏实现整套业务语言。
6. **单次调用内复用**：同一次入口调用可以复用模块解析结果，不默认跨调用缓存地址。
7. **生成结果确定**：相同配方版本和参数必须生成完全一致的源码。
8. **高级能力可绕过**：高级 API 不满足需求时，可直接使用现有底层头文件。

---

## 4. 高级 SDK 工程设计

> M0 已用主机测试验证最小契约。已实现的接口以 [ggtool.h](../app/src/main/assets/cpp_sdk/ggtool.h) 为准。第 4.7～4.9 节的正式接口与 Android 后端已实现并通过主机 Fake 和 NDK 编译；真实进程验证仍未完成，评审专用旧示例继续保留作历史对照。

### 4.1 文件与版本

建议新增：

```text
app/src/main/assets/cpp_sdk/ggtool.h
app/src/main/assets/cpp_sdk/api_manifest.json   # 后续轻量补全阶段增加
```

要求：

- [x] `ggtool.h` 为 header-only C++17，不引入新的第三方依赖。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 高级 SDK 有独立的 `kApiVersion`，不与 `ggmemory.h` 的版本隐式混用。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 公共头文件只引入实际需要的标准头，控制编译包和编译时间。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 旧项目打开时沿用原有头文件策略。首次确认使用高级 SDK 时才补齐缺失的 `ggtool.h`，不覆盖已有文件。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 配方声明所需最低 SDK 版本，编译前给出可理解的版本不足提示。`requireScriptHeader` 检查 `kApiVersion`，旧 v0/缺标记报“需要 API v1 或更新版本/缺少标记”；`CppAuthoringEntryTest.sdkVersionIsCheckedWithoutReplacingUserCopy` 验证不修改旧副本。
- [x] `ggmemory.h`、`ggui.h` 可直接独立包含，不要求迁移到聚合头文件。 [验证记录](../samples/cpp-authoring/README.md)

### 4.2 命名空间与类型别名

正式命名空间：

```cpp
namespace ggtool {
namespace script {
// 高级 API
}
}
```

推荐示例：

```cpp
namespace gg = ggtool::script;
using gg::u32;
```

约束：

- [x] 不在全局命名空间自动注入 `gg` 别名，避免与用户代码冲突。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 固定宽度类型优先使用 `std::uint32_t` 等标准类型；`u32` 等短别名仅作为便捷别名。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 新类型不得与 `ggtool::memory::Module` 产生必须依赖 using 的歧义。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 示例避免全局 `using namespace`，防止高级与底层 API 同名时产生歧义。 [验证记录](../samples/cpp-authoring/README.md)

### 4.3 `Result` 与错误模型

建议提供：

```cpp
struct Error {
    Code code;
    Stage stage;
    std::string message;
};

class Result {
    // 成功时携带简短 output；失败时携带 Error。
};

template <typename T>
class ResultValue {
    // 成功时携带 T；失败时携带 Error。
};
```

已实现的 `Result` 为 `ResultValue<std::string>`，成功时取 `value()`，失败时取 `error()`。完整示例见[入口契约测试](../samples/cpp-authoring/tests/contract.cpp)。

- [x] C++17 可编译，不依赖 `std::expected`。主机与 Android 29 严格编译均通过；SDK 使用 `std::variant`，契约见 [最小契约](../samples/cpp-authoring/README.md#最小契约)。
- [x] 成功与失败状态不可混淆，不能用一个合法值同时表示错误。`Result` 只由值或 `Error{code,stage,message}` 构造，成功码 0 与错误码分离。
- [x] 值类型支持移动，不要求所有结果类型都可复制。`ResultValue` 存储 `std::variant<T,Error>` 并提供移动取值，契约与单测见 [最小契约](../samples/cpp-authoring/README.md#最小契约)。
- [x] 默认构造、空值和未初始化状态有明确契约，禁止静默产生“成功空结果”。SDK 不提供默认为成功的 `Result`，入口构造 `Context` 后无效输入直接返回输入阶段错误。
- [x] 错误传播不依赖异常作为普通控制流。`GG_TRY`/`GG_MODULE` 以返回 `Error` 传播，异常仅作入口意外边界兜底。
- [x] 入口边界仍可捕获意外异常，防止正常错误文本无故丢失。`dispatch` 的开异常构建捕获 `...` 为内部阶段错误；`-fno-exceptions` 路径也通过混合头严格编译。
- [x] 错误对象能保留阶段、稳定错误码和简短说明。`Error{Code,Stage,message}` 及主机制错误路径在 [主机测试](../samples/cpp-authoring/README.md#m1-验证记录) 中逐项断言。
- [x] 错误文本不包含大段内存转储或不可控二进制内容。消息由短字符串和阶段拼装，输出限制为 200 UTF-8 字节并折成单行。

建议错误码分组：

| 范围 | 类别 | 示例 |
| --- | --- | --- |
| 10～19 | 输入与参数 | UI 输入损坏、缺参、格式错误、越界 |
| 20～29 | 定位与候选 | 模块未找到、符号未找到、零命中、多命中、结果截断 |
| 30～39 | 内存操作 | 读失败、旧值不符、写失败、读回失败、读回不一致 |
| 40～49 | 配方或内部契约 | SDK 版本不足、生成参数不完整 |
| 50～59 | 用户动作拒绝 | 安全开关关闭、事件不匹配以外的主动拒绝 |

数值和阶段映射已记录在 [ggtool.h](../app/src/main/assets/cpp_sdk/ggtool.h) 的 `Code` 和 `fail` 中，旧示例手写返回码保持不变。

### 4.4 `Context`：输入、事件与参数

职责：

1. 每次入口只解析一次 `ggui=2`。
2. 明确区分纯 tick、控件事件和旧式 `overlay-on`。
3. 提供完整快照读取，不从上一次事件或旧静态变量拼参数。
4. 对必填参数区分缺失、格式错误和范围错误。
5. 提供本次调用内的共享服务，避免无意义的重复初始化。

建议能力：

```cpp
ctx.valid();
ctx.legacy();
ctx.isTick();
ctx.from("apply");                 // 事件是否来自指定控件 ID
ctx.eventIs("click");             // 事件名是否匹配
ctx.on("apply", "click");        // 控件 ID 与事件名同时匹配
ctx.boolean("arm", false);
ctx.text("mode", "fast");
ctx.requireInt("speed", 0, 100);
```

`ggui=2` 没有控件类型。事件匹配使用控件 ID 和方案中实际配置的事件名。按钮的默认事件名是 `click`，作者可以修改。控件类型由样式编辑器校验。

| 输入 | 高级入口如何处理 | 仅响应指定按钮的示例 |
| --- | --- | --- |
| 损坏的 JSON、错误协议版本等无效报文 | 返回输入阶段错误和非零码，不调用 `run` | 不得显示 `idle` |
| 合法的 `overlay-on` | 调用 `run`，标记为旧格式 | 返回 `idle` |
| 合法的无事件快照 | 调用 `run`，标记为 tick | 返回 `idle` |
| 合法的其他控件或其他事件 | 调用 `run`，保留快照 | 返回 `idle` |
| 匹配的按钮事件 | 调用 `run`，由业务函数检查必要参数 | 开关未允许时拒绝，必填值错误时指出字段 |

`ggui.h` 的 `integer` 会将多种解析错误合并为回退值。`requireInt` 需保留字段是否存在和原始文本，才能提供准确的错误。

验收要求：

- [x] 旧式 `overlay-on` 不会误判成损坏 JSON。`ui::Input` 有 legacy 标记；M2b 真机消息矩阵与三例共入口契约覆盖旧输入，见 [验证记录](../samples/cpp-authoring/README.md#m1-验证记录)。
- [x] 纯 tick 不会误触发按钮动作。UI 示例及事件/周期控件配方的消息级真机回归均验证纯 tick 只返回等待/空闲、不写入。
- [x] 控件 ID 相同但事件名不同时，精确事件接口能正确过滤。`from`/`on` 的 ID 与事件名双匹配及自定义事件均有主机用例，M2b 真机矩阵验证同 ID 不同事件被忽略。
- [x] `requireInt` 能区分缺失、空字符串、非数字、尾随字符和越界。分别映射稳定错误码 11～15，严格十进制，不接受正号、空白或尾随字符。
- [x] 数字解析失败不会静默变成默认值后继续写入。`requireInt` 返回错误，调用方必须传播；控件配方真机矩阵中非法值均未改目标数组。
- [x] 仅可选参数可使用默认值继续执行。安全开关的回退值只能拒绝动作。`text/boolean` 可给回退，`boolean` 仅规范 `true`/`false`，其它回退默认 false，示例和配方先拒绝再操作。
- [x] 中文、引号、反斜杠等仍由现有 `ggui.h` 正确解码。SDK 输入与文本快照有转义类主机测试；旧 `ggui.h` 仍由协议测试约束。[M1 验证记录](../samples/cpp-authoring/README.md#m1-验证记录)
- [x] 安全开关缺失、值无效或明确为关时均拒绝动作。初始值与历史值的规则见第 6.7 节。主机与 M2b 真机报文覆盖开关缺失、关、`1`、`TRUE` 均不写；真实悬浮窗冷启动覆盖历史值与初始关闭。

### 4.5 入口封装

目标写法：

```cpp
gg::Result run(gg::Context&) {
    return gg::ok("ready");
}

GG_MODULE(run)
```

`GG_MODULE(run)` 负责生成当前全局入口，并完成：

- 构造 `Context` 并先校验报文，失败时输出输入错误并立即返回非零码；
- 仅在输入合法时调用一次用户函数，是否响应本次事件由该函数决定；
- 将成功消息写入 `output`；
- 将错误映射为稳定非零返回码；
- 保证所有普通分支都设置输出；
- 保留现有运行器的调用和线程语义。

验收要求：

- [x] 展开后只生成一个符合当前 ABI 的全局 `gg_user_entry`。严格编译并用 `llvm-nm` 检查每个示例全局入口恰好一个，见 [check.ps1](../../samples/cpp-authoring/check.ps1) 与编译记录。
- [x] 用调用计数验证坏输入不进入业务函数，合法旧输入、tick 和控件事件各进入一次。手写旧入口的行为不变。M1 评审示例与共用入口契约断言调用次数；`ggtool.h` 宏不改变手写入口。
- [x] 用户函数可以放入命名空间，入口适配器支持该用法。`GG_MODULE(example::run)` 的契约示例经主机与 NDK 严格编译并通过。
- [x] 同一个编译单元重复定义入口时，编译器能给出明确错误。`reject_entry.cpp` 预期编译失败，`check.ps1` 验证输出含 `redefinition.*gg_user_entry`。
- [x] 用户仍可选择手写旧入口，两种风格可以存在于不同模块。`sched_b_legacy` 无 `ggtool.h` 直接手写入口与两个高级 SDK 模块在 API 30 真机同进程共同运行，均经同一 ELF 校验调度成功。[调度记录](../samples/cpp-studio-verification/scheduler-queues/README.md)
- [x] 宏不偷偷创建线程、循环、静态业务状态或周期任务。`GG_MODULE`/`GG_TRY` 仅展开为入口函数、Result 检查与期望绑定；生成的周期逻辑由明确运行器配置承担，源码可审。
- [x] 宏展开后的编译诊断能够定位到用户源码，而不是只显示难以理解的内部行。M3 真机用故意错误的 UI 模块得到真实 Clang 诊断，选择后编辑器定位到当前模块源码行/列；SDK 内部错误带 Clang 用户调用注记时映射回调用位置，详见 [M3 绑定验证](../samples/cpp-studio-verification/m3-bindings/README.md)。

### 4.6 错误传播

建议只保留一个声明式错误传播宏：

```cpp
if (!ctx.on("apply", "click")) return gg::ok("idle");
GG_TRY(speed, ctx.requireInt("speed", 0, 100));
return gg::ok(std::to_string(speed));
```

设计要求：

- [x] 宏参数中的表达式只求值一次。`GGTOOL_SCRIPT_TRY` 先将 `__VA_ARGS__` 绑定到唯一临时变量再判断；M1 契约测试与示例调用计数通过。
- [x] 传播原始错误，不覆盖原始阶段和错误码。失败直接返回原 `Error`；M1 拒绝场景对错误码、阶段与输出逐项断言。
- [x] 不使用会产生命名冲突的固定临时变量。`GG_TRY` 名经行号与用户给定名字生成，M1 名称冲突/嵌套用例通过；不使用通用固定名。
- [x] 支持带逗号的常见表达式，或在文档中给出明确且简洁的写法。`GG_TRY` 是可声明变量的可变参数宏，契约测试含带逗号表达式。
- [x] 提供不用宏的等价写法，便于高级用户调试。SDK 文档与 [最小契约](../samples/cpp-authoring/README.md#最小契约) 给出 `auto result=...; if(!result) return result.error(); auto value=result.value();` 等价写法。
- [x] 不把业务判断全部宏化；普通 `if`、循环和函数仍使用标准 C++。生成配方和手写示例均正常使用控制流与函数，宏只封装 `Result` 传播和入口。

### 4.7 类型化地址

建议核心对象：

```cpp
Library                 // 已定位模块及其映射信息
Address<T>              // 一个已知宽度为 sizeof(T) 的进程内地址
Change<T>               // before、after、address
```

建议操作：

```cpp
gg::Library::find("libexample.so");
library.address<gg::u32>(0x3B0C);
library.symbol<gg::u32>("g_value");
address.read();
address.writeVerified(value);
address.patch(expectedOldValue, newValue);
```

语义：

- `Library::find` 内部使用现有 `findModule`。
- `symbol` 内部使用现有 `resolveExport`。
- `address` 只做地址计算，不暗中读取或写入。
- `read` 使用类型化读取并保留底层错误。
- `writeVerified` 写入后读回并比较。
- `patch` 先读取并核对旧值，再执行写入和读回。

验收要求：

- [x] 地址加偏移使用足够宽的整数并检查溢出。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] `Address<T>` 限制为可平凡复制类型，与底层 `readValue/writeValue` 一致。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 模块基址、符号地址、字段偏移的组合顺序清晰。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 读失败、写失败、读回失败和读回不一致是不同错误阶段。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 旧值不符时不执行写入。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 写后读回不一致时不宣称已恢复原值。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 底层权限恢复失败但写入可能已经发生时，输出不得误导为“没有修改”。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 周期模块重复执行相同写入时保持幂等语义，不自动扩展为冻结器。固定值+旧值保护的周期配方已等于目标值时返回 `already ... rc=0` 且不写；当前值既非旧值也非目标值时仍拒绝，复位后可重新写。动态控件值不再误套固定旧值常量，改用写后读回。JVM 覆盖基址、导出符号与指针链生成分支；MI 8 正式插件实测基址+偏移 1000 ms 生成模块 `updated -> already -> reset -> updated`，并核对 JNI 快照。[记录](../samples/cpp-studio-verification/periodic-idempotence/README.md)

### 4.8 指针链

固定指针链按 M1.1 单独验收，在 M2b 对应配方开放前完成。只提供明确的逐层读取，不做自动指针扫描：

```cpp
// 接口形态示意：读取指针、检查、再加偏移。
```

必须保留：

- 每一层指针读取的错误阶段和层号；
- 空指针处理；
- 地址溢出检查；
- 最终字段类型与宽度；
- 不写中间指针，除非用户显式调用写操作。

验收清单：

- [x] 任一层读取失败都能报告层号。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 空指针不会被当成模块基址继续使用。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 指针链不会默认缓存到下一次入口调用。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 生成配方可以表示固定长度的偏移链，长度有合理上限。`CppAddressRecipe` 指针链最大层数与偏移范围校验由 `CppAddressRecipeTest` 覆盖，固定链基准 `pointer_chain*.cpp` 经主机/NDK/插件真机运行。
- [x] 复杂动态链可脱离配方改用普通源码。保存产物始终是普通 `src/*.cpp`，模式 A 不写 authoring；schema 2 项目可“脱离配方”保留当前手改源码、头与 `.so`，M4B 真机逐字核对。

### 4.9 搜索与唯一候选

第一版只包装当前已有的精确 `uint32_t` 搜索和邻值过滤，不扩展为通用搜索引擎。

建议提供两种层次：

1. 简单函数：适合生成代码和常见场景。
2. 可选构建器：适合普通源码中的自定义流程。

核心语义：

```text
定位 Library
  → 按当前 u32 值初搜
  → 可选相邻 u32 条件过滤
  → 检查是否达到 limit
  → 要求恰好一个候选
  → 返回 Address<u32>
  → 由后续 patch/writeVerified 决定是否写入
```

验收要求：

- [x] 零命中返回“无候选”，不是通用搜索失败。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 多命中返回候选数并拒绝选择第一个。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 达到候选上限时按“不确定/截断”处理，不能误报唯一。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 邻值读取失败不会被静默当成普通不匹配而掩盖所有错误。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 搜索与写入分离，搜索函数本身不产生内存修改。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 写入前可以重新核对搜索时的旧值。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 只扫描当前底层 API 支持的模块映射范围，不暗示支持整进程未知值搜索。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)

### 4.10 输出与日志

- [x] 成功输出默认采用短文本，例如 `updated: 888 -> 305419896`。生成配方实际返回 `updated <old> -> <new> rc=0`、`already … rc=0` 等短串；具体格式以 golden 与真机日志为准。
- [x] 错误输出以阶段开头，例如 `verify: mismatch`。`detail::finish` 以 `input/parameter/locate/read/write/verify/internal/refused` 阶段加消息；M1 与内存 Fake 测试验证。
- [x] 地址使用统一十六进制格式，但避免无关长日志挤占状态栏。成功结果只给必要数值，不打印地址；错误/指针层信息简短，`ggmemory::hexString` 使用统一 `0x` 小写十六进制。
- [x] SDK 不使用 `printf/std::cout` 作为唯一输出渠道。`GG_MODULE` 通过 `output` 字符串返回结果，示例不使用标准输出。
- [x] 调试详情需要扩展时另走已有日志能力，不改变悬浮窗单行结果协议。运行器只显示返回串限长单行，调试详情由现有 logcat/编译日志承载。
- [x] 输出长度和换行行为有测试，关键内容不会因截断而消失。`finish` 限 200 UTF-8 字节、单行化且前置阶段/错误码；主机契约覆盖边界，运行器界面再单行显示。

### 4.11 调用缓存与性能

- [x] 同一配方一次执行只解析一次输入。`detail::dispatch` 构造一个 `Context`/`ui::Input`，后续 `text/boolean/requireInt` 读取同一已解析 values。
- [x] 同一配方一次执行尽量只定位一次同一模块。`Library::find` 解析一次并缓存 regions，后续 address/offset 不重扫；导出符号路径中 `resolveExport` 仍会为加载路径重复 findModule，已在计量中列出，不宣称完全消除。
- [x] 缓存最长只存活到当前入口返回，除非后续有单独设计和失效策略。`Library` 是配方局部对象，`scanValue32` 复用其当次 regions，无静态结果缓存。
- [x] 不默认跨进程生命周期缓存符号地址、指针链目标或搜索结果。没有持久化或静态地址表；每次入口重新 find。
- [x] 高级封装不改变现有扫描算法复杂度；性能优化单独立项。扫描仍遍历原候选并检查邻值，本轮只记录 maps 读取成本。
- [x] 对典型配方记录一次执行中的 `/proc/self/maps` 读取次数，避免无意重复扫描。逐路径静态计数：基址偏移成功 4、周期 already 2、搜索唯一成功 4、搜索拒绝 1、导出符号写 5/读 3、两级指针链写 7、控件回显 0；`symbol` 的 resolveExport 额外 1 次重复 findModule 已明确记录，未宣称性能优化。[计量记录](../samples/cpp-studio-verification/sdk-maps-cost/README.md)

---

## 5. 目标代码形态示例

> 第 5.1 和 5.2 节是正式接口的目标写法，尚不能直接用于当前工作台。[三个评审版源码](../samples/cpp-authoring/golden/)使用本地测试数据。第 5.3 节的 [ui_preview.cpp](../samples/cpp-authoring/ui_preview.cpp) 可直接编译，只回显输入。

### 5.1 基址+偏移写入

```cpp
#include "ggtool.h"
namespace gg = ggtool::script;

gg::Result run(gg::Context& ctx) {
    (void)ctx;
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(target, library.address<gg::u32>(0x3B0C));
    GG_TRY(change, target.patch(888u, 0x12345678u));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
```

### 5.2 搜索、改善与唯一写入

```cpp
#include "ggtool.h"
namespace gg = ggtool::script;

gg::Result run(gg::Context& ctx) {
    (void)ctx;
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(target, gg::findUniqueU32(library, 1121u, {555u, 79u}, 256));
    GG_TRY(change, target.patch(1121u, 0x00C0FFEEu));
    return gg::ok("verified update");
}

GG_MODULE(run)
```

### 5.3 UI 触发与参数检查

M1 手写示例和 M2b 生成的 UI 代码应能在没有 `ggui_bindings.h` 的项目中编译。这里假设按钮 ID 为 `apply`、事件名为 `click`、安全开关为 `arm` 且初始关闭。生成时使用所选控件的实际配置。M3 可由作者选择使用绑定常量。

```cpp
#include "ggtool.h"
namespace gg = ggtool::script;

// Use the ID and event name configured in the overlay editor.
gg::Result run(gg::Context& ctx) {
    if (ctx.legacy()) return gg::ok("ready");
    if (!ctx.on("apply", "click")) return gg::ok("idle");
    if (!ctx.boolean("arm", false)) return gg::fail(gg::Code::Refused, "arm is OFF");
    GG_TRY(speed, ctx.requireInt("speed", 0, 100));
    return gg::ok("speed=" + std::to_string(speed));
}

GG_MODULE(run)
```

`GG_TRY` 成功后直接绑定解包值。此示例用 `ready` 表示旧格式输入，便于确认入口工作正常。[本地测试版](../samples/cpp-authoring/golden/ui.cpp) 则按第 4.4 节在旧格式下返回 `idle`，并在数值通过范围检查后才显式转换。正式后端的等价验证仍待完成。

### 5.4 示例评审清单

- [x] 三个示例都能在不依赖异常的情况下返回全部预期错误。`refusal.cpp` 37 个独立场景覆盖三示例拒绝路径，主机/NDK 严格编译均通过。
- [x] 示例没有未说明的隐式整数窄化。示例对用户值先做范围/类型检查再显式 `static_cast`，测试覆盖极值与越界；严格 `-Wconversion` 非当前门禁但代码无不说明窄化。
- [x] 示例不依赖全局 `gg` 别名由 SDK 自动提供。每个示例文件自行声明所选别名或使用完整命名空间，README 与源码可见。
- [x] 搜索示例明确候选截断和唯一性语义。`unique.cpp`/值搜索配方先检查零命中、多个结果和达到上限的截断，再写后读回；拒绝场景断言无写入。
- [x] UI 示例无需绑定头即可编译，使用自定义事件名时仍按控件 ID 和事件名精确匹配。`ui.cpp`/`ui_preview` 在无绑定头时 NDK 严格通过；控件事件型配方以 `customRun` 真机消息矩阵和真实悬浮窗点击测试。
- [x] 损坏的报文返回输入错误。纯 tick 或无关事件返回 `idle`。旧输入按第 5.3 节区分回显与测试示例。[验证记录](../samples/cpp-authoring/README.md)
- [x] UI 示例明确说明初始关闭、历史值恢复与缺值回退的区别。SDK 教程与示例注释说明初始关闭、历史恢复优先、无历史用默认；真实悬浮窗清数据/保存开/保存关冷启动记录见 [overlay-history](../samples/cpp-studio-verification/overlay-history/README.md)。
- [x] 所有写示例都有写后读回。基址、导出符号、指针链、值搜索、UI 示例均用 `patch`/`writeVerified` 读回并核对；真机 JNI 独立 DUMP 与生产消息矩阵覆盖。
- [x] 所有示例都只针对自有靶场，且没有宣称适用于任意应用。示例硬编码 `libvmpfixture.so` 或自动选择控件回显，文档明确仅自有本地靶场演示，不承诺任意目标兼容。

---

## 6. 参数化配方产品设计

### 6.1 配方的两种保存方式

#### 模式 A：生成一次，优先交付

```text
选择配方 → 填参数 → 预览源码 → 生成到当前模块 → 成为普通源码
```

- 不持久化表单参数。未确认前的临时草稿按第 6.2 节处理，项目沿用 schema 1。
- 生成后源码与配方无关联。
- 再次使用配方时只能生成新内容，覆盖已有源码必须二次确认。
- 这是第一阶段工作台的推荐模式。

#### 模式 B：可持久化配方，暂缓立项

```text
选择配方 → 填参数 → 保存配方及生成源码
                  → 参数视图/源码预览
                  → 重新生成或脱离配方
```

- 保存配方类型、版本和参数。
- 记录最后一次生成源码摘要，识别外部修改。
- 不在打开项目时自动覆盖源码。
- 只有第 7.2 节的复评条件满足后，才设计数据迁移和恢复流程。模式 A 可独立长期使用。

### 6.2 入口与页面流程

C++ 项目页的“工程文件 → 新建模块”提供第 2.6 节的三个入口。工具页“新建功能模块”直接进入简易模式，保留原有模板入口。源码编辑器继续提供“插入代码模板”。

M2a 完成基址+偏移配方后，M2b 已扩展到五类配方。值搜索支持正负 Dword 相对位置筛选，内存配方按需组合固定值、控件数值、事件、单次或周期触发。首次使用者实测已按用户 2026-12-24 指示移出本期验收范围。

页面流程：

```text
配方列表
  → 参数表单
  → 查看生效的安全选项与运行方式
  → 预览完整源码与将新增或修改的文件
  → 确认保存为普通源码模块
  → 打开同一源码编辑器，用户可自行编译
```

验收清单：

- [x] 不安装编译插件时仍可编辑和生成源码，但不能伪装成编译成功。
- [x] 从配方生成模块不会自动注入或执行。
- [x] 生成覆盖已有源码前展示目标模块名和覆盖风险。
- [x] 预览与取消均不写入模块、SDK 头、源码或项目配置。保存失败时恢复原文件，不留下空模块。
- [x] 脚本模式使用最小示例，专业模式保留原入口。三个入口创建的模块可以共存、复制和导出。
- [x] 返回未保存表单时保留草稿或明确提示丢弃。
- [x] 配方名称、参数标签和错误提示使用中文，生成标识符保持合法 C++。
- [x] 高级选项折叠展示，预览前可查看所有生效的安全默认值。
- [x] 参数错误在对应字段说明原因和允许范围，保留其他输入。生成源码用可读名称标明可改参数，便于作者在编辑器中找到它。

### 6.3 配方一：模块基址+偏移修改

该表描述完整范围。M2a 先开放固定值和单次执行所需字段。M2b 已增加控件来源、触发控件、周期和预览摘要。

字段：

| 字段 | 必填 | 默认/约束 |
| --- | --- | --- |
| 模块显示名 | 是 | 项目内展示名称 |
| 库名或已加载路径 | 是 | 非空；说明名称匹配规则 |
| 数据类型 | 是 | 界面显示 Dword（4 字节整数）或 Qword（8 字节整数），源码分别使用 `u32/u64` |
| 模块偏移 | 是 | 支持十六进制，检查溢出 |
| 附加字段偏移 | 否 | 默认 0 |
| 写入来源 | 是 | 固定值或 UI 控件 |
| 固定新值 | 条件必填 | 与数据类型匹配 |
| 期望旧值 | 否但推荐 | 启用后旧值不符拒绝写入 |
| 写后读回 | 是 | 默认开启，不允许静默关闭 |
| 执行方式 | 是 | 单次默认；周期需明确选择 |
| UI 触发控件 | 条件必填 | 事件触发模式使用 |

验收：

- [x] 能生成自有靶场 T3 的等价修改示例。
- [x] 非法偏移、负数偏移、溢出地址在生成前被拦截。
- [x] 固定值超出目标类型范围时给出字段级错误。
- [x] 期望旧值不符时靶场值不变化。
- [x] 读回不一致时显示验证失败，不显示成功。 通过 SDK 主机故障测试验证。

### 6.4 配方二：导出符号读取/修改

已接入单次只读和固定值修改。数组下标按目标类型换算字节数，附加偏移按字节处理。控件取值、事件和周期执行随控制方式扩展。

字段：

- 库名、导出符号、数据类型、附加偏移；
- 只读或写入；
- 写入来源、期望旧值、写后读回；
- 单次、周期或 UI 事件。

验收：

- [x] 只读模式生成代码中没有任何写操作。
- [x] 符号找不到时错误阶段为定位/符号解析。
- [x] 符号附加偏移与数组字段偏移能够正确组合。
- [x] 导出符号不存在时提供排查提示，不自动改用基址猜测。
- [x] 自有靶场导出数组的读取与修改结果经独立通道复核。

### 6.5 配方三：搜索+邻值过滤+唯一修改

已交付范围为指定库内的 Dword 单值搜索，支持 0～16 个相对 Dword 位置条件、2～4096 的初搜上限和单次固定值或控件值修改。复核旧值和写后读回始终开启。结果显示初始候选数和过滤后的唯一候选数，拒绝信息带候选阶段计数。API v2 保留旧连续邻值函数供已有源码兼容。

字段：

- 库名、初始 `u32`、候选上限；
- 0～N 个邻值及各自相对位置，偏移以 Dword 项数计，可正可负且不能为 0；
- 新值来源；
- 是否要求旧值仍等于初搜值，默认开启；
- 写后读回，默认开启；
- 单次或 UI 事件，周期默认不选。

验收：

- [x] 零命中、多命中和候选截断均不写入。
- [x] 邻值条件可以表达任意有界正负相对位置，不依赖从第一个字段开始的连续布局。
- [x] 唯一命中后才生成写入路径。
- [x] 自有靶场普通搜索与改善搜索结果和旧模板一致。
- [x] 输出能区分初搜数量和改善后数量；零命中、多命中和候选截断错误保留阶段及候选数。

### 6.6 配方四：指针链读取/修改

字段：

- 起始地址来源：模块+偏移或导出符号；
- 起始是否先读取一个指针；
- 固定偏移链；
- 最终数据类型；
- 只读或写入；
- 旧值与读回选项。

验收：

- [x] 偏移链长度和输入大小有限制。最多 16 项、384 个字符。
- [x] 每层空指针和读取失败均有层号。真机覆盖两层空指针，读取失败由 SDK 主机测试覆盖。
- [x] 只读配方不包含写操作。
- [x] 指针链生成代码可以脱离配方手工扩展。
- [x] 测试使用可控的自有靶场指针结构，不依赖偶然地址。

### 6.7 配方五：悬浮窗控制功能

该配方提供事件和参数处理骨架，与其他配方组合使用。M2b 直接引用控件 ID 和事件名，M3 绑定头为可选项。

**安全开关的“默认关闭”仅指方案初始值。** 普通开关在现有编辑器中新建时可能为开，`ctx.boolean("arm", false)` 中的 `false` 只在字段缺失或值无效时生效。配方遵循以下规则。

| 场景 | 预期行为 |
| --- | --- |
| 首次配置 | 要求选择初始值为关的开关或复选框。若已选控件默认开启，在该字段提示作者调整，禁止直接生成，不静默修改原方案 |
| 首次运行且没有历史值 | 使用方案初始值，默认关闭 |
| 再次打开且有历史值 | 沿用运行器保存的值。表单与预览提示“重新打开会恢复上次的开关状态”，不承诺每次启动自动关闭 |
| 快照缺少开关、值无效或为关 | 拒绝动作，给出开关相关提示 |

若未来需要每次启动重新确认，应另行评审控件持久化规则。本期不改变普通开关、总开关或运行器协议。

字段：

- 页面与控件选择；
- 接收模块；
- 触发方式：按钮、控件提交、周期 tick；
- 安全开关；
- 数值控件范围；
- idle、拒绝、成功和失败的输出文本。

验收：

- [x] 无绑定头时可生成并严格编译。自定义按钮事件名按实际配置匹配。控件事件 golden 不引用绑定头，NDK/插件编译通过；`customRun` 真机矩阵只响应该事件名。
- [x] 纯 tick 不会误执行按钮动作，损坏的报文不报告空闲成功。UI/周期配方消息矩阵覆盖坏 JSON/错误版本 rc=10 与纯 tick 空闲；`ui.cpp` 真机 15 条断言。
- [x] 分别验证初始关闭、恢复历史开与关、快照缺失和无效值。开关恢复为开本身不会触发按钮动作。真实悬浮窗清数据、保存开/关并冷启动记录见 [overlay-history](../samples/cpp-studio-verification/overlay-history/README.md)；主机覆盖缺失/非法值。
- [x] 参数越界时不会进入内存定位或写入。控件事件/周期消息矩阵对 `speed=101` rc=15、尾随 rc14、arm 关闭 rc50 均核对 JNI 快照不变；参数错误在定位前返回。
- [x] 控件 change 只更新快照时，不会被误当成 apply。`ui.cpp` 仅在 ID/event 精确匹配且 arm=true 才写；真实点击 arm/speed 的 change 更新 values 而不写目标。
- [x] 目标模块只收到最新事件等现有运行器语义不被改写。既有悬浮窗排队/最新事件/总开关/单周期真机回归通过，本轮未改运行器协议；调度取证记录见 [scheduler-queues](../samples/cpp-studio-verification/scheduler-queues/README.md)。

### 6.8 参数校验通用规则

- [x] 所有数值输入有明确进制、范围、是否允许负数和目标类型。表单只接受对应 U32/U64 十进制或十六进制非负范围，按字段显示上限；JVM 边界/溢出/尾随测试和真机越界文案覆盖。
- [x] 所有字符串标识在生成前 trim，并拒绝空值和非法控制字符。配方/悬浮窗模型归一化与生成校验覆盖空 ID、长度、控制字符及稳定去重/冲突拒绝，[绑定安全回归](../samples/cpp-studio-verification/binding-safety/README.md)补充转义测试。
- [x] 所有地址计算在生成期和运行期分别有适用的检查。生成器校验模块偏移/U32 范围，运行期 `addOffset`/backend 检查溢出、映射与区间；主机 Fake 与设备拒绝路径记录。
- [x] UI 绑定值与固定值互斥，不允许两者同时生效。`CppControlRecipe.resolve` 的 numberSource 计划二选一由控件测试覆盖；所选分支生成源码只使用对应值来源并同步预览说明。
- [x] 周期执行和按钮事件组合方式必须在预览中明确展示。预览 `previewSummary` 给出单次/周期毫秒或事件绑定摘要，M2b 截图与 golden 断言覆盖；周期写入语义说明同步到预览/教程。
- [x] 任何关闭安全检查的高级选项都需要说明风险，且不是默认项。旧值保护默认开启；关闭时表单显示“当前值可能已被其他操作改变，写入会直接覆盖它；仅保留写后读回”的红色提示，预览也列明覆盖风险。[真机截图](../samples/cpp-studio-verification/m4b-recipes/screenshots/m4b-01-old-value-risk.png)
- [x] 参数错误定位到具体表单项，而不是只显示“生成失败”。`ValidationException(field,message)` 被表单按字段设错并聚焦，RecipeUiCheck 真机验证范围错误文案和纠正后预览。

### 6.9 源码预览与脱离配方

- [x] 预览展示完整源码，不只展示业务片段。`showPreview` 显示生产生成的整份 `previewSource`；M2b 页面自动化截图和保存前逐字 golden 比对。
- [x] 预览语法高亮与当前 C++ 编辑器一致。预览直接嵌入只读 Sora `CodeEditor`，共用 `source.cpp` TextMate 语法/主题资产和编辑器偏好，不再只给参数区染色。小米 M2012K10C（Android 11 / API 30）真实点击新建→简易模式→预览，仪器断言可见只读编辑器、880 字符完整源码和 `TextMateColorScheme`，实际截图见 [预览高亮记录](../samples/cpp-studio-verification/preview-highlight/README.md)。
- [x] 相同参数重复预览不会产生随机模块名、时间戳或随机顺序。配方名来自表单/模块确定性规则，五类生成器 golden 与重复生成测试逐字一致。
- [x] 模式 A 明确提示“生成后将成为普通源码”。预览卡文案与持久化选项说明模式 A 继续 schema 1；保存产物为普通源码，M2a/M4B 证据。
- [x] 模式 B 外部修改源码后显示“源码已手工修改”，禁止无提示覆盖。MI 8 写入手改 marker 后，项目详情、配方表单与预览均明确警告摘要不一致，保存按钮变为“确认覆盖手工修改并保存”。
- [x] 重新生成前提供差异预览或至少明确将丢失手工修改。预览明确提示“确认保存会用本次生成源码覆盖这些手改内容”；未确认返回并放弃后 marker 保留。
- [x] 模式 B 脱离配方后保留当前源码、项目头文件和构建产物，只解除该模块的配方关联。真机脱离前后源码字节和 `.so` 哈希不变，关联为 `detached=true` 且不可重新生成。
- [x] 脱离不自动降低整个项目的 schema 版本。若需与旧版分享，提供普通源码导出并说明版本限制。脱离后 `schema` 仍为 2，普通源码/库导出仍可用。

---

## 7. 项目数据与兼容设计

### 7.1 模式 A：沿用 `cpp_project.json` 的 schema 1

推荐首个版本只生成普通源码：

- 模块仍只有当前已有字段；
- 不保存配方参数；
- 不引入 `schema=2`；
- 沿用现有项目、分享、备份和导出流程。构建状态按第 10.1 节处理，与配方保存方式无关。

### 7.2 模式 B：持久化 `schema=2`（2026-12-24 重新立项）

原**暂缓原因**是尚无证据表明保存表单值得引入双向同步、覆盖冲突和版本迁移成本。2026-12-24 用户明确要求完成方案的全部内容并验收，M4B 据此重新立项；随后用户又明确将首次使用者实测移出范围，故不再以新手记录作为验收依据。持久化仍由作者显式选择，未关联配方的普通项目继续保持 schema 1，保留脱离配方和普通源码导出路径。

以下设计已随 M4B 重新立项进入实施和验收。2026-12-24 的 schema 2 存储 JVM 测试与 MI 8
真实 Activity 冷启动验收见[M4B 持久化配方记录](../samples/cpp-studio-verification/m4b-recipes/README.md)。

建议增加可选模块字段：

```json
{
  "authoring": {
    "kind": "recipe",
    "recipe": "base_offset_write",
    "recipeVersion": 1,
    "parameters": {},
    "generatedSha256": "...",
    "detached": false
  }
}
```

普通源码模块可不写 `authoring`，或明确写 `kind=source`。

要求：

- [x] `schema=1` 自动读取，保存时是否升级要有统一策略。普通项目继续 schema 1；显式保存配方关联时才升级 schema 2，脱离后项目仍保持 schema 2。
- [x] 升级前保留项目备份，失败时不留下半份配置。首次升级把原配置保留为 `cpp_project.schema1.bak`；配置写入失败时恢复旧源码、旧关联与原 schema 状态。[单元测试](../app/src/test/java/mituran/gglua/tool/cppstudio/CppAuthoringTest.java)
- [x] 老版本无法识别 schema 2 时明确提示，不静默删除配方参数。升级前只接受 schema 1 的读取守卫契约测试拒绝 schema 2 且原文件字节与参数不变；新版面对更高 schema 也明确提示升级且不写入。未重装旧 APK 做跨版本点击。
- [x] 配方参数大小、嵌套深度、键和字符串长度有限制。64 KiB、8 层、64 键/数组项、64 字符键、4096 字符值边界有拒绝测试，合法参数可往返。
- [x] 未知配方版本不会被当前生成器强行解释。`recipeVersion=99` 及未来字段经读取、改名、保存仍保留，`supported=false`，界面只作为历史关联提示。
- [x] `generatedSha256` 仅比较上次生成的 `.cpp` 与当前源码，用于保护手工编辑。第 10.1 节的构建摘要另算，改共享头只改变构建摘要，生成源码摘要保持不变；改 `.cpp` 后设备端显示“源码已手工修改”，重新生成前预览与按钮均警告。[M4B 真机记录](../samples/cpp-studio-verification/m4b-recipes/README.md)
- [x] 项目复制、分享、备份和导出明确包含配方参数。JVM 对 SHARE ZIP 解压、SNAPSHOT 复制、BACKUP 解包和源码/库导出清单逐项核对，分享不包含本地 schema 1 迁移备份。
- [x] 回收、删除和恢复模块时，配方数据与源码保持一致。删除模块移除关联并保留源文件；项目回收/恢复后关联随配置保留；脱离保持源码、头文件和产物及原 schema。
- [x] 导入 SO 模块不伪装成源码配方模块。导入或关联源码会清除 authoring；普通模块 JSON 不写 authoring；分离和移除行为有单测。

### 7.3 SDK 文件安装与升级

- [x] 旧项目仅打开或预览时不新增 `ggtool.h`。作者确认创建高级模块或主动安装高级 SDK 后，才补齐缺失的高级头。RecipeUiCheck 验证取消/预览后项目字节不变且无 `ggtool.h`；只有保存配方/确认安装/创建高级模块才调用安装。
- [x] 安装前按拟打包清单检查容量，条目数包含入口和全部头文件。若新增头文件会使项目超限，列出原因和限制，不修改原项目。真机 M1 旧 128 项项目安装被拒绝并列出 129/128，原配置/产物不变，仍可编译。[验证记录](../samples/cpp-authoring/README.md#mi-8-插件编译与示例回归)
- [x] 已存在的 `ggtool.h` 若被用户修改，不被静默覆盖。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 配方生成前检查 SDK 最低版本，并给出“更新 SDK 副本”的明确操作。`CppRecipeFiles.save` 在写文件前调用 `requireScriptHeader(minimumApi)`；旧副本保存失败时保留输入并显示明确“更新 SDK 副本”按钮，先展示差异/备份计划再确认，更新后不自动保存配方。小米 M2012K10C API 30 上 `RecipeSdkActionCheck` 通过：旧 v0 失败→按钮→备份旧字节并更新 21,944 字节 SDK，源码模块数不变；另见 `SdkUpdateUiCheck` 的差异对话框。[记录](../samples/cpp-studio-verification/sdk-copy-update/README.md)
- [x] 更新 SDK 副本前提供备份或差异提示。编译环境的“更新 SDK 副本”先显示旧/新 API、增删行数和备份名，确认后才原子写 `ggtool.h.v<旧版本>.bak` 并仅替换 `include/ggtool.h`；取消不改，备份名被占用拒绝且原文件不变。JVM 两项与小米 M2012K10C（Android 11 / API 30）运行 `SdkUpdateUiCheck` 通过：实际对话框显示 v0→v2、新增410/移除3行、备份 `ggtool.h.v0.bak`，确认后81字节旧文件逐字保留、目标更新21944字节且 ggui/ggmemory 不变。[记录与截图](../samples/cpp-studio-verification/sdk-copy-update/README.md)
- [x] 项目内旧版 `ggmemory.h/ggui.h` 不被高级 SDK 安装流程意外升级。自动 `ensureHeader` 仅在缺失时安装；`installScriptHeader`/显式更新只写 `ggtool.h`，`CppSdkUpdateTest` 断言 ggui/ggmemory 字节不变。
- [x] 编译包中高级头文件路径稳定，诊断仍映射为 `include/...`。`CppBuildInputs.pack` 统一 `include/<name>`，`CppBuildInputsTest` 检查 ZIP 条目，诊断映射测试覆盖 include 路径与多错误跳转。

---

## 8. UI 绑定代码生成

### 8.1 目标

M3 提供可选的绑定头，减少在样式编辑器与 C++ 源码中重复维护控件 ID、事件名、类型和默认值的工作。未选择绑定时按第 5.3 节使用字符串。若源码已显式引用绑定头但文件缺失，应提示恢复文件或手动修改引用。

建议生成项目级文件：

```text
include/ggui_bindings.h
```

生成内容可包含：

- 控件 ID 常量；
- 事件名常量；
- 单选项 value 常量；
- 控件默认值和范围的注释或常量；
- 当前模块相关事件的便捷定义。

### 8.2 生成策略

第一版采用用户主动触发：

1. 在样式编辑器点击“生成 C++ 接口”。
2. 展示将新增或更新的文件及差异摘要。
3. 用户确认后原子写入。
4. 不修改任何 `.cpp`。
5. 只有作者明确选择使用绑定且文件可用时，新配方才引用绑定头。默认保留字符串形式。

验收清单：

- [x] 生成文件带明确的 `@generated` 标记和生成器版本。
- [x] 文件只包含确定性内容，不写当前时间等无意义字段。
- [x] 控件 ID 转为 C++ 标识符时有稳定、可测试的清洗规则。JVM 覆盖关键字大小写、前导数字、前导下划线、全符号/空串回退、Unicode 混合、标点折叠和页面/控件/选项顺序，详见 [绑定安全回归](../samples/cpp-studio-verification/binding-safety/README.md)。
- [x] 非 ASCII ID、空 ID、前导数字、关键字和清洗后重名均有处理策略。配置模型先清洗并稳定去重，生成器仍会对冲突作硬拒绝；单选项常量拼接后也折叠连续下划线，避免生成实现保留的含 `__` 标识符。
- [x] 发生冲突时拒绝生成或生成不冲突名称并给出说明，不能静默覆盖常量。
- [x] 原始控件 ID 字符串始终准确保留。生成声明中的字符串与归一化后的运行时键逐字相同；变量名只清洗标识符部分。单选值中的引号、反斜杠、换行和非 ASCII 字符另有转义断言。
- [x] 页面、控件和单选项的输出顺序稳定。
- [x] 绑定文件更新使用临时文件和原子替换。`CppBindings.write` 使用 `SafeFileWriter` 受限流式写入，重复内容只在预览阶段提示“已是最新”，不重写。[绑定安全回归](../samples/cpp-studio-verification/binding-safety/README.md)
- [x] 文件写入失败不会留下空文件或覆盖最后可用版本。绑定写入上限 4 MiB；超过上限时使用真实受限写入路径触发失败，旧绑定头字节不变且无 `.pending` 遗留。原子写入由 `SafeFileWriter` 提供，替换失败保留旧内容。
- [x] 删除或重命名控件前列出可能受影响模块；编译错误仍映射到生成源码位置。

### 8.3 一致性检查

后续增加轻量静态检查：

- [x] 源码引用了不存在的控件 ID 时显示警告。
- [x] 数字读取绑定了非数字输入控件时显示提示。
- [x] 事件处理控件没有指向当前接收模块时显示提示。
- [x] 控件被删除或重命名时列出可能受影响的源码模块。
- [x] 检查结果只作为编辑辅助，不错误替代真实 Clang 编译。
- [x] M4A 模拟页测试：主机 46 个报文/断言用例通过；JVM 45 suites / 282 tests 全通过（含 6 项模拟页测试）；MI 8 arm64 设备 JNI 用例通过；手工构造 `arm=false` 与恢复失败分支并核对界面输出。详见 [M4A 验收记录](../samples/cpp-studio-verification/m4a-simulation/README.md)。

---

## 9. 编辑器与调试体验

### 9.1 轻量 SDK 补全

使用受版本控制的 API 清单，而不是运行时正则解析头文件：

```text
api_manifest.json
  ├── SDK 版本
  ├── 类型与方法签名
  ├── 参数说明
  ├── 简短示例
  └── 所需头文件
```

任务：

- [x] 清单有 JSON schema 等价单元测试校验。
- [x] 清单版本与 `ggtool.h` 同步检查。
- [x] 补全项显示所属头文件和必要参数提示。
- [x] 插入补全时只替换光标前标识符，不覆盖用户已有表达式。
- [x] 无 SDK 或版本不足时只降级补全，不影响文本编辑。
- [x] 首版明确不承诺模板实例、宏展开和用户类型的完整语义补全。

### 9.2 编译诊断

当前诊断已能识别入口别名和项目头文件，后续增强：

- [x] 从只识别第一条扩展为可浏览最多 32 条错误。
- [x] 点击错误跳转到正确文件、行和列。
- [x] 只接受编译包中的规范路径，拒绝路径穿越和不存在的头文件。
- [x] 生成代码错误映射到当前模块源码。配方模式参数提示不适用，因为 schema 1 项目不保存配方关联。
- [x] SDK 内部错误若包含 Clang 用户调用注记则映射到对应源码调用位置，否则仍定位 SDK 头文件。
- [x] 无法解析的诊断仍保留原始日志入口。

### 9.3 主机测试与模拟页面分期

#### M0 定义接口，M1 提供最小测试替身（Fake）

- [x] M0 以三个手写示例列出需要模拟的输入、期望输出、错误阶段和业务函数调用次数。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1 通过内部接口隔离生产实现和测试替身。主机测试可稳定重现读写失败、旧值不符、验证不一致和候选不确定等分支。 [验证记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] 主机测试复用固定报文和预期结果。测试替身遵循生产接口，不引入全局可变后端或跨模块共享状态。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 正式模块始终使用真实后端，正式模块产物和源码导出都不含测试替身。M1 验收不依赖 Android 模拟页面。 [验证记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)

#### M4A 可选模拟页面

- [x] 复用 M1 的测试报文、断言和测试替身，提供事件、tick、快照和故障场景选择。模拟库直接链接主机拒绝测试使用的同一批 `golden/*.cpp` 与 `review::Library` 测试替身；页面可构造按钮事件、tick、旧式 `overlay-on`、损坏报文及 `arm/speed` 快照，并提供 11 类故障/前置条件。 [验证记录](../samples/cpp-studio-verification/m4a-simulation/README.md)
- [x] 展示模拟返回值、输出文本和错误阶段。显著标记“模拟测试”，不把模拟结果显示为真机执行成功。页面顶部横幅写有“模拟测试 · 不是真机执行结果”，结果卡带“仅模拟 · 非真机”徽标，底部再次说明全部由隔离测试替身计算。 [验证记录](../samples/cpp-studio-verification/m4a-simulation/README.md)
- [x] 模拟入口与正式编译、导出路径隔离。关闭模拟功能不影响主机回归测试。模拟页是独立 Activity，不读取项目路径，不调用项目、编译、注入或导出代码；模拟库仅作为独立 JNI 库打包，主机回归不依赖该页面或该库。 [验证记录](../samples/cpp-studio-verification/m4a-simulation/README.md)

### 9.4 明确暂后置的项目

- [ ] 完整 Clangd 单独评估，不阻塞高级 SDK 和配方发布。
- [ ] 多 `.cpp` 编译单独评估，不与简易脚本改造捆绑。
- [ ] 真机热更新不纳入本项目验收。

---

## 10. 编译、运行与导出链路影响

### 10.1 编译包与构建状态

`CppProjectActivity.compile` 在后台调用 `CppBuildInputs.pack`，一次读取同时生成 ZIP 与摘要。`CppBuilder.sourceZip` 保留原有字节数组接口。`CppProject.Module.state` 使用相同规则复算，列表刷新时共享一次后台头文件校验。

1. **摘要格式。** 分别对所有头文件和唯一入口计算 SHA-256。每个分组按包内规范相对路径排序，依次纳入 4 字节路径长度、UTF-8 路径、8 字节内容长度和实际内容，长度均为大端序。拼接头文件组与入口组的两个二进制摘要，再计算 SHA-256。忽略 ZIP 时间戳、压缩方式和绝对路径。
2. **按实际打包范围判断。** 入口内容改变，或随包头文件新增、删除、改名、内容改变时，提示“源码已变更”。入口统一打包为 `src/plugin.cpp`，仅修改项目内的入口文件名不改变包内路径。现阶段打包全部共享头，因此也可能提示未引用该头的源码模块重编。暂不解析 C++ 依赖图。
3. **保存与比较。** 仅成功构建并保存产物后记录本次输入摘要。刷新状态时按同一规则重算，多个模块共享一次头文件扫描。编译中途发生的修改仍应提示重编。失败时保留上次成功产物与摘要，显示“上次编译失败”。
4. **兼容历史记录。** 对 `origin=built` 的模块，复用 schema 1 的 `sourceSha256` 字符串，以 `inputs-v1:` 区分新摘要。历史纯摘要仍可比较入口，若入口未变，标记“头文件未校验，建议重编”。下一次成功编译后才写新格式。旧版打开带前缀的记录可能保守提示重编，尚待跨版本实测。
5. **分清用途。** 导入 SO 及其关联源码沿用原逻辑，不推断构建输入。产物 `sha256` 继续校验 SO 文件。构建摘要只说明送编文件是否变化，不能证明工具链一致或构建可复现。

验收要求：

- [x] 保持 `src/plugin.cpp` 入口，`ggtool.h` 和可选绑定头随 `include/` 进入源码包。 [ZIP 内容与路径验证](../samples/cpp-authoring/README.md#编译包路径回归)
- [x] 按现有协议预检条目数、源码大小、展开大小和 ZIP 大小。生成源码与头文件分别遵守 `src/`、`include/` 的路径校验。`CppBuildInputsTest` 覆盖 128 条目、入口与展开大小超限、入口越界/异常头快照和包内规范路径，见 [编译包路径回归](../samples/cpp-authoring/README.md#编译包路径回归)。
- [x] 只改共享头文件也提示重编，恢复原内容后状态恢复。仅重新打包、改变时间戳或移动项目目录不造成误报。`CppBuildInputsTest` 对同一内容摘要打包、头文件修改/恢复、跨目录复制及时间戳不敏感逐项断言，见 [工作台回归](../samples/cpp-authoring/README.md#工作台与离线教程)。
- [x] 验证旧摘要、新摘要、导入 SO、失败重编、编译中途修改文件五种情况。缺失或不可读的输入不能显示为最新。`CppBuildInputsTest` 覆盖历史 `inputs-v1:` 升级、导入 SO 关联仅比源码、失败保留上次成功产物与摘要、打包后修改输入提示重编及缺失输入不可为最新；M4B 另验证生成源摘要与构建摘要独立。

### 10.2 运行器与 ABI

- [x] 不修改 `gg_module_run_v1`、`gg_module_free_v1` 的导入检查。`CppElfVerifier` 继续要求两符号；本轮仅加 SDK 头文件封装/生成器，旧手写与高级模块走同一导入校验。
- [x] 不修改单次、周期、事件投递、总开关和模块串行调度语义。既有 MI 8 悬浮窗历史/OFF/点击与 API 30 多模块 500/1000/2000、串行、执行中 OFF 真机证据见 [scheduler-queues](../samples/cpp-studio-verification/scheduler-queues/README.md)。
- [x] 不把高级 SDK 的 `Result` 直接暴露到 C ABI。`GG_MODULE` 边界仍为 `int gg_user_entry(const std::string&, std::string&)`，错误在边界内格式化为文本。
- [x] 不让 C++ 对象跨越模块 ABI 边界。运行器通过 `ModuleRuntime.invoke(path,input)` 调 C ABI 包装；`Result`/`Context`/`Address` 只存在于模块内部。
- [x] 旧式手写入口与高级入口产物均通过相同 ELF 校验。`CppElfVerifier.check` 在 `AuthoringCheck` 对 `hello` 等旧手写与高级 SDK 模块逐一执行；API 30 调度轮 `sched_b_legacy` 与 `sched_a/sched_c` 也用同一校验器通过。[调度记录](../samples/cpp-studio-verification/scheduler-queues/README.md)
- [x] 修改代码后仍提示重新注入并重启目标，不宣称支持热替换。编译成功控制台要求“重新注入并安装”；注入完成控制台及结果对话框要求“强制停止并重新启动目标”，明确仅返回后台或重展浮窗不会加载新库。JVM 契约测试覆盖两处文案及实际 Activity 调用点；本轮真机界面点验受目标设备下线限制，未伪称完成。[提醒记录](../samples/cpp-studio-verification/restart-notices/README.md)

### 10.3 导出与分享

- [x] 导出全部 C++ 包含高级 SDK 模块实际引用的项目头文件。`CppAuthoringEntryTest.sourceExportIncludesEachSourceOnceAndAllHeaders` 导出并检查 `ggui.h`、`ggmemory.h`、`ggtool.h`、每个入口源码和清单；M4B 分享/复制/备份回归见 [M4B 记录](../samples/cpp-studio-verification/m4b-recipes/README.md)。
- [x] 导出全部 SO 的格式和校验不变。`CppExporter.exportLibraries` 继续打包原 `.so` 及清单并校验 SHA；M4B 导出测试核对库字节与 authoring 参数。
- [x] 模式 A 生成模块与普通源码模块的导出结果一致。生成的模式 A 配方保存为普通 `src/*.cpp` 与 schema 1；`CppAuthoringEntryTest` 将配方、手写脚本和控件模块同项目导出，逐模块核对 ZIP 源字节与清单。
- [x] 模式 B 配方参数随项目分享和备份，不仅保存在本机私有目录。参数写入 `cpp_project.json`，随 SNAPSHOT 复制、SHARE/BACKUP ZIP 保留，并出现在源码与库导出清单；本地迁移备份不进分享包。[M4B 记录](../samples/cpp-studio-verification/m4b-recipes/README.md)
- [x] 隐藏编辑历史、临时预览和测试 Fake 不进入正式导出包。源码导出由 `CppExporter` 仅收集项目模块源与项目头；临时草稿/自动备份在隐藏目录，模拟库只在独立 arm64 测试路径，不进入 SDK/编译包/导出。相关导出清单测试检查固定条目集合。
- [x] 生成绑定头属于项目源码的一部分，复制项目后不丢失。`CppAuthoringShareTest` 对带 `ggui_bindings.h` 的项目复制/分享后重开断言头文件仍在；真实项目导出的 `sources/include/ggui_bindings.h` 见 [M3 记录](../samples/cpp-studio-verification/m3-bindings/README.md)。

---

## 11. 测试设计

### 11.1 测试分层

按本阶段实际交付的功能执行对应测试。M1 覆盖三个手写示例和工作台兼容性，M2a 覆盖首个配方，M2b 覆盖全部五类。绑定、模拟页面、持久化配方的专用测试分别随 M3、M4A、M4B 启用。

```text
主机 C++ 单元测试
  → Android Java 单元测试
  → Android NDK 严格编译
  → GGTool Clang 插件实际编译
  → 自有靶场注入与真机验证
  → 旧项目回归与导出/分享验证
```

### 11.2 高级 SDK 主机测试

- [x] `Result` 成功、失败、移动和错误传播测试。 [验证记录](../samples/cpp-authoring/README.md)
- [x] `GG_TRY` 只求值一次、临时名不冲突、错误不丢失测试。 [验证记录](../samples/cpp-authoring/README.md)
- [x] `GG_MODULE` 成功、普通失败和意外异常边界测试。坏 JSON 和错误版本必须返回输入阶段错误，业务函数调用次数为零。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 按第 4.4 节表格覆盖合法旧输入、纯 tick、无关事件及匹配事件。验证自定义事件名和同 ID 不同事件名。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 以开、关、缺失和非法值四种快照验证安全开关，缺失与非法值不得放行动作。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 参数缺失、空值、非数字、尾随字符、极值和越界测试。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 中文、引号、反斜杠和空字符串快照测试。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 类型化地址偏移、溢出和非法类型测试。仅验证本地测试替身。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 读、写、读回、旧值不符和权限恢复失败文本测试。仅验证本地测试替身。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1.1 验证指针链各层失败和空指针，完成后才开放对应配方。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 搜索零命中、多命中、截断、邻值不符和邻值读取失败测试。仅验证本地测试替身。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1 验证最小测试替身与生产接口一致，主机可独立运行拒绝路径和故障测试。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 输出无换行、关键内容前置和长度限制测试。 [验证记录](../samples/cpp-authoring/README.md)

### 11.3 严格编译矩阵

每个公共示例至少执行：

```text
-std=c++17 -O2 -Wall -Wextra -Werror -fPIC
```

并覆盖：

- [x] 仅包含 `ggtool.h` 的最小模块。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 高级 SDK 与旧 `ggmemory.h/ggui.h` 同时包含。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 用户代码定义 `gg`、`Module`、`Result` 等常见名称时不被 SDK 全局污染。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1 的三个手写评审示例在没有 `ggui_bindings.h` 时均通过 NDK 与 Clang 插件编译。正式后端接入后需复测。M3 对选择绑定的 UI 示例另测一次。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M2a 严格编译首个配方生成的源码。M2b 五类配方、事件、周期与搜索控件来源样例均通过 NDK 严格编译。
- [x] 不使用 `GG_TRY` 的等价普通写法。 [验证记录](../samples/cpp-authoring/README.md)
- [x] `aarch64-linux-android29` 实际目标编译。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 主机侧支持的平台执行协议和 Fake 测试。 [验证记录](../samples/cpp-authoring/README.md)

### 11.4 Java/Android 单元测试

- [x] M1 验证打包与摘要来自同一份输入。修改、添加、删除、改名任一头文件会提示重编。只改文件时间或打包顺序不会误报。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1 验证编译期间修改头文件、失败重编保留旧产物、旧摘要升级、导入 SO 关联源码和项目跨版本打开。覆盖旧版 `code.cpp` 迁移和 schema 1 旧摘要重开。 [单元测试](../app/src/test/java/mituran/gglua/tool/cppstudio/CppBuildInputsTest.java) · [设备记录](../samples/cpp-authoring/README.md#mi-8-插件编译与示例回归)
- [x] M1 验证旧项目已有 1 个入口和 127 个头文件（含两个旧 SDK 头）时，打开后仍为 128 项。安装高级头前提示超限，原项目仍可编译。 [设备记录](../samples/cpp-authoring/README.md#mi-8-插件编译与示例回归)
- [x] M2a 验证三种入口在同一项目创建普通模块，预览和取消不会修改项目。无插件可编辑和生成，明确提示编译条件。 缺少插件场景在测试包中查询不存在的包名，手机原插件保持安装。
- [x] M2b 验证安全开关初始值为开时提示更正，预览显示恢复历史值的说明。 [控件配方测试](../app/src/test/java/mituran/gglua/tool/cppstudio/CppControlRecipeTest.java)
- [x] M2a 参数表单在页面重建时恢复，项目不持久化配方。
- [x] M2a 默认参数与基准源码逐字比对，重复生成结果一致。
- [x] M2a 覆盖数值进制、范围、溢出及字符串转义。显示名不参与 C++ 标识符生成。
- [x] 模式 A 不产生额外项目配置测试。
- [x] M2b 的两个独立控件基准由 JVM 单测与生成器逐字比对；同一事件型源码和周期型源码经 MI 8 的 GGTool Clang 0.5.0 编译，再由原运行器执行 10 + 5 条消息断言，插件产物与生成器一致。 [JVM 测试](../app/src/test/java/mituran/gglua/tool/cppstudio/CppControlRecipeTest.java) · [M2b UI 真机记录](../samples/cpp-studio-verification/m2b-ui-device/README.md)
- [x] M4B 立项后验证 schema 1→2、备份、损坏配置和未知版本。JVM 覆盖边界、损坏字段、schema 3 拒绝、未知版本保留、原子回滚与备份；MI 8 真机完成实际升级和 `.so` 编译。
- [x] M4B 验证手工修改保护。只改头文件时应提示重编，生成源码的摘要保持不变。JVM 验证头文件变化只改构建输入摘要；MI 8 手改 marker 后各界面警告、放弃保留、确认按钮变化。[设备记录](../samples/cpp-studio-verification/m4b-recipes/README.md)
- [x] UI 绑定标识符清洗、碰撞和稳定顺序测试。`CppBindingsTest` 现 11 项：覆盖关键字、Unicode、前导字符、空串回退、标点折叠、输出转义、控件 ID 清洗碰撞、单选值清洗碰撞、页面/控件/选项稳定顺序。测试发现并修复了单选常量在关键字或下划线结尾的控件名下生成 `value_class__id_` 这类含 `__` 的保留标识符问题。[记录](../samples/cpp-studio-verification/binding-safety/README.md)
- [x] 绑定文件原子保存失败恢复测试。绑定写入经 `SafeFileWriter.writeAtomic(InputStream, maxBytes)`；JVM 以超过 4 MiB 的真实绑定内容触发写临时文件后的限额失败，核对已有头逐字节保留、无 `.pending` 文件。[日志](../samples/cpp-studio-verification/binding-safety/logs/binding-tests.txt)
- [x] SDK 缺失文件补齐与用户文件不覆盖测试。
- [x] 编译包包含新头文件且路径安全测试。覆盖入口越界和异常头文件快照。 [验证记录](../samples/cpp-authoring/README.md#编译包路径回归)
- [x] 诊断文件、行、列解析及恶意路径拒绝测试。含 MI 8 多错误列表、行列跳转和 SDK 调用注记映射。[验证记录](../samples/cpp-studio-verification/m3-bindings/README.md)
- [x] M4B 验证项目复制、分享、导出和删除时配方数据一致。`CppAuthoringTest` / `CppAuthoringShareTest` 对源码/库导出、复制、分享、备份、模块删除及项目回收恢复逐项断言参数与摘要保留，分享排除 schema 1 备份。

### 11.5 真机靶场验收

仅使用自有 VMP fixture 或明确授权目标。M1 使用手写示例，M2a 和 M2b 分别使用本阶段生成的源码复测对应场景。记录中写明源码来源。

- [x] 基址+偏移配方把 T3 从 888 改为 `0x12345678`，独立通道读回一致。
- [x] 搜索配方把 T0 从 1121 改为 `0x00C0FFEE`，邻值保持 555、79。普通搜索和连续邻值筛选均由自有靶场 JNI 独立复核。
- [x] UI 示例只响应 ID 为 `apply` 且事件名匹配的按钮操作，并要求 `arm` 开启。MI 8 上生产示例经插件编译后运行：`id=apply,event=click` 且 `arm=true,speed=75` 写入并独立读回；坏 JSON、`overlay-on`、纯 tick、同 ID 不同事件、不同 ID、`arm` 缺失/关闭/`1`/`TRUE` 均不写入；事件型控件配方另以自定义事件 `customRun` 验证 10 条消息。[记录](../samples/cpp-studio-verification/m2b-ui-device/README.md)
- [x] 无历史值时安全开关初始关闭。分别保存开、关后重新打开验证恢复行为，恢复为开不应等同于收到按钮事件。MI 8 上用 GGTool Clang 0.5.0 编译的 `native/ui.cpp` 经真实悬浮窗操作：清数据后首次点 `arm` 从 `false` 变 `true`；保存开并强停重启后首调用是 `seq=0,event=""` 的纯 tick，0 条 `UI_EVENT`，T1 仍 555；保存关并重启后真实点击返回 `refused: arm is OFF rc=50`，数组未变。[真实悬浮窗记录](../samples/cpp-studio-verification/overlay-history/README.md)
- [x] speed 越界、arm 关闭、符号找不到、旧值不符均不写入。speed 越界和 arm 关闭由生产 UI 示例真机报文及真实悬浮窗点击核对；符号找不到返回 20 且快照不变；旧值不符返回 31 且不改当前数组。[消息级记录](../samples/cpp-studio-verification/m2b-ui-device/README.md) · [真实悬浮窗拒绝路径](../samples/cpp-studio-verification/overlay-history/README.md)
- [x] 搜索零命中、多命中和截断均不写入。小米 M2012K10C（Android 11 / API 30，原 MI 8 本轮不在线）上用生产值搜索配方生成并插件编译三个探针，真实悬浮窗运行得到 `rc=21`（0 候选）、`rc=22`（560 候选多命中）、`rc=23`（limit 2 截断），显式 JNI `DUMP` 回读 target 与 shadow 全部基线未变。[搜索拒绝记录](../samples/cpp-studio-verification/search-rejections/README.md)
- [x] 写后读回与目标独立 dump 一致。本轮原生 UI 示例写入 T1 后由 `NativeFixture.read`/`snapshot()` 核对 `target=1121,75,79,888,2468,1357` 与完整 shadow；此前基址、搜索、导出符号和指针链也均由靶场独立 JNI 读回。[记录](../samples/cpp-studio-verification/m2b-ui-device/README.md) · [既有真机记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] 总开关 OFF 后不再产生后续调度。真实悬浮窗两轮开启后 OFF，在最后执行之后分别观测 3.75 秒和 3.63 秒至 JNI DUMP，期间 0 条新的 `UI_REQUEST`/`EXEC`；第一次 OFF 前 T1 为 555，第二次 OFF 前已由显式点击写为 80，OFF 后保持 80，不承诺回滚。[记录](../samples/cpp-studio-verification/overlay-history/README.md)
- [x] 周期模块的行为仍符合现有间隔和串行语义。既有 MI 8 单模块 1000 ms 记录继续保留；另在小米 M2012K10C（Android 11 / API 30）同一测试包内同时运行 500/1000/2000 ms 三个 enabled 模块，真实插件产物 55 条请求与 55 条 EXEC 严格一一交替且全部同一后台线程；结束到下一请求分别 ≥500/1000/2000 ms。执行体中途 OFF：请求后 1071 ms 点到 OFF（执行体 1500 ms），被穿越调用完成后库内计数为 2，下一次 ON 的 EXEC 观察返回 `inflight-completed n=2`，OFF 后无后续调度。测试替身故意休眠，间隔按完成后计时不是硬实时。[调度记录](../samples/cpp-studio-verification/scheduler-queues/README.md)
- [x] 重新注入后按提示重启目标，新库才生效。同一模块 id、同一库文件名重新编译 v1/v2，v1 运行返回 `library-version=v1`（PID 24404）；在旧进程仍存活时安装 v2 包后系统结束旧进程，启动新 PID 24671 才返回 `library-version=v2`，安装哈希逐包核对。提醒文案另见 restart-notices；真机设备为 M2012K10C API 30，非已下线 MI 8。[重注入记录](../samples/cpp-studio-verification/scheduler-queues/README.md)
- [x] 一个旧式手写模块与一个高级模块在同一项目共同运行。同一 `ggtool_inject.json`、同一目标进程中 `m_1000_legacy`（直接手写 `gg_user_entry`、无 `ggtool.h`/`GG_MODULE`）与 `m_500_adv`、`m_2000_adv`（高级 SDK）共同运行，两路周期和返回计数均实际出现，全部同一运行器线程串行。设备为 M2012K10C API 30。[调度记录](../samples/cpp-studio-verification/scheduler-queues/README.md)
- [x] 保存设备、Android 版本、App/插件版本、SHA-256、日志和截图。M2b UI 消息级回归记录了 MI 8、Android 10 / API 29、GGTool Clang 0.5.0、测试 APK 与已安装包的 SHA-256、完整运行日志和摘要；真实悬浮窗轮另存合成验收包、源模块、偏好 XML、逐阶段原始 logcat、截图与设备恢复后的哈希。此前各阶段含界面截图、注入包和设备记录。[消息级记录](../samples/cpp-studio-verification/m2b-ui-device/README.md) · [真实悬浮窗记录](../samples/cpp-studio-verification/overlay-history/README.md)

### 11.6 回归与兼容矩阵

| 场景 | 预期 |
| --- | --- |
| 旧项目+旧手写源码 | 无需修改即可编译 |
| 旧项目+新高级模块 | 确认启用且容量足够后补齐缺失头，旧头不被覆盖 |
| 只改 `ggtool.h` 或绑定头 | 上次成功产物仍保留，工作台提示需要重编 |
| 历史构建仅有入口摘要 | 入口相同仍提示头文件未校验，成功重编后采用新摘要 |
| 未生成绑定头 | M1 手写和 M2 默认 UI 示例均能编译 |
| 高级模块+旧运行器 | 因 ABI 未变，应继续运行 |
| 导入的旧 SO | 导入、导出和注入行为不变 |
| 无交互控件项目 | `overlay-on` 兼容路径正确 |
| ggui=2 项目 | 事件与完整快照行为不变 |
| 用户修改过 SDK 头 | 不被静默覆盖 |
| 编译失败模块 | 保留上次成功 SO |
| 分享后再导入项目 | 源码和已生成的绑定完整。模式 B 启用后另验配方参数 |

对应检查：

- [x] 矩阵每项都有自动化测试或人工验收记录。旧项目旧手写、容量/缺绑定、构建摘要/历史/失败保留由 `CppBuildInputsTest`/`AuthoringCheck` 覆盖；旧运行器/overlay-on/ggui=2 由 M1/M2b 真机；导入 SO 与分享后再导入由 `CppAuthoringShareTest`/既有导入测试；SDK 头手改保留由 `CppSdkUpdateTest`/M3；高级与旧入口共存由调度真机。证据总览见 [验证索引](../samples/cpp-studio-verification/README.md) 与 [cpp-authoring](../samples/cpp-authoring/README.md)。
- [x] 至少验证一个仓库现有模板完全不修改源码的回归。`check.ps1` 持续运行仓库现有 `hello.cpp`、内置示例和模板源码严格编译；`AuthoringCheck` 真机重新编译未改源码的 `hello.cpp` 通过旧入口迁移/运行。[验证记录](../samples/cpp-authoring/README.md#mi-8-插件编译与示例回归)
- [x] 至少验证一个历史教程示例完全不修改源码的回归。 [hello.cpp](../samples/cpp-script-tutorial/hello.cpp) 已验证旧版项目迁移、内置运行与插件编译。 [设备记录](../samples/cpp-authoring/README.md#mi-8-插件编译与示例回归)
- [x] 旧产物 SHA-256 变化时能够解释为源码/工具链变化，而不是误写为“无变化”。同一 `sched_a` 源码两次插件编译同大小却 SHA 不同；检查保留 ELF 的 `DT_SONAME` 为该次任务生成的 `libggm_c9e3181a7fdab023d104596b.so`，每次新临时项目/编译任务得到不同库身份，嵌入 `.dynstr` 后整文件哈希改变。工作台以 `CppBuildInputs` 内容摘要判断“源码已变更”，`.so` SHA 只标识产物本身；不把产物哈希变化写成源码无变化，也不宣称可复现构建。[调度记录与范围](../samples/cpp-studio-verification/scheduler-queues/README.md)

### 11.7 首次使用者实测（已移出本期范围）

2026-12-24 用户明确指示：**去除真人实测部分**。因此原先的首个配方新手任务、逐人观察记录、G2a/G2b 真人发布门槛与后续复测均不再属于本期验收范围，也不作为未完成或阻塞项。`samples/cpp-authoring/ui/novice-check.md` 仅保留为历史任务卡，不纳入交付验收。产品的自动化和真机工程验证仍按下文其他条目执行。

---

## 12. 文档与教程设计

- [x] 新教程先展示一个 10～15 行完整高级模块，再解释底层概念。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 保留现有底层教程，并标注“需要精细控制时使用”。
- [x] M2a 说明三种创作入口，并为首个配方提供字段说明、生成源码、错误示例和手改练习。M2b 补齐另外四类。 [教程](cpp-scripting-tutorial.md)
- [x] 说明生成一次后如何继续编辑。持久化配方、模拟页面仅在对应功能发布后提供使用步骤。
- [x] 区分安全开关初始值、历史恢复和缺值回退，区分输入错误与空闲状态。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 说明共享头变更后的重编提示及历史摘要升级行为。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 明确旧值检查、写后读回、多命中拒绝和结果截断。教程/预览说明期望旧值不符拒绝、写后读回、搜索不唯一/达到上限拒绝；SDK 错误文本和 M2b 搜索记录可核对。
- [x] 明确 OFF 不回滚内存、返回码不回滚内存、读回失败不等于已恢复。教程明确这三条；SDK 写失败/验证失败均保留 `value may have changed`，不承诺自动回滚，运行记录显示 OFF 后已写值保留。
- [x] 明确修改代码后仍需重新注入并重启目标。教程与新增结果界面提醒要求重新注入、强制停止并重启；重注入真机 v1→v2 证据见 [scheduler-queues](../samples/cpp-studio-verification/scheduler-queues/README.md)。
- [x] M3 将高级 API 清单与 `ggtool.h` API 版本建立同步测试。
- [x] 内置离线教程同步更新，并保留源码相对路径。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 文档示例与 golden source 共用同一来源，避免复制后分叉。`tools/sync_cpp_tutorial.py --check` 强制教程内嵌的预览、原生基址示例和基址配方分别与 `samples/cpp-authoring/ui_preview.cpp`、`native/base_offset.cpp`、`recipe/base_offset.cpp` 逐字一致，再生成离线手册与随包模板；golden 评审示例在教程中仅引用路径不复制代码。教程/同步资产与引用关系由 `check_docs_links.py` 持续校验。

---

## 13. 分阶段开发任务

### M0：用示例确认最小契约与测试骨架

先写三个评审示例和预期行为，再冻结支撑这三个示例的最小接口。未使用的扩展 API 留到对应阶段评审。

- [x] M0-01 确认 D-01～D-15 决策。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-02 冻结 `Result/Error/Stage/Code` 的最小契约。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-03 确认第 4.4 节的输入处理表、必填参数语义，以及第 6.7 节的开关初始值与恢复规则。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-04 确认评审版 `Library/Address<T>/Change<T>` 的命名、生命周期和显式转换规则。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-05 冻结 `GG_MODULE` 与 `GG_TRY` 的展开约束。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-06 确认搜索候选截断与邻值读取失败的行为。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-07 建立三个手写示例的评审版源码，确认 UI 示例不依赖绑定头。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-08 定义最小测试接口与固定报文，建立主机测试、严格编译和 golden source 目录。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-09 明确模式 A 沿用 schema 1，评审旧项目按需安装与构建摘要的兼容用例。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M0-10 三个本地示例的技术评审和契约测试通过，进入 M1。 [验证记录](../samples/cpp-authoring/README.md)

完成标准为每个示例都有可描述的成功、拒绝与失败结果，能在实现前写出测试。

### M1：高级 SDK 最小可用版本

交付 `ggtool.h`、三个手写示例和主机测试。工作台在 SDK 安装入口提供一个可选的控件回显模块，复用已有编辑器。该模块直接创建为普通源码，不引入配方表单或项目格式变更。

- [x] M1-01 实现 `Result`、错误码和错误阶段。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-02 实现 `Context` 及输入/事件/参数封装。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-03 实现统一入口与输出。非法报文在业务函数前返回输入错误。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-04 实现错误传播及无宏等价方式。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-05 实现 `Library` 和类型化地址。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] M1-06 实现读取、写后验证和旧值保护写入。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] M1-07 实现唯一 `u32` 搜索与邻值过滤。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] M1-17 实现隔离的最小测试替身，覆盖三组示例所需的故障场景。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-09 完成第 11.2 节中属于 M1 的主机测试。正式高级接口通过隔离 Fake 覆盖拒绝和故障路径；真实进程结果另由 M1-12 验收。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] M1-10 完成 NDK 严格编译且零警告。覆盖当前 SDK、示例与正式后端；本轮已重跑。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-11 完成 Clang 插件实际编译并校验 SO。MI 8 上 GGTool Clang 0.5.0 已完成正式后端模块复测，并通过现有运行器执行。 [最新设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] M1-12 完成基址、搜索、UI 三组真机等价验证。正式后端及插件产物均在 MI 8 自测进程内通过独立通道复核。 [设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] M1-13 验证旧示例和旧运行器兼容。旧 hello、五个高级示例及正式 process_module 均经现有 `libggtool_runtime.so` 执行。 [设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] M1-14 发布高级 API 速查和排错文档。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-15 支持按需安装高级头、安装容量检查和用户已有头文件保护。 [验证记录](../samples/cpp-authoring/README.md)
- [x] M1-16 实现第 10.1 节构建状态判断，完成旧摘要和仅修改头文件的回归。 [验证记录](../samples/cpp-authoring/README.md)

完成标准为作者能在已有编辑器中独立写出三个短示例。手写旧入口和高级入口均可使用，保留原有保护行为。

### M1.1：固定指针链扩展

- [x] M1-08 完成第 4.8 节规定的最小操作、主机测试和严格编译。此任务沿用原编号，归入 M1.1 验收。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)

此项可与 M2a 并行，仅在开放 M2b 的指针链配方前要求完成，不阻塞 G1 或 G2a。

### M2：生成一次，分两步交付

#### M2a：先完成一个配方

- [x] M2-01 定义首个配方的字段、类型和校验接口。
- [x] M2-02 实现确定性源码生成器与 golden tests。
- [x] M2-03 按第 6.3 节完成基址+偏移配方的固定值、单次执行流程。
- [x] M2-08 接入简易、脚本、专业三种入口，提供首个配方表单、字段错误和安全选项说明。
- [x] M2-09 预览完整源码与文件变化，突出可手改的参数。
- [x] M2-10 实现生成新模块和覆盖确认。
- [x] M2-11 实现取消、返回、草稿保护与保存失败恢复。
- [x] M2-12 验证首个配方的严格编译、插件编译、靶场验收、导出与分享。 [工程验收记录](../samples/cpp-authoring/README.md#m2a)
M2-15 首次使用者任务实测已按用户 2026-12-24 指示移出本期范围；历史任务卡 [novice-check.md](../samples/cpp-authoring/ui/novice-check.md) 不计入验收。

#### M2b：扩展到五类配方

- [x] M2-04 导出符号单次读取、固定值修改、控件值来源、事件和周期已接入。既有导出符号真机读回记录见验证文档；本轮新增组合方式通过生成测试和严格编译，未增加设备操作。
- [x] M2-05 Dword 搜索支持任意有界正负 Dword 相对位置、候选截断、初筛/过滤计数和固定或控件新值。周期选项被限制，避免首轮写入后继续寻找已改变的旧值。
- [x] M2-06 在 M1.1 验收后实现固定指针链配方。
- [x] M2-07 实现 UI 控制骨架及组合方式，按实际控件 ID 和事件名生成并要求初始关闭的安全开关。覆盖动态输入范围、安全开关初开拒绝和恢复历史值提示。
- [x] M2-16 五类配方均支持适用的控件值来源和触发方式，在预览摘要中显示生效配置。支持周期的配方可选 500/1000/2000 ms；值搜索明确限制为单次或控件事件。
- [x] M2-13 五类配方完成确定性测试、C++17/NDK 严格编译以及源码导出、分享和快照复制验证。
- [x] M2-14 基址偏移、值搜索、导出符号和固定指针链四类配方均完成自有靶场写入与独立读回。[验证记录](../samples/cpp-authoring/README.md#导出符号与固定指针链)

两步均沿用模式 A。保留原 M2 任务编号，按交付顺序排列。取消或生成失败不得破坏项目。

### M3：UI 绑定与编辑器增强

优先交付可选绑定和错误跳转，再完善补全与一致性提示。

- [x] M3-01 定义 `ggui_bindings.h` 的标识符和冲突规则。
- [x] M3-02 实现主动生成、差异确认和原子保存。
- [x] M3-03 实现绑定头进入编译包、复制、分享和导出。
- [x] M3-04 编写控件删除、重命名和冲突测试。
- [x] M3-07 扩展多条诊断及文件、行、列跳转，优先定位到用户调用位置。
- [x] M3-05 定义并校验 `api_manifest.json`。
- [x] M3-06 实现 SDK API 和控件 ID 的轻量补全。
- [x] M3-08 增加控件与源码一致性提示。
- [x] M3-09 保证无绑定文件、旧 SDK 和解析失败时安全降级。
- [x] M3-10 完成编辑器与真实编译联合验收。[MI 8 记录](../samples/cpp-studio-verification/m3-bindings/README.md)

### M4：独立评估的可选功能

#### M4A：可选模拟页面

- [x] M4A-01 复用 M1 已隔离的测试替身，验证模拟页面与正式编译、导出路径隔离。`libggtool_sim.so` 只链接 `golden/` 和 `review::Library` 测试替身；模拟类不引用项目/构建/注入/导出代码，`CppSimulationTest.simulationScreenIsIsolatedFromProjectBuildInjectionAndExport` 与 APK 内容检查覆盖隔离，原 276 项 JVM 与主机测试保持通过。 [验证记录](../samples/cpp-studio-verification/m4a-simulation/README.md)
- [x] M4A-02 实现 UI 报文构造与运行逻辑预览。工具页新增“模拟测试”卡片，独立页面可选三种示例，构造按钮事件/tick/`overlay-on`/损坏 JSON、编辑 id/event、选择 `arm` 开/关/缺失/无效、编辑 speed、切换是否发送字段，并实时显示报文与结果。 [截图](../samples/cpp-studio-verification/m4a-simulation/screenshots/01-top.png)
- [x] M4A-03 让用户选择 M1 已覆盖的故障场景。提供读取失败、写入被拒、恢复失败、写后读回失败、读回不一致、旧值不符、邻值读取失败、扫描失败、无候选、多候选和候选截断；各示例只列出自身适用的故障。 [验证记录](../samples/cpp-studio-verification/m4a-simulation/README.md)
- [x] M4A-04 防止模拟结果被展示成真实执行结果。页面横幅、结果徽标、说明文字都明确写“模拟测试 / 非真机”；结果显示 `rc`、输出文本、错误阶段、调用计数和模拟数组变化，不出现“已编译/已注入/真机成功”等表述。 [成功结果截图](../samples/cpp-studio-verification/m4a-simulation/screenshots/02-success.png)、[失败结果截图](../samples/cpp-studio-verification/m4a-simulation/screenshots/04-restore-failure.png)
- [x] M4A-05 复用主机测试报文和结果断言。新增 `samples/cpp-authoring/tests/simulation.cpp`，用 M1 refusal 的原始报文和断言逐项核对 46 个模拟用例（调用/读取/写入/校验次数、输出、阶段、数组变化），并已在完整 `check.ps1` 中通过。 [验证记录](../samples/cpp-studio-verification/m4a-simulation/README.md)

#### M4B：持久化配方（2026-12-24 已立项）

按第 7.2 节收集重复填表和手工修改困难的证据，再决定是否立项。以下任务不进入当前发布计划。

- [x] M4B-01 评审 schema 2 与旧版本向前兼容策略。2026-12-24 决策记录重新立项；只有显式保存配方关联才写 schema 2，普通 schema 1 项目不迁移，脱离仍保留 schema 2，备份和只读旧版本策略明确。[记录](../samples/cpp-studio-verification/m4b-recipes/README.md)
- [x] M4B-02 实现自动迁移、备份和失败恢复。首次保存配方自动升级，先保留原 schema 1 备份，再原子替换配置；失败恢复旧源码/关联；JVM 覆盖升级、回滚与重试。[测试](../app/src/test/java/mituran/gglua/tool/cppstudio/CppAuthoringTest.java)
- [x] M4B-03 保存配方版本、参数与生成源码摘要。`CppAuthoring` 保存 recipe、recipeVersion、有界完整参数及 generatedSha256；MI 8 保存读盘与 JVM 重建均核对。[设备记录](../samples/cpp-studio-verification/m4b-recipes/README.md)
- [x] M4B-04 实现参数视图、外部修改检测和重新生成确认。MI 8 跨强停/重启两次打开已保存配方并恢复参数，修改 `0x12345678 → 0x12345679 → 0x1234567A`；源码手改后表单与预览警告，按钮要求确认，放弃保留手改。[截图](../samples/cpp-studio-verification/m4b-recipes/screenshots/m4b-04-manual-edit-form.png)
- [x] M4B-05 实现脱离配方。工作台“配方选项 → 脱离配方 → 确认”后保留当前源码、头文件和 `.so` 字节，schema 仍为 2，不再可重新生成；JVM 与 MI 8 均验证。
- [x] M4B-06 完成复制、分享、备份、导出和删除测试。JVM 对复制、SHARE/BACKUP ZIP、源码/库导出、模块删除、回收恢复与导入源清理逐项断言；设备快照含 schema 2 配置、原备份、源码和 `.so`。
- [x] M4B-07 验证旧版本打开新 schema 时不会静默丢数据。升级前 schema 1-only 读取守卫契约测试拒绝 schema 2，未知更高 schema 由新读取器提示升级，两者保持原配置字节与参数；这是契约单测，未重装旧 APK 做跨版本点击。[记录](../samples/cpp-studio-verification/m4b-recipes/README.md)

完成标准：M4A 与 M4B 可独立发布，任何一个延期都不阻塞 M1～M3。

---

## 14. 发布门槛

### G1：SDK 可发布

- [x] M0、M1 完成。移至 M1.1 的 M1-08 单独验收。 [设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] 三个手写示例无需绑定头即可严格编译，零警告。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 坏输入未调用业务函数，安全开关的首次配置、历史恢复、缺失和异常值均有测试记录。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 主机测试替身可独立运行，正式模块不含测试替身。 [验证记录](../samples/cpp-authoring/README.md#正式内存接口与隔离-fake)
- [x] 只改头文件能提示重编，旧项目打开不额外安装高级头，旧摘要与导入 SO 兼容。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 高级 API 与旧 API 混用测试通过。 [验证记录](../samples/cpp-authoring/README.md)
- [x] 三组真机结果经独立通道复核。 [设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] 没有修改底层 ABI 和编译协议。 [设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] 没有已知会静默选择错误地址或跳过写后验证的问题。主机拒绝路径及真机独立读回均通过。 [设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)

### G2a：首个配方工程项（真人实测门槛已移出范围）

- [x] G1、M2a 完成，三种入口创建的源码模块共用编辑、编译与导出流程。M2a 完成记录、M2b/M4B 后续回归和当前导出测试证明三种入口保存为普通源模块并走同一编辑器/编译器/导出器。
- [x] 首个配方的生成结果稳定，通过严格编译和插件编译，靶场结果可复核。
- [x] 生成、取消、覆盖、保存失败均有测试。生成后不自动执行。
新手独立完成记录已按用户 2026-12-24 指示移出本期范围，不作为验收条件；首个配方工程项以上述自动化、严格编译、插件编译和真机证据为准。
- [x] 项目沿用 schema 1，源码导出和分享无新增私有依赖。

### G2b：五类配方可发布

- [x] G1/M2a 工程项、M1.1 和 M2b 已完成；五类配方均通过确定性测试和严格编译，基址偏移、值搜索、UI 控件/事件/周期及导出符号/指针链有真机验收证据。首次使用者实测已移出范围，不再作为 G2b 门槛。[M2b 记录](../samples/cpp-authoring/README.md#m2b-完成记录) · [真机调度/搜索](../samples/cpp-studio-verification/scheduler-queues/README.md)
- [x] 五类配方均不自动执行，参数错误能定位到字段，取消和失败不破坏项目。M2a/M2b验证预览/保存只写源码不编译注入；ValidationException 字段定位、取消不改配置/无 ggtool.h、失败回滚均由测试和真机记录覆盖。
- [x] 未生成绑定头的 UI 配方能处理自定义事件名。初始开启的安全开关会触发字段提示，预览说明历史值恢复。事件/周期控件 golden 与真机 customRun、安全开关初开拒绝与恢复历史值提示见 M2b/M4B 记录。

### G3：完整体验可发布

- [x] M3 全部完成。M3-01～M3-10 均有完成记录，见[编辑器与真实编译联合验收](../samples/cpp-studio-verification/m3-bindings/README.md)。
- [x] 控件绑定不会因中文、重名或非法标识符生成错误常量。未选择绑定的项目仍能正常编译。`CppBindingsTest` 覆盖中文、关键字、空 ID、前导数字、清洗后重名；绑定示例与未使用绑定的 G3 生成模块均经 Clang 实际编译。 [M3 记录](../samples/cpp-studio-verification/m3-bindings/README.md) · [G3 记录](../samples/cpp-studio-verification/g3-full-chain/README.md)
- [x] 编译错误能跳到对应文件、行和列，无法解析时可查看原始日志。MI 8 真实编译返回 3 条错误，选择 `4:20` 后编辑器定位到行 4 列 20；路径拒绝、SDK 调用注记映射和原始日志由 `CppDiagnosticTest` 覆盖。 [M3 记录](../samples/cpp-studio-verification/m3-bindings/README.md)
- [x] 编辑器功能失败不会破坏纯文本编辑和保存。补全、绑定解析和一致性检查只作编辑辅助；SDK 缺失、API 版本不匹配或清单损坏时只停用该辅助，不影响文本编辑与保存，见 M3-09 和 `CppApiManifestTest`。 [M3 记录](../samples/cpp-studio-verification/m3-bindings/README.md)
- [x] 离线教程、API 清单与 SDK 版本一致。`python tools/sync_cpp_tutorial.py --check` 通过，`CppApiManifestTest` 校验内置清单与 `ggtool.h` 的 API 版本，并拒绝损坏清单。 [G3 记录](../samples/cpp-studio-verification/g3-full-chain/README.md)
- [x] 安装、打开旧项目、生成、编译、注入、导出全链路通过。MI 8 上用最新调试包在独立测试项目 `chainqa` 生成基址+偏移源码、经 GGTool Clang 编译、设备内注入原始自有靶场并安装，开启悬浮窗后 `updated 888 -> 195948557 rc=0`，靶场独立 `DUMP` 读回 T3=195948557（0x0BADF00D）且其余值和 shadow 未变；源码与 SO 两个导出 ZIP 均回拉核对。App 内“安装”按钮进入 MIUI 帐号验证分支未继续，最终以 `adb install` 安装同一个生成包；该限制和逐步证据见[全链路验收记录](../samples/cpp-studio-verification/g3-full-chain/README.md)。

### G4：可选增强发布

- [x] M4A 或 M4B 对应任务全部完成。M4A-01～M4A-05 全部完成；M4B-01～M4B-07 已按用户指令重新立项并完成存储、界面、设备流程与测试，详见 [M4B 记录](../samples/cpp-studio-verification/m4b-recipes/README.md)。
- [x] 可独立关闭或延后，不影响核心模块。M4A 是独立页面、独立 JNI 库和独立主机测试组，不参与编译包、注入或导出；不启用该页时核心项目/编译/注入流程不变。
- [x] 数据迁移或模拟执行均有明确用户提示和恢复路径。模拟执行不持久化参数或结果，每次运行都从全新测试替身开始；页面明确标注非真机，恢复失败/读回失败的结果文本和数组变化提示“值可能已变”，不承诺回滚。

---

## 15. 风险与应对

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| 高级 API 过度抽象 | 错误难调试，作者反而更难理解 | 保持普通 C++ 控制流，只保留两个宏，提供底层退路 |
| 宏展开诊断复杂 | 手机端排错困难 | 先写契约测试，保证用户调用位置可见，提供无宏写法 |
| 配方与源码双向同步 | 容易覆盖手工修改 | 首期只生成一次；持久化后使用摘要和覆盖确认 |
| UI 控件与代码继续漂移 | 事件不触发或参数误读 | 主动生成绑定、稳定 ID、轻量一致性检查 |
| 为了简洁削弱安全检查 | 错写内存且难以恢复 | 安全步骤进入公共实现，默认开启，真机验证拒绝路径 |
| 项目内 SDK 被用户修改 | 新配方编译失败或行为不一致 | 不静默覆盖，检查最低版本，提供备份式更新 |
| 地址跨调用失效 | 使用旧地址产生错误操作 | 默认不跨调用缓存，重启和模块变化语义保持明确 |
| 误把读回失败当回滚 | 用户错误判断目标状态 | 错误文本和教程明确“修改可能已经发生” |
| 误以为每次启动都关闭安全开关 | 历史值与作者预期不一致 | 校验初始值，在预览中说明恢复规则，分别测试首次与再次打开 |
| 入口把损坏报文当作空闲 | 作者看到成功却无法排错 | 先校验输入，断言业务函数调用次数为零 |
| 头文件变化未被识别 | 使用者误以为旧产物已更新 | 以送编文件计算摘要，旧记录提示头文件未校验 |
| 启用高级头突破编译包限制 | 原本可编译的项目超限 | 旧项目按需安装，写入前按实际打包范围预检 |
| 一次引入 Clangd/多源码 | 范围膨胀并阻塞核心目标 | 后置独立立项，不纳入 M1～M3 |
| 生成器输出不确定 | 无意义差异、难以审查 | golden tests、稳定排序、不写随机值和时间戳 |

风险关闭检查：

- [x] 每个高风险项都有对应测试或明确产品提示。高风险项逐项有测试/提示：写前校验、写后读回、失败保留 `value may have changed`、权限恢复失败、搜索多命中/截断不写、arm/OFF 拒绝、SDK 更新备份、作者手改防止静默覆盖；对应 `refusal.cpp`、内存/配方测试与真机记录。
- [x] 每次 API 评审重新检查是否引入隐藏动作和隐式状态。SDK 头为纯声明/显式调用：`GG_MODULE` 不创建线程/周期，`Context` 只读当前输入、无全局业务状态；周期/内存写入仅由配方或调用方显式执行。评审记录见本文决策记录 D-01～D-16 与最小契约。
- [x] 每次配方评审同时检查成功、拒绝、失败和恢复路径。五类配方既有 golden/成功真机，也有参数、定位、旧值、读写/校验失败和临时权限恢复失败测试；搜索拒绝三路径真机及写失败文本单测见 [验证总览](../samples/cpp-studio-verification/README.md)。

---

## 16. 首个开发批次（M0 → M1）

本批次按以下顺序验证方向。

1. 用基址+偏移、搜索改善、UI 触发三个手写示例评审最小 API，UI 示例使用实际控件 ID 和事件名。
2. 写出输入、开关、构建状态的测试用例，定义测试替身所需的最小接口。
3. 实现 `ggtool.h` 和主机测试替身，完成主机测试与 NDK 严格编译。
4. 工作台支持高级头按需安装、容量预检和头文件变更提示，补齐项目兼容测试。
5. 使用 Clang 插件实际编译，完成自有靶场真机等价验证。
6. 发布高级 API 简短教程，说明常见输入错误、开关恢复行为和重编提示。

首个批次明确不做：

- 配方表单、三入口页面和绑定生成器；
- 持久化配方；
- schema 2；
- 完整 Clangd；
- 模拟执行页面；
- 多 `.cpp`；
- 运行器和注入器改动。

首批完成判断：

- [x] 作者不借助配方 UI，也能用高级 API 写出目标短代码。三个评审手写示例与高级 `ggtool::script` 模板均为普通 C++；`g1` 全链路与真机编译记录见 [cpp-authoring](../samples/cpp-authoring/README.md)。
- [x] 新旧模块可在同一项目运行。API 30 真机同一测试包中旧式手写 `m_1000_legacy` 与两个高级 SDK 模块由同一运行器同进程串行执行并返回各自结果。[调度记录](../samples/cpp-studio-verification/scheduler-queues/README.md)
- [x] 拒绝路径有对应证据，主机故障测试和真机结果分别记录。主机 `refusal.cpp` 与隔离 Fake 覆盖参数/旧值/读写/验证失败；真机记录包括消息矩阵、真实悬浮窗 arm/OFF 拒绝、搜索零/多/截断 rc21/22/23 与 JNI 未改写。
- [x] 所有示例保留适用的安全检查，示例行数仅用于比较编写成本。生成配方检查 arm/旧值/写后读回/搜索唯一性；手写 golden 与模板只操作自有 fixture，教程明确 OFF/异常不回滚等边界。
G1 通过后已启动 M2a，完成首个配方及后续五类的自动化、严格编译和真机工程验证；原新手任务已按用户指示移出范围（历史顺序记录，不勾选）。

---

## 17. 后续开发记录模板

每次开始一个任务时复制以下模板到对应任务下方或关联验收文档：

```text
任务编号：
实现提交：
设计偏差：
新增/修改文件：
自动化测试：
严格编译：
真机验证：
兼容性验证：
自动化验收记录：
阻碍与复测结果：
文档更新：
遗留问题：
验收人及结论：
```

### 当前状态

- [x] M0 最小契约和三个本地评审示例已完成。[验证记录](../samples/cpp-authoring/README.md)
- [x] M1 已完成。正式内存接口、隔离 Fake、主机/NDK、插件编译、三组真机写入和现有运行器兼容均通过；G1 已满足。 [最新设备记录](../samples/cpp-authoring/README.md#mi-8-正式后端与旧运行器闭环最新)
- [x] M1.1 最小操作、隔离 Fake 主机测试和 NDK 严格编译已完成。M2b 已复测并验证两层指针链。[验证记录](../samples/cpp-authoring/README.md#导出符号与固定指针链)
- [x] M2a 工程项均已完成；首次使用者实测已按用户 2026-12-24 指示移出范围。自动化与真机结果见 [MI 8 验收记录](../samples/cpp-authoring/README.md#m2a)。
- [x] M2b 已完成 M2-04、M2-05、M2-06、M2-07、M2-13、M2-14 和 M2-16。2026-12-23 补做了 UI 原生示例与事件/周期控件配方的消息级真机回归：15 条原生 UI 断言、10 + 5 条控件配方断言、20 个模块经插件编译和 ELF 校验通过；JVM 新增两份 goldens 的逐字回归测试。随后以真实悬浮窗点击和两次冷启动验证安全开关存开/存关恢复、恢复为开不触发按钮、OFF 停止后续调度，并得到插件编译生产 UI 示例从悬浮窗到 JNI 读回的 `applied 80 rc=0`。首次使用者实测已按用户 2026-12-24 指示移出范围。[M2b UI 真机记录](../samples/cpp-studio-verification/m2b-ui-device/README.md) · [真实悬浮窗记录](../samples/cpp-studio-verification/overlay-history/README.md)
- [x] M3 编辑器增强阶段已完成，包括绑定生成、轻量补全、一致性提示、多诊断定位和 MI 8 插件编译/导出联合验收。[验证记录](../samples/cpp-studio-verification/m3-bindings/README.md)
- [x] G3 全链路验收已完成：最新调试包在 MI 8 的 `chainqa` 项目生成基址+偏移源码，经插件编译、设备内注入自有靶场并安装；开启注入后 `updated 888 -> 195948557 rc=0`，靶场独立 `DUMP` 确认仅 T3 变为 `0x0BADF00D`，源码与 SO 导出 ZIP 均回拉核对。安装使用 `adb install`，App 内“安装”按钮停于 MIUI 帐号验证提示，详见[全链路验收记录](../samples/cpp-studio-verification/g3-full-chain/README.md)。
- [x] M4A 可选模拟页面已完成：独立页面支持三种评审示例的 UI 报文、tick、快照和故障选择，结果明确标“模拟测试 / 非真机”；主机、JVM 与 MI 8 设备 JNI 用例通过，且不进入编译或导出路径。[验证记录](../samples/cpp-studio-verification/m4a-simulation/README.md)
- [x] M4B 已按用户 2026-12-24 的“全部内容并完全验收”要求重新立项并完成：schema 2 显式保存、备份与失败回滚、参数恢复、源码手改警告、脱离、导出/分享/删除/回收测试及 MI 8 两进程流程。原需求证据不足仍是产品风险，故默认仍为模式 A；真机流程只走基址偏移类型，其余类型共用代码路径的逐类设备专项保留为后续加强项。[M4B 记录](../samples/cpp-studio-verification/m4b-recipes/README.md)

> 勾选项只覆盖各自的验证范围。M3 真机验证仅生成并编译测试源码、查看诊断与导出 ZIP，没有执行测试模块或写入目标内存。G3 全链路验收另见[全链路验收记录](../samples/cpp-studio-verification/g3-full-chain/README.md)：只覆盖一个生成的基址+偏移固定值单次模块，安装使用 `adb install`；App 内“安装”按钮只走到 MIUI 的小米帐号验证提示，未输入凭据继续。M4A 只覆盖内置评审示例和测试替身，不代表用户源码或真机行为；模拟库仅随 `arm64-v8a` 打包，其他 ABI 缺少该库时页面会提示不可用，不影响编辑、编译和导出。设备端 JNI 用例自动核对原生结果，模拟页控件路径由 MI 8 操作截图核对。M2b UI 消息级回归经插件编译、原运行器执行并由靶场 JNI 独立读回；后续真实悬浮窗记录补齐安全开关恢复、OFF、点击写入；再后在 M2012K10C API 30 上补齐多模块串行、500/1000/2000 ms、执行中 OFF、重注入和搜索拒绝。M4B 真机覆盖基址偏移类型，旧版兼容为契约单测。2026-12-24 用户明确去除真人实测部分，原 G2a/G2b 真人门槛已移出本期验收范围，不再作为未通过或阻塞项。
