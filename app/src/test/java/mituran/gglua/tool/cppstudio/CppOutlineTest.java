package mituran.gglua.tool.cppstudio;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CppOutlineTest {
    private static List<String> names(List<CppOutline.Entry> entries) {
        List<String> result = new ArrayList<>();
        for (CppOutline.Entry entry : entries) result.add(entry.name);
        return result;
    }

    @Test public void outlinesFunctionsAndTypesInSourceOrder() {
        String source = String.join("\n",
                "#include <string>",
                "",
                "namespace demo {",
                "struct Point {",
                "    int x;",
                "};",
                "",
                "class Widget final : public Base {",
                "public:",
                "    Widget();",
                "    std::uint32_t value(int x) const {",
                "        if (x > 0) {",
                "            return x;",
                "        }",
                "        return 0;",
                "    }",
                "};",
                "",
                "static bool helper(const std::string &text) {",
                "    return !text.empty();",
                "}",
                "}",
                "",
                "int gg_user_entry(const std::string &input, std::string &output) {",
                "    output = input;",
                "    return 0;",
                "}",
                "");
        List<CppOutline.Entry> entries = CppOutline.parse(source);
        assertEquals(List.of("Point", "Widget", "value", "helper", "gg_user_entry"), names(entries));
        assertEquals(CppOutline.TYPE, entries.get(0).kind);
        assertEquals(CppOutline.TYPE, entries.get(1).kind);
        assertEquals(CppOutline.FUNCTION, entries.get(2).kind);
        assertEquals(11, entries.get(2).line);
        assertEquals(24, entries.get(4).line);
        assertTrue(entries.get(4).label().contains("gg_user_entry"));
        assertTrue(entries.get(4).label().contains("24"));
    }

    @Test public void commentsStringsAndCharactersNeverCreateRows() {
        String source = String.join("\n",
                "// int fake() {",
                "/*",
                "void alsoFake() {",
                "}",
                "*/",
                "const char *s = \"int stringFake() {\";",
                "char brace = '{';",
                "int real() {",
                "    int n = 1'000;",
                "    return n;",
                "}",
                "");
        assertEquals(List.of("real"), names(CppOutline.parse(source)));
        assertEquals(8, CppOutline.parse(source).get(0).line);
    }

    @Test public void templatesNamespaceQualifiedNamesAndTrailingReturn() {
        String source = String.join("\n",
                "template <typename T>",
                "auto twice(T value) -> T {",
                "    return value + value;",
                "}",
                "",
                "std::size_t demo::Registry::count() const noexcept {",
                "    return items.size();",
                "}",
                "");
        assertEquals(List.of("twice", "demo::Registry::count"), names(CppOutline.parse(source)));
    }

    @Test public void controlFlowIsNotPartOfTheOutline() {
        String source = String.join("\n",
                "void run(int n) {",
                "    if (n > 0) {",
                "        while (n--) {",
                "            n = n / 2;",
                "        }",
                "    } else {",
                "        for (int i = 0; i < 3; i++) {",
                "            n += i;",
                "        }",
                "    }",
                "    switch (n) {",
                "    default: break;",
                "    }",
                "}",
                "");
        assertEquals(List.of("run"), names(CppOutline.parse(source)));
    }

    @Test public void emptyAndOversizedSourcesAreSafe() {
        assertTrue(CppOutline.parse("").isEmpty());
        assertTrue(CppOutline.parse(null).isEmpty());
        assertTrue(CppOutline.parse("#include <string>\n").isEmpty());
        StringBuilder huge = new StringBuilder(1100000);
        huge.append("int onlyOne() {\n");
        while (huge.length() < 1100000) huge.append("// padding\n");
        assertTrue(CppOutline.parse(huge.toString()).isEmpty());
        assertFalse(names(CppOutline.parse("int x = 1;\n")).contains("x"));
    }
}
