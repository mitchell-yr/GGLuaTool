# GGLuaTool 独立虚拟框架插件对接规范

版本：1.0

状态：UFrame Lite 0.8 对接实现

宿主应用包名：`mituran.gglua.tool`

## 1. 目标与边界

虚拟框架以独立 Android APK 安装，由 GGLuaTool 发现并启动。框架负责虚拟环境、目标应用管理和运行生命周期。GGLuaTool 负责项目、脚本编辑和提供用户主动选择的输入文件。

本协议不要求把框架代码、Dex 或 native 库加载进 GGLuaTool 进程，也不传递应用私有目录的裸文件路径。两端通过 Android Activity/Intent 交换有限参数和 `content://` URI。

## 2. 已确定的常量

双方实现必须使用下列常量。正式发布后不要随意更改插件包名或入口类名。

| 常量 | 正式值 | 用途 |
|---|---|---|
| 插件包名 | `dev.uframe.lite` | 宿主查询已安装状态并显式启动 |
| 入口 Activity | `com.coke.nestspace.FrameworkEntryActivity` | 导出给宿主调用的唯一入口 |
| 宿主权限名 | `mituran.gglua.tool.permission.USE_FRAMEWORK` | 限制其他应用启动框架入口 |
| 启动 Action | `mituran.gglua.tool.framework.action.OPEN` | 打开框架主界面 |
| 导入 APK Action | `mituran.gglua.tool.framework.action.IMPORT_APK` | 可选，向框架交付 APK URI |
| 协议版本 | `1` | Intent 请求和返回的协议主版本 |

两端以已发布安装包的 applicationId 为准。

## 3. 插件 APK 的 Manifest 约定

框架应用声明协议元数据，并导出专用入口 Activity。普通主页保留既有启动入口。

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application>
        <meta-data
            android:name="mituran.gglua.tool.framework.api.min"
            android:value="1" />
        <meta-data
            android:name="mituran.gglua.tool.framework.api.max"
            android:value="1" />
        <meta-data
            android:name="mituran.gglua.tool.framework.capabilities"
            android:value="open,import-apk" />

        <activity
            android:name="com.coke.nestspace.FrameworkEntryActivity"
            android:exported="true"
            android:permission="mituran.gglua.tool.permission.USE_FRAMEWORK">
            <intent-filter>
                <action android:name="mituran.gglua.tool.framework.action.OPEN" />
                <category android:name="android.intent.category.DEFAULT" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```

宿主应用声明签名权限并查询已确认的插件包名：

```xml
<permission
    android:name="mituran.gglua.tool.permission.USE_FRAMEWORK"
    android:protectionLevel="signature" />

<uses-permission android:name="mituran.gglua.tool.permission.USE_FRAMEWORK" />

<queries>
    <package android:name="dev.uframe.lite" />
</queries>
```

插件入口引用宿主声明的签名权限，宿主作为权限声明者可调用该入口。若你还要让插件调用宿主另外导出的受保护组件，再由插件声明对应的 `uses-permission`。两 APK 需要使用相同的签名证书，签名级访问控制才会按预期工作。开发阶段也应使用可重复的共同调试签名。发布签名密钥需要提前确定并安全备份。不要在首次发布后临时更换签名方案。

## 4. 插件发现和兼容判断

宿主通过插件包名检查安装状态，并读取 `ApplicationInfo.metaData` 中的 `api.min`、`api.max` 和 `capabilities`。宿主当前协议版本为 1。只有满足 `api.min <= 1 <= api.max` 且包含所需能力时，才显示“可启动”。

建议宿主 UI 使用以下状态：

| 状态 | 展示和操作 |
|---|---|
| 未安装 | 显示“安装虚拟框架”，使用系统文档选择器选择 APK 后交给用户确认安装 |
| 可用 | 显示框架版本和“打开框架” |
| API 不兼容 | 显示宿主 API、插件支持范围和升级提示，不发送启动请求 |
| 能力缺失 | 对应操作禁用，并说明缺少的能力 |
| 启动失败 | 展示可读错误信息，保留重试入口 |

宿主不得静默安装、静默更新或绕过系统安装确认。

## 5. 启动请求

宿主使用显式 Intent 指向插件入口。所有请求都带协议版本和唯一请求 ID。插件启动后自行展示框架主界面。

```java
Intent intent = new Intent("mituran.gglua.tool.framework.action.OPEN");
intent.setClassName(
        "dev.uframe.lite",
        "com.coke.nestspace.FrameworkEntryActivity");
intent.putExtra("ggframework.protocol_version", 1);
intent.putExtra("ggframework.request_id", requestId);
launcher.launch(intent);
```

宿主通过 AndroidX Activity Result API 接收结果。用户正常打开框架后，插件可以返回 `RESULT_OK`；用户按返回键可返回 `RESULT_CANCELED`。宿主再次进入时不应假定插件仍在前台或内存中。

## 6. 可选 APK 导入请求

当宿主已有用户选择的 APK 时，可以用 `IMPORT_APK` 能力启动导入流程。宿主通过 `ACTION_OPEN_DOCUMENT` 获取 URI，并给插件临时读取权限。插件需要自行复制到自己的受控目录，然后完成校验和导入。

```java
Intent intent = new Intent("mituran.gglua.tool.framework.action.IMPORT_APK");
intent.setClassName(PLUGIN_PACKAGE, PLUGIN_ENTRY_ACTIVITY);
intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
intent.putExtra("ggframework.protocol_version", 1);
intent.putExtra("ggframework.request_id", requestId);
launcher.launch(intent);
```

URI 不保证可重复访问。插件应在收到请求时立即读取并复制。不要把 `file://` URI、宿主私有路径或可推断的真实路径作为协议字段。

## 7. Activity 返回字段

插件 Activity 使用 `setResult()` 返回，字段名固定如下。成功结果中的 URI 由插件提供，并应授予宿主临时读取权限。

| 字段 | 类型 | 必需 | 说明 |
|---|---|---:|---|
| `ggframework.protocol_version` | int | 是 | 本次使用的协议主版本，当前为 1 |
| `ggframework.request_id` | String | 是 | 原样回传宿主请求 ID |
| `ggframework.status` | String | 是 | 见下表 |
| `ggframework.message` | String | 否 | 面向用户的简短结果或失败原因 |
| `ggframework.result_uri` | Uri | 否 | 结果文件 URI，须为 `content://` |

`status` 枚举：

| 值 | 含义 |
|---|---|
| `ok` | 请求完成 |
| `cancelled` | 用户主动取消 |
| `unsupported_api` | 协议版本不支持 |
| `unsupported_capability` | 当前构建不支持请求能力 |
| `invalid_input` | URI 或输入数据不可用 |
| `permission_denied` | 用户或系统未授予所需权限 |
| `engine_unavailable` | 框架运行环境不可用 |
| `failed` | 其他失败，`message` 提供可读说明 |

插件返回文件时，应通过 `FileProvider` 或自有受控 `ContentProvider` 生成 URI，在结果 Intent 上附加 `FLAG_GRANT_READ_URI_PERMISSION`，并确保 Provider 开启 URI 授权。宿主不得仅凭返回的 `status=ok` 信任任意 URI。读取前验证 URI scheme、授权状态、MIME 类型和数据大小，并通过 `ContentResolver` 访问。

## 8. 安全和稳定性要求

- 只导出协议入口组件。框架内部 Activity、Service 和 Provider 默认不导出。
- 入口验证协议版本、请求字段和当前调用权限，不信任 Intent 中的包名、路径或显示名称。
- 宿主只对用户明确选中的文件授予最小临时 URI 权限。
- 文件交付走 `content://`，不共享任一应用的私有存储目录。
- 进程被系统回收后，双方都可通过 request ID 和持久化状态恢复 UI，不依赖静态单例或共享内存。
- 插件未安装、权限缺失、框架初始化失败和不兼容版本都要返回可读错误，不能让宿主崩溃。
- 若未来要加入持续任务、双向流或事件回调，再单独升级到受签名权限保护的 Service/AIDL。V1 不要求后台常驻服务。

## 9. V1 联调验收

1. 插件未安装时，宿主显示安装引导；已安装时能正确读取 API 范围和能力。
2. API 范围不兼容或缺少能力时，宿主不启动入口，并显示具体原因。
3. 用户从系统文件选择器选择 APK 后，插件能通过 URI 读取内容，宿主不传文件路径。
4. 插件正常完成、用户取消、拒绝权限、输入 URI 失效和插件异常时，宿主均有稳定返回状态。
5. 两应用签名匹配时可启动；签名不匹配时被签名权限拦截，并由宿主提示重装可信版本。
6. 在目标 Android 版本及 32/64 位设备上验证安装、启动、返回和进程重建。

## 10. 对接顺序

1. 框架开发者确认插件包名、入口 Activity 和 V1 支持能力。
2. 双方先实现 Manifest、API 元数据和“打开框架”空流程。
3. 联调发现/兼容检查、启动和 Activity 返回。
4. 再实现 APK URI 导入，之后补充更复杂的宿主到框架操作。

协议主版本只在不兼容变更时递增。新增可选字段或能力时保持现有 V1 行为可用，并通过 `capabilities` 声明。

## 11. 宿主侧现有实现

GGLuaTool 已加入宿主适配器 `mituran.gglua.tool.framework.FrameworkPluginClient`。它集中保存 V1 常量，并提供插件发现、API 范围与 `open` 能力检查、显式启动 Intent、APK `content://` 导入 Intent、请求 ID 生成和 Activity 结果校验。Manifest 已声明插件包可见性查询和签名权限。

宿主页面接入时应先调用 `discover(context)`，仅在 `PluginInfo.canOpen()` 为 true 时启用“打开框架”。APK 导入操作还应先检查 `PluginInfo.canImportApk()`。使用 Activity Result API 启动 `createOpenIntent(requestId)` 或 `createImportApkIntent(uri, requestId)`，回调时用 `parseActivityResult(resultCode, data, requestId)` 检查返回值。捕获 `ActivityNotFoundException` 和 `SecurityException`，分别展示插件入口不可用和签名权限不匹配提示。

宿主已固定插件包名为 `dev.uframe.lite`，入口为 `com.coke.nestspace.FrameworkEntryActivity`。旧版 0.8 仅提供普通主页入口时，宿主只允许签名匹配的安装包通过显式 Launcher Activity 打开，不显示导入按钮。

## 12. UFrame Lite 0.8 对接实现

UFrame Lite demo 增加了独立的 `FrameworkEntryActivity`、`FrameworkImportModel` 与 `FrameworkContract`。APK 检查与用户确认直接复用 `AppGraph.workspace(...).preview`、`ImportReview` 和 `Workspace.confirmImport`。每次请求都验证协议、请求 ID、MIME、URI 和读取授权。导入页显示包名、版本、大小、最低系统、处理器架构与签名摘要，并提示虚拟应用与框架共享 UID 和权限。

导入确认后返回 `RESULT_OK` 和状态 `ok`。取消返回 `RESULT_CANCELED` 和状态 `cancelled`。重复安装包返回 `ok` 并说明没有重复导入，降级和检查错误返回可读失败状态。V1 暂不返回结果文件 URI。

助手的安装引导先复制用户所选的 APK 到自身缓存，校验真实包名、共同签名及 APK 签名完整性，再交由系统安装器展示确认界面。安装或更新由系统完成，不执行静默安装。该逻辑仅影响助手侧框架安装流程，不加载框架代码到助手进程。
