package mituran.gglua.tool.cppstudio;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Optional host differential test. Only the fixed fixtures below may execute. */
public final class LuaCppExecutionTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static final String CASES = """
            function sum(n)
              local s=0
              for i=1,n do s=s+i end
              return s
            end
            function classify(x)
              if x < 0 then return "负数" elseif x == 0 then return [[零]] else return "正数" end
            end
            function test(a,b)
              return (a*b > 0 or b <= 2) and not (a == 0)
            end
            function nested()
              local n=0
              for i=4,2,-1 do
                for j=i,4 do
                  local j=j+1
                  n=n+j
                end
              end
              return n
            end
            function ops(a,b) return 1+3*a/b-7+8*3 end
            function shadow()
              local x=3
              do local x=x+3 x=x+4 end
              return x
            end
            function bytes() return #"你好" end
            function alias(n)
              local x=0
              for i=1,n do i=i+1 x=x+i end
              return x
            end
            function literal() return [=[
            中文 "long"\\string]=] end
            function bounded(n,step)
              local x=0
              for i=1,n,step do x=x+i end
              return x
            end
            """;

    @Test public void compiledModulesMatchLuaAndRejectInvalidInput() throws Exception {
        Assume.assumeTrue("Set GGTOOL_TEST_CPP=1 to enable the g++ host check",
                "1".equals(System.getenv("GGTOOL_TEST_CPP")));
        StringBuilder code = new StringBuilder("#include <iostream>\n");
        var functions = GgLuaCppConverter.findFunctions(CASES);
        assertEquals(10, functions.size());
        for (var function : functions) {
            var module = GgLuaCppConverter.convert(function);
            assertTrue(module.report(), module.runnable());
            code.append("#define gg_user_entry entry_").append(function.name()).append('\n')
                    .append(module.cppSource()).append("#undef gg_user_entry\n");
        }
        var greeting = GgLuaCppConverter.convert(GgLuaCppConverter.findFunctions(
                "function greet() local msg='你好' gg.toast(msg) end").get(0)).redirectToast();
        assertTrue(greeting.report(), greeting.runnable());
        code.append(greeting.cppSource());
        code.append("int main() {\nstd::string out;\n");
        String[] examples = {"sum 5", "sum 0", "classify -1", "classify 0", "classify 2",
                "test -1 3", "test 0 2", "test 1 3", "nested", "ops 7 2", "shadow", "bytes",
                "alias 4", "literal", "bounded 6 2"};
        var lua = JsePlatform.standardGlobals();
        lua.load(CASES, "calculation-only").call();
        for (String example : examples) {
            String[] args = example.split(" ", 2);
            String input = args.length > 1 ? args[1] : "";
            code.append("if (entry_").append(args[0]).append("(\"").append(input)
                    .append("\",out)!=0) return 1;\nstd::cout << out << '\\n';\n");
        }
        code.append("""
                if (entry_sum("", out)!=1 || entry_sum("1 2", out)!=1 || entry_sum("abc", out)!=1) return 2;
                if (entry_bounded("3 0", out)!=2 || entry_bounded("1000001 1", out)!=2) return 3;
                if (entry_ops("1 0", out)!=2) return 4;
                if (gg_user_entry("", out)!=0 || out != u8"你好") return 5;
                }
                """);
        File source = folder.newFile("generated.cpp");
        Files.write(source.toPath(), code.toString().getBytes(StandardCharsets.UTF_8));
        File binary = new File(folder.getRoot(), "test-module.exe");
        run("g++", "-std=c++17", "-Wall", "-Wextra", "-Werror", source.getAbsolutePath(),
                "-o", binary.getAbsolutePath());
        String[] outputs = run(binary.getAbsolutePath()).split("\\R");
        assertEquals(examples.length, outputs.length);
        for (int i = 0; i < outputs.length; i++) {
            String[] args = examples[i].split(" ", 2);
            String params = args.length > 1 ? args[1].replace(' ', ',') : "";
            var expected = lua.load("return " + args[0] + "(" + params + ")").call();
            if (expected.isnumber()) assertEquals(examples[i], expected.todouble(),
                    Double.parseDouble(outputs[i]), 0.0);
            else assertEquals(examples[i], expected.tojstring(), outputs[i]);
        }
    }

    @Test public void generatedMemoryModulesAreSyntacticallyValidCpp() throws Exception {
        Assume.assumeTrue("Set GGTOOL_TEST_CPP=1 to enable the g++ syntax check",
                "1".equals(System.getenv("GGTOOL_TEST_CPP")));
        String lua;
        try (var stream = getClass().getResourceAsStream("/gglua_conversion_cases.lua")) {
            assertNotNull(stream);
            lua = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        var functions = GgLuaCppConverter.findFunctions(lua);
        assertEquals(4, functions.size());
        for (var function : functions) {
            var conversion = GgLuaCppConverter.convert(function);
            assertTrue(conversion.report(), conversion.runnable());
            File source = new File(folder.getRoot(), "gglua-" + function.name() + ".cpp");
            Files.write(source.toPath(), conversion.cppSource().getBytes(StandardCharsets.UTF_8));
            run("g++", "-std=c++17", "-Wall", "-Wextra", "-Werror", "-fsyntax-only",
                    "-I", "src/main/assets/cpp_sdk", source.getAbsolutePath());
        }
    }

    private String run(String... command) throws Exception {
        File log = folder.newFile();
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Timed out running " + command[0]);
        }
        String result = new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
        assertEquals(result, 0, process.exitValue());
        return result;
    }
}
