# 重新注入与强制重启提醒

日期：2026-12-24。审计发现编译成功只在控制台给出大小、耗时和 SHA-256，注入完成对话框只提醒安装及悬浮窗权限；都没有明确告诉作者“重新注入、强制停止并重启目标，已加载模块库不会热替换”。教程虽有文字，但结果界面本身缺少动作提醒。

## 实现

- 新增 [`CppRunNotices`](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppRunNotices.java)，集中保存提醒并区分两种时机。
- [`CppProjectActivity.compile`](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppProjectActivity.java) 保存编译产物后，在成功控制台追加：
  - 源码或产物变更后，请重新注入并安装新的目标包；
  - 安装后请强制停止并重新启动目标应用，新模块库才会生效；
  - 已运行进程不会热替换模块库。
- 注入完成后的控制台输出和“注入包已生成”对话框都追加：仅返回后台或重新展开悬浮窗不会加载新库，已运行进程不支持热替换，必须强制停止并重新启动目标。
- 保留原有安装签名提醒和“显示在其他应用上层”权限提醒，没有改变编译、注入、安装逻辑，也没有宣称自动热更新。

## 验证与本轮限制

- [`CppRunNoticesTest`](../../../app/src/test/java/mituran/gglua/tool/cppstudio/CppRunNoticesTest.java) 两项：编译后提醒同时要求重新注入、强制停止、重启和新库才生效；注入提醒明确返回后台/重展开不会加载新库、不支持热替换。
- 全量 JVM：**47 suites / 308 tests，0 失败、0 错误、0 跳过**，见 [`jvm-summary.txt`](logs/jvm-summary.txt) 与 [`notice-tests.txt`](logs/notice-tests.txt)。
- 主机与 Android 29 NDK 严格编译退出码 0；本轮新增的调度探针 C++ 源也通过严格编译，见 [`host-and-ndk-strict.txt`](logs/host-and-ndk-strict.txt)。
- 调试包构建成功：**42,126,488 bytes**，SHA-256 `6003f5fcb771f05fb839603858597f4de5c0a1b244abd117bce79fe4eebe065e`。

**设备范围说明：** 本轮验证期间原 MI 8（`e848a359`，API 29）从 ADB 消失；刷新 ADB 后只连接着另一台 `M2012K10C`（Android 11 / API 30，1080×2400）。本轮没有把这台设备当成 MI 8，也没有声称在真机界面上点验了新提醒或安装了该构建。上述两项属于 JVM 文案契约 + 编译通过 + 实际界面调用点接入；真实界面截图/点击验收仍待原目标设备可用。逐源哈希见 [`sha256.txt`](logs/sha256.txt)。

调度真机探针（`samples/cpp-authoring/scheduler/` 与设备编译工具的 compile-only 分支）只完成了源码严格编译；因目标设备切换，尚未取得 GGTool Clang 插件生成的探针 `.so` 或调度日志，**不构成 11.5 验收证据，相应设计项仍未勾选**。
