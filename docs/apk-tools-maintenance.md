# APK 工具代码结构

本文记录 APK 修改器当前的职责边界，便于后续继续维护和扩展。

## 页面与控制器

`ModifierActivity` 负责页面生命周期、视图绑定、表单值汇总，以及控制器之间的调用。具体功能由以下控制器负责。

| 类 | 职责 |
| --- | --- |
| `ModifierSourceController` | 选择已安装应用或本地 APK，解析应用信息和启动入口，选择图标及 Lua 脚本 |
| `ModifierFunctionController` | 选择内置或自定义函数、导入函数包、同步已选列表 |
| `ModifierPresetController` | 保存、导入、预览、应用和删除修改预设 |
| `ModifierSignatureController` | 选择签名方式、验证已有 keystore、创建新 keystore |
| `ModifierResultController` | 显示成功或失败结果，打开输出目录及发起 APK 安装 |

`ApkFunctionItem` 和 `ApkModificationOptions` 是页面与处理流程之间的数据模型。`ModifierActivity.FunctionItem` 和 `ModifierActivity.ModifyOptions` 暂时保留为兼容别名。

## APK 处理流程

页面收集 `ApkModificationOptions` 后调用 `ApkModifier`。处理逻辑按功能委托给现有组件。

- `ManifestModifier` 处理启动入口和 Manifest 信息。
- `DexModifier` 处理 DEX 文件。
- `ArscEditor` 处理资源表。
- `ScriptEmbedder` 嵌入脚本。
- `GgFunctionAdder` 注入函数。
- `ApkSignerWrapper` 完成 APK 签名。

新增页面交互时优先放到对应控制器。新增 APK 内容变更时放到独立处理组件，避免把解析、文件处理和界面回调继续堆入 Activity。

## 验证

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest
```

已有 `BlockStyleTest#tools` 会打开 APK 修改页并检查来源弹窗、函数选择、预设和签名弹窗。安装、签名和真实 APK 修改还需要在设备上用测试 APK 单独验收。
