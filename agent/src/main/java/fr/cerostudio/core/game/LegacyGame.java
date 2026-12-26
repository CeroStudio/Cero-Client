package fr.cerostudio.core.game;

import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.ItemInfo;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/** Family A: 1.7.10 to 1.12.2, SRG names. */
final class LegacyGame extends BaseGame {

    private static final String[] SLOTS = {"HEAD", "CHEST", "LEGS", "FEET"};

    private final Field screen;
    private final Method setScreen;
    private final Method cursorX;
    private final Method cursorY;
    private final Field displayWidth;
    private final Field displayHeight;
    private final Field hideGui;
    private final Field debugScreen;
    private final Method keyCode;
    private final Method keyCodeName;
    private final Field fps;
    private final Field x;
    private final Field y;
    private final Field z;
    private final Field yaw;
    private final Field pitch;
    private final Method armorByIndex; // up to 1.8.9
    private final Method armorBySlot;  // 1.9 and later
    private final Object[] slots = new Object[4];
    private final Method heldItem;
    private final Method itemName;
    private final Method itemDamage;
    private final Method itemMaxDamage;
    private final Field itemCount;
    private final Method itemEmpty;    // 1.11 and later: an empty slot is no longer null
    private final Method effectKey;
    private final Method effectLevel;
    private final Method effectDuration;
    private final Method translate;
    private final Method packetListener;
    private final Field playerInfos;
    private final Method uuid;
    private final Method playerName;
    private final Method latency;      // 1.8 and later
    private final Field oldLatency;    // 1.7.10

    LegacyGame(Object minecraft) throws ReflectiveOperationException {
        super(minecraft);
        Class<?> game = minecraft.getClass();
        level = Reflect.field(game, "field_71441_e");
        player = Reflect.field(game, "field_71439_g");
        screen = Reflect.field(game, "field_71462_r");
        setScreen = Reflect.method(game, new Class<?>[]{screen.getType()}, "func_147108_a");
        Class<?> mouse = Reflect.type(loader, "org.lwjgl.input.Mouse");
        cursorX = Reflect.method(mouse, "getX");
        cursorY = Reflect.method(mouse, "getY");
        displayWidth = Reflect.field(game, "field_71443_c");
        displayHeight = Reflect.field(game, "field_71440_d");
        fps = Reflect.field(game, "field_71470_ab");
        options = Reflect.get(Reflect.field(game, "field_71474_y"), minecraft);
        hideGui = Reflect.field(options.getClass(), "field_74319_N");

        debugScreen = Reflect.field(options.getClass(), "field_74330_P");

        Class<?> playerType = player.getType();
        x = Reflect.field(playerType, "field_70165_t");
        y = Reflect.field(playerType, "field_70163_u");
        z = Reflect.field(playerType, "field_70161_v");
        yaw = Reflect.field(playerType, "field_70177_z");
        pitch = Reflect.field(playerType, "field_70125_A");
        health = Reflect.method(playerType, "func_110143_aJ");
        maxHealth = Reflect.method(playerType, "func_110138_aP");
        effects = Reflect.method(playerType, "func_70651_bq");
        uuid = Reflect.method(playerType, "func_110124_au");
        playerName = Reflect.method(playerType, "func_70005_c_");

        armorByIndex = Reflect.findMethod(playerType, new Class<?>[]{int.class}, "func_82169_q");
        if (armorByIndex == null) {
            Class<?> slot = Reflect.type(loader, "net.minecraft.inventory.EntityEquipmentSlot");
            Method valueOf = Reflect.method(slot, new Class<?>[]{String.class}, "valueOf");
            for (int i = 0; i < SLOTS.length; i++) slots[i] = Reflect.call(valueOf, null, SLOTS[i]);
            armorBySlot = Reflect.method(playerType, new Class<?>[]{slot}, "func_184582_a");
        } else {
            armorBySlot = null;
        }
        heldItem = Reflect.method(playerType, "func_184614_ca", "func_70694_bm");
        Class<?> stack = heldItem.getReturnType();
        itemName = Reflect.method(stack, "func_82833_r");
        itemDamage = Reflect.method(stack, "func_77952_i");
        itemMaxDamage = Reflect.method(stack, "func_77958_k");
        itemCount = Reflect.field(stack, "field_77994_a");
        itemEmpty = Reflect.findMethod(stack, new Class<?>[0], "func_190926_b");

        Class<?> effect = Reflect.type(loader, "net.minecraft.potion.PotionEffect");
        effectKey = Reflect.method(effect, "func_76453_d");
        effectLevel = Reflect.method(effect, "func_76458_c");
        effectDuration = Reflect.method(effect, "func_76459_b");
        translate = Reflect.method(Reflect.type(loader, "net.minecraft.client.resources.I18n"),
                new Class<?>[]{String.class, Object[].class}, "func_135052_a");

        packetListener = Reflect.method(game, "func_147114_u");
        playerInfos = Reflect.field(packetListener.getReturnType(), "field_147310_i");
        Class<?> info = Reflect.type(loader, "net.minecraft.client.network.NetworkPlayerInfo",
                "net.minecraft.client.gui.GuiPlayerInfo");
        latency = Reflect.findMethod(info, new Class<?>[0], "func_178853_c");
        oldLatency = Reflect.findField(info, "field_78829_b");

        key(GameKey.FORWARD, "field_74351_w");
        key(GameKey.LEFT, "field_74370_x");
        key(GameKey.BACK, "field_74368_y");
        key(GameKey.RIGHT, "field_74366_z");
        key(GameKey.JUMP, "field_74314_A");
        key(GameKey.SNEAK, "field_74311_E");
        key(GameKey.SPRINT, "field_151444_V");
        key(GameKey.ATTACK, "field_74312_F");
        key(GameKey.USE, "field_74313_G");
        keyDown = Reflect.method(keys.get(GameKey.USE).getType(), "func_151470_d");
        keyState = Reflect.field(keyDown.getDeclaringClass(), "field_74513_e");
        keyCode = Reflect.method(keyDown.getDeclaringClass(), "func_151463_i");
        keyCodeName = Reflect.method(options.getClass(), new Class<?>[]{int.class}, "func_74298_c");
    }

    private void key(GameKey key, String name) throws NoSuchFieldException {
        keys.put(key, Reflect.field(options.getClass(), name));
    }

    @Override
    Object screen() {
        return Reflect.get(screen, minecraft);
    }

    @Override
    void setScreen(Object value) {
        Reflect.call(setScreen, minecraft, value);
    }

    @Override
    int mouseX(int screenWidth) {
        return Reflect.callInt(cursorX, null) * screenWidth / Math.max(1, (Integer) Reflect.get(displayWidth, minecraft));
    }

    /** LWJGL 2 counts from the bottom. */
    @Override
    int mouseY(int screenHeight) {
        return screenHeight - 1 - Reflect.callInt(cursorY, null) * screenHeight / Math.max(1, (Integer) Reflect.get(displayHeight, minecraft));
    }

    @Override
    boolean isHudHidden() {
        return (Boolean) Reflect.get(hideGui, options);
    }

    @Override
    public boolean isDebugScreenOpen() {
        return (Boolean) Reflect.get(debugScreen, options);
    }

    @Override
    public String keyName(GameKey key) {
        return (String) Reflect.call(keyCodeName, null, Reflect.call(keyCode, binding(key)));
    }

    @Override
    public int fps() {
        return (Integer) Reflect.get(fps, null);
    }

    @Override
    public int ping() {
        Object player = player();
        Object listener = Reflect.call(packetListener, minecraft);
        if (player == null || listener == null) return -1;
        Map<?, ?> infos = (Map<?, ?>) Reflect.get(playerInfos, listener);
        if (latency != null) {
            Object info = infos.get(Reflect.call(uuid, player));
            return info == null ? -1 : Reflect.callInt(latency, info);
        }
        Object info = infos.get(Reflect.call(playerName, player));
        return info == null ? -1 : (Integer) Reflect.get(oldLatency, info);
    }

    private double coordinate(Field field) {
        Object player = player();
        return player == null ? 0 : ((Number) Reflect.get(field, player)).doubleValue();
    }

    @Override
    public double x() {
        return coordinate(x);
    }

    @Override
    public double y() {
        return coordinate(y);
    }

    @Override
    public double z() {
        return coordinate(z);
    }

    @Override
    public float yaw() {
        return (float) coordinate(yaw);
    }

    @Override
    public float pitch() {
        return (float) coordinate(pitch);
    }

    @Override
    Object armorPiece(Object player, int index) {
        // The old index starts at the feet.
        return armorByIndex != null
                ? Reflect.call(armorByIndex, player, 3 - index)
                : Reflect.call(armorBySlot, player, slots[index]);
    }

    @Override
    public ItemInfo heldItem() {
        Object player = player();
        return player == null ? null : describeItem(Reflect.call(heldItem, player));
    }

    @Override
    ItemInfo describeItem(Object stack) {
        if (stack == null || (itemEmpty != null && (Boolean) Reflect.call(itemEmpty, stack))) return null;
        return new ItemInfo((String) Reflect.call(itemName, stack), (Integer) Reflect.get(itemCount, stack),
                Reflect.callInt(itemDamage, stack), Reflect.callInt(itemMaxDamage, stack));
    }

    @Override
    EffectInfo describeEffect(Object effect) {
        String name = (String) Reflect.call(translate, null, Reflect.call(effectKey, effect), new Object[0]);
        return new EffectInfo(name, Reflect.callInt(effectLevel, effect) + 1, Reflect.callInt(effectDuration, effect));
    }
}
