# C++ 插件自动注入 + 宿主悬浮开关（PoC）

本目录把“电脑侧固定 .so 注入”升级为**一条命令自动注入手机编译产物**，并在自有
靶场 `com.ggtool.vmpfixture` 内显示一个悬浮窗开关。开启时按需加载并周期执行注入
`.so` 的 JNI 方法；关闭时停止执行。仅用于自有测试 APK，不是通用第三方注入器。

## 一键自动注入

```powershell
$env:ANDROID_HOME='C:\Users\21851\AppData\Local\Android\Sdk'
$env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'
cd C:\ggtool\samples\cpp-plugin-overlay-inject

.\tools\AutoInject.ps1 `
  -TargetApk C:\ggtool\samples\vmp-real-check\out\vmp-fixture.apk `
  -NativeLibrary C:\ggtool-clang\dist\v0.4.0\verification\trusted\multi.so `
  -OutputApk .\out\vmp-fixture-overlay-multi-plugin.apk
```

默认产物是 `out/vmp-fixture-overlay-injected.apk`。源目标 APK 不会被修改。

测试机可让同一条命令继续覆盖安装、授权悬浮窗并启动：

```powershell
.\tools\AutoInject.ps1 `
  -TargetApk C:\ggtool\samples\vmp-real-check\out\vmp-fixture.apk `
  -NativeLibrary C:\ggtool-clang\dist\v0.4.0\verification\trusted\multi.so `
  -OutputApk .\out\vmp-fixture-overlay-multi-plugin.apk `
  -Install -GrantOverlay -Launch -Serial e848a359 -UseSu
```

- `-Install`：`adb push` 后用 `pm install -r`。不指定 `-UseSu` 时直接 `adb install -r`；
  本 MIUI 测试机安装被限制，所以用 `-UseSu`（仅部署用 root，编译/注入内容不依赖 root）。
- `-GrantOverlay`：测试机自动操作 AppOp。小米上普通 package mode 会被改回 ignore，脚本
  还会以 root 设置 UID mode（`appops set --uid ... SYSTEM_ALERT_WINDOW allow`）并校验。
  正式产品不能默默依赖 root，应引导用户在系统设置里给目标应用开“悬浮窗/显示在其他应用上层”。
- `-Launch`：强停并启动 `MainActivity`。包名/Activity 从 `aapt2 dump badging` 自动读取。
- `-Serial`：adb 序列号；默认唯一连接设备。
- `-Keystore/-KeyAlias/-StorePass/-KeyPass` 可换签名。默认使用 `test-signing/cpp-plugin-test.keystore`
  （仅测试、密码 android）；它与当前设备上已装靶场的测试证书一致，所以能 `install -r` 更新。
  对别的目标重签后通常必须卸载重装（会丢数据）；不得用于绕过第三方签名。
- 依赖：JDK 21、Android SDK Platform 35、Build Tools 35.0.0（aapt2/d8/zipalign/apksigner）、
  Apktool 3.0.3、Python 3。脚本路径默认按本机 `ANDROID_HOME/JAVA_HOME` 与
  `%USERPROFILE%\AppData\Local\apktool\apktool.bat`。

## 自动注入做了什么

`tools/AutoInject.ps1` 每次从**原始未注入 APK** 全自动执行：

1. `aapt2 dump badging` 自动识别 package/launcher。`javac` + `d8 --min-api 29` 把
   `bridge/java` 编成一个新 dex（本次 `classes2.dex`，14,160 字节）。
2. Apktool 解码原始 APK；修补最小靶场 `apktool.yml` 缺少的 packageId/packageName；
   往 AndroidManifest 自动加入：
   - `<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW"/>`
   - 非导出 provider `com.ggtool.overlay.OverlayInitProvider`，authority
     `com.ggtool.vmpfixture.ggtooloverlay`
3. Apktool 只负责把修改后的 Manifest 重新编码为二进制；`RepackOverlayApk.py` 再从
   原始 APK 干净重建 ZIP：保留原 `classes.dex`/资源/`libvmpfixture.so`，删旧签名，
   用修改后的 Manifest，追加 `classes2.dex` 与 `lib/arm64-v8a/libggplugin.so`。
   新条目 DEFLATE、general-purpose flag=0、无 data descriptor、时间戳固定。
4. `zipalign -f -P 16 4`、校验对齐、`apksigner` v3 签名并验证。输出 `build/inject-result.json`。

未修改原 `classes.dex` 任何指令；没有替换或 patch `libvmpfixture.so`。注入的 `.so` 原样
嵌入（脚本摘要/设备解压文件哈希均核对），换 `-NativeLibrary` 即换载荷。每次生成结果
可重复：单文件载荷两次以及多文件载荷两次的最终 APK 哈希一致。

## 注入后的运行时

`classes2.dex` 内：

- `OverlayInitProvider.onCreate()`：只注册 `InjectionOverlay`；**不调用 native**。
- `InjectionOverlay`：用标准平台视图构造悬浮卡片（没有新增资源/R引用）。通过
  `Application.ActivityLifecycleCallbacks` 只在目标的 Activity 处于 started 时挂载
  `TYPE_APPLICATION_OVERLAY` 窗；退到后台时移除窗口并关闭开关，返回时重新显示为关闭。
  窗口固定在左上，约 292dp 宽，深色卡片/橙色描边；标题“GGTool 注入测试”，开关
  “启用注入”，下方状态文本。
- 开关初始 **OFF**。OFF 时 `com.ggtool.bridge.NativeBridge` 类未初始化，
  `System.loadLibrary("ggplugin")` 未发生，`/proc/<pid>/maps` 中无 `libggplugin.so`。
- 首次 ON：`NativeBridge.run("overlay-on")` 触发类静态块 `System.loadLibrary("ggplugin")`
  加载目标 APK 自己的 `libggplugin.so` → JNI wrapper 的 `JNI_OnLoad` 注册
  `NativeBridge.run(String)` → 返回用户代码结果并显示；之后每 **1200ms** 执行一次，
  卡片显示“运行中 · 第 N 次执行”和返回结果，logcat tag `GGToolOverlay` 打 `EXEC n=...`。
- OFF：停止定时任务，不再调用 native；已加载的 Android native library **不会卸载**
  （系统不提供安全 unload，本控制器也不尝试），只表示停止激活/调用。再次 ON 不重复加载，
  计数从 1 重新开始。native 调用在单独 daemon 线程，开关/状态/Toast 在主线程。
- 加载/调用抛错会关闭开关并用红字显示异常类型；`run` 的 C++ 异常按编译插件 wrapper
  约定变成 `"native-cpp-error"` 字符串（不是 Java 异常）。
- 每个开关周期固定输入 `"overlay-on"`；要更换载荷/返回结果，重新运行 AutoInject 生成新
  APK 并覆盖安装即可，进程重启后会加载新的 `.so`。

## 真机验收（MI 8，Android 10/API29/arm64）

最终设备安装的是多文件编译载荷 `multi.so`（SHA-256
`1b43ea297a3ffd69a9ef68c3b4d1300f296bf6bc73e60c49a74948bd4bb364b7`）。
完整界面/日志在 `verification/`：

- `01-overlay-off.png`：刚启动、悬浮窗可见、开关 OFF、状态“未执行”。
- `02-overlay-running.png`：点开开关，显示“运行中 · 第 N 次执行 / multi:overlay-on rc=0”。
- `03-overlay-stopped.png`：再次点关，显示“已停止（已加载的 so 不卸载）”。
- `04-overlay-on-again.png`：第三次点击重新 ON，计数重置并从 1 开始执行。
- `overlay-session.log`（最终安装、最终多文件载荷的一次完整会话）：

```text
19:39:46.444 GGToolOverlay(5937): PROVIDER_ON_CREATE pid=5937
19:39:46.445 GGToolOverlay(5937): INSTALL pid=5937 canDraw=true periodMs=1200
19:39:46.571 GGToolOverlay(5937): OVERLAY_ATTACHED pid=5937 ... active=false
19:39:50.163 GGToolOverlay(5937): LIBRARY_LOAD_BEGIN ggplugin
19:39:50.164 GGToolOverlay(5937): STATE enabled=true pid=5937
19:39:50.166 GGToolOverlay(5937): LIBRARY_LOAD_OK ggplugin
19:39:50.179 GGToolOverlay(5937): EXEC n=1 result=multi:overlay-on rc=0
19:39:51.371 GGToolOverlay(5937): EXEC n=2 result=multi:overlay-on rc=0
...（约 1.2s 一次）
19:39:56.045 GGToolOverlay(5937): STATE enabled=false pid=5937
19:40:00.481 GGToolOverlay(5937): STATE enabled=true pid=5937
19:40:00.497 GGToolOverlay(5937): EXEC n=1 result=multi:overlay-on rc=0
19:40:01.686 GGToolOverlay(5937): EXEC n=2 result=multi:overlay-on rc=0
... 
```

该会话统计：`LIBRARY_LOAD_OK` 只有 1 次，`STATE enabled=true` 2 次（首次 + 再开），
`STATE enabled=false` 1 次，`EXEC` 总 9 次：首次 ON 执行 n=1..5，OFF 后到再次 ON 前没有
任何 EXEC，再次 ON 重新 n=1..4。`maps-before.txt` 为 false，`maps-on.txt` 显示
libggplugin.so 的 r--p/r-xp/r--p/rw-p 映射，`maps-after-off.txt` 仍为 true（符合
“停止调用但不卸载”语义）。HOME 切后台的额外验证日志：`OVERLAY_DETACHED` 后无 EXEC，
回到目标 `OVERLAY_ATTACHED ... active=false`。

单文件载荷 `single.so` 的会话（`single-*` 证据）同样成功，返回值
`user-ok pid=... input=overlay-on rc=0`，验证了换载荷后输出会随 `.so` 改变；自动注入脚本
还把 `multi.so` 自动重新打包/覆盖安装：

```text
已安装 /data/app/com.ggtool.vmpfixture-gbha99Pu-6TMLeuRyhxT7w==/base.apk
sha256 00643bd25e20293fa74899195008a868fc095af0e0a3c1c1c691ffe5b6a7a537
        == out/vmp-fixture-overlay-multi-plugin.apk
/data/app/.../lib/arm64/libggplugin.so sha256
1b43ea297a3ffd69a9ef68c3b4d1300f296bf6bc73e60c49a74948bd4bb364b7
        == multi.so / 自动注入 APK 内条目
```

产物 SHA-256：

- `out/vmp-fixture-overlay-single-plugin.apk`（单文件，308,832 字节载荷）：
  `b2ab1b17a89092191782037061da0d98cfaf4863f29190a45ec653137c845e67`，123,491 字节
- `out/vmp-fixture-overlay-multi-plugin.apk`（多文件，307,704 字节载荷）：
  `00643bd25e20293fa74899195008a868fc095af0e0a3c1c1c691ffe5b6a7a537`，123,491 字节
- 两者 `classes2.dex` SHA-256 均为
  `7adc26f122a50e93759eae7f972cc395c21339fd38cfbe6decc0529874d574f7`
- 原始目标 SHA-256：`7bb8dbb0917bd3c9c25e34035db690f280db7f70261a8a76df3ceae86c3c6cd1`

## 边界与已知限制

- 这是**电脑侧自动注入流水线**，还没有成为 GGtool 手机主程序内的一键 UI；它自动化了
  构建桥接 dex/改 Manifest/重打包/对齐/签名/可选 ADB 部署。手机内 `ApkModifier` 集成是
  后续工作。
- 只验证了自有靶场 `com.ggtool.vmpfixture`、arm64、单 `classes.dex`、无已有同名 provider/
  libggplugin.so 的原始 APK。脚本会拒绝已含这些条目的目标；不是通用加固/脱壳/绕过签名。
- 重签移除原签名。只能在原应用也由同一测试密钥签名的前提下覆盖更新；其他 APK 通常要
  卸载原版，第三方 Release 更新/账号数据可能受影响。不要用于无授权的 APK。
- 悬浮窗权限需用户/测试脚本授予。没有权限时 provider 只 logcat 告警 + Toast 提示，
  不挂窗；MIUI 还需设置 UID AppOp（本机以 `-UseSu` 验证）。Android 11+ 的 AppOp/悬浮窗
  弹窗策略未实测；SELinux 本机为 Permissive。
- 开关只控制 native 激活/调用；不卸载已加载库，也不撤销 native 已产生的副作用。用户代码
  若阻塞/崩溃/退出进程，均会直接影响目标应用（测试载荷是同步快速返回的）。
- 产物是测试 debug 应用、测试 keystore，不是发布质量；未做防检测/抗篡改/资源混淆，
  未处理多进程/split APK/非默认启动入口。界面固定位置不可拖动，只覆盖目标前台期间。

## 文件

```text
bridge/java/com/ggtool/bridge/NativeBridge.java        # 仅首次 ON 才类初始化/loadLibrary
bridge/java/com/ggtool/overlay/OverlayInitProvider.java # Manifest 新入口，只安装控制器
bridge/java/com/ggtool/overlay/InjectionOverlay.java   # 悬浮 UI、生命周期、开关、调度
tools/AutoInject.ps1                                 # 一键自动注入/可选部署
tools/RepackOverlayApk.py                            # 原始 APK 干净重打包
test-signing/cpp-plugin-test.keystore                # 仅测试 key，和已装靶场同证书
out/                                                    # 单/多文件注入 APK
verification/                                           # 最终会话界面、logcat、maps 证据
build/                                                  # 中间产物与 inject-result*.json
```
