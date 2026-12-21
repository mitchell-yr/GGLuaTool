package mituran.gglua.tool;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import mituran.gglua.tool.storage.SafeFileWriter;

/** Snapshots contain the working tree. They never contain older snapshots. */
final class ProjectVersions {
    private static File history(File project) throws IOException {
        File history = new File(project, ProjectStore.HISTORY);
        if (Files.isSymbolicLink(history.toPath())) throw new IOException("版本目录无效");
        return history;
    }

    static List<File> list(File project) throws IOException {
        List<File> result = new ArrayList<>();
        File folder = history(project);
        if (folder.exists()) for (File f : ProjectStore.children(folder)) {
            if (f.isDirectory() && f.getName().matches("[0-9]{13}")) result.add(f);
        }
        result.sort(Comparator.comparing(File::getName).reversed());
        return result;
    }

    static File snapshot(File project) throws IOException {
        if (!new File(project,"project_info.json").isFile()) throw new IOException("缺少项目描述");
        File history = history(project);
        ProjectStore.ensure(history);
        File staging = Files.createTempDirectory(history.toPath(),".save-").toFile();
        try {
            ProjectArchive.copy(project,staging,ProjectArchive.Mode.SNAPSHOT);
            long now = System.currentTimeMillis();
            File target;
            do target = new File(history,Long.toString(now++)); while (target.exists());
            Files.move(staging.toPath(),target.toPath());
            return target;
        } finally { ProjectStore.cleanup(staging); }
    }

    private static void validate(File project, File version) throws IOException {
        if (!history(project).equals(version.getParentFile()) || !version.getName().matches("[0-9]{13}")
                || Files.isSymbolicLink(version.toPath()) || !new File(version,"project_info.json").isFile())
            throw new IOException("版本无效或已删除");
    }

    private static Set<String> paths(File root) throws IOException {
        Set<String> paths = new TreeSet<>();
        ProjectArchive.walk(root,ProjectArchive.Mode.SNAPSHOT,(file,path) -> {
            if (file.isFile()) paths.add(path);
        });
        return paths;
    }

    private static boolean equal(File current, File old) throws IOException {
        if (current.length() != old.length()) return false;
        try (InputStream a = new BufferedInputStream(new FileInputStream(current));
             InputStream b = new BufferedInputStream(new FileInputStream(old))) {
            byte[] x = new byte[32768], y = new byte[x.length];
            while (true) {
                int n = a.read(x);
                if (n != b.read(y)) return false;
                if (n == -1) return true;
                for (int i=0;i<n;i++) if (x[i] != y[i]) return false;
            }
        }
    }

    static String compare(File project, File version) throws IOException {
        validate(project,version);
        Set<String> current = paths(project), old = paths(version);
        Set<String> all = new TreeSet<>(current);
        all.addAll(old);
        StringBuilder summary = new StringBuilder(), details = new StringBuilder();
        int changed = 0;
        for (String path : all) {
            File a = new File(project,path), b = new File(version,path);
            boolean both = current.contains(path) && old.contains(path);
            if (both && equal(a,b)) continue;
            changed++;
            if (changed > 100) continue;
            summary.append(both ? "修改  " : current.contains(path) ? "新增  " : "移除  ").append(path).append('\n');
            if (both && path.matches("(?i).*\\.(lua|cpp|h|hpp|json|txt|md|c)") && a.length()+b.length()<262144
                    && details.length()<16000) {
                try {
                    String diff = LuaDocument.compare(LuaDocument.read(a),LuaDocument.read(b));
                    details.append("\n").append(path).append('\n').append(diff,0,Math.min(4096,diff.length()));
                    if (diff.length()>4096) details.append("\n… 节选\n");
                } catch (java.nio.charset.CharacterCodingException binary) { /* file summary only */ }
            }
        }
        if (changed == 0) return "当前项目与此版本相同";
        return "当前项目相对此版本变动 " + changed + " 个文件" + (changed>100 ? "（前 100 项）" : "")
                + "\n\n" + summary + details;
    }

    static void restore(ProjectStore store, File project, File version) throws IOException {
        validate(project,version);
        if (!ProjectStore.child(store.projects,project.getName()).equals(project))
            throw new IOException("项目路径无效");
        snapshot(project);
        File staging = Files.createTempDirectory(store.projects.toPath(),".restore-").toFile();
        try {
            ProjectArchive.copy(version,staging,ProjectArchive.Mode.SNAPSHOT);
            File versions = history(staging);
            ProjectStore.ensure(versions);
            ProjectArchive.copy(history(project),versions,ProjectArchive.Mode.BACKUP);
            for (File f : ProjectStore.children(project)) {
                if (f.isFile() && ProjectArchive.backup(f.getName()))
                    SafeFileWriter.copyAtomic(f,new File(staging,f.getName()));
            }
            File backups = new File(project,".module-backups");
            if (backups.isDirectory()) {
                File saved = new File(staging,".module-backups");
                ProjectStore.ensure(saved);
                ProjectArchive.copy(backups,saved,ProjectArchive.Mode.BACKUP);
            }
            ProjectStore.setKey(staging,ProjectStore.key(project));
            // A failed swap or process interruption leaves the original accessible in the recycle bin.
            File original = store.recycle(project);
            try {
                Files.move(staging.toPath(),project.toPath());
            } catch (IOException | RuntimeException failure) {
                try { store.restore(original); }
                catch (IOException rollback) {
                    throw new IOException("切换失败，请从回收站恢复原项目", rollback);
                }
                throw failure;
            }
            ProjectStore.cleanup(original);
            original.getParentFile().delete();
        } finally { ProjectStore.cleanup(staging); }
    }

    static void delete(File project, File version) throws IOException {
        validate(project,version);
        ProjectStore.removeTree(version);
    }
}
