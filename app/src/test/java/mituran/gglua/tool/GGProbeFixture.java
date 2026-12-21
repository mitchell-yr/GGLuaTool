package mituran.gglua.tool;

import org.luaj.vm2.Prototype;
import org.luaj.vm2.compiler.DumpState;
import org.luaj.vm2.compiler.LuaC;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

public final class GGProbeFixture {
    private GGProbeFixture() {}

    static byte[] compile(Path source) throws IOException {
        try (InputStream input = Files.newInputStream(source)) {
            Prototype prototype = LuaC.ggInstance.compile(input, "script");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            DumpState.dump(prototype, output, true, 0, true);
            return output.toByteArray();
        }
    }

    public static void main(String[] args) throws IOException {
        Files.write(Path.of(args[1]), compile(Path.of(args[0])));
    }
}
