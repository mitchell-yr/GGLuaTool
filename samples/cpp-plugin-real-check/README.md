# C++ 插件注入 PoC（第一阶段真机验证）

本目录证明“目标 APK 内置 `.so`，目标启动时调用 C++”这条链路可行。它不是完整产品实现：
手机端 Clang/LLD 插件还在独立的 `C:\ggtool-clang` 工程中推进。最初这里先用电脑 NDK 生成
固定 `.so`；PoC C 已改用插件在 MI 8 上实时编译出的同一规格 `.so` 复跑成功（见下方增补）。

## 已验证链路

```text
Android 启动目标进程
  -> Manifest 中的 BridgeInitProvider.onCreate
  -> classes2.dex 中的 NativeBridge.run("provider-init")
  -> System.loadLibrary("ggplugin")
  -> JNI_OnLoad / RegisterNatives
  -> libggplugin.so 的 native_run -> gg_user_entry
  -> 返回 "native-cpp-ok pid=... input=provider-init rc=0"
```

没有修改原 `classes.dex` 的指令：桥接类在独立 `classes2.dex`，只通过 Manifest 注册一个
非导出的 `ContentProvider` 自动初始化。相比往目标原有 Activity/Application smali 插入调用，
这种方式不依赖 App 的混淆类名和入口，也不会漏掉未经过目标 Activity 的启动路径
（第一版仍只覆盖有该 Provider 的主进程）。

## 真机结果（MI 8，Android 10 / API 29，arm64）

安装注入后的自有靶场 `com.ggtool.vmpfixture`，最终复测目标进程 PID 2402：

```text
17:36:00.654  2402  2402 I GGToolBridge: provider.onCreate pid=2402
17:36:00.655  2402  2402 I GGToolBridge: JNI_OnLoad registered NativeBridge.run
17:36:00.655  2402  2402 I GGToolBridge: System.loadLibrary(ggplugin) returned
17:36:00.655  2402  2402 I GGToolBridge: native_run result=native-cpp-ok pid=2402 input=provider-init rc=0
17:36:00.655  2402  2402 I GGToolBridge: provider.call returned=native-cpp-ok pid=2402 input=provider-init rc=0
17:36:00.760  2402  2402 I VmpFixture: ACTIVITY target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400
```

对应的 `app` 逻辑没有修改，target/shadow 初始值保持原样。JNI 调用发生在 `provider.onCreate`，
在 Activity 创建之前。为了证明目标不依赖工具链，先卸载了插件 APK，再清 logcat、强停并重启
目标进程；上述链路由目标 APK 自己的 `classes2.dex + libggplugin.so` 独立完成。

构建产物：

- `out/vmp-fixture-bridged.apk`：注入后的靶场 APK（签名密钥在 `build/cpp-plugin-test.keystore`）

## 注入内容

- 桥接 Java：`bridge/java/com/ggtool/bridge/NativeBridge.java`、`BridgeInitProvider.java`，编译为 `classes2.dex`
- 固定 JNI 库：`native/ggplugin.cpp`，NDK r27 arm64 编译；静态 libc++，`DT_NEEDED` 只有
  `liblog.so libm.so libdl.so libc.so`；version script 只导出 `JNI_OnLoad`
- 注入 manifest：增加非导出 Provider，authority 为 `com.ggtool.vmpfixture.ggtoolbridge`
- 目标原名、原 `classes.dex`、原 `libvmpfixture.so` 保持；新增 `classes2.dex` 和
  `lib/arm64-v8a/libggplugin.so`

## 构建

需要 Python、`C:\Users\<user>\AppData\Local\apktool\apktool.bat`、JDK 21、Android SDK
Platform 35、Build Tools 35.0.0、NDK，以及 `C:\ggtool\samples\vmp-real-check\out\vmp-fixture.apk`。

```powershell
$env:ANDROID_HOME='C:\Users\21851\AppData\Local\Android\Sdk'
$env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'
\.\tools\BuildBridgePoC.ps1 -SdkRoot $env:ANDROID_HOME -JavaHome $env:JAVA_HOME
```

构建过程：

1. `javac` + `d8` 编译桥接 dex；
2. 未传 `-NativeLibrary` 时由 NDK `clang++` 编译固定 `libggplugin.so`；传入时直接使用外部
   `.so`（PoC C 传的是手机生成的 `C:\ggtool-clang\dist\poc-c\libggplugin-phone.so`）；
3. Apktool 解码、修改 manifest 并重建带 Provider 的 APK；
4. `RepackInjectedApk.py` 从**原始 APK** 重新生成干净 ZIP，替换修改后的 manifest，追加 bridge dex 与 `.so`；
5. `zipalign -P 16`、`apksigner`（v1/v2/v3 可用；本 APK minSdk 29，实测 v3 验证通过）。

## 本次踩到的真实坑

1. **Apktool 重建的 ZIP entry 带 data descriptor（general-purpose flag bit 3 = 1）**：
   MI 8 安装时报 `INSTALL_FAILED_CONTAINER_ERROR`、NativeLibraryHelper `Failed uncompressing
   libvmpfixture.so ... res=-18`。不是签名问题，也不是 `.so` 内容问题——同一未改动的原始
   APK 能安装。改由 `RepackInjectedApk.py` 从原 APK 读取 entry 并重新写成无 data descriptor
   的 ZIP 后，重对齐/重签名即可安装。后续 GGtool 的打包器要保留这一检查，不能直接采用
   Apktool 产出的 ZIP 作为最终 native 注入包。
2. **原始最小靶场的 `apktool.yml` 资源包元数据为空**：`resourcesInfo.packageId=0/packageName=""`
   导致 aapt2 link `all packages being linked must have a name`。本 PoC 在构建脚本里写入
   `127/com.ggtool.vmpfixture` 才能重建；正式产品不能把这个临时补救当作通用处理。
3. **Android 10 安装器对原生 entry 的压缩方式敏感**：最终新 entry 统一使用 DEFLATE、flag 0；
   `zipalign -P 16` 后签名。设备上 `extractNativeLibs=true` 让它解压到目标 nativeLibraryDir。
4. **改 APK 必须换签名**：因为更换了签名，安装前必须卸载原靶场。产品不能对用户其他 App
   假设可以覆盖安装。

原始签名、含 `/data/local/tmp` 安装流程、以及测试用 keystore 不进入产品逻辑；这里只用于
自有靶场的 PoC。最终 `out` 产物与完整日志在本地保留。

## PoC C 增补：注入手机实时编译的 `.so`

独立工程 `C:\ggtool-clang` 的 `poc-c` 分支在插件进程内执行 Termux LLVM 21.1.8，编译/链接
生成 307,480 字节的 `libggplugin.so`，插件进程自加载返回
`native-cpp-ok pid=17885 input=plugin-self-test rc=0`。随后使用本文脚本的
`-NativeLibrary` 和 `-OutputApk` 直接把这份手机产物嵌入靶场：

```powershell
.\tools\BuildBridgePoC.ps1 -SdkRoot $env:ANDROID_HOME -JavaHome $env:JAVA_HOME `
  -NativeLibrary C:\ggtool-clang\dist\poc-c\libggplugin-phone.so `
  -OutputApk C:\ggtool\samples\cpp-plugin-real-check\out\vmp-fixture-bridged-phone-cpp.apk
```

结果（2026-12-22）：

- 最终手机编译 `.so` SHA-256：
  `37380c466f4b4118c30197fdb3f72e3456bc6c7a5e2a7aeecae820f79b0e8253`
- 注入 APK `out/vmp-fixture-bridged-phone-cpp.apk` SHA-256：
  `888b84dd4492efd82f3ed16b479db23387299bb6527688d19e9827e8a1be6fa1`；
  ZIP 内 `lib/arm64-v8a/libggplugin.so` 解出的 SHA-256 与手机产物逐字节一致，flag 0、
  DEFLATE，`zipalign -c -P 16 4` 成功，v3 签名验证通过。
- 安装后的 `/data/app/.../base.apk` 哈希与上列 APK 一致；卸载
  `com.ggtool.clang.plugin`、清除靶场数据并重启后的目标 PID 20385：

```text
18:21:09.938 I/GGToolBridge(20385): provider.onCreate pid=20385
18:21:09.939 I/GGToolBridge(20385): JNI_OnLoad registered NativeBridge.run
18:21:09.939 I/GGToolBridge(20385): System.loadLibrary(ggplugin) returned
18:21:09.939 I/GGToolBridge(20385): native_run result=native-cpp-ok pid=20385 input=provider-init rc=0
18:21:09.939 I/GGToolBridge(20385): provider.call returned=native-cpp-ok pid=20385 input=provider-init rc=0
18:21:10.039 I/VmpFixture(20385): ACTIVITY target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400
```

这证明注入链路不再依赖电脑 NDK 编译的固定二进制。手机产物由 NDK r27 静态 libc++ 目标库
链接，NEEDED 仅 `liblog.so libdl.so libm.so libc.so`；其 RUNPATH 仍残留工具链插件私有
路径，属于 PoC 已知清理项（插件卸载后不影响目标运行）。重跑脚本且不传 `-NativeLibrary`
仍保留原电脑 NDK 固定库证据路径 `out/vmp-fixture-bridged.apk`。

PoC C 完整报告与证据在 `C:\ggtool-clang\dist\poc-c\`；设备上当前安装的是手机编译版靶场，
工具链插件已卸载。

## 相关证据

- `C:\临时\ggtool-bridge-poc-no-plugin-final.log`（卸载插件后的最终独立运行日志）
- `C:\临时\ggtool-bridge-poc.png`
- `C:\临时\ggtool-build-bridge-poc.log`
- 注入后 APK SHA-256：`03F11349033DCBD21AE917D847CE895DBBC0D6BAAC55106A13BD3EC33F92AEA8`
- 稳定 ARM64 libggplugin.so 的版本脚本导出符号：仅 `JNI_OnLoad`（`llvm-nm -D` 已核对）
- PoC A 插件（独立工程）：`C:\ggtool-clang`，结论记录在其 `README.md`
- PoC C 最终插件日志：`C:\临时\ggtool-poc-c-final-logcat.txt`
- PoC C 最终自检报告：`C:\临时\ggtool-poc-c-final-report.txt`
- PoC C 卸载插件后的目标日志：`C:\临时\ggtool-poc-c-final-target-log.txt`
- PoC C 最终报告末尾截图：`C:\临时\ggtool-poc-c-final.png`
- PoC C 手机编译产物自加载成功且插件卸载后目标运行界面：`C:\临时\ggtool-poc-c-target.png`
