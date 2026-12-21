package mituran.gglua.tool;

import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.luaj.vm2.Globals;

/** A project has one entry script and optional, flat modules/<identifier>.lua files. */
final class LuaModules {
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "and break do else elseif end false for function goto if in local nil not or repeat return then true until while _G package string math io os debug coroutine utf8 bit32 table gg".split(" ")));

    static boolean valid(String name) {
        return name != null && name.matches("[a-zA-Z_][a-zA-Z0-9_]{0,63}") && !RESERVED.contains(name);
    }

    static File resolve(File project,String name) throws IOException {
        if (!valid(name)) throw new IOException("请使用字母、数字和下划线，避开关键字、内置库和数字开头");
        File folder = ProjectStore.child(project,"modules");
        return ProjectStore.child(folder,name + ".lua");
    }

    static File create(File project,String name) throws IOException {
        File file = resolve(project,name);
        ProjectStore.ensure(file.getParentFile());
        return NewOutput.publish(file.getParentFile(),file.getName(),".lua",
                out -> out.write("local M = {}\n\nreturn M\n".getBytes(StandardCharsets.UTF_8)));
    }

    static List<String> list(File project) throws IOException {
        File dir = ProjectStore.child(project,"modules");
        List<String> names = new ArrayList<>();
        if (dir.isDirectory()) for (File f : ProjectStore.children(dir)) {
            String file = f.getName();
            if (!f.isFile() || !file.endsWith(".lua")) continue;
            String name = file.substring(0,file.length()-4);
            if (valid(name)) names.add(name);
        }
        Collections.sort(names);
        return names;
    }

    static String load(File project,String name) throws IOException {
        return LuaDocument.read(resolve(project,name));
    }

    // Preload separately for local runs so the entry's diagnostic line numbers stay unchanged.
    static void install(Globals globals,File project) throws IOException {
        for (String name : list(project)) {
            globals.get("package").get("preload").set(name,
                    globals.load(load(project,name),"@modules/" + name + ".lua"));
        }
    }

    // Exports and external runners have no access to the private project directory.
    static String bundle(File project,String source) throws IOException {
        StringBuilder result = new StringBuilder();
        for (String name : list(project)) {
            result.append("package.preload[\"").append(name).append("\"] = function(...)\n")
                    .append(load(project,name)).append("\nend\n");
        }
        return result.length() == 0 ? source : result.append(source).toString();
    }

    static String documentKey(File source) throws IOException {
        File parent = source.getParentFile();
        if (!"modules".equals(parent.getName()) || new File(parent,"project_info.json").isFile())
            return ProjectStore.key(parent);
        return ProjectStore.key(parent.getParentFile()) + "-" + source.getName();
    }

    static File history(File source) {
        File parent = source.getParentFile();
        if ("modules".equals(parent.getName()) && !new File(parent,"project_info.json").isFile())
            return new File(parent.getParentFile(),".module-backups/" + source.getName());
        return parent;
    }
}
