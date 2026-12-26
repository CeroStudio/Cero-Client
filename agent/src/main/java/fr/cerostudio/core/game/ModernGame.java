package fr.cerostudio.core.game;

import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.ItemInfo;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.UUID;

/** Families B to F: 1.14.4 and later, Mojang names. */
final class ModernGame extends BaseGame {

    private static final String[] SLOTS = {"HEAD", "CHEST", "LEGS", "FEET"};

    private final Object screenOwner;
    private final Field screen;
    private final Method setScreen;
    private final Object mouse;
    private final Field cursorX;
    private final Field cursorY;
    private final Object window;
    private final Method windowWidth;
    private final Method windowHeight;
    private final Object textInput; // 26.1 and later
    private final Object hudOwner;
    private final Field hudHidden;
    private final Object debugOwner;
    private final Field debugFlag;    // up to 1.20.1, then from 1.21.9
    private final Method debugShown;  // in between
    private final Method keyMessage;
    private final Field fps;
    private final Method x;
    private final Method y;
    private final Method z;
    private final Field oldX; // 1.14.4
    private final Field oldY;
    private final Field oldZ;
    private final Field yaw;
    private final Field pitch;
    private final Method armor;
    private final Object[] slots = new Object[4];
    private final Method heldItem;
    private final Method itemName;
    private final Method itemDamage;
    private final Method itemMaxDamage;
    private final Method itemCount;
    private final Method itemEmpty;
    private final Method effectType;
    private final Method holderValue; // 1.20.5 and later
    private final Method effectName;
    private final Method effectLevel;
    private final Method effectDuration;
    private final Method componentText;
    private final Method packetListener;
    private final Method playerInfo;
    private final Method latency;
    private final Method uuid;

    ModernGame(Object minecraft) throws ReflectiveOperationException {
        super(minecraft);
        Class<?> game = minecraft.getClass();
        level = Reflect.field(game, "level");
        player = Reflect.field(game, "player");
        fps = Reflect.field(game, "fps");
        options = Reflect.get(Reflect.field(game, "options"), minecraft);

        // 26.2 moved the screen and the HUD from Minecraft and Options to Gui.
        Object gui = Reflect.get(Reflect.field(game, "gui"), minecraft);
        Field ownScreen = Reflect.findField(game, "screen");
        screenOwner = ownScreen != null ? minecraft : gui;
        screen = ownScreen != null ? ownScreen : Reflect.field(gui.getClass(), "screen");
        setScreen = Reflect.method(screenOwner.getClass(), new Class<?>[]{screen.getType()}, "setScreen");
        mouse = Reflect.get(Reflect.field(game, "mouseHandler"), minecraft);
        cursorX = Reflect.field(mouse.getClass(), "xpos");
        cursorY = Reflect.field(mouse.getClass(), "ypos");
        window = Reflect.get(Reflect.field(game, "window"), minecraft);
        windowWidth = Reflect.method(window.getClass(), "getScreenWidth");
        windowHeight = Reflect.method(window.getClass(), "getScreenHeight");
        Method textInputManager = Reflect.findMethod(game, new Class<?>[0], "textInputManager");
        textInput = textInputManager == null ? null : Reflect.call(textInputManager, minecraft);
        Field hideGui = Reflect.findField(options.getClass(), "hideGui");
        hudOwner = hideGui != null ? options : Reflect.get(Reflect.field(gui.getClass(), "hud"), gui);
        hudHidden = hideGui != null ? hideGui : Reflect.field(hudOwner.getClass(), "isHidden");

        Field renderDebug = Reflect.findField(options.getClass(), "renderDebug");
        Field debugEntries = Reflect.findField(game, "debugEntries");
        if (renderDebug != null) {
            debugOwner = options;
            debugFlag = renderDebug;
            debugShown = null;
        } else if (debugEntries != null) {
            // Some debug lines can stay on screen without F3: only the full screen counts.
            debugOwner = Reflect.get(debugEntries, minecraft);
            debugFlag = Reflect.field(debugOwner.getClass(), "isOverlayVisible");
            debugShown = null;
        } else {
            debugOwner = Reflect.call(Reflect.method(game, "getDebugOverlay"), minecraft);
            debugFlag = null;
            debugShown = Reflect.method(debugOwner.getClass(), "showDebugScreen");
        }

        Class<?> playerType = player.getType();
        Class<?>[] none = new Class<?>[0];
        x = Reflect.findMethod(playerType, none, "getX");
        y = Reflect.findMethod(playerType, none, "getY");
        z = Reflect.findMethod(playerType, none, "getZ");
        oldX = x != null ? null : Reflect.field(playerType, "x");
        oldY = y != null ? null : Reflect.field(playerType, "y");
        oldZ = z != null ? null : Reflect.field(playerType, "z");
        yaw = Reflect.field(playerType, "yRot");
        pitch = Reflect.field(playerType, "xRot");
        health = Reflect.method(playerType, "getHealth");
        maxHealth = Reflect.method(playerType, "getMaxHealth");
        effects = Reflect.method(playerType, "getActiveEffects");
        uuid = Reflect.method(playerType, "getUUID");

        Class<?> slot = Reflect.type(loader, "net.minecraft.world.entity.EquipmentSlot");
        Method valueOf = Reflect.method(slot, new Class<?>[]{String.class}, "valueOf");
        for (int i = 0; i < SLOTS.length; i++) slots[i] = Reflect.call(valueOf, null, SLOTS[i]);
        armor = Reflect.method(playerType, new Class<?>[]{slot}, "getItemBySlot");
        heldItem = Reflect.method(playerType, "getMainHandItem");
        Class<?> stack = heldItem.getReturnType();
        itemName = Reflect.method(stack, "getHoverName");
        itemDamage = Reflect.method(stack, "getDamageValue");
        itemMaxDamage = Reflect.method(stack, "getMaxDamage");
        itemCount = Reflect.method(stack, "getCount");
        itemEmpty = Reflect.method(stack, "isEmpty");
        componentText = Reflect.method(itemName.getReturnType(), "getString");

        Class<?> effect = Reflect.type(loader, "net.minecraft.world.effect.MobEffectInstance");
        Class<?> mobEffect = Reflect.type(loader, "net.minecraft.world.effect.MobEffect");
        effectType = Reflect.method(effect, "getEffect");
        holderValue = effectType.getReturnType() == mobEffect ? null : Reflect.method(effectType.getReturnType(), "value");
        effectName = Reflect.method(mobEffect, "getDisplayName");
        effectLevel = Reflect.method(effect, "getAmplifier");
        effectDuration = Reflect.method(effect, "getDuration");

        packetListener = Reflect.method(game, "getConnection");
        playerInfo = Reflect.method(packetListener.getReturnType(), new Class<?>[]{UUID.class}, "getPlayerInfo");
        latency = Reflect.method(playerInfo.getReturnType(), "getLatency");

        key(GameKey.FORWARD, "keyUp");
        key(GameKey.LEFT, "keyLeft");
        key(GameKey.BACK, "keyDown");
        key(GameKey.RIGHT, "keyRight");
        key(GameKey.JUMP, "keyJump");
        key(GameKey.SNEAK, "keyShift", "keySneak");
        key(GameKey.SPRINT, "keySprint");
        key(GameKey.ATTACK, "keyAttack");
        key(GameKey.USE, "keyUse");
        keyDown = Reflect.method(keys.get(GameKey.USE).getType(), "isDown");
        keyState = Reflect.field(keyDown.getDeclaringClass(), "isDown");
        keyMessage = Reflect.method(keyDown.getDeclaringClass(), "getTranslatedKeyMessage");
    }

    private void key(GameKey key, String... names) throws NoSuchFieldException {
        keys.put(key, Reflect.field(options.getClass(), names));
    }

    @Override
    Object screen() {
        return Reflect.get(screen, screenOwner);
    }

    @Override
    void setScreen(Object value) {
        Reflect.call(setScreen, screenOwner, value);
    }

    @Override
    int mouseX(int screenWidth) {
        return (int) ((Double) Reflect.get(cursorX, mouse) * screenWidth / Math.max(1, Reflect.callInt(windowWidth, window)));
    }

    @Override
    int mouseY(int screenHeight) {
        return (int) ((Double) Reflect.get(cursorY, mouse) * screenHeight / Math.max(1, Reflect.callInt(windowHeight, window)));
    }

    @Override
    void setTextInput(boolean enabled) {
        if (textInput == null) return;
        String name = enabled ? "startTextInput" : "stopTextInput";
        Method method = Reflect.findMethod(textInput.getClass(), new Class<?>[]{Object.class}, name);
        if (method != null) {
            Reflect.call(method, textInput, this);
            return;
        }
        method = Reflect.findMethod(textInput.getClass(), new Class<?>[0], name); // 26.1 and 26.2
        if (method != null) Reflect.call(method, textInput);
    }

    @Override
    boolean isHudHidden() {
        return (Boolean) Reflect.get(hudHidden, hudOwner);
    }

    @Override
    public boolean isDebugScreenOpen() {
        return (Boolean) (debugFlag != null ? Reflect.get(debugFlag, debugOwner) : Reflect.call(debugShown, debugOwner));
    }

    @Override
    public String keyName(GameKey key) {
        Object message = Reflect.call(keyMessage, binding(key));
        String name = message instanceof String ? (String) message : text(message); // plain text before 1.16
        return name.length() == 1 ? name.toUpperCase(Locale.ROOT) : name;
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
        Object info = Reflect.call(playerInfo, listener, Reflect.call(uuid, player));
        return info == null ? -1 : Reflect.callInt(latency, info);
    }

    private double coordinate(Method method, Field field) {
        Object player = player();
        if (player == null) return 0;
        return (Double) (method != null ? Reflect.call(method, player) : Reflect.get(field, player));
    }

    @Override
    public double x() {
        return coordinate(x, oldX);
    }

    @Override
    public double y() {
        return coordinate(y, oldY);
    }

    @Override
    public double z() {
        return coordinate(z, oldZ);
    }

    @Override
    public float yaw() {
        Object player = player();
        return player == null ? 0 : (Float) Reflect.get(yaw, player);
    }

    @Override
    public float pitch() {
        Object player = player();
        return player == null ? 0 : (Float) Reflect.get(pitch, player);
    }

    @Override
    Object armorPiece(Object player, int index) {
        return Reflect.call(armor, player, slots[index]);
    }

    @Override
    public ItemInfo heldItem() {
        Object player = player();
        return player == null ? null : describeItem(Reflect.call(heldItem, player));
    }

    @Override
    ItemInfo describeItem(Object stack) {
        if ((Boolean) Reflect.call(itemEmpty, stack)) return null;
        return new ItemInfo(text(Reflect.call(itemName, stack)), Reflect.callInt(itemCount, stack),
                Reflect.callInt(itemDamage, stack), Reflect.callInt(itemMaxDamage, stack));
    }

    @Override
    EffectInfo describeEffect(Object effect) {
        Object type = Reflect.call(effectType, effect);
        if (holderValue != null) type = Reflect.call(holderValue, type);
        return new EffectInfo(text(Reflect.call(effectName, type)), Reflect.callInt(effectLevel, effect) + 1,
                Reflect.callInt(effectDuration, effect));
    }

    private String text(Object component) {
        return (String) Reflect.call(componentText, component);
    }
}
