package mituran.gglua.tool;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.jse.JsePlatform;

/** Exercises the real compiler with the opt-in ordinary-build downgrade. */
public class VmpFallbackExportTest {
    @Rule public TemporaryFolder work = new TemporaryFolder();

    private static final String SOURCE = """
            local hits = vmp.searchGroup("1121;555;79;888", gg.TYPE_DWORD)
            local written = vmp.editAll(hits, 777, gg.TYPE_DWORD)
            return #hits, written, peek(hits[1].address, gg.TYPE_DWORD)
            """;

    @Test
    public void ordinaryExportRequiresConsentAndProducesNothingWithoutIt() throws Exception {
        java.io.File dir = work.newFolder("project");
        java.io.File main = new java.io.File(dir, "main.lua");
        write(main, SOURCE);
        BuildOutputLogManager logs = new BuildOutputLogManager();

        java.io.File result = new LuaCompiler(logs).export(dir, "blocked.luac", "main.lua",
                SOURCE, false, false, EnumSet.noneOf(LuaEncryptionModule.EncryptionOption.class));

        assertNull(result);
        assertFalse(new java.io.File(dir, "blocked.luac").exists());
        assertEquals("never write the source back", SOURCE, read(main));
    }

    @Test
    public void agreedBytecodeExportRunsOrdinaryGgCallsAndLeavesSourceAlone() throws Exception {
        java.io.File dir = work.newFolder("project");
        java.io.File main = new java.io.File(dir, "main.lua");
        write(main, SOURCE);
        BuildOutputLogManager logs = new BuildOutputLogManager();

        java.io.File result = new LuaCompiler(logs).export(dir, "plain.luac", "main.lua",
                SOURCE, false, false, EnumSet.noneOf(LuaEncryptionModule.EncryptionOption.class), true);

        assertNotNull(result);
        assertTrue(result.isFile());
        assertEquals("original document must stay byte-for-byte unchanged",
                SOURCE, read(main));

        Globals g = mock();
        sequence(g, 0x10000000L, 1121, 555, 79, 888);
        Varargs out = g.load(new ByteArrayInputStream(Files.readAllBytes(result.toPath())),
                "@exported", "b", g).invoke();
        assertEquals(1, out.toint(1));
        assertEquals(1, out.toint(2));
        assertEquals(777, out.toint(3));
        assertTrue(g.get("vmp").istable());
        assertTrue(calls(g).contains("searchNumber(1121;555;79;888,4)"));
    }

    @Test
    public void agreedEncryptedExportAlsoUsesTheCompileTimeFallback() throws Exception {
        java.io.File dir = work.newFolder("project");
        java.io.File main = new java.io.File(dir, "main.lua");
        write(main, SOURCE);
        BuildOutputLogManager logs = new BuildOutputLogManager();
        for (var option : List.of(LuaEncryptionModule.EncryptionOption.STRING_ENCRYPT,
                LuaEncryptionModule.EncryptionOption.VARIABLE_OBFUSCATE)) {
            java.io.File result = new LuaCompiler(logs).export(dir, "encrypted_" + option.id + ".luac",
                    "main.lua", SOURCE, false, true, EnumSet.of(option), true);

            assertNotNull(option.name(), result);
            assertTrue(option.name(), result.isFile());
            assertEquals(SOURCE, read(main));

            Globals g = mock();
            sequence(g, 0x10000000L, 1121, 555, 79, 888);
            Varargs out = g.load(new ByteArrayInputStream(Files.readAllBytes(result.toPath())),
                    "@exported", "b", g).invoke();
            assertEquals(option.name(), 1, out.toint(1));
            assertEquals(option.name(), 1, out.toint(2));
            assertEquals(option.name(), 777, out.toint(3));
            assertTrue(option.name(), calls(g).contains("searchNumber(1121;555;79;888,4)"));
        }
    }

    @Test
    public void bundledPackageKeepsTheOriginalLuaTextButRunsTheDowngradedBytecode() throws Exception {
        java.io.File dir = work.newFolder("project");
        java.io.File modules = new java.io.File(dir, "modules");
        assertTrue(modules.mkdir());
        String helper = "local M = {}\nfunction M.run() return vmp.searchGroup(\"1121;555;79;888\", gg.TYPE_DWORD) end\nreturn M\n";
        write(new java.io.File(modules, "helper.lua"), helper);
        String mainSource = "local h = require(\"helper\")\nlocal hits = h.run()\nreturn #hits\n";
        write(new java.io.File(dir, "main.lua"), mainSource);
        assertTrue("module-only vmp use must be detected", VmpFallback.uses(dir, mainSource));

        BuildOutputLogManager logs = new BuildOutputLogManager();
        java.io.File result = new LuaCompiler(logs).export(dir, "bundle.zip", "main.lua",
                mainSource, true, false, EnumSet.noneOf(LuaEncryptionModule.EncryptionOption.class), true);

        assertNotNull(result);
        assertEquals(mainSource, read(new java.io.File(dir, "main.lua")));
        assertEquals(helper, read(new java.io.File(modules, "helper.lua")));
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(result)) {
            java.util.zip.ZipEntry sourceEntry = zip.getEntry("main_source.lua");
            assertNotNull(sourceEntry);
            String packageSource = new String(zip.getInputStream(sourceEntry).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue("the plaintext copy still contains the author's vmp calls", packageSource.contains("vmp.searchGroup"));
            java.util.zip.ZipEntry bytecode = zip.getEntry("main_compiled.luac");
            assertNotNull(bytecode);
            Globals g = mock();
            sequence(g, 0x10000000L, 1121, 555, 79, 888);
            Varargs out = g.load(new ByteArrayInputStream(zip.getInputStream(bytecode).readAllBytes()),
                    "@bundled", "b", g).invoke();
            assertEquals(1, out.toint(1));
            assertTrue(calls(g).contains("searchNumber(1121;555;79;888,4)"));
        }
    }

    @Test
    public void theOtherAvailableOrdinaryOptionsAlsoAcceptTheFallback() throws Exception {
        java.io.File dir = work.newFolder("options");
        java.io.File main = new java.io.File(dir, "main.lua");
        write(main, SOURCE);
        BuildOutputLogManager logs = new BuildOutputLogManager();
        for (var option : List.of(
                LuaEncryptionModule.EncryptionOption.ANTI_LOG,
                LuaEncryptionModule.EncryptionOption.ANTI_UNLUAC,
                LuaEncryptionModule.EncryptionOption.ANTI_LOAD,
                LuaEncryptionModule.EncryptionOption.CONTROL_FLOW)) {
            java.io.File result = new LuaCompiler(logs).export(dir, "option_" + option.id + ".luac",
                    "main.lua", SOURCE, false, true, EnumSet.of(option), true);
            assertNotNull(option.name(), result);
            assertTrue(option.name(), result.isFile());
            assertEquals(SOURCE, read(main));
        }
    }

    private static Globals mock() throws IOException {
        Globals g = JsePlatform.standardGlobals();
        String text;
        try (var in = VmpFallbackExportTest.class.getResourceAsStream("/gg_local_vm_hardening_mock.lua")) {
            assertNotNull(in);
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        g.load(text, "@mock").call();
        return g;
    }

    private static void write(java.io.File file, String text) throws IOException {
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(java.io.File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static void poke(Globals g, long address, int value) {
        g.get("poke").invoke(LuaValue.valueOf(address), LuaValue.valueOf(4), LuaValue.valueOf(value));
    }

    private static void sequence(Globals g, long base, int... values) {
        for (int i = 0; i < values.length; i++) poke(g, base + 4L * i, values[i]);
    }

    private static List<String> calls(Globals g) {
        LuaValue values = g.get("calls");
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= values.length(); i++) out.add(values.get(i).tojstring());
        return out;
    }
}
