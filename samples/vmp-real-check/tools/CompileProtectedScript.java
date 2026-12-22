package mituran.gglua.tool;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Compiles the sample with the actual ggtool Local VM exporter used by the app. */
public final class CompileProtectedScript {
    private CompileProtectedScript() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: CompileProtectedScript <source.lua> <out.luac>");
        }
        String source = Files.readString(Path.of(args[0]), StandardCharsets.UTF_8);
        byte[] image = LocalLuaVm.compile(source, Map.of());
        Path output = Path.of(args[1]);
        if (output.getParent() != null) Files.createDirectories(output.getParent());
        Files.write(output, image);
        System.out.println("compiled " + source.length() + " chars -> " + image.length + " bytes: " + output);
    }
}
