package fr.cerostudio.core.game;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;

/**
 * The font of CeroClient in the screens of the game. The world and the HUD behind them keep the one of the game, and so do
 * the screens where the length of a text matters to the other players. All on the game thread.
 */
final class MenuFont {

    /** In real pixels of the letters for a unit of the interface: they are only sharp at their own size. */
    static final int[] SCALES = {2, 3, 4};
    static final String ID = "cero:menu_";
    static final float SIZE = 8.6f;

    private static final int TITLE = 0x404040;  // the game writes it on its light panels
    private static final int LIGHT = 0xE4E4E7;
    private static final int DARK = 0x0A0A0B;

    /** A chat, a book or a sign is read by others with the font of the game, and our screens draw the HUD themselves. */
    private static final Set<String> EXCLUDED = new HashSet<>(Arrays.asList(
            "ChatScreen", "InBedChatScreen", "GuiChat", "GuiSleepMP", "BookEditScreen", "BookViewScreen", "BookSignScreen", "LecternScreen",
            "GuiScreenBook", "SignEditScreen", "HangingSignEditScreen", "AbstractSignEditScreen", "GuiEditSign", "GeneratedScreen",
            "TitleScreen", "GuiMainMenu"));

    private static boolean open;
    private static int away;            // drawing the world or the HUD
    private static boolean onLight;     // drawing a button that became white
    private static MenuFont modern;     // null up to 1.12.2, or before the first screen

    private final Object[] fonts;
    private final Field source;
    private final Object[] originals;
    private final Object[][] ours;      // for each scale, then each font
    private final Object window;
    private final Method guiScale;
    private boolean applied;

    /** @param next the screen, or null */
    static void screen(Object next, boolean legacy) throws ReflectiveOperationException {
        open = next != null && !EXCLUDED.contains(next.getClass().getSimpleName());
        if (open && !legacy && modern == null) modern = new MenuFont(MenuFont.class.getClassLoader());
        update();
    }

    static void away(boolean starts) {
        away = Math.max(0, away + (starts ? 1 : -1));
        update();
    }

    static boolean isOpen() {
        return open;
    }

    static boolean isActive() {
        return open && away == 0;
    }

    static void onLight(boolean light) {
        onLight = light;
    }

    /** @param argb sometimes without its alpha, which then means opaque */
    static int color(int argb) {
        if (!isActive()) return argb;
        if (onLight) return argb & 0xFF000000 | DARK;
        return DarkPictures.isActive() && (argb & 0xFFFFFF) == TITLE ? argb & 0xFF000000 | LIGHT : argb;
    }

    static boolean shadow(boolean shadow) {
        return shadow && !isActive();
    }

    private static void update() {
        if (modern != null) modern.apply(isActive());
    }

    private MenuFont(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> type = Reflect.type(loader, "net.minecraft.client.Minecraft");
        Object game = Reflect.call(Reflect.method(type, "getInstance"), null);
        Field other = Reflect.findField(type, "fontFilterFishy");
        Object font = Reflect.get(Reflect.field(type, "font"), game);
        fonts = other == null ? new Object[]{font} : new Object[]{font, Reflect.get(other, game)};
        source = Reflect.field(font.getClass(), "fonts", "provider");
        originals = new Object[fonts.length];
        ours = new Object[SCALES.length][fonts.length];
        for (int i = 0; i < fonts.length; i++) originals[i] = Reflect.get(source, fonts[i]);
        Class<?> idType = Reflect.type(loader, "net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation");
        for (int scale = 0; scale < SCALES.length; scale++) {
            Object id = LogoPack.id(idType, ID + SCALES[scale]);
            for (int i = 0; i < fonts.length; i++) ours[scale][i] = replaced(loader, type, game, originals[i], idType, id);
        }
        window = Reflect.get(Reflect.field(type, "window"), game);
        guiScale = Reflect.method(window.getClass(), "getGuiScale");
    }

    /** What gives the letters, with our font instead of the default one. */
    private Object replaced(ClassLoader loader, Class<?> gameType, Object game, Object original, Class<?> idType, Object id)
            throws ReflectiveOperationException {
        if (source.getName().equals("provider")) { // from 1.21.9
            Class<?> description = Reflect.type(loader, "net.minecraft.network.chat.FontDescription");
            Object normal = Reflect.get(Reflect.field(description, "DEFAULT"), null);
            Object own = Reflect.type(loader, description.getName() + "$Resource").getConstructor(idType).newInstance(id);
            return Proxy.newProxyInstance(loader, new Class<?>[]{source.getType()}, (proxy, method, args) -> {
                if (args != null && args.length == 1 && normal.equals(args[0])) args = new Object[]{own};
                return Reflect.call(accessible(method), original, args == null ? new Object[0] : args);
            });
        }
        if (original instanceof Function) { // from 1.16
            Object normal = LogoPack.id(idType, "minecraft:default");
            @SuppressWarnings("unchecked") Function<Object, Object> sets = (Function<Object, Object>) original;
            return (Function<Object, Object>) asked -> sets.apply(normal.equals(asked) ? id : asked);
        }
        Object manager = Reflect.get(Reflect.field(gameType, "fontManager"), game);
        return Reflect.get(source, Reflect.call(Reflect.method(manager.getClass(), new Class<?>[]{idType}, "get"), manager, id));
    }

    private static Method accessible(Method method) {
        method.setAccessible(true);
        return method;
    }

    private void apply(boolean active) {
        if (active == applied) return;
        applied = active;
        Object[] next = active ? ours[scale(((Number) Reflect.call(guiScale, window)).doubleValue())] : originals;
        for (int i = 0; i < fonts.length; i++) Reflect.set(source, fonts[i], next[i]);
    }

    /** The size that needs the least resizing: exact, then a multiple, then the closest. */
    static int scale(double gui) {
        int best = 0;
        double bestError = Double.MAX_VALUE;
        for (int i = 0; i < SCALES.length; i++) {
            double ratio = Math.max(gui / SCALES[i], SCALES[i] / gui);
            double error = Math.abs(ratio - Math.rint(ratio)) * 4 + ratio;
            if (error < bestError) {
                bestError = error;
                best = i;
            }
        }
        return best;
    }
}
