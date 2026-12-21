package mituran.gglua.tool;

import mituran.gglua.tool.luaTool.LuaSyntaxChecker;
import org.junit.Test;
import static org.junit.Assert.*;

public class LuaDiagnosticsTest {
    private final LuaSyntaxChecker checker = new LuaSyntaxChecker();

    @Test public void onlyCompilesAndAcceptsGgOperators() {
        assertTrue(checker.checkSyntax("error('do not execute')\nreturn (33 // 2) & 7").isValid());
    }

    @Test public void locatesErrorsEvenWhenSourceContainsColons() {
        LuaSyntaxChecker.CheckResult issue = checker.checkSyntax("local s='abc:99:'\nlocal = 4");
        assertFalse(issue.isValid());
        assertEquals(2, issue.getErrorLine());
        assertTrue(issue.getErrorMessage().contains("\n"));
    }
}
