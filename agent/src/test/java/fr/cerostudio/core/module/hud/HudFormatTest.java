package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.game.FoodInfo;
import fr.cerostudio.api.game.TargetInfo;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void foodInReserve() {
        assertEquals(0, SaturationModule.pixels(-0.5f));
        assertEquals(1, SaturationModule.pixels(0.01f));
        assertEquals(5, SaturationModule.pixels(0.5f));
        assertEquals(9, SaturationModule.pixels(3));
        assertEquals(12, SaturationModule.after(12, 10, new FoodInfo(5, 6)));
        assertEquals(7, SaturationModule.after(12, 1, new FoodInfo(5, 6)));
    }

    @Test
    void endingEffectsBlink() {
        assertEquals(1, EffectsModule.strength(-1));
        assertEquals(1, EffectsModule.strength(201));
        for (int ticks = 0; ticks <= 200; ticks++) assertTrue(EffectsModule.strength(ticks) >= 0 && EffectsModule.strength(ticks) <= 1);
        assertTrue(Math.abs(EffectsModule.strength(50) - EffectsModule.strength(55)) > 0.1);
    }

    @Test
    void directions() {
        assertEquals(0, CoordinatesModule.direction(0));
        assertEquals(2, CoordinatesModule.direction(90));
        assertEquals(6, CoordinatesModule.direction(-90));
        assertEquals(4, CoordinatesModule.direction(180 + 720));
        assertEquals(7, CoordinatesModule.direction(-45));
    }

    @Test
    void durations() {
        assertEquals("0:09", EffectsModule.duration(199));
        assertEquals("10:00", EffectsModule.duration(12000));
        assertEquals("**:**", EffectsModule.duration(-1));
    }

    @Test
    void clocks() {
        assertEquals("14:05", ClockModule.format(LocalTime.of(14, 5, 9), false, false));
        assertEquals("2:05:09 PM", ClockModule.format(LocalTime.of(14, 5, 9), true, true));
        assertEquals("1:02:03", SessionModule.format(3_723_000));
        assertEquals("06:00", WorldTimeModule.hour(0));
        assertEquals("05:59", WorldTimeModule.hour(23_999));
        assertEquals(1, WorldTimeModule.day(23_999));
        assertEquals(2, WorldTimeModule.day(24_000));
    }

    @Test
    void speedFollowsTheMovement() {
        double speed = 0;
        for (int i = 0; i < 60; i++) speed = SpeedModule.next(speed, 0.28);
        assertEquals(5.6, speed, 0.01);
        for (int i = 0; i < 60; i++) speed = SpeedModule.next(speed, 0);
        assertEquals(0, speed);
    }

    @Test
    void theCompassTurnsTheShortWay() {
        assertEquals(-20, CompassModule.side(350, 370));
        assertEquals(20, CompassModule.side(10, -10));
        assertEquals(90, CompassModule.side(90, 720));
        assertArrayEquals(new String[]{"S", "W", "N", "E"}, CompassModule.letters("South", "West", "North", "East"));
        assertArrayEquals(new String[]{"Po", "Z", "Pó", "W"}, CompassModule.letters("Południe", "Zachód", "Północ", "Wschód"));
    }

    @Test
    void onlyHitsAcceptedByTheServerCount() {
        int[] hurt = {0};
        List<String> seen = new ArrayList<>();
        HitTracker hits = new HitTracker(target -> seen.add("hit " + target.getDistance()), () -> seen.add("hurt"));
        TargetInfo pig = new TargetInfo(TargetInfo.Kind.ENTITY, "Pig", 2.5, () -> hurt[0], null);
        hits.attack(pig);
        hits.tick(0);
        hurt[0] = 10;
        hits.tick(0);
        hits.tick(0);
        assertEquals(Collections.singletonList("hit 2.5"), seen);
        hits.attack(pig); // still hurt by the first hit: nothing happens
        for (int i = 0; i < 30; i++) {
            hurt[0] = Math.max(0, hurt[0] - 1);
            hits.tick(0);
        }
        hits.attack(new TargetInfo(TargetInfo.Kind.BLOCK, "Stone", 1, () -> 0, null));
        assertEquals(1, seen.size());
        hits.tick(10);
        hits.tick(9);
        assertEquals(Arrays.asList("hit 2.5", "hurt"), seen);
    }
}
