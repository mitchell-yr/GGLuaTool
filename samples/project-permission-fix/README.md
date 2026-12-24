# 项目列表为空但创建提示同名：根因、修复与真机复验

## 结论

不是项目丢了，也不是创建逻辑把名字判断错了。手机上的 `/sdcard/GGtool/project/` 一直有 **10 个原有项目**，其中 `1` 就是此前已存在的 C++ 项目；问题是 **重装后“所有文件访问权限”没有恢复**，App 不能读取项目的 `project_info.json`，于是把读取失败静默当成空列表。同一时间目录名本身仍可见，创建时只检查 `target.exists()`，所以才出现“列表是空的，却提示同名项目已存在”的矛盾。

上一轮重装后弹出的存储权限提示被点了「取消」，只验证了不依赖存储权限的内置教程，没有继续验证项目列表；这是上次处理不完整的地方。

## 设备与证据

- 设备：`oftw7tjrjfmnbm4x`，M2012K10C（ares），Android 11 / API 30，1080×2400。
- 安装包：`mituran.gglua.tool`，targetSdk 35，最终构建 `6d2ea587c36df53521ad8cc4fb4cdd200607044ad7e3db37bb530c97d470b1f5`。
- 现场 10 个目录：`1`、`cs1`、`kkkkkkkkkkkkkkkk`、`oo`、`pp`、`像素工厂`、`测试`、`测试1`、`测试211`、`版本判断`。`1/project_info.json` 为 `标准cpp项目`，且目录内已有 `code.lua`、`code.cpp`（只读取检查，没有改写）。
- 修复前授权状态见 [`appops-before.txt`](evidence/appops-before.txt)：有效的 `MANAGE_EXTERNAL_STORAGE` 未允许，`READ_EXTERNAL_STORAGE` 也未授予。
- 修复前界面见 [`before-storage-grant.png`](evidence/before-storage-grant.png)：标题“项目”，空态“还没有项目 / 新建项目”。
- 修复前扫描日志见 [`log-before.txt`](evidence/log-before.txt)，关键异常：

  ```text
  W Projects: 无法读取项目 1
  W Projects: java.nio.file.AccessDeniedException:
      /storage/emulated/0/GGtool/project/1/project_info.json
      at mituran.gglua.tool.LuaDocument.read(LuaDocument.java:33)
      at mituran.gglua.tool.ProjectInfo.read(ProjectInfo.java:19)
      at mituran.gglua.tool.ProjectFragment.scanProjects(ProjectFragment.java:427)
  ```

- 根因对照：在**同一份旧构建**上只把系统授权放开，不装新包，重建 Activity 后列表立即显示 `1`、`cs1`、`像素工厂`、`测试` 等项目，见 [`after-grant-before-fix.png`](evidence/after-grant-before-fix.png)。这证明缺的是读取授权，不是数据损坏。
- 根因对应代码：`ProjectFragment.scanProjects` 对每个目录 `catch (Exception)` 后只写 `Log.w`，最终返回空列表；`ProjectStore.create` 在 `target.exists()` 时抛出“同名项目已存在”。缺少授权时前者静默隐藏全部项目，后者仍能命中已有目录。

## 修复内容

1. 新增 `ProjectStorageAccess`，统一判断项目存取授权：Android 11+ 检查 `Environment.isExternalStorageManager()`；旧系统检查读写运行时权限。
2. 项目页在未授权时不再显示“还没有项目”的假空态，也不再进入新建/导入流程，而是显示 **“需要存储权限才能读取项目” + “前往授权”**。按钮直接打开本应用的系统“所有文件访问权限”页；从系统设置返回后 `onStart → initData` 自动刷新出项目，无需重启 App。
3. 顶部新建、导入、批量管理等入口统一检查授权；无权限时先引导授权，不给出误导性的“同名项目已存在”。
4. 启动时取消授权的 Toast 改为明确提示：**“未授权时无法读取或创建项目，可稍后在「项目」页点「前往授权」”**，保留了不授权也能阅读离线教程的权利。
5. 新增 `ProjectStorageAccessTest` 2 项，覆盖 API 30/35 只看“所有文件访问”，API 28/29 需要读写授权；在 Android 11 真机上 `READ_EXTERNAL_STORAGE` 仍为 false 但有效 UID 模式 `MANAGE_EXTERNAL_STORAGE=allow`，实际可读取和创建项目。

主要改动：`app/src/main/java/mituran/gglua/tool/ProjectStorageAccess.java`（新增）、`ProjectFragment.java`、`MainActivity.java`、`app/src/test/java/mituran/gglua/tool/ProjectStorageAccessTest.java`（新增）。

## 真机上实际走的授权恢复流程

最终构建用 `adb install -r` 覆盖原来的同签名正式包，未卸载、未清数据。

| 步骤 | 实际观察 | 证据 |
| --- | --- | --- |
| 取消授权后打开新包 | 启动仍可取消授权；进入「项目」显示“需要存储权限才能读取项目”，只有一个“前往授权”按钮，不再有“新建项目”假入口 | [`after-fix-ungranted-state.png`](evidence/after-fix-ungranted-state.png)、[`.xml`](evidence/after-fix-ungranted-state.xml) |
| 点“前往授权” | 实际启动 `com.android.settings/.Settings$AppManageExternalStorageActivity`，页面为“所有文件访问权限 / 授予所有文件的管理权限”，开关初始关闭 | [`settings-opened-from-project.png`](evidence/settings-opened-from-project.png)、[`.xml`](evidence/settings-opened-from-project.xml) |
| 点系统开关 | 开关变为蓝色开启；`cmd appops get mituran.gglua.tool MANAGE_EXTERNAL_STORAGE` 返回 `Uid mode: MANAGE_EXTERNAL_STORAGE: allow` | [`settings-after-toggle.png`](evidence/settings-after-toggle.png)、[`appops-after-ui-grant.txt`](evidence/appops-after-ui-grant.txt) |
| 按系统返回键 | 自动回到 GGtool 项目页，无需重启，列表已刷新出原有项目 | [`after-settings-return-list.png`](evidence/after-settings-return-list.png)、[`.xml`](evidence/after-settings-return-list.xml) |
| 滚动核对最终列表 | 上半屏可见 `1`(C++)、`cs1`、`kkkkkkkkkkkkkkkk`、`oo`、`pp`、`像素工厂`、`测试`；下半屏接续 `测试1`、`测试211`、`版本判断`，共 10 个，无测试临时项 | [`final-project-list-top.png`](evidence/final-project-list-top.png)、[`final-project-list-bottom.png`](evidence/final-project-list-bottom.png)、[`top.xml`](evidence/final-project-list-top.xml)、[`bottom.xml`](evidence/final-project-list-bottom.xml) |
| 新建回归 | 用未授权时原本报错的入口新建唯一临时名 `permcheck_1149`，界面“刚刚”出现该项；磁盘生成 `project_info.json`、`code.lua`、`.gg-id`，随后只删除这个本轮创建的临时目录并重开确认原 10 项仍在、临时项消失 | [`after-fix-created-project.png`](evidence/after-fix-created-project.png)、[`.xml`](evidence/after-fix-created-project.xml)、[`new-dialog.xml`](evidence/new-dialog.xml)、[`type-dialog.xml`](evidence/type-dialog.xml) |
| 修复后日志 | 冷启动读取项目后 `adb logcat -d -v brief Projects:W *:S` 无任何警告或异常 | [`log-after.txt`](evidence/log-after.txt) |

最终设备上包身份、回读哈希和授权状态见 [`logs/device-identity.txt`](logs/device-identity.txt)。

## 最终构建与自动测试

- 全量 JVM 单测：**33 suites / 213 tests / 0 failures / 0 errors / 0 skipped**；上一轮 32 suites / 211 tests，本轮新增 `ProjectStorageAccessTest` 2 项。见 [`logs/unit-tests.txt`](logs/unit-tests.txt)。
- 正式可安装产物与 `dist/cpp-studio/ggtool-cpp-studio-debug.apk` 为同一文件：**41,323,180 bytes**，SHA-256 `6d2ea587c36df53521ad8cc4fb4cdd200607044ad7e3db37bb530c97d470b1f5`。
- `apksigner verify`：APK Signature Scheme v2 通过；Android Debug 证书 SHA-256 `3b586ee5f13f016b4b39338d86bcb56952ac1ae1f2f4c1df5bfc710c7ec14bc4`，与手机原安装同签名，因此本轮是覆盖更新。
- 从手机 `/data/app/.../base.apk` 回读：`41,323,180 bytes`，SHA-256 `6d2ea587c36df53521ad8cc4fb4cdd200607044ad7e3db37bb530c97d470b1f5`，与交付 APK 逐字节哈希一致。

## 复验命令

```powershell
$env:ANDROID_HOME='C:\Users\21851\AppData\Local\Android\Sdk'
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain --offline
adb install -r C:\ggtool\app\build\outputs\apk\debug\app-debug.apk
```

如果以后卸载重装，系统不会继承“所有文件访问”授权：首次启动请点“前往设置”并打开开关，或在「项目」页点“前往授权”。授权前后都不要删除 `/sdcard/GGtool/project/`；本次没有卸载 App，也没有删除或改写原有 10 个项目。
