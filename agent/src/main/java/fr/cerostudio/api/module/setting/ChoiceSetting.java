package fr.cerostudio.api.module.setting;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** One value among those of an enum. */
public final class ChoiceSetting<E extends Enum<E>> extends Setting<E> {

    private final Class<E> type;

    public ChoiceSetting(String id, String name, E defaultValue) {
        super(id, name, defaultValue);
        this.type = defaultValue.getDeclaringClass();
    }

    public List<E> choices() {
        return Collections.unmodifiableList(Arrays.asList(type.getEnumConstants()));
    }

    @Override
    String format(E value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    @Override
    E parse(String text) {
        return Enum.valueOf(type, text.toUpperCase(Locale.ROOT));
    }
}
