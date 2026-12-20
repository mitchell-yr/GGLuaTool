package mituran.gglua.tool.VisualLuaScriptEditor.luaksh;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static mituran.gglua.tool.VisualLuaScriptEditor.luaksh.CodeBlockType.*;
import static org.junit.Assert.*;

public class BlockRowsTest {
    private final List<CodeBlock> blocks = new ArrayList<>();
    private BlockRows model(CodeBlockType... types) {
        for (CodeBlockType t : types) blocks.add(new CodeBlock(t, "", 0));
        return new BlockRows(blocks);
    }

    @Test public void revealNestedErrorWithoutChangingSource() {
        BlockRows rows = model(MAIN_START, FOR, IF, PRINT, ELSE, PRINT, END, END, RETURN);
        rows.folded.add(blocks.get(1));
        rows.folded.add(blocks.get(2));
        rows.rebuild();
        assertEquals(Arrays.asList(1,8), rows.visible);
        assertEquals(4, rows.reveal(5));
        assertEquals(9, blocks.size());
        assertEquals(7, rows.endOf(1));
    }

    @Test public void moveCompleteBranchesOnly() {
        BlockRows rows = model(FUNCTION_START, IF, PRINT, ELSE, PRINT, END, RETURN);
        rows.selected = blocks.get(2);
        assertFalse(rows.move(true));
        rows.selected = blocks.get(1);
        assertFalse(rows.move(false));
        assertTrue(rows.move(true));
        assertEquals(RETURN, blocks.get(1).getType());
        assertEquals(6, rows.endOf(2));
        assertTrue(rows.move(false));
        assertEquals(RETURN, blocks.get(6).getType());
    }

    @Test public void incompleteScopeCannotHideTrailingCode() {
        BlockRows rows = model(MAIN_START, IF, PRINT, RETURN);
        rows.folded.add(blocks.get(1));
        rows.rebuild();
        assertEquals(Arrays.asList(1,2,3), rows.visible);
    }
}
