package mituran.gglua.tool.cppstudio;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.Assert.*;

/** M4B storage contract: opt-in schema 2, backup, bounds, forward compatibility and detach. */
public class CppAuthoringTest {
    private static final String CODE = "#include \"ggtool.h\"\nGG_MODULE(run)\n";
    private static final String CODE_NEXT = "#include \"ggtool.h\"\n// regenerated v2\nGG_MODULE(run)\n";
    private static final byte[] HEADER = "#pragma once\ninline constexpr int kApiVersion = 1;\n"
            .getBytes(StandardCharsets.UTF_8);

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private JSONObject params(String name) throws Exception {
        return new JSONObject().put("name", name).put("library", "libvmpfixture.so")
                .put("moduleOffset", "0x3B0C").put("newValue", "0x12345678")
                .put("expectedEnabled", true).put("expectedValue", "888")
                .put("type", "u32").put("control", new JSONObject().put("timing", ""));
    }

    private CppProject.Module saveRecipe(CppProject project, String name, String code, JSONObject params)
            throws Exception {
        if (!new File(project.includeDir, "ggui.h").isFile()) project.createHeader("ggui.h");
        CppAuthoring authoring = CppAuthoring.recipe(CppAuthoring.BASE_OFFSET, params, code);
        return CppRecipeFiles.save(project, name, code, null, null, HEADER, 0, "", null, authoring);
    }

    private static byte[] bytes(File file) throws IOException { return Files.readAllBytes(file.toPath()); }

    @Test public void ordinaryProjectsStaySchemaOneAndRecipeSaveUpgradesWithExactBackup() throws Exception {
        CppProject plain = CppProject.open(tmp.newFolder());
        assertEquals(1, plain.schema());
        plain.addSourceModule("普通源码");
        JSONObject root = new JSONObject(CppProject.readText(new File(plain.dir, CppProject.CONFIG)));
        assertEquals(1, root.getInt("schema"));
        assertFalse(new File(plain.dir, CppProject.SCHEMA1_BACKUP).exists());

        CppProject project = CppProject.open(tmp.newFolder());
        byte[] legacy = bytes(new File(project.dir, CppProject.CONFIG));
        CppProject.Module module = saveRecipe(project, "持久化基址", CODE, params("持久化基址"));
        assertEquals(2, project.schema());
        assertNotNull(module.authoring);
        assertTrue(module.authoring.supported());
        assertEquals(CppAuthoring.RECIPE_VERSION, module.authoring.recipeVersion);
        assertEquals(CppAuthoring.sha256(CODE), module.authoring.generatedSha256);
        assertArrayEquals(legacy, bytes(new File(project.dir, CppProject.SCHEMA1_BACKUP)));

        JSONObject saved = new JSONObject(CppProject.readText(new File(project.dir, CppProject.CONFIG)));
        assertEquals(2, saved.getInt("schema"));
        JSONObject stored = saved.getJSONArray("modules").getJSONObject(1).getJSONObject("authoring");
        assertEquals("recipe", stored.getString("kind"));
        assertEquals(CppAuthoring.BASE_OFFSET, stored.getString("recipe"));
        assertEquals(1, stored.getInt("recipeVersion"));
        assertEquals("libvmpfixture.so", stored.getJSONObject("parameters").getString("library"));
        assertFalse(stored.getBoolean("detached"));

        CppProject reopened = CppProject.openExisting(project.dir);
        CppProject.Module again = reopened.byId(module.id);
        assertNotNull(again.authoring);
        assertEquals(CppAuthoring.BASE_OFFSET, again.authoring.recipe);
        assertEquals("0x3B0C", again.authoring.parameters.getString("moduleOffset"));
        assertEquals(CODE, CppProject.readText(reopened.source(again)));
        reopened.overlay.title = "unrelated project edit";
        reopened.save();
        assertEquals(2, reopened.schema());
        assertArrayEquals(legacy, bytes(new File(project.dir, CppProject.SCHEMA1_BACKUP)));
    }

    @Test public void headerEditChangesBuildInputsButNotGeneratedSourceDigest() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module module = saveRecipe(project, "仅头文件变化", CODE, params("仅头文件变化"));
        String generated = module.authoring.generatedSha256;
        String before = CppBuildInputs.pack(project, module).digest;
        CppProject.writeText(new File(project.includeDir, "common.h"), "#pragma once\n// changed header\n");
        CppProject reopened = CppProject.openExisting(project.dir);
        CppProject.Module again = reopened.byId(module.id);
        String after = CppBuildInputs.pack(reopened, again).digest;
        assertNotEquals(before, after);
        assertTrue(again.authoring.matches(CppProject.sha256(reopened.source(again))));
        assertEquals(generated, again.authoring.generatedSha256);
        assertTrue(again.authoring.supported());
    }

    @Test public void detachKeepsFilesAndSchemaButDisablesGeneration() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module module = saveRecipe(project, "可脱离配方", CODE, params("可脱离配方"));
        File artifact = project.artifact(module);
        Files.write(artifact.toPath(), new byte[]{9, 8, 7});
        module.sha256 = CppProject.sha256(artifact);
        project.save();
        byte[] source = bytes(project.source(module));
        byte[] header = bytes(new File(project.includeDir, CppMemorySdk.SCRIPT));
        byte[] artifactBytes = bytes(artifact);

        project.detachRecipe(module);
        CppProject reopened = CppProject.openExisting(project.dir);
        CppProject.Module again = reopened.byId(module.id);
        assertEquals(2, reopened.schema());
        assertNotNull(again.authoring);
        assertTrue(again.authoring.detached);
        assertFalse(again.authoring.supported());
        assertFalse(again.authoring.matches(CppAuthoring.sha256(CODE)));
        assertArrayEquals(source, bytes(reopened.source(again)));
        assertArrayEquals(header, bytes(new File(reopened.includeDir, CppMemorySdk.SCRIPT)));
        assertArrayEquals(artifactBytes, bytes(reopened.artifact(again)));
        // Detach is idempotent and a later unrelated save must not downgrade the project.
        reopened.detachRecipe(again);
        reopened.overlay.title = "still schema 2";
        reopened.save();
        assertEquals(2, CppProject.openExisting(project.dir).schema());
    }

    @Test public void unknownRecipeVersionAndFutureFieldsSurviveLoadRenameAndSave() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module module = saveRecipe(project, "未来版本", CODE, params("未来版本"));
        File config = new File(project.dir, CppProject.CONFIG);
        JSONObject root = new JSONObject(CppProject.readText(config));
        JSONObject authoring = root.getJSONArray("modules").getJSONObject(1).getJSONObject("authoring");
        authoring.put("recipeVersion", 99).put("futureField", new JSONObject().put("keep", true));
        CppProject.writeText(config, root.toString(2));

        CppProject reopened = CppProject.openExisting(project.dir);
        CppProject.Module again = reopened.byId(module.id);
        assertEquals(99, again.authoring.recipeVersion);
        assertFalse(again.authoring.supported());
        reopened.rename(again, "未来版本改名");
        String output = CppProject.readText(config);
        JSONObject stored = new JSONObject(output).getJSONArray("modules").getJSONObject(1)
                .getJSONObject("authoring");
        assertEquals(99, stored.getInt("recipeVersion"));
        assertEquals("未来版本改名", stored.getJSONObject("parameters").getString("name"));
        assertTrue(stored.getJSONObject("futureField").getBoolean("keep"));
        assertTrue(new File(project.dir, CppProject.SCHEMA1_BACKUP).isFile());
    }

    @Test public void rejectsOverlargeOrMalformedAuthoringWithoutTouchingProject() throws Exception {
        JSONObject many = new JSONObject();
        for (int i = 0; i < 65; ++i) many.put("k" + i, i);
        assertThrows(IOException.class, () -> CppAuthoring.boundedParameters(many));
        assertThrows(IOException.class, () -> CppAuthoring.boundedParameters(
                new JSONObject().put("x".repeat(65), true)));
        assertThrows(IOException.class, () -> CppAuthoring.boundedParameters(
                new JSONObject().put("x", "a".repeat(CppAuthoring.MAX_STRING_CHARS + 1))));
        JSONArray array = new JSONArray();
        for (int i = 0; i < 65; ++i) array.put(i);
        assertThrows(IOException.class, () -> CppAuthoring.boundedParameters(
                new JSONObject().put("array", array)));
        JSONObject nested = new JSONObject();
        for (int i = 0; i <= CppAuthoring.MAX_DEPTH; ++i)
            nested = new JSONObject().put("n", nested);
        final JSONObject deep = nested;
        assertThrows(IOException.class, () -> CppAuthoring.boundedParameters(new JSONObject().put("root", deep)));
        JSONObject large = new JSONObject();
        for (int i = 0; i < 20; ++i) large.put("s" + i, "a".repeat(4000));
        assertThrows(IOException.class, () -> CppAuthoring.boundedParameters(large));
        assertThrows(IOException.class, () -> CppAuthoring.recipe("unknown_recipe", new JSONObject(), CODE));
        assertThrows(IOException.class, () -> CppAuthoring.fromJson(
                new JSONObject().put("kind", "recipe").put("recipe", "base_offset")
                        .put("recipeVersion", 1).put("parameters", new JSONObject())
                        .put("generatedSha256", "not-a-digest")));
        assertThrows(IOException.class, () -> CppAuthoring.fromJson(
                new JSONObject().put("kind", "unexpected")));
    }

    @Test public void newerProjectSchemaFailsExplicitlyWithoutWriting() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        File config = new File(project.dir, CppProject.CONFIG);
        JSONObject root = new JSONObject(CppProject.readText(config));
        root.put("schema", 3).put("futureProjectField", true);
        CppProject.writeText(config, root.toString(2));
        byte[] before = bytes(config);
        IOException error = assertThrows(IOException.class, () -> CppProject.openExisting(project.dir));
        assertTrue(error.getMessage().contains("更新版本"));
        assertTrue(error.getMessage().contains("schema 3"));
        assertTrue(error.getMessage().contains("未被修改"));
        assertArrayEquals(before, bytes(config));
    }

    @Test public void schemaOneWithRecipeAssociationIsRejectedUnchanged() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        saveRecipe(project, "待降级", CODE, params("待降级"));
        File config = new File(project.dir, CppProject.CONFIG);
        JSONObject root = new JSONObject(CppProject.readText(config));
        root.put("schema", 1);
        CppProject.writeText(config, root.toString(2));
        byte[] before = bytes(config);
        IOException error = assertThrows(IOException.class, () -> CppProject.openExisting(project.dir));
        assertTrue(error.getMessage().contains("schema 1"));
        assertArrayEquals(before, bytes(config));
    }

    @Test public void failedOverwriteRestoresOldSourceAndAssociationAndRetrySucceeds() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module module = saveRecipe(project, "可覆盖配方", CODE, params("可覆盖配方"));
        CppProject reopened = CppProject.openExisting(project.dir);
        CppProject.Module target = reopened.byId(module.id);
        byte[] oldSource = bytes(reopened.source(target));
        CppAuthoring oldAuthoring = target.authoring;
        String version = CppRecipeFiles.targetVersion(reopened, target);
        CppAuthoring next = CppAuthoring.recipe(CppAuthoring.BASE_OFFSET, params("可覆盖配方"), CODE_NEXT);
        File occupied = new File(reopened.dir, CppProject.CONFIG + ".pending");
        assertTrue(occupied.mkdir());
        try {
            assertThrows(IOException.class, () -> CppRecipeFiles.save(reopened, "可覆盖配方", CODE_NEXT,
                    module.id, version, HEADER, 0, "", null, next));
        } finally {
            assertTrue(occupied.isDirectory());
            Files.delete(occupied.toPath());
        }
        assertEquals(oldAuthoring.generatedSha256, target.authoring.generatedSha256);
        assertArrayEquals(oldSource, bytes(reopened.source(target)));
        CppProject afterFailure = CppProject.openExisting(reopened.dir);
        assertEquals(oldAuthoring.generatedSha256, afterFailure.byId(module.id).authoring.generatedSha256);
        assertEquals(CODE, CppProject.readText(afterFailure.source(afterFailure.byId(module.id))));

        CppRecipeFiles.save(reopened, "可覆盖配方", CODE_NEXT, module.id, version, HEADER, 0, "", null, next);
        CppProject afterRetry = CppProject.openExisting(reopened.dir);
        CppProject.Module saved = afterRetry.byId(module.id);
        assertEquals(CppAuthoring.sha256(CODE_NEXT), saved.authoring.generatedSha256);
        assertEquals(CODE_NEXT, CppProject.readText(afterRetry.source(saved)));
    }

    @Test public void importedOrLinkedModulesNeverPretendToBeRecipes() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module recipe = saveRecipe(project, "配方原模块", CODE, params("配方原模块"));
        CppProject.Module imported = project.addImportModule("导入补丁");
        imported.origin = "imported";
        project.save();
        project.linkExistingSource(imported, recipe, false);
        assertNull(imported.authoring);
        project.unlinkSource(imported);
        assertNull(imported.authoring);
        JSONObject root = new JSONObject(CppProject.readText(new File(project.dir, CppProject.CONFIG)));
        JSONObject importedJson = root.getJSONArray("modules").getJSONObject(2);
        assertFalse(importedJson.has("authoring"));
        assertEquals("imported", importedJson.getString("origin"));
        CppProject after = CppProject.openExisting(project.dir);
        assertNull(after.byId(imported.id).authoring);
        assertNotNull(after.byId(recipe.id).authoring);
    }

    @Test public void removingRecipeRemovesAssociationAndKeepsSourceFile() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module module = saveRecipe(project, "删除配方", CODE, params("删除配方"));
        File source = project.source(module);
        project.removeModule(module);
        assertTrue(source.isFile());
        JSONObject root = new JSONObject(CppProject.readText(new File(project.dir, CppProject.CONFIG)));
        assertEquals(1, root.getJSONArray("modules").length());
        assertEquals(2, root.getInt("schema"));
    }

    @Test public void sourceAndLibraryExportsCarryRecipeParameters() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module module = saveRecipe(project, "导出配方", CODE, params("导出配方"));
        Files.write(project.artifact(module).toPath(), new byte[]{1, 2, 3});
        module.sha256 = CppProject.sha256(project.artifact(module));
        project.save();
        File sourceZip = new File(tmp.getRoot(), "sources.zip");
        CppExporter.exportSources(project, sourceZip);
        JSONObject sources = zipJson(sourceZip, "cpp_export.json");
        JSONObject sourceRecord = null;
        for (int i = 0; i < sources.getJSONArray("modulesWithSource").length(); ++i) {
            JSONObject candidate = sources.getJSONArray("modulesWithSource").getJSONObject(i);
            if ("导出配方".equals(candidate.optString("module"))) sourceRecord = candidate;
        }
        assertNotNull(sourceRecord);
        JSONObject sourceAuth = sourceRecord.getJSONObject("authoring");
        assertEquals(CppAuthoring.BASE_OFFSET, sourceAuth.getString("recipe"));
        assertEquals("libvmpfixture.so", sourceAuth.getJSONObject("parameters").getString("library"));

        File libraryZip = new File(tmp.getRoot(), "libraries.zip");
        // The exporter only copies an existing artifact and records its bytes; no load is involved.
        CppExporter.exportLibraries(project, libraryZip);
        JSONObject libraries = zipJson(libraryZip, "cpp_libraries.json");
        JSONObject libraryRecord = libraries.getJSONArray("modules").getJSONObject(0);
        JSONObject extraAuth = libraryRecord.getJSONObject("authoring");
        assertEquals(CppAuthoring.sha256(CODE), extraAuth.getString("generatedSha256"));
        assertEquals("0x12345678", extraAuth.getJSONObject("parameters").getString("newValue"));
    }

    @Test public void legacySchemaOneOnlyReaderRejectsSchemaTwoWithoutChangingBytes() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        saveRecipe(project, "旧版本兼容门", CODE, params("旧版本兼容门"));
        File config = new File(project.dir, CppProject.CONFIG);
        byte[] before = bytes(config);
        // The pre-M4B reader accepted only schema 1 and threw before either editing or saving.
        JSONObject legacyView = new JSONObject(CppProject.readText(config));
        IOException error = assertThrows(IOException.class, () -> {
            if (legacyView.optInt("schema", 0) != 1) throw new IOException("不支持的 C++ 项目版本");
        });
        assertTrue(error.getMessage().contains("不支持"));
        assertEquals(CppAuthoring.BASE_OFFSET, legacyView.getJSONArray("modules").getJSONObject(1)
                .getJSONObject("authoring").getString("recipe"));
        assertArrayEquals(before, bytes(config));
    }

    private static JSONObject zipJson(File zipFile, String entry) throws Exception {
        try (ZipFile zip = new ZipFile(zipFile)) {
            ZipEntry file = zip.getEntry(entry);
            assertNotNull(entry, file);
            try (java.io.InputStream input = zip.getInputStream(file)) {
                byte[] bytes = input.readAllBytes();
                return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            }
        }
    }
}
