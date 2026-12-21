package mituran.gglua.tool;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;

/** Only user-maintained fields travel with a project. Recent activity is kept on-device. */
final class ProjectInfo {
    static List<String> tags(String input) {
        Set<String> tags = new LinkedHashSet<>();
        for (String tag : input.split("[,，、\\s]+")) if (!tag.isEmpty()) tags.add(tag);
        return new ArrayList<>(tags);
    }

    static JSONObject read(File project) throws Exception {
        File file = new File(project,"project_info.json");
        if (file.length() > 1024 * 1024) throw new IOException("项目描述过大");
        return new JSONObject(LuaDocument.read(file));
    }

    static void classify(File project, String group, String tags) throws Exception {
        JSONObject info = read(project);
        info.put("group",group.trim());
        if (tags != null) info.put("tags",String.join(" ",tags(tags)));
        LuaDocument.write(new File(project,"project_info.json"),info.toString());
    }

    static File copy(ProjectStore store, File source) throws Exception {
        String name = ProjectStore.available(store.projects,source.getName()+" 副本").getName();
        return store.create(name, target -> {
            ProjectArchive.copy(source,target,ProjectArchive.Mode.BACKUP);
            JSONObject info = read(target);
            long now = System.currentTimeMillis();
            info.put("createdAt",now).put("lastModified",now);
            LuaDocument.write(new File(target,"project_info.json"),info.toString());
        });
    }

    long bytes, lines;
    int sources, files;

    static ProjectInfo measure(File project) throws IOException {
        ProjectInfo stats = new ProjectInfo();
        ProjectArchive.walk(project,ProjectArchive.Mode.BACKUP,(file,relative) -> {
            if (!file.isFile()) return;
            stats.files++;
            stats.bytes += file.length();
            if (relative.startsWith(ProjectStore.HISTORY + "/") || ProjectArchive.backup(file.getName())) return;
            if (!relative.matches("(?i).+\\.(lua|cpp|h|hpp|c)") && !relative.equals("code.json")) return;
            stats.sources++;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file),StandardCharsets.UTF_8))) {
                while (reader.readLine() != null) stats.lines++;
            }
        });
        return stats;
    }
}
