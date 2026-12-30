package fr.cerostudio.core.game;

import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.FoodInfo;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.ItemInfo;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Family A: 1.7.10 to 1.12.2, SRG names. */
final class LegacyGame extends BaseGame {

    private static final String[] SLOTS = {"HEAD", "CHEST", "LEGS", "FEET"};

    private final Field screen;
    private final Method setScreen;
    private final Method repeatKeys;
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
    private final Method vehicle;
    private final Field oldVehicle;    // up to 1.8.9
    private final Class<?> foodType;
    private final Method foodHunger;
    private final Method foodReserve;
    private final Method effectLevel;
    private final Method effectDuration;
    private final Method translate;
    private final Method packetListener;
    private final Field playerInfos;
    private final Method uuid;
    private final Method playerName;
    private final Method latency;      // 1.8 and later
    private final Field oldLatency;    // 1.7.10
    private final Field view;
    private final Field inventory;
    private final Field stacks;
    private final Field offHand;       // 1.9 and later
    private final Field selected;
    private final Method mainArm;      // 1.9 and later
    private final Field hitType;
    private final Field hitPlace;
    private final Field hitEntity;
    private final Method entityName;
    private final Method hitBlock;     // 1.8 and later
    private final Field hitX;
    private final Field hitY;
    private final Field hitZ;
    private final Method eyeHeight;
    private final Method time;
    private final Method state;        // 1.8 and later
    private final Method blockOf;
    private final Method blockAt;      // 1.7.10
    private final Method pick;         // 1.9 and later
    private final Method pickItem;     // up to 1.8.9
    private final Method pickDamage;
    private final Constructor<?> newStack;
    private final Method localizedName;
    private final Method position;     // 1.8 and later
    private final Method biome;
    private final Field biomeName;
    private final Method effectId;     // up to 1.8.9
    private final Object[] potions;
    private final Method potion;       // 1.9 and later
    private final Method potionIcon;
    private final Method hasPotionIcon;

    LegacyGame(Object minecraft) throws ReflectiveOperationException {
        super(minecraft);
        Class<?> game = minecraft.getClass();
        level = Reflect.field(game, "field_71441_e");
        player = Reflect.field(game, "field_71439_g");
        screen = Reflect.field(game, "field_71462_r");
        setScreen = Reflect.method(game, new Class<?>[]{screen.getType()}, "func_147108_a");
        Class<?> mouse = Reflect.type(loader, "org.lwjgl.input.Mouse");
        repeatKeys = Reflect.method(Reflect.type(loader, "org.lwjgl.input.Keyboard"), new Class<?>[]{boolean.class}, "enableRepeatEvents");
        cursorX = Reflect.method(mouse, "getX");
        cursorY = Reflect.method(mouse, "getY");
        displayWidth = Reflect.field(game, "field_71443_c");
        displayHeight = Reflect.field(game, "field_71440_d");
        fps = Reflect.field(game, "field_71470_ab");
        options = Reflect.get(Reflect.field(game, "field_71474_y"), minecraft);
        language = Reflect.findField(options.getClass(), "field_74363_ab");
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

        view = Reflect.field(options.getClass(), "field_74320_O");
        food = Reflect.method(playerType, "func_71024_bL");
        saturation = Reflect.method(food.getReturnType(), "func_75115_e");
        hunger = Reflect.method(food.getReturnType(), "func_75116_a");
        gameMode = Reflect.field(game, "field_71442_b");
        losesHealth = Reflect.method(gameMode.getType(), "func_78755_b");
        vehicle = Reflect.findMethod(playerType, new Class<?>[0], "func_184187_bx");
        oldVehicle = vehicle != null ? null : Reflect.field(playerType, "field_70154_o");
        foodType = Reflect.type(loader, "net.minecraft.item.ItemFood");
        foodHunger = Reflect.method(foodType, new Class<?>[]{stack}, "func_150905_g");
        foodReserve = Reflect.method(foodType, new Class<?>[]{stack}, "func_150906_h");
        hurtTime = Reflect.field(playerType, "field_70737_aN");
        eyeHeight = Reflect.method(playerType, "func_70047_e");
        itemType = Reflect.method(stack, "func_77973_b");
        inventory = Reflect.field(playerType, "field_71071_by");
        stacks = Reflect.field(inventory.getType(), "field_70462_a");
        offHand = Reflect.findField(inventory.getType(), "field_184439_c");
        selected = Reflect.field(inventory.getType(), "field_70461_c");
        mainArm = Reflect.findMethod(playerType, new Class<?>[0], "func_184591_cq");

        hit = Reflect.field(game, "field_71476_x");
        hitType = Reflect.field(hit.getType(), "field_72313_a");
        hitPlace = Reflect.field(hit.getType(), "field_72307_f");
        hitEntity = Reflect.field(hit.getType(), "field_72308_g");
        // Players have their own versions of these two methods.
        entityName = Reflect.method(hitEntity.getType(), "func_70005_c_");
        invisible = Reflect.method(hitEntity.getType(), "func_82150_aj");
        hitX = Reflect.field(hitPlace.getType(), "field_72450_a");
        hitY = Reflect.field(hitPlace.getType(), "field_72448_b");
        hitZ = Reflect.field(hitPlace.getType(), "field_72449_c");
        hitBlock = Reflect.findMethod(hit.getType(), new Class<?>[0], "func_178782_a");
        Class<?> world = Reflect.type(loader, "net.minecraft.world.World");
        time = Reflect.method(world, "func_72820_D");
        Class<?> block = Reflect.type(loader, "net.minecraft.block.Block");
        localizedName = Reflect.method(block, "func_149732_F");
        if (hitBlock == null) {
            Class<?>[] place = {int.class, int.class, int.class};
            Class<?>[] worldPlace = {world, int.class, int.class, int.class};
            state = null;
            blockOf = null;
            blockAt = Reflect.method(world, place, "func_147439_a");
            pick = null;
            pickItem = Reflect.method(block, worldPlace, "func_149694_d");
            pickDamage = Reflect.method(block, worldPlace, "func_149643_k");
        } else {
            Class<?> place = hitBlock.getReturnType();
            state = Reflect.method(world, new Class<?>[]{place}, "func_180495_p");
            blockOf = Reflect.method(state.getReturnType(), "func_177230_c");
            blockAt = null;
            pick = Reflect.findMethod(block, new Class<?>[]{world, place, state.getReturnType()}, "func_185473_a");
            pickItem = pick != null ? null : Reflect.method(block, new Class<?>[]{world, place}, "func_180665_b");
            pickDamage = pick != null ? null : Reflect.method(block, new Class<?>[]{world, place}, "func_176222_j");
        }
        newStack = pick != null ? null : stack.getDeclaredConstructor(itemType.getReturnType(), int.class, int.class);

        position = Reflect.findMethod(playerType, new Class<?>[0], "func_180425_c");
        biome = position == null ? Reflect.method(world, new Class<?>[]{int.class, int.class}, "func_72807_a")
                : Reflect.method(world, new Class<?>[]{position.getReturnType()}, "func_180494_b");
        biomeName = Reflect.field(biome.getReturnType(), "field_76791_y");

        Class<?> potionType = Reflect.type(loader, "net.minecraft.potion.Potion");
        potion = Reflect.findMethod(effect, new Class<?>[0], "func_188419_a");
        effectId = potion != null ? null : Reflect.method(effect, "func_76456_a");
        potions = potion != null ? null : (Object[]) Reflect.get(Reflect.field(potionType, "field_76425_a"), null);
        potionIcon = Reflect.method(potionType, "func_76392_e");
        hasPotionIcon = Reflect.method(potionType, "func_76400_d");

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

    /** Without this, a key that is held acts only once. */
    @Override
    void setTextInput(boolean enabled) {
        Reflect.call(repeatKeys, null, enabled);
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
    int selectedSlot() {
        return (Integer) Reflect.get(selected, Reflect.get(inventory, Reflect.get(player, minecraft)));
    }

    @Override
    int offHandSide() {
        if (offHand == null) return 0;
        Object self = Reflect.get(player, minecraft);
        Object stack = ((List<?>) Reflect.get(offHand, Reflect.get(inventory, self))).get(0);
        if (describeItem(stack) == null) return 0;
        return ((Enum<?>) Reflect.call(mainArm, self)).name().equals("RIGHT") ? -1 : 1;
    }

    @Override
    Object heldStack(Object player) {
        return Reflect.call(heldItem, player);
    }

    @Override
    Collection<?> carried(Object player) {
        Object owner = Reflect.get(inventory, player);
        Object all = Reflect.get(stacks, owner);
        if (all instanceof Object[]) return Arrays.asList((Object[]) all); // up to 1.8.9
        List<Object> result = new ArrayList<>((Collection<?>) all);
        result.addAll((Collection<?>) Reflect.get(offHand, owner));
        return result;
    }

    @Override
    Enum<?> hitKind(Object hit) {
        return (Enum<?>) Reflect.get(hitType, hit);
    }

    @Override
    Object hitEntity(Object hit) {
        return Reflect.get(hitEntity, hit);
    }

    @Override
    double hitDistance(Object hit, Object player) {
        Object place = Reflect.get(hitPlace, hit);
        // In 1.7.10, the position of the player is already the one of the eyes.
        double eyes = hitBlock == null ? 0 : (Float) Reflect.call(eyeHeight, player);
        return distance((Double) Reflect.get(hitX, place) - x(), (Double) Reflect.get(hitY, place) - y() - eyes,
                (Double) Reflect.get(hitZ, place) - z());
    }

    @Override
    String entityName(Object entity) {
        return (String) Reflect.call(entityName, entity);
    }

    private Object[] place(Object hit) {
        return hitBlock != null ? new Object[]{Reflect.call(hitBlock, hit)} : oldPlace(hit);
    }

    @Override
    Object block(Object hit, Object level) {
        return state == null ? Reflect.call(blockAt, level, place(hit)) : Reflect.call(blockOf, Reflect.call(state, level, place(hit)));
    }

    @Override
    Object blockStack(Object hit, Object level, Object block) {
        Object[] place = place(hit);
        try {
            return pick != null ? Reflect.call(pick, block, level, place[0], Reflect.call(state, level, place)) : picked(block, level, place);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null; // some blocks have no item
        }
    }

    @Override
    String blockName(Object block) {
        return (String) Reflect.call(localizedName, block);
    }

    @Override
    String nameOf(Object block, ItemInfo item) {
        return item != null ? item.getName() : blockName(block);
    }

    @Override
    public String biome() {
        Object world = Reflect.get(level, minecraft);
        Object player = player();
        if (world == null || player == null) return "";
        Object found = position == null ? Reflect.call(biome, world, (int) Math.floor(x()), (int) Math.floor(z()))
                : Reflect.call(biome, world, Reflect.call(position, player));
        return (String) Reflect.get(biomeName, found);
    }

    private Object picked(Object block, Object level, Object[] place) throws ReflectiveOperationException {
        Object[] args = new Object[place.length + 1];
        args[0] = level;
        System.arraycopy(place, 0, args, 1, place.length);
        Object item = Reflect.call(pickItem, block, args);
        return item == null ? null : newStack.newInstance(item, 1, Reflect.call(pickDamage, block, args));
    }

    private static Object[] oldPlace(Object hit) {
        Object[] place = new Object[3];
        String[] names = {"field_72311_b", "field_72312_c", "field_72309_d"};
        for (int i = 0; i < 3; i++) place[i] = Reflect.get(Reflect.findField(hit.getClass(), names[i]), hit);
        return place;
    }

    @Override
    public long worldTime() {
        Object world = Reflect.get(level, minecraft);
        return world == null ? 0 : (Long) Reflect.call(time, world);
    }

    @Override
    public boolean isFirstPerson() {
        return (Integer) Reflect.get(view, options) == 0;
    }

    @Override
    ItemInfo describeItem(Object stack) {
        if (stack == null || (itemEmpty != null && (Boolean) Reflect.call(itemEmpty, stack))) return null;
        return new ItemInfo((String) Reflect.call(itemName, stack), (Integer) Reflect.get(itemCount, stack),
                Reflect.callInt(itemDamage, stack), Reflect.callInt(itemMaxDamage, stack), stack);
    }

    @Override
    Object vehicle(Object player) {
        return vehicle != null ? Reflect.call(vehicle, player) : Reflect.get(oldVehicle, player);
    }

    @Override
    FoodInfo food(Object stack) {
        Object item = Reflect.call(itemType, stack);
        if (!foodType.isInstance(item)) return null;
        int hunger = Reflect.callInt(foodHunger, item, stack);
        return new FoodInfo(hunger, hunger * (Float) Reflect.call(foodReserve, item, stack) * 2);
    }

    @Override
    EffectInfo describeEffect(Object effect) {
        String name = (String) Reflect.call(translate, null, Reflect.call(effectKey, effect), new Object[0]);
        return new EffectInfo(name, Reflect.callInt(effectLevel, effect) + 1, Reflect.callInt(effectDuration, effect), icon(effect));
    }

    /** All in the picture of the inventory, under it, by rows of eight. */
    private EffectInfo.Icon icon(Object effect) {
        Object type = potion != null ? Reflect.call(potion, effect) : potions[Reflect.callInt(effectId, effect)];
        if (type == null || !(Boolean) Reflect.call(hasPotionIcon, type)) return null;
        int index = Reflect.callInt(potionIcon, type);
        int size = EffectInfo.Icon.SIZE;
        return new EffectInfo.Icon("textures/gui/container/inventory.png", index % 8 * size, 198 + index / 8 * size, 256);
    }
}
