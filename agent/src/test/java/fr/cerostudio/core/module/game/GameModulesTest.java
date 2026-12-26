package fr.cerostudio.core.module.game;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameModulesTest {

    @Test
    void onePressSprintsAndTheNextStops() {
        SprintLatch latch = new SprintLatch();
        assertFalse(latch.update(false));
        assertFalse(latch.update(true));
        assertTrue(latch.update(false));
        assertTrue(latch.update(true)); // held by the module, or pressed again
        assertFalse(latch.update(false));
        assertFalse(latch.update(false));
    }

    @Test
    void aScreenDoesNotStopTheSprint() {
        SprintLatch latch = new SprintLatch();
        latch.update(true);
        latch.update(false);
        latch.pause();
        assertTrue(latch.update(false));
        assertTrue(latch.update(true));
    }

    @Test
    void zoomIsProgressiveAndEnds() {
        double zoom = 1;
        for (int i = 0; i < 60; i++) zoom = ZoomModule.next(zoom, 4, 16);
        assertEquals(4, zoom);
        double middle = ZoomModule.next(1, 4, 16);
        assertTrue(middle > 1 && middle < 4);
        assertEquals(1, ZoomModule.next(4, 1, Double.MAX_VALUE));
        assertEquals(70, ZoomModule.zoomed(70, 1), 1e-9);
        assertEquals(19.86, ZoomModule.zoomed(70, 4), 0.01);
    }
}
