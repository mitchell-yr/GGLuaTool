# UI 绑定标识符与原子写入回归

日期：2026-12-24。范围：`CppBindings` 生成规则与绑定头保存的 JVM 回归。本轮未重新做 M3 的手动界面生成流程；既有的 MI 8 绑定头生成、补全、插件编译、导出与诊断记录仍见 [`m3-bindings/README.md`](../m3-bindings/README.md)。

## 发现的真实问题

单选值常量原先直接拼为

```java
"value_" + identifier(widget.id) + "_" + identifier(option.value)
```

控件名以关键字 `class` 为例，第一段清洗为 `class_`；再加上分隔符就出现连续两个下划线。中文或其它被替换成下划线的选项也会以 `_` 结尾。C++ 标准把任何含 `__` 的标识符保留给实现，因此这些**合法但保留**的名字不应由生成器产出。

修复：对组装后的单选常量名同样折叠连续下划线，生成 `value_class_id_`、`value_class_class_`、`value_mode_a_b_c_` 等名字。普通输入（例如 `value_a_widget_z_value`、`value_mode_safe`）保持原样。控件常量、事件常量和页面常量本身已有前后缀隔离，不经过这条拼接路径。

同时给绑定头写入加上 4 MiB 上限，使用 `SafeFileWriter` 的受限流式原子写入：临时文件写入超过上限会在替换前失败并清理，不破坏已有的最后可用头文件。按悬浮窗设置上限估算，最大 8 页 × 24 控件 × 12 选项的完整生成头仍低于该值。

另外把保存失败提示里混入的一个繁体字改为简体“原文件保持不变”。

## 新增或加强的测试

[`CppBindingsTest.java`](../../../app/src/test/java/mituran/gglua/tool/cppstudio/CppBindingsTest.java) 从 4 项增至 11 项：

1. 关键字大小写、前导数字、前导下划线、全符号/空串回退、Unicode 混合、连续标点折叠。
2. 生成声明保留归一化后的运行时键原文；单选值中的引号、反斜杠、换行和非 ASCII 字符串正确转义；注释分隔符不会逃出注释。
3. `class` 控件、中文选项和关键字选项不会生成含 `__` 的常量名。
4. 清洗后控件 ID 重名（`a__b` 与 `a_b`）硬拒绝，错误信息列出冲突名、两侧来源和重命名建议。
5. 清洗后单选值重名（`a-b` 与 `a_b`）硬拒绝，错误信息保留两侧原值。
6. 页面、控件、单选项声明按配置顺序稳定输出；重复生成逐字一致。
7. 超过大小上限的绑定写入在临时文件阶段失败，旧文件字节完全保留且不遗留 `.pending` 文件。

原有 4 项（确定性/原字符串、基础清洗与模型稳定去重、单选值转义及清单、差异计数）保留。

## 验证结果

- 全量 JVM：**46 suites / 306 tests，0 失败、0 错误、0 跳过**。逐项见 [`binding-tests.txt`](logs/binding-tests.txt) 和 [`jvm-summary.txt`](logs/jvm-summary.txt)。
- 主机与 Android 29 NDK 严格编译脚本：退出码 0，所有原有 host/拒绝用例、M4A 46 例及 NDK 编译继续通过。
- 新调试包：**41,975,024 bytes**，SHA-256 `4d091ba2543ec6c025da6910ca76688bda0d71cfc5e0a804ac7312073b31ebc3`；MI 8 安装成功，设备回读 SHA-256 一致，见 [`device-installed-hash.txt`](logs/device-installed-hash.txt)。
- 本轮结束前自测包未安装，靶场 `com.ggtool.vmpfixture` 未运行。

日志：[全量 JVM](logs/gradle-jvm.txt) · [主机/NDK 严格编译](logs/host-and-ndk-strict.txt) · [构建](logs/gradle-assemble-debug.txt) · [哈希](logs/sha256.txt)。

这是对生成器和写入路径的 JVM 验证；本轮没有把边界名称实际送入 Clang 插件，也没有再次手动操作绑定预览对话框。M3 的真实插件编译证据覆盖的是普通标识符。保留字风险由生成器输出断言排除，不宣称做了跨编译器的保留标识符诊断实验。
