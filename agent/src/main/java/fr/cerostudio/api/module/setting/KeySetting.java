package fr.cerostudio.api.module.setting;

import fr.cerostudio.api.input.Key;

import java.util.Locale;

/** A keyboard key. {@link Key#UNKNOWN} means that no key is assigned. */
public final class KeySetting extends Setting<Key> {

    private static final String NONE = "none";

    public KeySetting(String id, String name, Key defaultValue) {
        super(id, name, defaultValue);
    }

    public boolean matches(Key key) {
        return key != Key.UNKNOWN && key == get();
    }

    @Override
    String format(Key value) {
        return value == Key.UNKNOWN ? NONE : value.name().toLowerCase(Locale.ROOT);
    }

    @Override
    Key parse(String text) {
        return text.equalsIgnoreCase(NONE) ? Key.UNKNOWN : Key.valueOf(text.toUpperCase(Locale.ROOT));
    }
}
