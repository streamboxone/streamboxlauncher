package ca.techshop.streamboxstorage;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SizesTest {
    @Test public void text() {
        assertEquals("0 KB", Sizes.text(0));
        assertEquals("0 KB", Sizes.text(-5));
        assertEquals("12 KB", Sizes.text(12 * 1024));
        assertEquals("85 MB", Sizes.text(85L << 20));
    }

    @Test public void cacheIsTakenOutOfData() {
        assertEquals(70, Sizes.dataOnly(100, 30));
        assertEquals(0, Sizes.dataOnly(10, 30));
    }
}
