package fr.cerostudio.core.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapTest {

    @Test
    void attractedByTheMarginsTheCenterAndTheOthers() {
        Snap snap = new Snap(400);
        assertEquals(4, snap.apply(6, 50));
        assertEquals(346, snap.apply(349, 50));
        assertEquals(175, snap.apply(172, 50));
        assertTrue(snap.centered);
        snap.add(100, 30);
        assertEquals(100, snap.apply(98, 50));  // same left edge
        assertEquals(130, snap.apply(133, 50)); // right next to it
        assertEquals(130, snap.guide);
        assertFalse(snap.centered);
    }

    @Test
    void freeElsewhereButNeverOutside() {
        Snap snap = new Snap(400);
        assertEquals(60, snap.apply(60, 50));
        assertEquals(-1, snap.guide);
        assertEquals(4, snap.apply(-30, 50));
        assertEquals(346, snap.apply(900, 50));
    }
}
