package fr.cerostudio.core.game;

import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.FoodInfo;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.ItemInfo;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
    private final Field oldView;       // up to 1.15.2
    private final Method view;
    private final Method firstPerson;
    private final Field inventory;
    private final Field stacks;
    private final Method offHand;
    private final Field selected;
    private final Method mainArm;
    private final Method hitType;
    private final Method hitPlace;
    private final Method hitEntity;
    private final Method hitBlock;
    private final Field hitX;
    private final Field hitY;
    private final Field hitZ;
    private final Method eyeHeight;
    private final Method entityName;
    private final Method time;
    private final Method state;
    private final Method blockOf;
    private final Method blockName;
    private final Constructor<?> newStack;
    private final Method effectKey;
    private final Method vehicle;
    private final Method itemFood;      // up to 1.20.4
    private final Method component;     // later
    private final Object foodComponent;
    private final Method foodHunger;
    private final Method foodReserve;
    private final Method translate;
    private final Method position;
    private final Method biome;
    private final Method biomeName;    // up to 1.15.2
    private final Method registries;   // 1.16.5 and 1.17.1
    private final Method registry;
    private final Method registryKey;
    private final Object biomeRegistry;
    private final Method holderKey;    // 1.18.2 and later
    private final Method keyId;

    ModernGame(Object minecraft) throws ReflectiveOperationException {
        super(minecraft);
        Class<?> game = minecraft.getClass();
        level = Reflect.field(game, "level");
        player = Reflect.field(game, "player");
        fps = Reflect.field(game, "fps");
        options = Reflect.get(Reflect.field(game, "options"), minecraft);
        language = Reflect.findField(options.getClass(), "languageCode");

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

        oldView = Reflect.findField(options.getClass(), "thirdPersonView");
        view = oldView != null ? null : Reflect.method(options.getClass(), "getCameraType");
        firstPerson = view == null ? null : Reflect.method(view.getReturnType(), "isFirstPerson");
        food = Reflect.method(playerType, "getFoodData");
        saturation = Reflect.method(food.getReturnType(), "getSaturationLevel");
        hunger = Reflect.method(food.getReturnType(), "getFoodLevel");
        gameMode = Reflect.field(game, "gameMode");
        losesHealth = Reflect.method(gameMode.getType(), "canHurtPlayer");
        vehicle = Reflect.method(playerType, "getVehicle");
        hurtTime = Reflect.field(playerType, "hurtTime");
        eyeHeight = Reflect.method(playerType, "getEyeHeight");
        itemType = Reflect.method(stack, "getItem");
        itemFood = Reflect.findMethod(itemType.getReturnType(), none, "getFoodProperties");
        if (itemFood == null) {
            component = Reflect.method(stack, new Class<?>[]{Reflect.type(loader, "net.minecraft.core.component.DataComponentType")}, "get");
            foodComponent = Reflect.get(Reflect.field(Reflect.type(loader, "net.minecraft.core.component.DataComponents"), "FOOD"), null);
        } else {
            component = null;
            foodComponent = null;
        }
        Class<?> foodType = Reflect.type(loader, "net.minecraft.world.food.FoodProperties");
        foodHunger = Reflect.method(foodType, "getNutrition", "nutrition");
        foodReserve = Reflect.method(foodType, "getSaturationModifier", "saturation");
        inventory = Reflect.field(playerType, "inventory");
        stacks = Reflect.field(inventory.getType(), "items");
        offHand = Reflect.method(playerType, "getOffhandItem");
        selected = Reflect.field(inventory.getType(), "selected");
        mainArm = Reflect.method(playerType, "getMainArm");

        hit = Reflect.field(game, "hitResult");
        hitType = Reflect.method(hit.getType(), "getType");
        hitPlace = Reflect.method(hit.getType(), "getLocation");
        hitX = Reflect.field(hitPlace.getReturnType(), "x");
        hitY = Reflect.field(hitPlace.getReturnType(), "y");
        hitZ = Reflect.field(hitPlace.getReturnType(), "z");
        hitEntity = Reflect.method(Reflect.type(loader, "net.minecraft.world.phys.EntityHitResult"), "getEntity");
        entityName = Reflect.method(hitEntity.getReturnType(), "getName");
        invisible = Reflect.method(hitEntity.getReturnType(), "isInvisible");
        hitBlock = Reflect.method(Reflect.type(loader, "net.minecraft.world.phys.BlockHitResult"), "getBlockPos");
        Class<?> world = Reflect.type(loader, "net.minecraft.world.level.Level");
        time = Reflect.method(world, "getDayTime", "getOverworldClockTime"); // renamed in 26.1
        state = Reflect.method(world, new Class<?>[]{hitBlock.getReturnType()}, "getBlockState");
        blockOf = Reflect.method(state.getReturnType(), "getBlock");
        blockName = Reflect.method(Reflect.type(loader, "net.minecraft.world.level.block.Block"), "getName");

        newStack = stack.getConstructor(Reflect.type(loader, "net.minecraft.world.level.ItemLike"));
        effectKey = Reflect.method(mobEffect, "getDescriptionId");
        translate = Reflect.method(Reflect.type(loader, "net.minecraft.client.resources.language.I18n"),
                new Class<?>[]{String.class, Object[].class}, "get");
        position = Reflect.method(playerType, "blockPosition", "getCommandSenderBlockPosition");
        biome = Reflect.method(world, new Class<?>[]{position.getReturnType()}, "getBiome");
        Class<?> biomeType = biome.getReturnType();
        Class<?> resourceKey = Reflect.findType(loader, "net.minecraft.resources.ResourceKey");
        holderKey = Reflect.findMethod(biomeType, none, "unwrapKey");
        keyId = holderKey == null ? null : Reflect.method(resourceKey, "location", "identifier");
        registries = holderKey != null ? null : Reflect.findMethod(world, none, "registryAccess");
        biomeName = holderKey != null || registries != null ? null : Reflect.method(biomeType, "getName");
        if (registries == null) {
            registry = null;
            registryKey = null;
            biomeRegistry = null;
        } else {
            Class<?> registryType = Reflect.type(loader, "net.minecraft.core.Registry");
            registry = Reflect.method(registries.getReturnType(), new Class<?>[]{resourceKey}, "registryOrThrow");
            registryKey = Reflect.method(registryType, new Class<?>[]{Object.class}, "getKey");
            biomeRegistry = Reflect.get(Reflect.field(registryType, "BIOME_REGISTRY"), null);
        }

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
    int selectedSlot() {
        return (Integer) Reflect.get(selected, Reflect.get(inventory, Reflect.get(player, minecraft)));
    }

    @Override
    int offHandSide() {
        Object self = Reflect.get(player, minecraft);
        if ((Boolean) Reflect.call(itemEmpty, Reflect.call(offHand, self))) return 0;
        return ((Enum<?>) Reflect.call(mainArm, self)).name().equals("RIGHT") ? -1 : 1;
    }

    @Override
    Object heldStack(Object player) {
        return Reflect.call(heldItem, player);
    }

    @Override
    Collection<?> carried(Object player) {
        List<Object> result = new ArrayList<>((Collection<?>) Reflect.get(stacks, Reflect.get(inventory, player)));
        result.add(Reflect.call(offHand, player));
        return result;
    }

    @Override
    Enum<?> hitKind(Object hit) {
        return (Enum<?>) Reflect.call(hitType, hit);
    }

    @Override
    Object hitEntity(Object hit) {
        return Reflect.call(hitEntity, hit);
    }

    @Override
    double hitDistance(Object hit, Object player) {
        Object place = Reflect.call(hitPlace, hit);
        return distance((Double) Reflect.get(hitX, place) - x(),
                (Double) Reflect.get(hitY, place) - y() - (Float) Reflect.call(eyeHeight, player), (Double) Reflect.get(hitZ, place) - z());
    }

    @Override
    String entityName(Object entity) {
        return text(Reflect.call(entityName, entity));
    }

    @Override
    Object block(Object hit, Object level) {
        return Reflect.call(blockOf, Reflect.call(state, level, Reflect.call(hitBlock, hit)));
    }

    @Override
    Object blockStack(Object hit, Object level, Object block) {
        try {
            return newStack.newInstance(block);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    String blockName(Object block) {
        return text(Reflect.call(blockName, block));
    }

    @Override
    public String biome() {
        Object world = Reflect.get(level, minecraft);
        Object player = player();
        if (world == null || player == null) return "";
        Object found = Reflect.call(biome, world, Reflect.call(position, player));
        if (biomeName != null) return text(Reflect.call(biomeName, found));
        Object id;
        if (holderKey != null) {
            Optional<?> key = (Optional<?>) Reflect.call(holderKey, found);
            if (!key.isPresent()) return "";
            id = Reflect.call(keyId, key.get());
        } else {
            id = Reflect.call(registryKey, Reflect.call(registry, Reflect.call(registries, world), biomeRegistry), found);
            if (id == null) return "";
        }
        return (String) Reflect.call(translate, null, "biome." + id.toString().replace(':', '.').replace('/', '.'), new Object[0]);
    }

    @Override
    public long worldTime() {
        Object world = Reflect.get(level, minecraft);
        return world == null ? 0 : (Long) Reflect.call(time, world);
    }

    @Override
    public boolean isFirstPerson() {
        return oldView != null ? (Integer) Reflect.get(oldView, options) == 0
                : (Boolean) Reflect.call(firstPerson, Reflect.call(view, options));
    }

    @Override
    ItemInfo describeItem(Object stack) {
        if ((Boolean) Reflect.call(itemEmpty, stack)) return null;
        return new ItemInfo(text(Reflect.call(itemName, stack)), Reflect.callInt(itemCount, stack),
                Reflect.callInt(itemDamage, stack), Reflect.callInt(itemMaxDamage, stack), stack);
    }

    @Override
    Object vehicle(Object player) {
        return Reflect.call(vehicle, player);
    }

    @Override
    FoodInfo food(Object stack) {
        Object found = itemFood != null ? Reflect.call(itemFood, Reflect.call(itemType, stack)) : Reflect.call(component, stack, foodComponent);
        if (found == null) return null;
        int hunger = Reflect.callInt(foodHunger, found);
        float reserve = (Float) Reflect.call(foodReserve, found);
        return new FoodInfo(hunger, itemFood != null ? hunger * reserve * 2 : reserve);
    }

    @Override
    EffectInfo describeEffect(Object effect) {
        Object type = Reflect.call(effectType, effect);
        if (holderValue != null) type = Reflect.call(holderValue, type);
        return new EffectInfo(text(Reflect.call(effectName, type)), Reflect.callInt(effectLevel, effect) + 1,
                Reflect.callInt(effectDuration, effect), effectIcon((String) Reflect.call(effectKey, type)));
    }

    private String text(Object component) {
        return (String) Reflect.call(componentText, component);
    }
}
