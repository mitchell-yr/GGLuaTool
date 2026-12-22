package mituran.gglua.tool;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;

import static mituran.gglua.tool.LuaEncryptionModule.EncryptionOption.*;
import static org.junit.Assert.*;

public class ExportOptionsTest {
    @Test public void storedSelectionDistinguishesMissingFromExplicitlyEmpty() {
        ExportOptions.defaults().clear();
        assertEquals(EnumSet.of(STRING_ENCRYPT), ExportOptions.restore(null));
        assertTrue(ExportOptions.restore(Collections.emptySet()).isEmpty());
        assertTrue(ExportOptions.restore(Collections.singleton("retired")).isEmpty());
        Set<String> legacy = new HashSet<>(Arrays.asList("retired", GARBAGE_CODE.id, VARIABLE_OBFUSCATE.id));
        assertEquals(EnumSet.of(VARIABLE_OBFUSCATE), ExportOptions.restore(legacy));
        assertEquals(Collections.singleton("string_encrypt"),
                ExportOptions.ids(EnumSet.of(STRING_ENCRYPT, GARBAGE_CODE)));
    }

    @Test public void searchMatchesNamesDescriptionsGroupsAndIdsWithSpacesAndCaseIgnored() {
        Set<EncryptionOption> selected = ExportOptions.defaults();
        for (String query : new String[]{"字　符 串", STRING_ENCRYPT.getDescription(),
                STRING_ENCRYPT.group.title, " sTRING_ eNcrypt\t"}) {
            assertTrue(query, ExportOptions.filter(null, query, false, selected).contains(STRING_ENCRYPT));
        }
        assertEquals(Arrays.asList(EncryptionOption.values()), ExportOptions.filter(null, null, false, selected));
        assertTrue(ExportOptions.filter(null, "不存在的功能", false, selected).isEmpty());
    }

    @Test public void groupAndSelectedFiltersComposeWithoutChangingSelection() {
        Set<EncryptionOption> selected = EnumSet.of(STRING_ENCRYPT, GARBAGE_CODE);
        assertEquals(Collections.singletonList(STRING_ENCRYPT),
                ExportOptions.filter(STRING_ENCRYPT.group, "", true, selected));
        assertTrue(ExportOptions.filter(null, VARIABLE_OBFUSCATE.id, true, selected).isEmpty());
        for (EncryptionOption option : EncryptionOption.values()) {
            assertEquals(option.group == STRING_ENCRYPT.group,
                    ExportOptions.filter(STRING_ENCRYPT.group, "", false, selected).contains(option));
        }
        assertEquals(EnumSet.of(STRING_ENCRYPT, GARBAGE_CODE), selected);
    }

    @Test public void summaryOnlyNamesFirstTwoAvailableItems() {
        assertFalse(ExportOptions.summary(Collections.emptySet()).isEmpty());
        assertEquals(STRING_ENCRYPT.getName(), ExportOptions.summary(ExportOptions.defaults()));
        Set<EncryptionOption> selected = EnumSet.of(STRING_ENCRYPT, VARIABLE_OBFUSCATE);
        String pair = ExportOptions.summary(selected);
        assertTrue(pair.contains(STRING_ENCRYPT.getName()));
        assertTrue(pair.contains(VARIABLE_OBFUSCATE.getName()));
        selected.add(ANTI_LOAD);
        selected.add(GARBAGE_CODE);
        String summary = ExportOptions.summary(selected);
        assertTrue(summary.endsWith(" 等 3 项"));
        assertEquals(2, summary.split("、").length);
        assertFalse(summary.contains(GARBAGE_CODE.getName()));
    }

    @Test public void configurationIsVersionedAndRoundTripsEveryAvailableId() {
        assertEquals("GGLUA/1:string_encrypt", ExportOptions.encode(ExportOptions.defaults()));
        Set<String> ids = new HashSet<>();
        EnumSet<EncryptionOption> available = EnumSet.noneOf(EncryptionOption.class);
        for (EncryptionOption option : EncryptionOption.values()) {
            assertTrue(option.id, ids.add(option.id));
            if (option.isAvailable()) available.add(option);
        }
        assertTrue(available.remove(LOCAL_VM));
        assertEquals(available, ExportOptions.decode("\n" + ExportOptions.encode(available) + "\r\n"));
        assertEquals(EnumSet.of(LOCAL_VM), ExportOptions.decode(ExportOptions.encode(EnumSet.of(LOCAL_VM))));
    }

    @Test public void localVmRequiresAnExplicitExclusiveChoice() {
        var selected = ExportOptions.defaults();
        assertFalse(selected.contains(LOCAL_VM));
        ExportOptions.toggle(selected, LOCAL_VM);
        assertEquals(EnumSet.of(LOCAL_VM), selected);
        assertEquals("GGLUA/1:local_vm", ExportOptions.encode(selected));
        ExportOptions.toggle(selected, CONTROL_FLOW);
        assertEquals(EnumSet.of(CONTROL_FLOW), selected);
        assertThrows(IllegalArgumentException.class, () -> ExportOptions.decode("GGLUA/1:local_vm,string_encrypt"));
        assertThrows(IllegalArgumentException.class, () -> ExportOptions.encode(EnumSet.of(LOCAL_VM, STRING_ENCRYPT)));
        assertThrows(IllegalArgumentException.class,
                () -> LuaEncryptionModule.applyEncryption("return 1", EnumSet.of(LOCAL_VM)));
    }

    @Test public void invalidImportNeverSilentlyDropsItemsOrAcceptsCode() {
        for (String text : new String[]{null, "  ", "GGLUA/1:", "GGLUA/2:string_encrypt", "string_encrypt",
                "GGLUA/1:string_encrypt,retired", "GGLUA/1:string_encrypt,garbage_code",
                "GGLUA/1:string_encrypt,", "GGLUA/1:string_encrypt,string_encrypt", "GGLUA/1:string_encrypt\0",
                "GGLUA/1:string_encrypt\nprint(1)", "GGLUA/1:string_encrypt" + " ".repeat(4096)}) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> ExportOptions.decode(text));
            assertFalse(error.getMessage().isEmpty());
        }
        assertThrows(IllegalArgumentException.class, () -> ExportOptions.encode(Collections.emptySet()));
        assertThrows(IllegalArgumentException.class, () -> ExportOptions.encode(EnumSet.of(GARBAGE_CODE)));
    }
}
