package mituran.gglua.tool.editor;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LuaParameterTest {
    @Test public void keepsDefaultsTogether() {
        List<LuaParameter> args = LuaParameter.parse(
                "sample(text, label = 'a,b', choices = {1, 2}, flag = false, count = -1)");
        assertEquals(5, args.size());
        assertFalse(args.get(0).optional);
        assertNull(args.get(0).defaultValue);
        assertEquals("'a,b'", args.get(1).defaultValue);
        assertEquals("{1, 2}", args.get(2).defaultValue);
        assertEquals("false", args.get(3).defaultValue);
        assertEquals("-1", args.get(4).defaultValue);
        assertTrue(args.get(4).optional);
    }

    @Test public void nestedOptionalGroupsCanFollowRequiredParameters() {
        List<LuaParameter> args = LuaParameter.parse("debug.getinfo([thread,] f [, what [, options]])");
        assertEquals(4, args.size());
        assertTrue(args.get(0).optional);
        assertEquals("f", args.get(1).name);
        assertFalse(args.get(1).optional);
        assertTrue(args.get(2).optional);
        assertTrue(args.get(3).optional);
    }

    @Test public void optionalMiddleArgumentDoesNotAffectLastArgument() {
        List<LuaParameter> args = LuaParameter.parse("table.insert(list, [pos,] value)");
        assertEquals(3, args.size());
        assertFalse(args.get(0).optional);
        assertTrue(args.get(1).optional);
        assertFalse(args.get(2).optional);
    }

    @Test public void emptyAndVariableArgumentsAreDistinct() {
        assertTrue(LuaParameter.parse("os.clock()").isEmpty());
        List<LuaParameter> args = LuaParameter.parse("io.lines([filename, ...])");
        assertEquals(2, args.size());
        assertEquals("...", args.get(1).name);
        assertTrue(args.get(1).optional);
    }
}
