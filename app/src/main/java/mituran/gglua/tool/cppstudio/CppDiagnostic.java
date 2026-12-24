package mituran.gglua.tool.cppstudio;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses only normalized compiler-package paths and maps them to known project files. */
final class CppDiagnostic {
    private static final Pattern ERROR = Pattern.compile(
            "(?m)^((?:src/plugin\\.cpp|include/[A-Za-z0-9_./-]+)):([1-9][0-9]{0,7}):([1-9][0-9]{0,7}): (?:fatal )?error:");
    private static final Pattern USER_NOTE = Pattern.compile(
            "(?m)^src/plugin\\.cpp:([1-9][0-9]{0,7}):([1-9][0-9]{0,7}): note:");

    final String path;
    final String header;
    final int line, column;

    private CppDiagnostic(String path, String header, int line, int column) {
        this.path = path; this.header = header; this.line = line; this.column = column;
    }

    static List<CppDiagnostic> all(String output, CppProject project, CppProject.Module module) {
        List<CppDiagnostic> result = new ArrayList<>();
        if (output == null || project == null || module == null || !module.hasSource()) return result;
        Matcher match = ERROR.matcher(output);
        while (match.find() && result.size() < 32) {
            String logged = match.group(1);
            if (logged.contains("..") || logged.contains("//") || logged.contains("\\")) continue;
            String header = null;
            String path;
            int line = parsePosition(match.group(2)), column = parsePosition(match.group(3));
            if ("src/plugin.cpp".equals(logged)) path = module.source;
            else {
                header = logged.substring("include/".length());
                Matcher followingError = ERROR.matcher(output);
                int nextError = followingError.find(match.end()) ? followingError.start() : output.length();
                Matcher note = USER_NOTE.matcher(output);
                note.region(match.end(), nextError);
                if (note.find()) {
                    path = module.source;
                    header = null;
                    line = parsePosition(note.group(1));
                    column = parsePosition(note.group(2));
                } else {
                    try {
                        File root = project.includeDir.getCanonicalFile();
                        File target = new File(root, header).getCanonicalFile();
                        if (!target.getPath().startsWith(root.getPath() + File.separator) || !target.isFile()) continue;
                        path = header;
                    } catch (Exception unsafe) { continue; }
                }
            }
            if (line < 1 || column < 1) continue;
            boolean duplicate = false;
            for (CppDiagnostic old : result)
                if (old.path.equals(path) && old.line == line && old.column == column) { duplicate = true; break; }
            if (!duplicate) result.add(new CppDiagnostic(path, header, line, column));
        }
        return result;
    }

    static CppDiagnostic first(String output) {
        Matcher match = ERROR.matcher(output == null ? "" : output);
        if (!match.find()) return null;
        String path = match.group(1);
        if (path.contains("..") || path.contains("//") || path.contains("\\")) return null;
        String header = path.startsWith("include/") ? path.substring("include/".length()) : null;
        return new CppDiagnostic(header == null ? path.substring("src/".length()) : header,
                header, parsePosition(match.group(2)), parsePosition(match.group(3)));
    }

    private static int parsePosition(String value) {
        try { return Integer.parseInt(value); } catch (Exception ignored) { return -1; }
    }

}
