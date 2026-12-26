package fr.cerostudio.api.module;

import fr.cerostudio.api.config.ConfigApi;
import fr.cerostudio.api.config.ModConfig;
import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.event.EventPriority;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.event.client.GameStopEvent;
import fr.cerostudio.api.event.client.KeyEvent;
import fr.cerostudio.api.event.client.ScreenCloseEvent;
import fr.cerostudio.api.event.client.ScreenOpenEvent;
import fr.cerostudio.api.event.client.ServerConnectEvent;
import fr.cerostudio.api.event.client.ServerDisconnectEvent;
import fr.cerostudio.api.module.setting.Setting;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Modules and profiles. A profile holds the settings of every module. */
public final class ModuleApi {

    public static final String DEFAULT_PROFILE = "default";

    private static final String PROFILE_PREFIX = "profile-";
    private static final int SAVE_DELAY_TICKS = 40;

    private final EventBus events;
    private final ConfigApi configs;
    private final ModConfig state;
    private final Map<String, Module> modules = new LinkedHashMap<>();
    private final ServerRules rules = new ServerRules();
    private String profile;
    private String serverAddress;
    private boolean loading;
    private boolean screenOpen;
    private volatile int saveIn = -1;

    public ModuleApi(EventBus events, ConfigApi configs) {
        this.events = events;
        this.configs = configs;
        this.state = configs.of("modules");
        String saved = state.get("profile", DEFAULT_PROFILE);
        this.profile = isValidProfile(saved) ? saved : DEFAULT_PROFILE;
        rules.load(configs.of("server-rules").all());

        events.register(KeyEvent.class, this::onKey);
        events.register(ScreenOpenEvent.class, event -> screenOpen = true);
        events.register(ScreenCloseEvent.class, event -> screenOpen = false);
        events.register(ServerConnectEvent.class, EventPriority.HIGHEST, event -> applyRules(event.getAddress()));
        events.register(ServerDisconnectEvent.class, EventPriority.LOWEST, event -> applyRules(null));
        events.register(ClientTickEvent.class, event -> {
            if (event.getPhase() == ClientTickEvent.Phase.END && saveIn >= 0 && saveIn-- == 0) save();
        });
        events.register(GameStopEvent.class, EventPriority.HIGH, event -> save());
    }

    public void register(Module module) {
        if (modules.putIfAbsent(module.id(), module) != null) {
            throw new IllegalArgumentException("module en double : " + module.id());
        }
        load(module);
        for (Setting<?> setting : module.settings()) {
            setting.onChange(() -> {
                module.update();
                if (!loading) saveIn = SAVE_DELAY_TICKS;
            });
        }
        module.setBlocked(rules.isForbidden(module.id(), serverAddress));
        module.attach(events);
        saveIn = SAVE_DELAY_TICKS;
    }

    public Collection<Module> all() {
        return Collections.unmodifiableCollection(modules.values());
    }

    /** Returns null if there is no such module. */
    public Module get(String id) {
        return modules.get(id);
    }

    // --- Profiles ---

    public String profile() {
        return profile;
    }

    public List<String> profiles() {
        TreeSet<String> names = new TreeSet<>();
        for (String id : configs.savedIds()) {
            if (id.startsWith(PROFILE_PREFIX)) names.add(id.substring(PROFILE_PREFIX.length()));
        }
        names.add(profile);
        return new ArrayList<>(names);
    }

    /** Switches to a profile. A new one starts with the default settings. */
    public void useProfile(String name) {
        requireValidProfile(name);
        if (name.equals(profile)) return;
        save();
        profile = name;
        loading = true;
        try {
            for (Module module : modules.values()) load(module);
        } finally {
            loading = false;
        }
        save();
    }

    /** Creates a profile, or overwrites it, with the current settings. Does not switch to it. */
    public void copyProfile(String name) {
        requireValidProfile(name);
        if (!name.equals(profile)) write(name);
    }

    /** The current profile cannot be deleted. */
    public void deleteProfile(String name) {
        requireValidProfile(name);
        if (name.equals(profile)) throw new IllegalArgumentException("profil en cours d'utilisation : " + name);
        configs.delete(PROFILE_PREFIX + name);
    }

    /** Settings are also saved automatically, two seconds after a change. */
    public void save() {
        saveIn = -1;
        write(profile);
        state.set("profile", profile);
        state.save();
    }

    private void write(String name) {
        ModConfig config = configs.of(PROFILE_PREFIX + name);
        for (Module module : modules.values()) {
            for (Setting<?> setting : module.settings()) config.set(key(module, setting), setting.save());
        }
        config.save();
    }

    private void load(Module module) {
        ModConfig config = configs.of(PROFILE_PREFIX + profile);
        for (Setting<?> setting : module.settings()) setting.load(config.get(key(module, setting)));
    }

    private static String key(Module module, Setting<?> setting) {
        return module.id() + "." + setting.id();
    }

    private boolean isValidProfile(String name) {
        return name != null && !name.isEmpty() && configs.isValidModId(PROFILE_PREFIX + name);
    }

    private void requireValidProfile(String name) {
        if (!isValidProfile(name)) throw new IllegalArgumentException("nom de profil invalide : " + name);
    }

    // --- Events ---

    private void onKey(KeyEvent event) {
        if (event.getAction() != KeyEvent.Action.PRESS || screenOpen) return;
        for (Module module : modules.values()) {
            if (module.toggleKey().matches(event.getKey())) module.toggle();
        }
    }

    private void applyRules(String address) {
        serverAddress = address;
        for (Module module : modules.values()) module.setBlocked(rules.isForbidden(module.id(), address));
    }
}
