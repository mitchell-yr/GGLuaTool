package mituran.gglua.tool;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;
import mituran.gglua.tool.LuaEncryptionModule.Group;

/** 导出选项只保存稳定 ID，列表顺序由枚举决定。 */
final class ExportOptions {
    private static final String PREFIX = "GGLUA/1:";
    private static final int MAX_LENGTH = 4096;
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]*");

    private ExportOptions() {}

    static EnumSet<EncryptionOption> defaults() {
        return EnumSet.of(EncryptionOption.STRING_ENCRYPT);
    }

    static void toggle(EnumSet<EncryptionOption> selected, EncryptionOption option) {
        if (!option.isAvailable() || selected.remove(option)) return;
        if (option == EncryptionOption.LOCAL_VM) selected.clear();
        else selected.remove(EncryptionOption.LOCAL_VM);
        selected.add(option);
    }

    private static void validate(Set<EncryptionOption> selected) {
        if (selected.contains(EncryptionOption.LOCAL_VM) && selected.size() > 1)
            throw new IllegalArgumentException("本地 VM 保护不能与其他加密项同时使用");
    }

    static Set<String> ids(Set<EncryptionOption> selected) {
        Set<String> ids = new LinkedHashSet<>();
        for (EncryptionOption option : EncryptionOption.values()) {
            if (option.isAvailable() && selected.contains(option)) ids.add(option.id);
        }
        return ids;
    }

    /** 旧版本保存的选项可能已经下线。只有从未保存过时才使用默认值。 */
    static EnumSet<EncryptionOption> restore(Set<String> ids) {
        if (ids == null) return defaults();
        EnumSet<EncryptionOption> selected = EnumSet.noneOf(EncryptionOption.class);
        for (EncryptionOption option : EncryptionOption.values()) {
            if (option.isAvailable() && ids.contains(option.id)) selected.add(option);
        }
        return selected;
    }

    static List<EncryptionOption> filter(Group group, String query, boolean selectedOnly,
                                         Set<EncryptionOption> selected) {
        List<EncryptionOption> matches = new ArrayList<>();
        String needle = normalize(query);
        for (EncryptionOption option : EncryptionOption.values()) {
            if (group != null && option.group != group) continue;
            if (selectedOnly && (!option.isAvailable() || !selected.contains(option))) continue;
            if (needle.isEmpty() || normalize(option.getName()).contains(needle)
                    || normalize(option.getDescription()).contains(needle)
                    || normalize(option.group.title).contains(needle)
                    || normalize(option.id).contains(needle)) {
                matches.add(option);
            }
        }
        return matches;
    }

    private static String normalize(String text) {
        return text == null ? "" : SPACES.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
    }

    static String summary(Set<EncryptionOption> selected) {
        List<EncryptionOption> options = filter(null, "", true, selected);
        if (options.isEmpty()) return "尚未选择加密项";
        String names = options.get(0).getName();
        if (options.size() == 1) return names;
        names += "、" + options.get(1).getName();
        return options.size() == 2 ? names : names + " 等 " + options.size() + " 项";
    }

    static String encode(Set<EncryptionOption> selected) {
        if (selected == null || selected.isEmpty()) throw new IllegalArgumentException("请先选择加密项");
        validate(selected);
        Set<String> ids = ids(selected);
        if (ids.size() != selected.size()) throw new IllegalArgumentException("配置含有不可用的选项");
        String text = PREFIX + String.join(",", ids);
        checkLength(text);
        return text;
    }

    /** 外部配置必须完整匹配当前版本的可用选项，不允许只导入一部分。 */
    static EnumSet<EncryptionOption> decode(String text) {
        if (text == null) throw new IllegalArgumentException("请粘贴配置");
        checkLength(text);
        String input = text.trim();
        if (text.indexOf('\0') >= 0) throw new IllegalArgumentException("配置含有无效字符");
        if (input.isEmpty()) throw new IllegalArgumentException("请粘贴配置");
        if (!input.startsWith(PREFIX)) throw new IllegalArgumentException("配置格式或版本不支持");
        String body = input.substring(PREFIX.length());
        if (body.isEmpty()) throw new IllegalArgumentException("配置中没有加密项");
        Set<String> ids = new LinkedHashSet<>();
        for (String id : body.split(",", -1)) {
            if (!ID.matcher(id).matches()) throw new IllegalArgumentException("配置中的选项格式有误");
            if (!ids.add(id)) throw new IllegalArgumentException("配置中有重复选项");
        }
        EnumSet<EncryptionOption> selected = restore(ids);
        if (selected.size() != ids.size()) throw new IllegalArgumentException("配置含有未知或不可用的选项");
        validate(selected);
        return selected;
    }

    private static void checkLength(String text) {
        if (text.length() > MAX_LENGTH) throw new IllegalArgumentException("配置过长，请检查粘贴内容");
    }
}
