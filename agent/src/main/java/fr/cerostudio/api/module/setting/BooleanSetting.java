package fr.cerostudio.api.module.setting;

public final class BooleanSetting extends Setting<Boolean> {

    public BooleanSetting(String id, boolean defaultValue) {
        super(id, defaultValue);
    }

    @Override
    String format(Boolean value) {
        return value.toString();
    }

    @Override
    Boolean parse(String text) {
        if (text.equalsIgnoreCase("true")) return true;
        if (text.equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException(text);
    }
}
