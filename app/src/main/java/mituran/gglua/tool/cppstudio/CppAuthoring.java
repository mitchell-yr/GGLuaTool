package mituran.gglua.tool.cppstudio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/**
 * Optional, self-describing recipe association stored with a schema-2 module.
 * The raw object is preserved so a project written by a newer recipe version
 * can still be opened, copied or saved without silently dropping its data.
 */
final class CppAuthoring {
    static final String KIND_RECIPE = "recipe";
    static final String KIND_SOURCE = "source";
    static final int RECIPE_VERSION = 1;
    static final String BASE_OFFSET = "base_offset";
    static final String VALUE_SEARCH = "value_search";
    static final String CONTROL = "control";
    static final String SYMBOL = "symbol";
    static final String POINTER_CHAIN = "pointer_chain";

    static final Set<String> RECIPES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            BASE_OFFSET, VALUE_SEARCH, CONTROL, SYMBOL, POINTER_CHAIN)));

    static final int MAX_PARAMETER_BYTES = 64 * 1024;
    static final int MAX_DEPTH = 8;
    static final int MAX_OBJECT_KEYS = 64;
    static final int MAX_ARRAY_ITEMS = 64;
    static final int MAX_KEY_CHARS = 64;
    static final int MAX_STRING_CHARS = 4096;

    final String kind;
    final String recipe;
    final int recipeVersion;
    final JSONObject parameters;
    final String generatedSha256;
    final boolean detached;
    private final JSONObject raw;

    private CppAuthoring(JSONObject source) throws Exception {
        raw = new JSONObject(source.toString());
        kind = requiredString(source, "kind", 16);
        if (!KIND_RECIPE.equals(kind) && !KIND_SOURCE.equals(kind))
            throw new IOException("未知的配方关联类型");
        recipe = source.optString("recipe", "");
        recipeVersion = source.optInt("recipeVersion", 0);
        parameters = source.optJSONObject("parameters");
        generatedSha256 = source.optString("generatedSha256", "");
        Object flag = source.opt("detached");
        if (flag != null && flag != JSONObject.NULL && !(flag instanceof Boolean))
            throw new IOException("配方脱离标记无效");
        detached = Boolean.TRUE.equals(flag);
        if (!KIND_RECIPE.equals(kind)) return;
        if (!recipe.matches("[a-z][a-z0-9_]{0,47}"))
            throw new IOException("配方标识无效");
        if (recipeVersion < 1 || recipeVersion > 1000000)
            throw new IOException("配方版本无效");
        if (parameters == null) throw new IOException("配方参数缺失");
        validateJson(parameters, 0);
        if (!generatedSha256.matches("[0-9a-f]{64}"))
            throw new IOException("生成源码摘要无效");
    }

    /** Builds a new association after the generator produced its exact preview bytes. */
    static CppAuthoring recipe(String recipe, JSONObject parameters, String source)
            throws Exception {
        if (recipe == null || !RECIPES.contains(recipe))
            throw new IOException("不支持的配方标识");
        if (parameters == null || source == null) throw new IOException("配方数据不完整");
        parameters = boundedParameters(parameters);
        JSONObject value = new JSONObject();
        value.put("kind", KIND_RECIPE);
        value.put("recipe", recipe);
        value.put("recipeVersion", RECIPE_VERSION);
        value.put("parameters", new JSONObject(parameters.toString()));
        value.put("generatedSha256", sha256(source));
        value.put("detached", false);
        return new CppAuthoring(value);
    }

    /** Returns null for an explicitly plain source module; rejects unknown kinds. */
    static CppAuthoring fromJson(Object value) throws Exception {
        if (value == null || value == JSONObject.NULL) return null;
        if (!(value instanceof JSONObject)) throw new IOException("模块 authoring 不是对象");
        CppAuthoring parsed = new CppAuthoring((JSONObject) value);
        return KIND_SOURCE.equals(parsed.kind) ? null : parsed;
    }

    boolean supported() {
        return !detached && recipeVersion == RECIPE_VERSION && RECIPES.contains(recipe);
    }

    boolean matches(String currentSourceSha256) {
        return !detached && generatedSha256.equals(currentSourceSha256);
    }

    /** Keeps the record for provenance but disables regeneration and edit protection. */
    CppAuthoring detach() {
        try {
            JSONObject value = new JSONObject(raw.toString());
            value.put("detached", true);
            return new CppAuthoring(value);
        } catch (Exception impossible) {
            throw new AssertionError(impossible);
        }
    }

    CppAuthoring renamed(String name) throws Exception {
        if (!KIND_RECIPE.equals(kind) || detached) return this;
        JSONObject copy = new JSONObject(raw.toString());
        if (parameters.has("name")) {
            JSONObject next = new JSONObject(parameters.toString());
            next.put("name", name);
            copy.put("parameters", next);
        }
        return new CppAuthoring(copy);
    }

    JSONObject toJson() throws Exception {
        try {
            return new JSONObject(raw.toString());
        } catch (RuntimeException failure) {
            throw new IOException("配方关联无法保存", failure);
        }
    }

    static String sha256(String value) throws IOException {
        if (value == null) throw new IOException("源码为空");
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(64);
            for (byte b : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String requiredString(JSONObject value, String key, int maximum) throws IOException {
        Object raw = value.opt(key);
        if (!(raw instanceof String)) throw new IOException("模块 authoring 缺少 " + key);
        String text = (String) raw;
        if (text.length() > maximum) throw new IOException("模块 authoring 字段过长：" + key);
        return text;
    }

    private static void validateJson(Object value, int depth) throws Exception {
        if (depth > MAX_DEPTH) throw new IOException("配方参数嵌套过深");
        if (value == null || value == JSONObject.NULL || value instanceof Boolean) return;
        if (value instanceof String) {
            if (((String) value).length() > MAX_STRING_CHARS)
                throw new IOException("配方参数字符串过长");
            return;
        }
        if (value instanceof Number) {
            double number = ((Number) value).doubleValue();
            if (Double.isNaN(number) || Double.isInfinite(number))
                throw new IOException("配方参数数值无效");
            return;
        }
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            if (object.length() > MAX_OBJECT_KEYS) throw new IOException("配方参数键过多");
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (key.isEmpty() || key.length() > MAX_KEY_CHARS)
                    throw new IOException("配方参数键过长或为空");
                for (int i = 0; i < key.length(); ++i) {
                    char c = key.charAt(i);
                    if (c < 32 || c == 127) throw new IOException("配方参数键包含控制字符");
                }
                validateJson(object.get(key), depth + 1);
            }
            return;
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            if (array.length() > MAX_ARRAY_ITEMS) throw new IOException("配方参数数组过长");
            for (int i = 0; i < array.length(); ++i) validateJson(array.get(i), depth + 1);
            return;
        }
        throw new IOException("配方参数包含不支持的值");
    }

    /** Validates before serialization; bounded by an independent UTF-8 byte limit. */
    static JSONObject boundedParameters(JSONObject parameters) throws Exception {
        if (parameters == null) throw new IOException("配方参数缺失");
        validateJson(parameters, 0);
        if (parameters.toString().getBytes(StandardCharsets.UTF_8).length > MAX_PARAMETER_BYTES)
            throw new IOException("配方参数过大");
        return new JSONObject(parameters.toString());
    }
}
