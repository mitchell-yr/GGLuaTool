package mituran.gglua.tool.tutorial;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CppTutorialManualTest {
    private static String readUtf8(Path file) throws Exception {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test public void packagedPreviewMatchesCompiledExampleAndOfflineGuide() throws Exception {
        Path app = Files.isDirectory(Path.of("src/main/assets")) ? Path.of(".") : Path.of("app");
        Path assets = app.resolve("src/main/assets");
        String manual = readUtf8(assets.resolve(CppTutorialManual.ASSET));
        String preview = readUtf8(assets.resolve("cpp_sdk/examples/ui_preview.cpp")).trim();
        assertEquals(readUtf8(app.resolve("../samples/cpp-authoring/ui_preview.cpp")).trim(), preview);
        List<TutorialChapter> chapters = CppTutorialManual.split(manual);
        TutorialChapter quick = chapters.get(1);
        assertTrue(quick.getTitle().contains("ggtool.h"));
        assertTrue(quick.getContent().contains("```cpp\n" + preview + "\n```"));
        assertTrue(quick.getContent().contains("创建回显示例"));
        assertTrue(quick.getContent().contains("按提示排查"));
        String recipe = readUtf8(app.resolve("../samples/cpp-authoring/recipe/base_offset.cpp")).trim();
        assertTrue(chapters.get(2).getContent().contains("```cpp\n" + recipe + "\n```"));
        assertEquals(readUtf8(app.resolve("../samples/cpp-authoring/script_minimal.cpp")).trim(),
                readUtf8(assets.resolve("cpp_sdk/examples/minimal.cpp")).trim());
        assertEquals("相关文件", chapters.get(chapters.size() - 1).getTitle());
    }

    @Test
    public void splitsOnlyOutsideFencesAndCleansChapterTitles() {
        String manual = "# 手册\n\n前言\n\n"
                + "## 0. 先看懂\n\n正文\n\n### 子标题\n\n"
                + "```cpp\n## 代码里的标题\nint x = 1;\n```\n\n"
                + "   ```text\n## 列表里的代码标题\n   ```\n\n"
                + "## 2. 使用 `ggmemory.h`\n\n尾章\n\n"
                + "## 相关文件\n\n路径\n";
        List<TutorialChapter> chapters = CppTutorialManual.split(manual);

        assertEquals(4, chapters.size());
        assertEquals("开始之前", chapters.get(0).getTitle());
        assertTrue(chapters.get(0).getContent().startsWith("# 手册"));
        assertEquals("先看懂", chapters.get(1).getTitle());
        assertTrue(chapters.get(1).getContent().contains("### 子标题"));
        assertTrue(chapters.get(1).getContent().contains("## 代码里的标题"));
        assertTrue(chapters.get(1).getContent().contains("## 列表里的代码标题"));
        assertFalse(chapters.get(1).getContent().contains("## 2. 使用"));
        assertEquals("使用 ggmemory.h", chapters.get(2).getTitle());
        assertTrue(chapters.get(2).getContent().startsWith("## 2. 使用 `ggmemory.h`"));
        assertEquals("相关文件", chapters.get(3).getTitle());
    }

    @Test
    public void normalizesLineEndingsAndAcceptsLongerClosingFences() {
        String manual = "# 手册\r\n\r\n介绍\r\n\r\n"
                + "````cpp\r\n## 代码里的标题\r\nint x = 1;\r\n````\r\n";
        List<TutorialChapter> chapters = CppTutorialManual.split(manual);

        assertEquals(1, chapters.size());
        assertFalse(chapters.get(0).getContent().contains("\r"));
        assertTrue(chapters.get(0).getContent().contains("## 代码里的标题"));
        assertTrue(CppTutorialManual.split("").isEmpty());
    }
}
