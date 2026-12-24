# 内置 C++ 教程：入口、章节与真机阅读记录

> 历史交付记录：下面的构建身份（40,538,989 bytes，SHA-256 `2ce07a42…98f81`）是教程功能验收时的
> 构建。之后修复了重装后存储授权丢失导致的项目列表问题；当前交付包和真机验证见
> [`project-permission-fix/README.md`](../project-permission-fix/README.md)。本目录的原始日志保持当时状态。

本轮把 [`docs/cpp-scripting-tutorial.md`](../../docs/cpp-scripting-tutorial.md) 做成了 GGtool 的离线内置教程。
在 App 的「社区 → 教程」中新增 **C++ 模块编写教程**；「全部教程」的「开发文档」分组也同步新增入口，显示 **8 章**。

## 写入内置教程的内容

| 位置 | 文件 | 改动 |
| --- | --- | --- |
| 社区教程列表 | `app/src/main/java/mituran/gglua/tool/communityFragment/CommunityFragment.java` | 教程网格第二项新增 `C++ 模块编写教程`，使用 `bp_filecode` 图标；点击启动 `CppTutorialActivity` |
| 全部教程弹窗 | `app/src/main/java/mituran/gglua/tool/communityFragment/TutorialDirectory.java`、`app/src/main/res/layout/bp_tutorials.xml` | 「开发文档」新增可点击行，8 章；搜索分组同步为前三项开发文档、其余专题 |
| 教程页面 | `app/src/main/java/mituran/gglua/tool/tutorial/CppTutorialActivity.java`、`AndroidManifest.xml` | 新 Activity；Markwon + `TablePlugin.create(this)` 渲染标题、列表、代码块和表格 |
| 章节加载 | `app/src/main/java/mituran/gglua/tool/tutorial/CppTutorialManual.java` | 从资产读取；按围栏代码块外的二级标题切成 8 章，去掉标题序号和行内代码标记；忽略代码块里的伪标题 |
| 阅读器复用 | `app/src/main/java/mituran/gglua/tool/tutorial/TutorialReader.java` | 新增 `allowPractice` 重载；C++ 教程不显示「运行器」，不会插入 Lua 练习；旧调用保持原行为 |
| 离线正文 | `app/src/main/assets/GGtutorial/cpp/manual.md` | 45,382 bytes，8 章：开始之前 + 6 个正文章节 + 相关文件 |
| 同步脚本 | [`tools/sync_cpp_tutorial.py`](../../tools/sync_cpp_tutorial.py) | 从仓库教程生成 App 正文；把仓库相对链接改为纯文本，保留正文、表格和代码，文末改为相对仓库的源码路径清单 |
| 单测 | `app/src/test/java/mituran/gglua/tool/tutorial/CppTutorialManualTest.java` | 2 项：围栏内 `##` 不切章、代码围栏/行结束/标题清理/长围栏关闭 |

同步命令：

```powershell
python C:\ggtool\tools\sync_cpp_tutorial.py
```

源文档：`46136 bytes`，SHA-256 `532c040bde8a31a4e120d65fa2791603753ad2c2a717ae73e952bac60d4ac48a`。  
内置资产：`45382 bytes`，SHA-256 `06048b1db1e420fe558d11dc21c42df60e847b8217f8667c08795eaa968119d5`；重复生成前后哈希一致，资产内剩余仓库相对 Markdown 链接为 0。

## 页面与截图

设备验收使用 M2012K10C（ares）、Android 11 / API 30、1080×2400 @ 440dpi。截图是设备当前画面的原始截图（未裁剪/重绘）；界面为 MIUI 系统字体。

| 截图 | 已验证内容 |
| --- | --- |
| [01 社区教程入口](screenshots/01-community-card.png) | 社区离线时本地教程仍显示；教程网格中新增 `C++ 模块编写教程`，和原四个入口排成两列 |
| [02 章节目录](screenshots/02-chapter-index.png) | 标题 `C++ 模块编写教程`、`8 章`；8 个章节均可点击 |
| [03 内存章节](screenshots/03-memory-chapter.png) | 第 4 章 `使用 ggmemory.h`；Markdown 标题、列表、行内代码与代码块正常显示 |
| [04 表格](screenshots/04-memory-table.png) | `Module` 字段表渲染为真实表格（表头/边框/行/单元格换行），不是原始竖线文本 |
| [05 完整实战](screenshots/05-full-example.png) | 第 6 章正文；长标题在工具栏自动省略，正文和索引保留完整标题 |
| [06 章内搜索](screenshots/06-in-chapter-search.png) | 在本章搜索 `applyValue`：计数 `1/2`，自动滚到源码并高亮；搜索前后代码块完整 |
| [07 目录搜索](screenshots/07-directory-search.png) | 在章节目录搜索 `ggmemory`：`8 章` → `6 章`，命中章节保留（含正文/代码中的匹配） |
| [08 全部教程](screenshots/08-all-tutorials.png) | 「开发文档」新增 `C++ 模块编写教程 · 8 章`；点击该行可打开同一套目录 |
| [09 GG 旧教程回归](screenshots/09-gg-tutorial-runner-regression.png) | 旧 `GG 使用教程` 仍保留「运行器」；C++ 教程的 UI 树中没有「运行器」 |
| [10 最终正式包·社区入口](screenshots/10-final-installed-community.png) | 手机上的 `mituran.gglua.tool` 已换成最终 APK（不是 clone）；社区已显示 C++ 教程卡片 |
| [11 最终正式包·章节目录](screenshots/11-final-installed-index.png) | 最终安装包中打开 `CppTutorialActivity`：8 章目录、`8 章` 标题；设备停在目录页即可查看 |
| [12 最终正式包·内存章节](screenshots/12-final-installed-memory.png) | 最终安装包中第 4 章 `使用 ggmemory.h` 正文正常加载；UI 树包名是 `mituran.gglua.tool`，且不含「运行器」 |

章节索引（8 章）：

1. 开始之前
2. 先看懂一次调用
3. 入口、输入与输出
4. 使用 ggmemory.h
5. 对接悬浮窗控件
6. 组合实战：控件触发一次受保护的内存写入
7. 调试、边界与检查表
8. 相关文件

## 自动验证

- 完整命令：

  ```powershell
  $env:ANDROID_HOME='C:\Users\21851\AppData\Local\Android\Sdk'
  $env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
  C:\ggtool\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain --no-daemon --offline
  ```

- **32 suites / 211 tests / 0 failures / 0 errors / 0 skipped**（上一轮 31 suites / 209 tests，新增 `CppTutorialManualTest` 2 项），汇总见 [`logs/unit-tests.txt`](logs/unit-tests.txt)。
- 最终 App 含 `assets/GGtutorial/cpp/manual.md`（解压 45,382 bytes）和 `CppTutorialActivity` manifest 项；`apksigner verify` v2 通过；包名仍为 `mituran.gglua.tool`，APK 内无 `tutorialtest` 残留。
- 正文生成与单测细节见 [`logs/tutorial-asset.txt`](logs/tutorial-asset.txt)；原始 UI 树保存在 [`evidence/ui/`](evidence/ui/)。

## 真机验证方式与最终安装

设备上原先安装的 `mituran.gglua.tool` 使用另一把调试证书（签名证书 SHA-256 `1d45e9e4…744e2`）；新构建为 `3b586ee5…14bc4`，所以不能用 `adb install -r` 直接覆盖。先用**同一份源码、清单和内置正文**只临时改 `applicationId` 生成 `mituran.gglua.tool.tutorialtest` 走查 UI；之后为了让手机上的正式包号真正变成新版，做了下面的事：

1. 备份原 App 的私有偏好（`shared_prefs/AppPreferences.xml`，173 bytes；原数据只有这个文件，外部 `Android/data/mituran.gglua.tool/files` 为空）。`/sdcard/GGtool` 共享目录不属于卸载范围，没有动。
2. `adb uninstall mituran.gglua.tool` → `adb install dist/cpp-studio/ggtool-cpp-studio-debug.apk` 均成功。设备回读 APK 的 SHA-256 与交付包一致（`2ce07a42…98f81`）。
3. 用 `run-as` 恢复 `AppPreferences.xml`；启动的就是最终 `mituran.gglua.tool`，确认 **社区 → C++ 模块编写教程 → 8 章目录 → 使用 ggmemory.h** 均正常，见截图 10–12 和 `evidence/ui/final-installed-*.xml`。
4. 卸载/重装会保留原偏好，但系统权限授予不会跟随：重装后首次启动出现存储权限提示，取消后仍可进入内置教程（教程阅读无需存储权限）；其他功能的文件/存储权限需要按需重新授予。临时 clone 已卸载。

真机逐项观测、UIAutomator 树和截图对应关系见 [`logs/device-ui.txt`](logs/device-ui.txt)。设备离线时社区显示「社区暂时离线」，但本地教程卡片仍能打开；整个走查没有 C++ 教程相关 FATAL 或加载失败日志。现在留在手机上的包就是最终 `mituran.gglua.tool`，并停在 C++ 教程目录页。

本轮的改变仅在 App 的教程入口、页面、正文资产和读取器可选参数；没有修改 `ggmemory.h`、`ggui.h`、模板、注入 bridge、native 运行器或编译插件。内置正文与源码文档保持同步；在 App 内没有「运行器」动作，需要实际编译/注入 C++ 时仍按教程回到 C++ 工作台操作。

## 最终 App 身份

| 项 | 值 |
| --- | --- |
| 产物 | `app/build/outputs/apk/debug/app-debug.apk`（同步至 [`dist/cpp-studio/ggtool-cpp-studio-debug.apk`](../../dist/cpp-studio/ggtool-cpp-studio-debug.apk)） |
| 大小 | 40,538,989 bytes |
| SHA-256 | `2ce07a4228c28fc06b252f7ae593a69117d386ead482384e99c9b64dd3898f81` |
| 包名 / 签名 | `mituran.gglua.tool` / Android Debug v2 |
| 手机状态 | 已安装同一份 APK（从设备回读哈希一致）；偏好已恢复；停在 C++ 教程目录 |
