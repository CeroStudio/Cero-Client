package fr.cerostudio.api.module;

import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ChoiceSetting;
import fr.cerostudio.api.module.setting.ColorSetting;
import fr.cerostudio.api.module.setting.KeySetting;
import fr.cerostudio.api.module.setting.NumberSetting;
import fr.cerostudio.api.module.setting.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SettingTest {

    private static <T> void roundTrip(Setting<T> setting, T value, String text) {
        setting.set(value);
        assertEquals(text, setting.save());
        setting.reset();
        setting.load(text);
        assertEquals(value, setting.get());
        for (String invalid : new String[]{null, "", "n'importe quoi"}) {
            setting.set(value);
            setting.load(invalid);
            assertEquals(setting.defaultValue(), setting.get());
        }
    }

    @Test
    void everyTypeIsSavedAndSurvivesABadFile() {
        roundTrip(new BooleanSetting("a", "", false), true, "true");
        roundTrip(new NumberSetting("a", "", 1, 0, 4, 0.05), 1.35, "1.35");
        roundTrip(new NumberSetting("a", "", 1, 0, 4000, 1), 250.0, "250");
        roundTrip(new ColorSetting("a", "", 0xFFFFFFFF), 0x80FF0000, "#80FF0000");
        roundTrip(new ChoiceSetting<>("a", "", HudModule.Corner.TOP_LEFT), HudModule.Corner.BOTTOM_RIGHT, "bottom_right");
        roundTrip(new KeySetting("a", "", Key.C), Key.RIGHT_SHIFT, "right_shift");
        roundTrip(new KeySetting("a", "", Key.C), Key.UNKNOWN, "none");
    }

    @Test
    void numbersStayInRangeAndOnSteps() {
        NumberSetting number = new NumberSetting("a", "", 1, 0.5, 4, 0.05);
        number.set(9.0);
        assertEquals(4, number.get());
        number.set(-1.0);
        assertEquals(0.5, number.get());
        number.set(1.2345);
        assertEquals(1.25, number.get());
        number.load("NaN");
        assertEquals(1, number.get());
    }

    @Test
    void colorWithoutAlphaIsOpaque() {
        ColorSetting color = new ColorSetting("a", "", 0);
        color.load("#12ab34");
        assertEquals(0xFF12AB34, color.get());
    }
}
