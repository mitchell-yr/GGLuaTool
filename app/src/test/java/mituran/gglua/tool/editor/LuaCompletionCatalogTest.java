package mituran.gglua.tool.editor;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import mituran.gglua.tool.VisualLuaScriptEditor.luaksh.CodeBlockType;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LuaCompletionCatalogTest {

    @Test
    public void includesEveryGameGuardianFunctionFromVisualEditor() {
        Set<String> actual = new HashSet<>();
        for (LuaCompletionCatalog.Entry entry : LuaCompletionCatalog.ggMembers("")) {
            if (entry.callable) actual.add("gg." + entry.label);
        }
        for (CodeBlockType type : CodeBlockType.values()) {
            if (type.getDisplayName().startsWith("gg.")) {
                assertTrue("Missing completion for " + type.getDisplayName(),
                        actual.contains(type.getDisplayName()));
            }
        }
    }

    @Test
    public void compactSummariesAreSeparateFromExpandableSignatures() {
        for (LuaCompletionCatalog.Entry entry : LuaCompletionCatalog.ggMembers("")) {
            assertFalse(entry.label, entry.summary.trim().isEmpty());
            assertFalse(entry.label, entry.summary.contains("("));
            if (!entry.callable) {
                assertEquals("常量", entry.summary);
                assertNull(entry.signature);
            } else if (entry.signature != null) {
                assertTrue(entry.label, entry.signature.startsWith("gg." + entry.label + "("));
                assertTrue(entry.label, entry.signature.endsWith(")"));
            }
        }
        LuaCompletionCatalog.Entry search = LuaCompletionCatalog.ggMembers("searchN").get(0);
        assertEquals("搜索数值", search.summary);
        assertTrue(search.signature.contains("type = gg.TYPE_AUTO"));
        assertEquals("获取结果", LuaCompletionCatalog.ggMembers("getResults").get(0).summary);
    }

    @Test
    public void filtersGgMembersByPrefixAndCamelCaseInitials() {
        List<LuaCompletionCatalog.Entry> search = LuaCompletionCatalog.ggMembers("sea");
        assertTrue(search.stream().anyMatch(item -> item.label.equals("searchNumber")));
        assertTrue(search.stream().anyMatch(item -> item.label.equals("searchAddress")));
        assertFalse(search.stream().anyMatch(item -> item.label.startsWith("TYPE_")));

        List<LuaCompletionCatalog.Entry> camelCase = LuaCompletionCatalog.ggMembers("sN");
        assertTrue(camelCase.stream().anyMatch(item -> item.label.equals("searchNumber")));
    }

    @Test
    public void includesCommonTypesRegionsAndSigns() {
        List<LuaCompletionCatalog.Entry> types = LuaCompletionCatalog.ggMembers("TYPE_");
        assertTrue(types.stream().anyMatch(item -> item.label.equals("TYPE_DWORD")));
        assertTrue(types.stream().anyMatch(item -> item.label.equals("TYPE_FLOAT")));
        assertTrue(LuaCompletionCatalog.ggMembers("REGION_").stream()
                .anyMatch(item -> item.label.equals("REGION_ANONYMOUS")));
        assertTrue(LuaCompletionCatalog.ggMembers("SIGN_").stream()
                .anyMatch(item -> item.label.equals("SIGN_EQUAL")));
        assertTrue(LuaCompletionCatalog.ggMembers("SIGN_FUZZY_").stream()
                .anyMatch(item -> item.label.equals("SIGN_FUZZY_NOT_EQUAL")));
        assertTrue(LuaCompletionCatalog.ggMembers("REGION_V").stream()
                .anyMatch(item -> item.label.equals("REGION_VIDEO")));
    }

    @Test
    public void recognizesOnlyGgMemberAccessAtCursor() {
        assertEquals("", LuaCompletionCatalog.ggMemberPrefix("gg.", 3));
        assertEquals("sea", LuaCompletionCatalog.ggMemberPrefix("gg.sea", 6));
        assertEquals("set", LuaCompletionCatalog.ggMemberPrefix("local gg = {}; gg.set", 21));
        assertNull(LuaCompletionCatalog.ggMemberPrefix("xgg.sea", 7));
        assertNull(LuaCompletionCatalog.ggMemberPrefix("gg.search.sea", 13));
        assertNull(LuaCompletionCatalog.ggMemberPrefix("print(\"gg.sea\")", 13));
        assertNull(LuaCompletionCatalog.ggMemberPrefix("-- gg.sea", 9));
        assertNull(LuaCompletionCatalog.ggMemberPrefix("print('open); gg.sea", 20));
    }

    @Test
    public void methodEntriesInsertUsefulCallTemplates() {
        LuaCompletionCatalog.Entry search = LuaCompletionCatalog.ggMembers("searchN").stream()
                .filter(item -> item.label.equals("searchNumber")).findFirst().orElse(null);
        assertNotNull(search);
        assertEquals("searchNumber(\"\", gg.TYPE_AUTO)", search.insertion);
        assertEquals(search.insertion.indexOf("\"") + 1, search.cursorOffset);
        assertTrue(search.detail.contains("text, type = gg.TYPE_AUTO"));

        LuaCompletionCatalog.Entry fuzzy = LuaCompletionCatalog.ggMembers("searchF").stream()
                .filter(item -> item.label.equals("searchFuzzy")).findFirst().orElse(null);
        assertNotNull(fuzzy);
        assertTrue(fuzzy.detail.contains("difference = '0', sign = gg.SIGN_FUZZY_EQUAL"));

        LuaCompletionCatalog.Entry results = LuaCompletionCatalog.ggMembers("getResults").stream()
                .filter(item -> item.label.equals("getResults")).findFirst().orElse(null);
        assertNotNull(results);
        assertTrue(results.detail.contains("valueMin = nil, valueMax = nil"));
        assertFalse(results.detail.contains("state = 0"));

        LuaCompletionCatalog.Entry constant = LuaCompletionCatalog.ggMembers("TYPE_D").stream()
                .filter(item -> item.label.equals("TYPE_DWORD")).findFirst().orElse(null);
        assertNotNull(constant);
        assertEquals("TYPE_DWORD", constant.insertion);
        assertFalse(constant.callable);

        LuaCompletionCatalog.Entry makeRequest = LuaCompletionCatalog.ggMembers("makeRequest").stream()
                .filter(item -> item.label.equals("makeRequest")).findFirst().orElse(null);
        assertNotNull(makeRequest);
        assertFalse(makeRequest.detail.contains("method ="));
    }

    @Test
    public void onlySuggestNamesFromCodeAndSkipTheWordUnderTheCaret() {
        Set<String> names = new HashSet<>();
        String line = "local customCounter = 'customText'; customCu -- customHidden";
        LuaCompletionCatalog.scanLine(line, line.indexOf(" --"), "custom", names);
        assertEquals(1, names.size());
        assertTrue(names.contains("customCounter"));
        assertNull(query("local s = ']]' --[[ io."));
    }

    @Test
    public void allLuaKeywordsArePlainAndHaveDescriptions() {
        String[] expected = ("and break do else elseif end false for function goto if in local nil "
                + "not or repeat return then true until while").split(" ");
        for (String word : expected) {
            LuaCompletionCatalog.Entry entry = LuaBuiltins.global(word);
            assertNotNull(word, entry);
            assertEquals(LuaCompletionCatalog.Kind.KEYWORD, entry.kind);
            assertEquals(word, entry.insertion);
            assertEquals(word.length(), entry.cursorOffset);
            assertFalse(entry.summary.isEmpty());
            assertNull(entry.signature);
        }
    }

    @Test
    public void libraryMembersAreScopedAndRespectGgRestrictions() {
        String[] examples = {"io.open", "os.date", "math.pow", "string.format", "table.insert",
                "utf8.len", "bit32.band", "package.path", "debug.traceback", "gg.alert"};
        for (String example : examples) {
            String name = example.substring(example.indexOf('.') + 1);
            assertTrue(example, query(example).members().stream().anyMatch(entry -> name.equals(entry.label)));
        }
        assertNull(LuaBuiltins.global("coroutine"));
        assertNull(query("coroutine."));
        assertTrue(query("io.popen").members().isEmpty());
        assertTrue(query("os.execute").members().isEmpty());
        assertTrue(query("io.searchN").members().isEmpty());
        assertTrue(query("gg.open").members().isEmpty());
        assertEquals("open", query("local f = io . op").members().get(0).label);
        assertEquals("io", query("return x .. io.").library);
        assertNull(query("object.io."));
        assertNull(query("myio."));
        assertNull(query("print('io.op"));
        assertNull(query("-- if"));
        assertNull(query("[=[string.fo"));
        assertEquals("en", query("  en").prefix);
        assertEquals("op", LuaCompletionCatalog.query("io.op()", 5).prefix);
    }

    @Test
    public void libraryFieldsDoNotInsertParenthesesAndFunctionsHaveSignatures() {
        for (String name : LuaCompletionCatalog.luaWords()) {
            if (LuaBuiltins.global(name).kind != LuaCompletionCatalog.Kind.MODULE || name.equals("gg")) continue;
            Set<String> seen = new HashSet<>();
            for (LuaCompletionCatalog.Entry entry : query(name + ".").members()) {
                assertTrue(name + "." + entry.label, seen.add(entry.label));
                assertFalse(entry.summary.isEmpty());
                assertTrue(entry.cursorOffset <= entry.insertion.length());
                if (entry.callable) {
                    assertTrue(entry.signature.startsWith(name + "." + entry.label + "("));
                    assertTrue(entry.insertion.endsWith(")"));
                } else {
                    assertEquals(entry.label, entry.insertion);
                    assertNull(entry.signature);
                }
            }
            assertFalse(name, seen.isEmpty());
        }
        assertEquals("open(\"\")", query("io.op").members().get(0).insertion);
        assertEquals("pi", query("math.pi").members().get(0).insertion);
    }

    private static LuaCompletionCatalog.Query query(String text) {
        return LuaCompletionCatalog.query(text, text.length());
    }

    @Test
    public void luaKeywordSetContainsLanguageAndGameGuardianGlobals() {
        Set<String> words = new HashSet<>();
        for (String word : LuaCompletionCatalog.luaWords()) words.add(word);
        assertTrue(words.contains("function"));
        assertTrue(words.contains("local"));
        assertTrue(words.contains("pairs"));
        assertTrue(words.contains("table"));
        assertTrue(words.contains("gg"));
    }
}
