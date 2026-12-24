# 真机值搜索拒绝：零命中 / 多命中 / 截断均不写入

日期：2026-12-24。设备为小米 `M2012K10C`，序列号 `oftw7tjrjfmnbm4x`，Android 11 / API 30，arm64-v8a。原 MI 8 不在 ADB 中，本记录不冒充 MI 8。

## 载体

三份源码由生产 `CppValueSearchRecipe.generate` 在设备测试中生成，经 `CppBuilder` + GGTool Clang 0.5.0 实际编译，再放入仅用于验收的 UILab 外壳和自有 VMP fixture。配置为三个 enabled 单次模块，按顺序一起 ON。相比既有 `value_search` 只测成功路径，本轮仅改变生产配方的搜索值/候选上限：

| 模块 | 生成参数 | 实际插件产物 |
| --- | --- | --- |
| m_search_zero | 搜索值 `0xDEADBEEF`，limit 256，新值 `0x00C0FFEE` | [`search_zero.so`](artifacts/search_zero.so)，688,776 bytes |
| m_search_multi | 搜索值 `0`，limit 4096，新值 `0x00C0FFEE` | [`search_multi.so`](artifacts/search_multi.so)，688,760 bytes |
| m_search_trunc | 搜索值 `0`，limit 2，新值 `0x00C0FFEE` | [`search_trunc.so`](artifacts/search_trunc.so)，688,760 bytes |

[`repackage.py`](repackage.py) 与 [`artifacts/search-rejections.apk`](artifacts/search-rejections.apk)（705,451 bytes，SHA-256 `0c1920fec994d9fced3a7842de452a7bfb4e89f954c71611f86afd9d57b6ab76`）记录专用验收包。插件编译日志见 [`api30-probe-compile.txt`](logs/api30-probe-compile.txt)。

## 实测

真实悬浮窗点 ON 后，[`search-with-dump.log`](logs/search-with-dump.log) 中同一后台线程 `TID=26086` 依次执行三条：

```text
10:39:14.292 EXEC module=m_search_zero  n=1 result=locate: initial candidates 0, improved 0 rc=21
10:39:14.388 EXEC module=m_search_multi n=1 result=locate: initial candidates 560, improved 560 rc=22
10:39:14.482 EXEC module=m_search_trunc n=1 result=locate: initial candidates reached limit 2 rc=23
```

- 零命中返回 `rc=21`（NoCandidate），初始 0 个候选。
- 值 0 在可写区域得到 560 个候选，数量在 limit 4096 以下但不唯一，返回 `rc=22`（Multiple）。
- 相同值 0、limit 2 时扫描达到上限，返回 `rc=23`（Truncated），不会继续把截断候选当作唯一命中。
- 三条都是定位阶段拒绝，没有进入 `patch`，也没有写入成功的结果串。
- 独立读回不是模块自报：显式广播自有靶场的 `FixtureReceiver` 后，`VmpFixture` 输出：

```text
10:39:30.649 25987 25987 I VmpFixture: DUMP target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400
```

  全目标与 shadow 和运行前一致。运行前/后的界面截图见 [`01-before.png`](artifacts/01-before.png)、[`02-after.png`](artifacts/02-after.png)；截图中悬浮窗遮挡部分数字，独立 JNI DUMP 的完整数组才是最终判据。
- Android 11 会拦截隐式后台广播；显式指定 `-n com.ggtool.vmpfixture/.FixtureReceiver` 后收到 DUMP，原始记录已保存。

验收后在设备上强制停止并卸载了 `com.ggtool.vmpfixture`、`com.ggtool.authoring.check` 与本轮安装的 `com.ggtool.clang.plugin`，无残留靶场进程；见 [设备清理记录](../scheduler-queues/logs/device-cleanup.txt)。产物 SHA-256 汇总见 [哈希清单](../scheduler-queues/logs/sha256.txt)。
