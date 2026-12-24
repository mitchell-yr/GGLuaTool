package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.*;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

public class CppBytePatternParserTest {
    @Test public void hexSupportsByteAndNibbleWildcards() {
        CppBytePatternParser.Pattern pattern = CppBytePatternParser.hex("DE ?? A? ?F");
        assertArrayEquals(new byte[]{(byte) 0xDE, 0, (byte) 0xA0, 0x0F}, pattern.bytes);
        assertArrayEquals(new byte[]{(byte) 0xFF, 0, (byte) 0xF0, 0x0F}, pattern.mask);
        assertArrayEquals(new byte[]{(byte) 0xDE, 0, (byte) 0xA0, 0x0F}, pattern.bytes.clone());
        assertEquals(4, pattern.length());
    }

    @Test public void hexWildcardAndMaskRoundTripToCppInitializer() {
        CppBytePatternParser.Pattern pattern = CppBytePatternParser.hex("de\t??  A?");
        assertEquals("gg::search::BytePattern pattern;\npattern.bytes = {0xDE, 0x00, 0xA0};\n"
                + "pattern.mask = {0xFF, 0x00, 0xF0};\n", CppBytePatternParser.cppInitializer(pattern));
        assertEquals("{0x01, 0xFF}", CppBytePatternParser.cppBytes(new byte[]{1, (byte) 0xFF}));
    }

    @Test public void utf8AndUtf16AreExactBytesWithAllMaskBits() {
        String value = "A中";
        CppBytePatternParser.Pattern utf8 = CppBytePatternParser.text(value, "utf-8");
        assertArrayEquals(value.getBytes(StandardCharsets.UTF_8), utf8.bytes);
        for (byte mask : utf8.mask) assertEquals((byte) 0xFF, mask);
        CppBytePatternParser.Pattern utf16 = CppBytePatternParser.text(value, CppBytePatternParser.Encoding.UTF16LE);
        assertArrayEquals(value.getBytes(StandardCharsets.UTF_16LE), utf16.bytes);
        assertArrayEquals(new byte[]{0x41, 0, 0x2D, 0x4E}, utf16.bytes);
        for (byte mask : utf16.mask) assertEquals((byte) 0xFF, mask);
        assertArrayEquals("😀".getBytes(StandardCharsets.UTF_16LE),
                CppBytePatternParser.text("😀", "UTF_16LE").bytes);
    }

    @Test public void malformedOrEmptyHexIsRejected() {
        for (String bad : new String[]{null, "", "   ", "D", "DE GG", "0xDE", "DEF", "DE,AD"}) {
            try {
                CppBytePatternParser.hex(bad);
                fail("accepted: " + bad);
            } catch (IllegalArgumentException expected) {
                assertFalse(expected.getMessage().isEmpty());
            }
        }
    }

    @Test public void emptyOrOversizeTextAndInvalidEncodingAreRejected() {
        for (String bad : new String[]{null, "", "中".repeat(22000)})
            try {
                CppBytePatternParser.text(bad, "utf-8");
                fail();
            } catch (IllegalArgumentException expected) {
                assertFalse(expected.getMessage().isEmpty());
            }
        try {
            CppBytePatternParser.text("abc", "utf-32");
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("编码"));
        }
    }

    @Test public void hexLengthLimitMatchesBytePatternApi() {
        StringBuilder accepted = new StringBuilder();
        StringBuilder rejected = new StringBuilder();
        for (int index = 0; index < CppBytePatternParser.MAX_BYTES; ++index) accepted.append("?? ");
        for (int index = 0; index <= CppBytePatternParser.MAX_BYTES; ++index) rejected.append("?? ");
        assertEquals(65536, CppBytePatternParser.hex(accepted.toString()).length());
        try {
            CppBytePatternParser.hex(rejected.toString());
            fail("oversize accepted");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("65536"));
        }
    }
}
