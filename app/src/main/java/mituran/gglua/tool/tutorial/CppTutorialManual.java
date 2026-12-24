package mituran.gglua.tool.tutorial;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads the app-managed copy of the C++ authoring manual.
 *
 * <p>The Markdown asset is generated from {@code docs/cpp-scripting-tutorial.md}
 * by {@code tools/sync_cpp_tutorial.py}. Only repository-relative links are
 * flattened for the in-app reader; the technical content and code stay in sync.
 * Every level-two heading becomes one chapter. Headings inside fenced code
 * blocks are ignored so C++ snippets are never split.</p>
 */
final class CppTutorialManual {
    static final String ASSET = "GGtutorial/cpp/manual.md";
    static final String TITLE = "C++ 模块编写教程";
    static final String INTRO_TITLE = "开始之前";

    private CppTutorialManual() {}

    static List<TutorialChapter> load(Context context) throws IOException {
        try (InputStream input = context.getAssets().open(ASSET)) {
            return split(readText(input));
        }
    }

    static String readText(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    static List<TutorialChapter> split(String manual) {
        String source = manual.replace("\r\n", "\n").replace('\r', '\n');
        List<TutorialChapter> chapters = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        String title = INTRO_TITLE;
        Fence fence = null;
        int start = 0;
        while (start <= source.length()) {
            int end = source.indexOf('\n', start);
            String line = end < 0 ? source.substring(start) : source.substring(start, end);
            if (fence == null && line.startsWith("## ")) {
                addChapter(chapters, title, body);
                title = cleanTitle(line.substring(3));
                body.setLength(0);
            }
            body.append(line);
            if (end >= 0) body.append('\n');
            if (fence == null) {
                fence = Fence.opening(line);
            } else if (fence.closes(line)) {
                fence = null;
            }
            if (end < 0) break;
            start = end + 1;
        }
        addChapter(chapters, title, body);
        return chapters;
    }

    private static void addChapter(List<TutorialChapter> chapters, String title,
                                   StringBuilder body) {
        String content = body.toString().trim();
        if (!content.isEmpty()) chapters.add(new TutorialChapter(title, content));
    }

    private static String cleanTitle(String heading) {
        String title = heading.replace("`", "").replaceFirst("^[0-9]+(?:\\.[0-9]+)*\\.?\\s+", "");
        return title.isEmpty() ? TITLE : title.trim();
    }

    private static final class Fence {
        final char marker;
        final int length;

        Fence(char marker, int length) {
            this.marker = marker;
            this.length = length;
        }

        static Fence opening(String line) {
            int at = indent(line);
            if (at >= line.length()) return null;
            char marker = line.charAt(at);
            if (marker != '`' && marker != '~') return null;
            int end = at;
            while (end < line.length() && line.charAt(end) == marker) ++end;
            return end - at >= 3 ? new Fence(marker, end - at) : null;
        }

        boolean closes(String line) {
            int at = indent(line);
            int end = at;
            while (end < line.length() && line.charAt(end) == marker) ++end;
            return end - at >= length && line.substring(end).trim().isEmpty();
        }

        private static int indent(String line) {
            int i = 0;
            while (i < line.length() && i < 3 && line.charAt(i) == ' ') ++i;
            return i;
        }
    }
}
