package mituran.gglua.tool.framework;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Host-side client for the separately installed virtual-framework APK. */
public final class FrameworkPluginClient {
    public static final int PROTOCOL_VERSION = 1;
    public static final String PLUGIN_PACKAGE = "dev.uframe.lite";
    public static final String ENTRY_ACTIVITY =
            "com.coke.nestspace.FrameworkEntryActivity";
    static final String LEGACY_ACTIVITY = "com.coke.nestspace.MainActivity";
    static final String PERMISSION = "mituran.gglua.tool.permission.USE_FRAMEWORK";
    static final String APK_TYPE = "application/vnd.android.package-archive";

    public static final String ACTION_OPEN =
            "mituran.gglua.tool.framework.action.OPEN";
    public static final String ACTION_IMPORT_APK =
            "mituran.gglua.tool.framework.action.IMPORT_APK";

    public static final String META_API_MIN = "mituran.gglua.tool.framework.api.min";
    public static final String META_API_MAX = "mituran.gglua.tool.framework.api.max";
    public static final String META_CAPABILITIES =
            "mituran.gglua.tool.framework.capabilities";

    public static final String EXTRA_PROTOCOL_VERSION = "ggframework.protocol_version";
    public static final String EXTRA_REQUEST_ID = "ggframework.request_id";
    public static final String EXTRA_STATUS = "ggframework.status";
    public static final String EXTRA_MESSAGE = "ggframework.message";
    public static final String EXTRA_RESULT_URI = "ggframework.result_uri";

    public static final String CAPABILITY_OPEN = "open";
    public static final String CAPABILITY_IMPORT_APK = "import-apk";

    private FrameworkPluginClient() {}

    public enum State {
        NOT_INSTALLED,
        UNTRUSTED,
        OPEN_ONLY,
        COMPATIBLE,
        INCOMPATIBLE_API,
        MISSING_OPEN_CAPABILITY,
        INVALID_PLUGIN_METADATA
    }

    public static final class PluginInfo {
        public final State state;
        public final String versionName;
        public final int minApi;
        public final int maxApi;
        public final Set<String> capabilities;

        private PluginInfo(State state, String versionName, int minApi, int maxApi,
                           Set<String> capabilities) {
            this.state = state;
            this.versionName = versionName;
            this.minApi = minApi;
            this.maxApi = maxApi;
            this.capabilities = Collections.unmodifiableSet(new LinkedHashSet<>(capabilities));
        }

        public boolean canOpen() {
            return state == State.COMPATIBLE || state == State.OPEN_ONLY;
        }

        public boolean supports(String capability) {
            return capabilities.contains(capability);
        }

        public boolean canImportApk() {
            return state == State.COMPATIBLE && supports(CAPABILITY_IMPORT_APK);
        }

        public String getUserMessage() {
            switch (state) {
                case NOT_INSTALLED:
                    return "请选择 UFrame Lite 安装包，在系统安装界面确认。";
                case UNTRUSTED:
                    return "框架与助手的签名不一致，无法打开或传送文件。请核对安装包来源。";
                case OPEN_ONLY:
                    return "此版本仅支持打开框架。请在框架内导入，或更新至支持导入的版本。";
                case COMPATIBLE:
                    return canImportApk() ? "选择一个 APK，在框架中核对并确认导入。"
                            : "此版本未提供 APK 导入接口。";
                case INCOMPATIBLE_API:
                    return "虚拟框架协议不兼容，宿主支持 V" + PROTOCOL_VERSION
                            + "，插件支持 V" + minApi + "–V" + maxApi;
                case MISSING_OPEN_CAPABILITY:
                    return "虚拟框架未声明打开能力";
                case INVALID_PLUGIN_METADATA:
                default:
                    return "虚拟框架安装不完整或协议声明无效";
            }
        }
    }

    /** Never fall back to the launcher when a V1 declaration is incomplete or invalid. */
    @SuppressWarnings("deprecation")
    public static PluginInfo discover(Context context) {
        PackageManager pm = context.getPackageManager();
        try {
            PackageInfo packageInfo = pm.getPackageInfo(PLUGIN_PACKAGE, PackageManager.GET_META_DATA);
            if (pm.checkSignatures(context.getPackageName(), PLUGIN_PACKAGE) != PackageManager.SIGNATURE_MATCH) {
                return unavailable(State.UNTRUSTED);
            }
            ApplicationInfo appInfo = packageInfo.applicationInfo;
            if (appInfo == null || !appInfo.enabled) return unavailable(State.INVALID_PLUGIN_METADATA);
            Bundle metadata = appInfo.metaData;
            if (metadata == null || !(metadata.containsKey(META_API_MIN)
                    || metadata.containsKey(META_API_MAX) || metadata.containsKey(META_CAPABILITIES))) {
                if (!hasEntry(pm, LEGACY_ACTIVITY, null)) return unavailable(State.INVALID_PLUGIN_METADATA);
                return info(State.OPEN_ONLY, packageInfo.versionName, 0, 0,
                        Collections.singleton(CAPABILITY_OPEN));
            }

            int minApi = metadata.getInt(META_API_MIN, -1);
            int maxApi = metadata.getInt(META_API_MAX, -1);
            Set<String> capabilities = readCapabilities(metadata);
            State state = evaluateState(minApi, maxApi, capabilities);
            if (state == State.COMPATIBLE && !hasEntry(pm, ENTRY_ACTIVITY, PERMISSION)) {
                state = State.INVALID_PLUGIN_METADATA;
            }
            return info(state, packageInfo.versionName, minApi, maxApi, capabilities);
        } catch (PackageManager.NameNotFoundException e) {
            return unavailable(State.NOT_INSTALLED);
        } catch (SecurityException e) {
            return unavailable(State.UNTRUSTED);
        }
    }

    private static PluginInfo unavailable(State state) {
        return info(state, null, 0, 0, Collections.emptySet());
    }

    @SuppressWarnings("deprecation")
    private static boolean hasEntry(PackageManager pm, String name, String permission) {
        try {
            ActivityInfo entry = pm.getActivityInfo(new ComponentName(PLUGIN_PACKAGE, name), 0);
            return entry.enabled && entry.exported && java.util.Objects.equals(permission, entry.permission);
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    public static Intent createOpenIntent(String requestId) {
        return createBaseIntent(ACTION_OPEN, requestId);
    }

    /** Creates an APK import request using a user-selected content URI. */
    public static Intent createImportApkIntent(Uri apkUri, String requestId) {
        if (!isContentUri(apkUri)) {
            throw new IllegalArgumentException("APK must be shared through a content:// URI");
        }
        Intent intent = createBaseIntent(ACTION_IMPORT_APK, requestId);
        intent.setDataAndType(apkUri, APK_TYPE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    static boolean isContentUri(Uri uri) {
        return uri != null && "content".equals(uri.getScheme())
                && uri.getAuthority() != null && !uri.getAuthority().trim().isEmpty();
    }

    public static String newRequestId() {
        return UUID.randomUUID().toString();
    }

    /** Parses and validates the common part of a plugin activity result. */
    public static Result parseResult(Intent data, String expectedRequestId) {
        if (data == null) return Result.invalid("插件未返回结果数据");
        int version = data.getIntExtra(EXTRA_PROTOCOL_VERSION, -1);
        String requestId = data.getStringExtra(EXTRA_REQUEST_ID);
        String status = data.getStringExtra(EXTRA_STATUS);
        String message = data.getStringExtra(EXTRA_MESSAGE);
        Uri resultUri;
        if (Build.VERSION.SDK_INT >= 33) {
            resultUri = data.getParcelableExtra(EXTRA_RESULT_URI, Uri.class);
        } else {
            //noinspection deprecation
            resultUri = data.getParcelableExtra(EXTRA_RESULT_URI);
        }
        if (resultUri != null && !isContentUri(resultUri)) {
            return Result.invalid("插件返回了不安全的文件地址");
        }
        if (resultUri != null
                && (data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
            return Result.invalid("插件没有授予结果文件的读取权限");
        }
        return validateResult(version, requestId, expectedRequestId, status, message, resultUri);
    }

    static Result validateResult(int version, String requestId, String expectedRequestId,
                                 String status, String message, Uri resultUri) {
        if (version != PROTOCOL_VERSION) return Result.invalid("插件返回的协议版本不匹配");
        if (expectedRequestId == null || expectedRequestId.trim().isEmpty()
                || !expectedRequestId.equals(requestId)) {
            return Result.invalid("插件返回的请求编号不匹配");
        }
        if (status == null || status.trim().isEmpty()) {
            return Result.invalid("插件没有返回处理状态");
        }
        if (!"ok".equals(status) && !"cancelled".equals(status)
                && !"unsupported_api".equals(status)
                && !"unsupported_capability".equals(status)
                && !"invalid_input".equals(status)
                && !"permission_denied".equals(status)
                && !"engine_unavailable".equals(status)
                && !"failed".equals(status)) {
            return Result.invalid("插件返回了未知处理状态");
        }
        return new Result(true, status, message, resultUri, null);
    }

    /** Maps the Activity Result API envelope and validates a successful payload. */
    public static Result parseActivityResult(int resultCode, Intent data,
                                             String expectedRequestId) {
        if (resultCode == Activity.RESULT_CANCELED) {
            if (data == null) {
                return new Result(true, "cancelled", null, null, null);
            }
            Result cancelled = parseResult(data, expectedRequestId);
            if (!cancelled.valid) return cancelled;
            if ("cancelled".equals(cancelled.status)) return cancelled;
            return Result.invalid("框架返回了不一致的取消状态");
        }
        if (resultCode != Activity.RESULT_OK) {
            return Result.invalid("框架未能完成请求");
        }
        Result result = parseResult(data, expectedRequestId);
        if (result.valid && "cancelled".equals(result.status)) {
            return Result.invalid("框架返回了不一致的取消状态");
        }
        return result;
    }

    public static final class Result {
        public final boolean valid;
        public final String status;
        public final String message;
        public final Uri resultUri;
        public final String validationError;

        private Result(boolean valid, String status, String message, Uri resultUri,
                       String validationError) {
            this.valid = valid;
            this.status = status;
            this.message = message;
            this.resultUri = resultUri;
            this.validationError = validationError;
        }

        private static Result invalid(String error) {
            return new Result(false, null, null, null, error);
        }
    }

    private static Intent createBaseIntent(String action, String requestId) {
        if (requestId == null || requestId.trim().isEmpty()) {
            throw new IllegalArgumentException("requestId must not be empty");
        }
        Intent intent = new Intent(action);
        intent.setClassName(PLUGIN_PACKAGE, ENTRY_ACTIVITY);
        intent.putExtra(EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION);
        intent.putExtra(EXTRA_REQUEST_ID, requestId);
        return intent;
    }

    private static Set<String> readCapabilities(Bundle metadata) {
        Set<String> capabilities = new LinkedHashSet<>();
        if (metadata == null) return capabilities;
        String raw = metadata.getString(META_CAPABILITIES, "");
        if (raw == null) return capabilities;
        for (String item : raw.split(",")) {
            String capability = item.trim();
            if (!capability.isEmpty()) capabilities.add(capability);
        }
        return capabilities;
    }

    static State evaluateState(int minApi, int maxApi, Set<String> capabilities) {
        if (minApi < 1 || maxApi < minApi || capabilities == null) {
            return State.INVALID_PLUGIN_METADATA;
        }
        if (PROTOCOL_VERSION < minApi || PROTOCOL_VERSION > maxApi) {
            return State.INCOMPATIBLE_API;
        }
        if (!capabilities.contains(CAPABILITY_OPEN)) {
            return State.MISSING_OPEN_CAPABILITY;
        }
        return State.COMPATIBLE;
    }

    private static PluginInfo info(State state, String versionName, int minApi, int maxApi,
                                   Set<String> capabilities) {
        return new PluginInfo(state, versionName, minApi, maxApi, capabilities);
    }
}
