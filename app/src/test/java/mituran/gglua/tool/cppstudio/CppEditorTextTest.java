package mituran.gglua.tool.cppstudio;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CppEditorTextTest {
    @Test public void commentsOnlyUncommentedLinesAndPreservesIndent() {
        String source = "int a = 1;\n    a++;\n\nnamespace demo {\n";
        assertEquals("// int a = 1;\n    // a++;\n\n// namespace demo {\n",
                CppEditorText.toggleLineComments(source, "\n"));
    }

    @Test public void alreadyCommentedSelectionIsUncommented() {
        String source = "    // int a = 1;\n//x++;\n\n//\n";
        assertEquals("    int a = 1;\nx++;\n\n\n", CppEditorText.toggleLineComments(source, "\n"));
    }

    @Test public void mixedSelectionCommentsEveryNonBlankLineOnce() {
        String source = "// first\n    second();\n\n//third\n";
        assertEquals("// // first\n    // second();\n\n// //third\n",
                CppEditorText.toggleLineComments(source, "\n"));
    }

    @Test public void crlfSeparatorIsPreserved() {
        String source = "int a;\r\nint b;";
        String toggled = CppEditorText.toggleLineComments(source, "\r\n");
        assertEquals("// int a;\r\n// int b;", toggled);
        assertEquals(source, CppEditorText.toggleLineComments(toggled, "\r\n"));
    }

    @Test public void blankOnlySourceIsUntouched() {
        assertEquals("  \n\t\n", CppEditorText.toggleLineComments("  \n\t\n", "\n"));
    }
}
