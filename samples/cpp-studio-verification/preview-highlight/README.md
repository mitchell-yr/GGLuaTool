# 配方预览复用 Sora + TextMate C++ 高亮

日期：2026-12-24。原 `CppRecipeActivity.showPreview` 用普通 `TextView`，只把 `namespace recipe` 参数区染成强调色，与编辑器的 C++ 语法高亮不一致。

现改为在完整源码卡片中放置只读 Sora `CodeEditor`。`CppEditorSettings.configureCppPreview` 使用与源码编辑器相同的 `textmate/language.json`、`source.cpp` TextMate 语法、四套主题资产和用户的字号/行号/换行偏好；不再用近似 span 当作完整语法高亮。若 TextMate/Sora 初始化失败，保留原纯文本选择复制及参数区着色作为明确降级。

验证：`assembleDebug` 成功，全量 JVM **48 suites / 310 tests** 通过；新 APK **42,126,492 bytes**，SHA-256 `cf36d9b3ed3516fb0dd6a47a972069cf7db961cc02ad397ac873d8a555624304`。

已新增 `PreviewHighlightCheck`（独立 M4B 测试包）：真实点击“新建模块→简易模式→预览完整源码”，断言当前页面存在只读 `CodeEditor`、含完整生成源码且非空 TextMate 配色，并保存截图。`m4b.gradle :app:assembleDebug` 构建成功。

## 真机运行结果

设备解锁后，在小米 M2012K10C（Android 11 / API 30，arm64-v8a）安装该隔离测试包并运行仪器，原始输出：

```text
Sora preview visible=true editable=false chars=880 scheme=io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
screenshot=/storage/emulated/0/Android/data/com.ggtool.authoring.check/files/preview-highlight/preview.png
PREVIEW HIGHLIGHT PASS
INSTRUMENTATION_CODE: -1
```

[实际预览截图](screenshots/preview-sora-textmate.png)可见 Sora 行号栏、等宽字体、不同 token 着色与只读完整源码预览；仪器逐字确认 `namespace recipe {` 与 `GG_MODULE(run)` 在 880 字符内容内。截图只显示编辑器视口上部，其余行可在编辑器内滚动查看；本轮没有单独录制嵌套滚动手势，不宣称已测滚动性能。颜色由同一 `TextMateColorScheme` 生成，不是旧的仅参数区强调色。

日志：[真机输出](logs/mi30-device.txt) · [测试包构建](logs/gradle-assemble-debug.txt) · [全量 JVM](logs/gradle-jvm.txt)。验收后已卸载临时 `com.ggtool.authoring.check`。

日志：[构建](logs/gradle-assemble-debug.txt) · [全量 JVM](logs/gradle-jvm.txt)。
