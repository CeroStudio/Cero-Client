package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.module.setting.BooleanSetting;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Time of the computer. */
public final class ClockModule extends TextHudModule {

    private final BooleanSetting seconds = setting(new BooleanSetting("seconds", false));
    private final BooleanSetting twelveHours = setting(new BooleanSetting("twelve-hours", false));

    public ClockModule() {
        super("clock", false, Corner.TOP_RIGHT, 4, 4);
    }

    static String format(LocalTime time, boolean seconds, boolean twelveHours) {
        String pattern = (twelveHours ? "h:mm" : "HH:mm") + (seconds ? ":ss" : "") + (twelveHours ? " a" : "");
        return time.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH));
    }

    @Override
    List<String> lines() {
        return Collections.singletonList(format(LocalTime.now(), seconds.get(), twelveHours.get()));
    }
}
