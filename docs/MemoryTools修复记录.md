# MemoryTools.h 修复记录

修复对象为 `app/src/main/assets/memory_tools/MemoryTools.h`，保留原有公开函数名和调用方式。

## 行为修正

- 结果链表：`ClearResults()` 可重复调用并清空 `Res/ResCount`；下一次搜索会释放旧结果；无命中时返回空结果而不是悬空指针。`Next()` 释放已经跳过的节点并同步减少数量。
- 搜索：DWORD/FLOAT/BYTE 均遍历全部映射；BYTE 按 4096 个单字节扫描和计算地址，不再按 int 比较。无命中时 `gs=0, Res=NULL, ResCount=0`。
- 偏移：`MemoryOffset`/`RangeMemoryOffset` 先释放旧结果再安装新链表，不再用新数量释放旧链表；FLOAT、BYTE 偏移按其真实宽度读取。
- 内存 I/O：统一通过带错误检查的 `mt_open_mem/mt_read_mem/mt_write_mem`。`open/pread/pwrite` 失败不会把未初始化数据当成命中，读写函数返回 `-1` 表示失败（读取接口返回安全默认值/`NULL`）。
- MAPS：所有搜索路径结束时释放 maps 链表，并补齐原先只有声明的 `ClearMaps()`。
- `Print()`：根据 `ResultType` 从命中地址读取 DWORD/FLOAT/BYTE 真实值，不再打印未初始化的 `MAPS::value`。
- `WriteAddress`：声明与定义统一为 `void*`，可以直接链接调用；`GetAddress/ReadAddress` 现在返回读到的值（FLOAT 返回 4 字节位模式）。
- `Base64_Dec`：校验长度/字符并分配返回缓冲区，不再写入未初始化指针；调用者负责 `free()`。
- `getRoot`：不再伪造 `chmod` 命令。已经是 root 返回 0，否则打印提示并返回 -1；程序仍需通过 `su` 启动。
- `getPID`：只读数字 PID 目录，匹配后及时关闭 cmdline 文件，不再在找到后额外调用一次 `readdir`。
- 冻结：冻结项复制自己的值字符串；删除项正确维护双向更新所需的链指针并同步 `FreezeCount/pEnd`；冻结运行中禁止修改链表。`StopFreeze()` 会 join 线程，`RemoveFreezeItem*` 会先停止并 join。`MemoryWrite_*_Fr` 改为写入一次、登记冻结并启动线程后返回，不再永久阻塞且可被 `StopFreeze()` 停止。
- 进程/资源：补齐处理安装状态、运行检测、kill 辅助函数中的目录/文件句柄关闭；`Base64` 的 `uint32` 改为真正的 32 位。
- 移除 `<conio.h>/clrscr` 依赖和无用的 `MAPS::value` 字段。

## 真机回归

在 MI 8（Android 10，arm64，root）上用 `com.ggtool.vmpfixture` 靶场验证：

- DWORD：搜索到唯一地址 `0x76B5ACCB00`，连续 `+4..+20` 偏移筛选全部 count=1；写入 12648430 后回读正确，T1 仍为 555。
- FLOAT：向靶场写入 1.5/2.25/3.125/4.75 后，搜索 1.5、连续偏移筛选、正向/反向范围搜索均找到目标；`Print()` 输出真实 1.5。
- BYTE：向靶场写入 `DE AD BE EF CA FE BA BE`，搜索 `0xDE=222` 并按 1 字节偏移连续筛选 8 个字节均成功。
- 生命周期：无命中返回 `count=0 Res=NULL ResCount=0`；重复搜索、重复 `ClearResults`、清空后 `GetResults()==NULL` 全部正常。
- 冻结：`AddFreezeItem_All→StartFreeze→写 999→等待` 回到 4321；`StopFreeze→写 888` 保持 888。`MemoryWrite_Fr` 立即返回且能冻结；冻结运行中 `RemoveFreezeItem` 可停止/join 并清空计数。
- `Base64_Dec("aGVsbG8=")` 返回可释放的 `"hello"`。
- 无效 PID：`SetTar` 后 `iPID=0`，搜索返回 count=0/Res NULL，不崩。
- `ClearMaps` + 以 `void*` 调用的 `WriteAddress` 链接成功。

NDK 编译、`-Wall -Wextra -Wformat=2` 无头文件警告，Clang static analyzer 对修复后的头文件无告警。工程全量 `:app:testDebugUnitTest :app:assembleDebug` 通过（24 suites/176 tests），APK 内嵌资源 SHA-256 与源码一致。

注意：已安装设备上已复制到 `/sdcard/GGtool/data/MemoryTools.h` 的旧文件不会自动覆盖，需在应用设置中点击重置或手动替换。

