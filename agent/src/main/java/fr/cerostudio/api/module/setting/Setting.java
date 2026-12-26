package fr.cerostudio.api.module.setting;

import java.util.Objects;

/** A typed value of a module, saved as text in the current profile. */
public abstract class Setting<T> {

    private final String id;
    private final String name;
    private final T defaultValue;
    private volatile T value;
    private volatile Runnable changeListener;

    Setting(String id, String name, T defaultValue) {
        this.id = id;
        this.name = name;
        this.defaultValue = defaultValue;
        this.value = defaultValue;
    }

    public final String id() {
        return id;
    }

    public final String name() {
        return name;
    }

    public final T defaultValue() {
        return defaultValue;
    }

    public final T get() {
        return value;
    }

    public final void set(T newValue) {
        T accepted = sanitize(Objects.requireNonNull(newValue, id));
        if (accepted.equals(value)) return;
        value = accepted;
        Runnable listener = changeListener;
        if (listener != null) listener.run();
    }

    public final void reset() {
        set(defaultValue);
    }

    /** Text written in the profile. */
    public final String save() {
        return format(value);
    }

    /** Reads the text of a profile. A missing or unreadable text gives the default value. */
    public final void load(String text) {
        T parsed = null;
        if (text != null) {
            try {
                parsed = parse(text.trim());
            } catch (IllegalArgumentException ignored) {
                // edited by hand or written by another version
            }
        }
        set(parsed == null ? defaultValue : parsed);
    }

    /** Reserved to the owner of the setting. */
    public final void onChange(Runnable listener) {
        changeListener = listener;
    }

    /** Brings a value back into the accepted ones. */
    T sanitize(T newValue) {
        return newValue;
    }

    abstract String format(T value);

    /** @throws IllegalArgumentException if the text is not valid */
    abstract T parse(String text);
}
