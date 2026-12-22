package mituran.gglua.tool.apktools;

import android.R.attr;

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Edit typed binary XML in place. UI inspection and APK export use the same parser. */
final class ManifestModifier {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private final AndroidManifestBlock document;
    private final ResXmlElement application;

    private ManifestModifier(AndroidManifestBlock document) throws IOException {
        this.document = document;
        application = document.getApplicationElement();
        if (application == null || document.getPackageName() == null || document.getPackageName().isEmpty()) {
            throw new IOException("清单缺少应用节点或包名");
        }
    }

    static ManifestModifier read(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = input.read(buffer)) != -1; ) {
            if (out.size() + n > MAX_BYTES) throw new IOException("AndroidManifest.xml 超过 16 MiB");
            out.write(buffer, 0, n);
        }
        byte[] bytes = out.toByteArray();
        if (bytes.length < 8 || bytes[0] != 3 || bytes[1] != 0) {
            throw new IOException("无法识别二进制 AndroidManifest.xml");
        }
        try {
            return new ManifestModifier(AndroidManifestBlock.load(new ByteArrayInputStream(bytes)));
        } catch (RuntimeException invalid) {
            throw new IOException("AndroidManifest.xml 解析失败", invalid);
        }
    }

    byte[] encode() throws IOException {
        document.refresh();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.writeBytes(out);
        byte[] bytes = out.toByteArray();
        ManifestModifier check = read(new ByteArrayInputStream(bytes));
        if (!getCurrentPackageName().equals(check.getCurrentPackageName())) {
            throw new IOException("清单回读校验失败");
        }
        return bytes;
    }

    String getCurrentPackageName() {
        return document.getPackageName();
    }

    private static String string(ResXmlElement node, int id) {
        ResXmlAttribute a = node.searchAttributeByResourceId(id);
        return a != null && a.getValueType() == ValueType.STRING ? a.getValueAsString() : null;
    }

    private static String rename(String value, String oldName, String newName) {
        if (value.equals(oldName) || value.startsWith(oldName + ".") || value.startsWith(oldName + ":")) {
            return newName + value.substring(oldName.length());
        }
        return value;
    }

    void setPackageName(String name) {
        String old = getCurrentPackageName();
        if (old.equals(name)) return;
        // Fully qualified component names follow the DEX type rewrite. Relative names stay relative.
        for (Iterator<ResXmlElement> it = document.recursiveElements(); it.hasNext(); ) {
            ResXmlElement node = it.next();
            String tag = node.getName();
            for (Iterator<ResXmlAttribute> attrs = node.getAttributes(); attrs.hasNext(); ) {
                ResXmlAttribute a = attrs.next();
                if (a.getValueType() != ValueType.STRING) continue;
                int id = a.getNameId();
                String value = a.getValueAsString();
                String changed = value;
                if (id == attr.authorities && "provider".equals(tag)) {
                    String[] parts = value.split(";", -1);
                    for (int i = 0; i < parts.length; i++) parts[i] = rename(parts[i], old, name);
                    changed = String.join(";", parts);
                } else if (id == attr.targetPackage && "instrumentation".equals(tag)) {
                    if (old.equals(value)) changed = name;
                } else if (id == attr.name && switch (tag) {
                    case "application", "activity", "activity-alias", "service", "provider", "receiver",
                         "instrumentation", "action", "category", "permission", "permission-group",
                         "permission-tree", "uses-permission", "uses-permission-sdk-23" -> true;
                    default -> false;
                } || id == attr.targetActivity || id == attr.parentActivityName || id == attr.permission
                        || id == attr.readPermission || id == attr.writePermission || id == attr.process
                        || id == attr.taskAffinity || id == attr.backupAgent || id == attr.appComponentFactory) {
                    changed = rename(value, old, name);
                }
                if (!value.equals(changed)) a.setValueAsString(changed);
            }
        }
        document.setPackageName(name);
    }

    void setVersionName(String name) {
        document.setVersionName(name);
    }

    void setVersionCode(String code) {
        document.setVersionCode(Integer.parseInt(code));
    }

    void setApplicationLabel(String label) {
        document.setApplicationLabel(label);
        for (Iterator<ResXmlElement> it = document.getActivities(true); it.hasNext(); ) {
            ResXmlAttribute a = it.next().searchAttributeByResourceId(attr.label);
            if (a != null) a.setValueAsString(label);
        }
    }

    private String qualified(String name) {
        if (name == null) return null;
        if (name.startsWith(".")) return getCurrentPackageName() + name;
        return name.indexOf('.') < 0 ? getCurrentPackageName() + "." + name : name;
    }

    private ResXmlElement activity(String name) {
        for (Iterator<ResXmlElement> it = document.getActivities(true); it.hasNext(); ) {
            ResXmlElement node = it.next();
            if (name != null && qualified(name).equals(qualified(string(node, attr.name)))) return node;
        }
        return null;
    }

    private static boolean launcherFilter(ResXmlElement filter) {
        for (ResXmlElement category : filter.listElements("category")) {
            if ("android.intent.category.LAUNCHER".equals(string(category, attr.name))) return true;
        }
        return false;
    }

    void removeActivity(String name) throws IOException {
        ResXmlElement target = activity(name);
        if (target == null) throw new IOException("找不到所选启动入口 " + name);
        // An alias may still need the implementation activity. Keep it and its other filters.
        for (ResXmlElement alias : application.listElements("activity-alias")) {
            if (qualified(name).equals(qualified(string(alias, attr.targetActivity)))) {
                for (ResXmlElement filter : target.listElements("intent-filter")) {
                    if (launcherFilter(filter)) filter.removeSelf();
                }
                return;
            }
        }
        target.removeSelf();
    }

    void setActivityHardwareAccelerated(String name, boolean enabled) {
        ResXmlElement node = activity(name);
        if (node == null) throw new IllegalArgumentException("找不到 Activity " + name);
        node.getOrCreateAndroidAttribute("hardwareAccelerated", attr.hardwareAccelerated).setValueAsBoolean(enabled);
    }

    private static boolean accelerated(ResXmlElement node, boolean fallback) {
        if (node == null) return fallback;
        ResXmlAttribute a = node.searchAttributeByResourceId(attr.hardwareAccelerated);
        if (a == null) return fallback;
        if (a.getValueType() == ValueType.BOOLEAN) return a.getValueAsBoolean();
        if (a.getValueType() == ValueType.STRING) return Boolean.parseBoolean(a.getValueAsString());
        return fallback;
    }

    static final class LauncherActivity {
        final String activityName;
        final boolean hardwareAccelerated;

        LauncherActivity(String name, boolean accelerated) {
            activityName = name;
            hardwareAccelerated = accelerated;
        }
    }

    static final class LauncherEntryInfo {
        final List<LauncherActivity> launcherActivities = new ArrayList<>();
        boolean hasMultipleEntries;

        LauncherActivity getHwEntry() {
            for (LauncherActivity a : launcherActivities) if (a.hardwareAccelerated) return a;
            return null;
        }

        LauncherActivity getSwEntry() {
            for (LauncherActivity a : launcherActivities) if (!a.hardwareAccelerated) return a;
            return null;
        }
    }

    LauncherEntryInfo analyzeLauncherEntries() {
        LauncherEntryInfo result = new LauncherEntryInfo();
        boolean defaultHw = accelerated(application, false);
        for (Iterator<ResXmlElement> it = document.getActivities(true); it.hasNext(); ) {
            ResXmlElement node = it.next();
            String name = string(node, attr.name);
            if (name == null) continue;
            for (ResXmlElement filter : node.listElements("intent-filter")) {
                if (!launcherFilter(filter)) continue;
                boolean hw = defaultHw;
                if ("activity-alias".equals(node.getName())) {
                    hw = accelerated(activity(string(node, attr.targetActivity)), hw);
                }
                result.launcherActivities.add(new LauncherActivity(name, accelerated(node, hw)));
                break;
            }
        }
        result.hasMultipleEntries = result.launcherActivities.size() > 1;
        return result;
    }
}
