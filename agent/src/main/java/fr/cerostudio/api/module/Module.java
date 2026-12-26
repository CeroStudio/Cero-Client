package fr.cerostudio.api.module;

import fr.cerostudio.api.event.Event;
import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.event.EventSubscription;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.KeySetting;
import fr.cerostudio.api.module.setting.Setting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * A feature the player can turn on and off while playing. The constructor declares the settings and the
 * listeners: they only receive events while the module is active.
 */
public abstract class Module {

    private static final Logger LOGGER = Logger.getLogger("CeroClient-Modules");

    private static final class Listener<T extends Event> {
        final Class<T> type;
        final Consumer<T> action;

        Listener(Class<T> type, Consumer<T> action) {
            this.type = type;
            this.action = action;
        }

        EventSubscription register(EventBus events) {
            return events.register(type, action);
        }
    }

    private final String id;
    private final ModuleCategory category;
    private final List<Setting<?>> settings = new ArrayList<>();
    private final List<Listener<?>> listeners = new ArrayList<>();
    private final List<EventSubscription> subscriptions = new ArrayList<>();
    private final BooleanSetting enabled;
    private final KeySetting toggleKey;

    private EventBus events;
    private boolean blocked;
    private boolean active;

    /** @param id lowercase letters, digits and hyphens: it is the name of the module in the profiles.
     *           The translations give the displayed names: module.&lt;id&gt; and setting.&lt;setting id&gt; */
    protected Module(String id, ModuleCategory category, boolean enabledByDefault) {
        if (!id.matches("[a-z0-9-]+")) throw new IllegalArgumentException("identifiant de module invalide : " + id);
        this.id = id;
        this.category = category;
        this.enabled = setting(new BooleanSetting("enabled", enabledByDefault));
        this.toggleKey = setting(new KeySetting("key", Key.UNKNOWN));
    }

    public final String id() {
        return id;
    }

    public final ModuleCategory category() {
        return category;
    }

    public final List<Setting<?>> settings() {
        return Collections.unmodifiableList(settings);
    }

    /** What the player wants. */
    public final boolean isEnabled() {
        return enabled.get();
    }

    public final void setEnabled(boolean value) {
        enabled.set(value);
    }

    public final void toggle() {
        setEnabled(!isEnabled());
    }

    /** Key that turns the module on and off. */
    public final KeySetting toggleKey() {
        return toggleKey;
    }

    /** True when the rules of the current server forbid this module. */
    public final boolean isBlocked() {
        return blocked;
    }

    /** True when the module really runs: enabled and not blocked. */
    public final boolean isActive() {
        return active;
    }

    /** Gives every setting its default value back. Keeps the module on or off. */
    public final void resetSettings() {
        for (Setting<?> setting : settings) if (setting != enabled) setting.reset();
    }

    protected final <S extends Setting<?>> S setting(S setting) {
        for (Setting<?> other : settings) {
            if (other.id().equals(setting.id())) throw new IllegalArgumentException("réglage en double : " + setting.id());
        }
        settings.add(setting);
        return setting;
    }

    protected final <T extends Event> void listen(Class<T> type, Consumer<T> action) {
        listeners.add(new Listener<>(type, action));
    }

    /** Called when the module starts running. */
    protected void onActivate() {}

    /** Called when the module stops running: gives back to the game everything it changed. */
    protected void onDeactivate() {}

    final void attach(EventBus events) {
        this.events = events;
        update();
    }

    final void setBlocked(boolean value) {
        blocked = value;
        update();
    }

    final synchronized void update() {
        boolean wanted = events != null && isEnabled() && !blocked;
        if (wanted == active) return;
        active = wanted;
        if (wanted) {
            for (Listener<?> listener : listeners) subscriptions.add(listener.register(events));
        } else {
            for (EventSubscription subscription : subscriptions) subscription.unregister();
            subscriptions.clear();
        }
        try {
            if (wanted) onActivate();
            else onDeactivate();
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Erreur du module " + id, e);
        }
    }
}
