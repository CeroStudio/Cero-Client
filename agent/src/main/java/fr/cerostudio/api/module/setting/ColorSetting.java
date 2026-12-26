package fr.cerostudio.api.module.setting;

/** An ARGB color, written #AARRGGBB. */
public final class ColorSetting extends Setting<Integer> {

    public ColorSetting(String id, String name, int defaultValue) {
        super(id, name, defaultValue);
    }

    @Override
    String format(Integer value) {
        return String.format("#%08X", value);
    }

    @Override
    Integer parse(String text) {
        if (!text.matches("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")) throw new IllegalArgumentException(text);
        int color = (int) Long.parseLong(text.substring(1), 16);
        return text.length() == 7 ? color | 0xFF000000 : color;
    }
}
