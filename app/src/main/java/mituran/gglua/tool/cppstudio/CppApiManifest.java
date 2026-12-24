package mituran.gglua.tool.cppstudio;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Strictly validates the lightweight completion data and safely loads optional UI constants. */
final class CppApiManifest {
    static final class Item {
        final String label, insert, header, detail;
        Item(String label, String insert, String header, String detail) {
            this.label = label; this.insert = insert; this.header = header; this.detail = detail;
        }
    }
    final int apiVersion;
    final int searchApiVersion;
    final int hostApiVersion;
    final List<Item> items;
    private CppApiManifest(int apiVersion, int searchApiVersion, int hostApiVersion, List<Item> items) {
        this.apiVersion = apiVersion;
        this.searchApiVersion = searchApiVersion;
        this.hostApiVersion = hostApiVersion;
        this.items = items;
    }

    static CppApiManifest load(Context context) throws Exception {
        try (InputStream input = context.getAssets().open("cpp_sdk/api_manifest.json")) {
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) != -1; ) {
                if (output.size() + n > 256 * 1024) throw new Exception("API 清单超过大小限制");
                output.write(buffer, 0, n);
            }
            return parse(new String(output.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    static CppApiManifest parse(String json) throws Exception {
            JSONObject root = new JSONObject(json);
            if (root.getInt("schema") != 1) throw new Exception("不支持的 API 清单结构");
            int version = root.getInt("sdkApiVersion");
            if (version < 1 || version > 100) throw new Exception("SDK API 版本无效");
            int searchVersion = root.optInt("searchApiVersion", 0);
            if (searchVersion < 0 || searchVersion > 100) throw new Exception("搜索 SDK API 版本无效");
            int hostVersion = root.optInt("hostApiVersion", 0);
            if (hostVersion < 0 || hostVersion > 100) throw new Exception("宿主搜索 SDK API 版本无效");
            JSONArray array = root.getJSONArray("items");
            if (array.length() < 1 || array.length() > 256) throw new Exception("API 清单条目数无效");
            List<Item> items = new ArrayList<>();
            java.util.HashSet<String> labels = new java.util.HashSet<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject value = array.getJSONObject(i);
                String label = required(value, "label"), insert = required(value, "insert");
                String header = required(value, "header"), detail = required(value, "detail");
                if (!header.matches("[A-Za-z0-9_./-]{1,100}") || header.contains(".."))
                    throw new Exception("API 清单头文件路径无效");
                if (!labels.add(label)) throw new Exception("API 清单存在重复项目 " + label);
                items.add(new Item(label, insert, header, detail));
            }
            return new CppApiManifest(version, searchVersion, hostVersion, items);
    }

    static boolean isCompatible(int manifestVersion, int headerVersion) {
        return manifestVersion >= 1 && headerVersion == manifestVersion;
    }

    static boolean isSearchCompatible(int manifestVersion, int headerVersion) {
        return manifestVersion >= 1 && headerVersion == manifestVersion;
    }

    static boolean isHostCompatible(int manifestVersion, int headerVersion) {
        return manifestVersion >= 1 && headerVersion == manifestVersion;
    }

    static int headerApiVersion(String header) {
        Matcher matcher = Pattern.compile("\\bkApiVersion\\s*=\\s*([0-9]+)\\s*;").matcher(header);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : -1;
    }

    static int searchHeaderApiVersion(String header) {
        Matcher matcher = Pattern.compile("\\bkSearchApiVersion\\s*=\\s*([0-9]+)\\s*;").matcher(header);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : -1;
    }

    static int hostHeaderApiVersion(String header) {
        Matcher matcher = Pattern.compile("\\bkHostApiVersion\\s*=\\s*([0-9]+)\\s*;").matcher(header);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : -1;
    }

    static List<Item> bindings(String header) {
        List<Item> result = new ArrayList<>();
        Matcher matcher = Pattern.compile("inline constexpr std::string_view\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=").matcher(header);
        while (matcher.find()) {
            String name = matcher.group(1);
            if (name.startsWith("id_") || name.startsWith("event_") || name.startsWith("value_"))
                result.add(new Item(name, name, "ggui_bindings.h", "当前工程悬浮窗绑定常量"));
        }
        return result;
    }

    private static String required(JSONObject object, String key) throws Exception {
        String value = object.getString(key).trim();
        if (value.isEmpty() || value.length() > 180) throw new Exception("API 清单字段无效 " + key);
        return value;
    }
}
