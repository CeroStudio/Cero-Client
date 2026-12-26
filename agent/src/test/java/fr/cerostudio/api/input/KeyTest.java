package fr.cerostudio.api.input;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KeyTest {

    @Test
    void sameKeyInTheThreeWindowLibraries() {
        assertEquals(Key.RIGHT_SHIFT, Key.fromGlfw(344));
        assertEquals(Key.RIGHT_SHIFT, Key.fromLwjgl2(54));
        assertEquals(Key.RIGHT_SHIFT, Key.fromSdl(229));
        assertEquals(Key.W, Key.fromGlfw(87));
        assertEquals(Key.W, Key.fromLwjgl2(17));
        assertEquals(Key.W, Key.fromSdl(26));
        assertEquals(Key.F3, Key.fromGlfw(292));
        assertEquals(Key.F3, Key.fromLwjgl2(61));
        assertEquals(Key.F3, Key.fromSdl(60));
    }

    @Test
    void unknownCodes() {
        assertEquals(Key.UNKNOWN, Key.fromGlfw(9999));
        assertEquals(Key.UNKNOWN, Key.fromLwjgl2(0));
        assertEquals(Key.UNKNOWN, Key.fromSdl(-1));
    }
}
