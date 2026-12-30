package fr.cerostudio.core.game;

import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.FoodInfo;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.game.TargetInfo;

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
    Method food;
    Method saturation;
    Method hunger;
    Field gameMode;
    Method losesHealth;
    Field hurtTime;
    Method invisible;
    Field hit;
    Method itemType;
    Method keyDown;
    Field keyState;
    final Map<GameKey, Field> keys = new EnumMap<>(GameKey.class);
    Object options;
    Field language;

    BaseGame(Object minecraft) {
        this.minecraft = minecraft;
        this.loader = minecraft.getClass().getClassLoader();
    }

    static BaseGame create(Object minecraft, boolean legacy) throws ReflectiveOperationException {
        return legacy ? new LegacyGame(minecraft) : new ModernGame(minecraft);
    }

    /** Code of the language of the game, such as "fr_fr". Null if it is unknown. */
    final String language() {
        return language == null ? null : (String) Reflect.get(language, options);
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

    /** What the player rides, or null. */
    abstract Object vehicle(Object player);

    /** Null if this stack is not food. */
    abstract FoodInfo food(Object stack);

    /** Place of the chosen item in the hotbar, from 0. */
    abstract int selectedSlot();

    /** Where the item of the other hand is shown: -1 at the left of the hotbar, 1 at the right, 0 if there is none. */
    abstract int offHandSide();

    abstract Object armorPiece(Object player, int index);

    abstract Object heldStack(Object player);

    /** Every stack the player carries, except the armor. */
    abstract Collection<?> carried(Object player);

    /** MISS, BLOCK or ENTITY. */
    abstract Enum<?> hitKind(Object hit);

    abstract Object hitEntity(Object hit);

    abstract double hitDistance(Object hit, Object player);

    abstract String entityName(Object entity);

    abstract Object block(Object hit, Object level);

    /** What the player would hold with this block, or null. */
    abstract Object blockStack(Object hit, Object level, Object block);

    abstract String blockName(Object block);

    /** Effects of the recent versions have their own file. */
    static EffectInfo.Icon effectIcon(String key) {
        String[] parts = key.split("\\.", 3); // effect.minecraft.speed
        return parts.length < 3 ? null : new EffectInfo.Icon(parts[1] + ":textures/mob_effect/" + parts[2] + ".png", 0, 0, EffectInfo.Icon.SIZE);
    }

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
    public final ItemInfo heldItem() {
        Object player = player();
        return player == null ? null : describeItem(heldStack(player));
    }

    @Override
    public final int heldItemTotal() {
        Object player = player();
        Object held = player == null ? null : heldStack(player);
        ItemInfo wanted = held == null ? null : describeItem(held);
        if (wanted == null) return 0;
        Object type = Reflect.call(itemType, held);
        int total = 0;
        for (Object stack : carried(player)) {
            // Two potions can be the same item: the name tells them apart.
            ItemInfo item = stack == null || Reflect.call(itemType, stack) != type ? null : describeItem(stack);
            if (item != null && item.getName().equals(wanted.getName())) total += item.getCount();
        }
        return total;
    }

    @Override
    public final float saturation() {
        Object player = player();
        return player == null ? 0 : (Float) Reflect.call(saturation, Reflect.call(food, player));
    }

    @Override
    public final int hunger() {
        Object player = player();
        return player == null ? 0 : Reflect.callInt(hunger, Reflect.call(food, player));
    }

    @Override
    public final boolean showsHunger() {
        Object player = player();
        Object mode = Reflect.get(gameMode, minecraft);
        if (player == null || mode == null || !(Boolean) Reflect.call(losesHealth, mode)) return false;
        return !hurtTime.getDeclaringClass().isInstance(vehicle(player)); // only living entities have health
    }

    @Override
    public final FoodInfo heldFood() {
        Object player = player();
        Object held = player == null ? null : heldStack(player);
        return held == null || describeItem(held) == null ? null : food(held);
    }

    @Override
    public final int hurtTime() {
        return hurtTime(player());
    }

    /** Only living entities can be hurt. */
    private int hurtTime(Object entity) {
        return hurtTime.getDeclaringClass().isInstance(entity) ? (Integer) Reflect.get(hurtTime, entity) : 0;
    }

    @Override
    public final TargetInfo target() {
        Object target = Reflect.get(hit, minecraft);
        Object player = player();
        Object world = Reflect.get(level, minecraft);
        if (target == null || player == null || world == null) return null;
        switch (hitKind(target).name()) {
            case "BLOCK":
                Object block = block(target, world);
                Object stack = blockStack(target, world, block);
                ItemInfo item = stack == null ? null : describeItem(stack);
                return new TargetInfo(TargetInfo.Kind.BLOCK, nameOf(block, item), hitDistance(target, player), () -> 0, item);
            case "ENTITY":
                Object entity = hitEntity(target);
                // Its name would betray a player who drank a potion.
                if (entity == null || (Boolean) Reflect.call(invisible, entity)) return null;
                return new TargetInfo(TargetInfo.Kind.ENTITY, entityName(entity), hitDistance(target, player), () -> hurtTime(entity), null);
            default:
                return null;
        }
    }

    /** Up to 1.12.2, the item is more precise: every wool is the same block. */
    String nameOf(Object block, ItemInfo item) {
        return blockName(block);
    }

    static double distance(double x, double y, double z) {
        return Math.sqrt(x * x + y * y + z * z);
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
