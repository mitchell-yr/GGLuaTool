package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class CppApiManifestTest {
    @Test public void extractsApiVersionAndOnlyGeneratedBindingNames() {
        assertEquals(2, CppApiManifest.headerApiVersion("inline constexpr int kApiVersion = 2;"));
        assertEquals(-1, CppApiManifest.headerApiVersion("inline constexpr int other = 2;"));
        assertEquals(2, CppApiManifest.bindings("inline constexpr std::string_view id_speed = \"speed\";\n"
                + "inline constexpr std::string_view event_speed = \"change\";\n"
                + "inline constexpr std::string_view kHeaderVersion = \"1\";").size());
    }

    @Test public void completionReplacementPreservesExistingExpression() {
        String line = "ggui_bindings::id_ + 3";
        CppCompletionEdit.Token token = CppCompletionEdit.at(line, "ggui_bindings::id_".length());
        assertEquals("id_", token.prefix);
        assertEquals("ggui_bindings", token.owner);
        assertEquals("ggui_bindings::id_slider + 3", CppCompletionEdit.apply(line, token, "id_slider"));
    }

    @Test public void completionTokenUnderstandsNamespacesAndEmptyMemberPrefix() {
        CppCompletionEdit.Token qualified = CppCompletionEdit.at("std::vec", 8);
        assertEquals("vec", qualified.prefix);
        assertEquals("std", qualified.owner);

        CppCompletionEdit.Token empty = CppCompletionEdit.at("std::vector::", "std::vector::".length());
        assertEquals("", empty.prefix);
        assertEquals("std::vector", empty.owner);
    }

    @Test public void bundledManifestMatchesBundledSdkHeader() throws Exception {
        JSONObject root = new JSONObject(new String(Files.readAllBytes(
                new File("src/main/assets/cpp_sdk/api_manifest.json").toPath()), StandardCharsets.UTF_8));
        String header = new String(Files.readAllBytes(
                new File("src/main/assets/cpp_sdk/ggtool.h").toPath()), StandardCharsets.UTF_8);
        String search = new String(Files.readAllBytes(
                new File("src/main/assets/cpp_sdk/ggsearch.h").toPath()), StandardCharsets.UTF_8);
        String host = new String(Files.readAllBytes(
                new File("src/main/assets/cpp_sdk/gghost.h").toPath()), StandardCharsets.UTF_8);
        assertEquals(root.getInt("sdkApiVersion"), CppApiManifest.headerApiVersion(header));
        assertEquals(root.getInt("searchApiVersion"), CppApiManifest.searchHeaderApiVersion(search));
        assertEquals(root.getInt("hostApiVersion"), CppApiManifest.hostHeaderApiVersion(host));
        assertTrue(CppApiManifest.isHostCompatible(root.getInt("hostApiVersion"),
                CppApiManifest.hostHeaderApiVersion(host)));
        assertTrue(root.getJSONArray("items").toString().contains("ggsearch.h"));
        assertTrue(root.getJSONArray("items").toString().contains("gghost.h"));
        assertTrue(root.getJSONArray("items").length() > 0);
    }

    @Test public void manifestRejectsInvalidSchemaAndDuplicateLabelsAndDegradesOnVersionMismatch() throws Exception {
        assertTrue(CppApiManifest.isCompatible(2, 2));
        assertFalse(CppApiManifest.isCompatible(2, 1));
        assertFalse(CppApiManifest.isCompatible(2, -1));
        assertTrue(CppApiManifest.isSearchCompatible(1, 1));
        assertFalse(CppApiManifest.isSearchCompatible(1, 0));
        assertEquals(1, CppApiManifest.searchHeaderApiVersion("inline constexpr int kSearchApiVersion = 1;"));
        assertEquals(-1, CppApiManifest.searchHeaderApiVersion("inline constexpr int kApiVersion = 2;"));
        assertEquals(1, CppApiManifest.hostHeaderApiVersion("inline constexpr int kHostApiVersion = 1;"));
        assertFalse(CppApiManifest.isHostCompatible(1, 0));
        try { CppApiManifest.parse("{\"schema\":9,\"sdkApiVersion\":2,\"items\":[]}"); fail(); }
        catch (Exception expected) { assertTrue(expected.getMessage().contains("结构")); }
        try {
            CppApiManifest.parse("{\"schema\":1,\"sdkApiVersion\":2,\"items\":["
                    + "{\"label\":\"x\",\"insert\":\"x\",\"header\":\"ggtool.h\",\"detail\":\"x\"},"
                    + "{\"label\":\"x\",\"insert\":\"x\",\"header\":\"ggtool.h\",\"detail\":\"x\"}]} ");
            fail("duplicate labels must be rejected");
        } catch (Exception expected) { assertTrue(expected.getMessage().contains("重复")); }
    }
}
