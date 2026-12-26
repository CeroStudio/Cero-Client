package fr.cerostudio.core.module.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HudFormatTest {

    @Test
    void clicksOfTheLastSecond() {
        ClickCounter counter = new ClickCounter();
        counter.click(0);
        counter.click(500);
        counter.click(900);
        assertEquals(3, counter.perSecond(999));
        assertEquals(2, counter.perSecond(1000));
        assertEquals(0, counter.perSecond(5000));
    }

    @Test
    void directions() {
        assertEquals("Sud", CoordinatesModule.direction(0));
        assertEquals("Ouest", CoordinatesModule.direction(90));
        assertEquals("Est", CoordinatesModule.direction(-90));
        assertEquals("Nord", CoordinatesModule.direction(180 + 720));
        assertEquals("Sud-Est", CoordinatesModule.direction(-45));
    }

    @Test
    void durations() {
        assertEquals("0:09", EffectsModule.duration(199));
        assertEquals("10:00", EffectsModule.duration(12000));
        assertEquals("**:**", EffectsModule.duration(-1));
    }
}
