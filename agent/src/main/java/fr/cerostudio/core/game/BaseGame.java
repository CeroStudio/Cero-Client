package fr.cerostudio.core.game;

import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.ItemInfo;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** What the game adapters share. The subclasses only look up the members of their versions. */
abstract class BaseGame implements GameApi {

    final Object minecraft;
    final ClassLoader loader;

    Field level;
    Field player;
    Method effects;
    Method health;
    Method maxHealth;
    Method keyDown;
    Field keyState;
    final Map<GameKey, Field> keys = new EnumMap<>(GameKey.class);
    Object options;

    BaseGame(Object minecraft) {
        this.minecraft = minecraft;
        this.loader = minecraft.getClass().getClassLoader();
    }

    static BaseGame create(Object minecraft, boolean legacy) throws ReflectiveOperationException {
        return legacy ? new LegacyGame(minecraft) : new ModernGame(minecraft);
    }

    /** The open screen, or null. */
    abstract Object screen();

    /** Opens a screen of the game, or closes the current one with null. */
    abstract void setScreen(Object screen);

    /** Position of the cursor, on a screen of this size. */
    abstract int mouseX(int screenWidth);

    abstract int mouseY(int screenHeight);

    /** Must be true while the player writes: from 26.1 the game turns off input methods otherwise, and from 26.3 all characters. */
    void setTextInput(boolean enabled) {}

    /** True when the player hides the HUD with F1. */
    abstract boolean isHudHidden();

    abstract ItemInfo describeItem(Object stack);

    abstract EffectInfo describeEffect(Object effect);

    abstract Object armorPiece(Object player, int index);

    final Object player() {
        return Reflect.get(player, minecraft);
    }

    @Override
    public final boolean inWorld() {
        return Reflect.get(level, minecraft) != null && player() != null;
    }

    @Override
    public final float health() {
        Object player = player();
        return player == null ? 0 : (Float) Reflect.call(health, player);
    }

    @Override
    public final float maxHealth() {
        Object player = player();
        return player == null ? 0 : (Float) Reflect.call(maxHealth, player);
    }

    @Override
    public final List<ItemInfo> armor() {
        Object player = player();
        if (player == null) return Collections.emptyList();
        List<ItemInfo> result = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            ItemInfo item = describeItem(armorPiece(player, i));
            if (item != null) result.add(item);
        }
        return result;
    }

    @Override
    public final List<EffectInfo> effects() {
        Object player = player();
        if (player == null) return Collections.emptyList();
        List<EffectInfo> result = new ArrayList<>();
        for (Object effect : (Collection<?>) Reflect.call(effects, player)) {
            result.add(describeEffect(effect));
        }
        return result;
    }

    @Override
    public final boolean isDown(GameKey key) {
        return (Boolean) Reflect.call(keyDown, binding(key));
    }

    @Override
    public final void setDown(GameKey key, boolean down) {
        // The setter of the game would only toggle the keys the player set to "toggle".
        Reflect.set(keyState, binding(key), down);
    }

    @Override
    public final boolean isScreenOpen() {
        return screen() != null;
    }

    final Object binding(GameKey key) {
        return Reflect.get(keys.get(key), options);
    }
}
