package fr.cerostudio.core.game;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** From 1.14.4: plays the introduction instead of the loading screen of the game, which still does its work. */
final class LoadingScreen {

    private final Object overlay;
    private final Object minecraft;
    private final Intro intro;
    private final Field fadeOutStart;
    private final Object screenOwner; // the game, or its Gui from 26.2
    private final Field screen;
    private final Method setOverlay;
    private final Class<?> titleScreen;
    private final Method renderScreen;

    LoadingScreen(Object overlay) throws ReflectiveOperationException {
        this.overlay = overlay;
        minecraft = Reflect.get(Reflect.field(overlay.getClass(), "minecraft"), overlay);
        ClassLoader loader = minecraft.getClass().getClassLoader();
        fadeOutStart = Reflect.field(overlay.getClass(), "fadeOutStart");
        Field ownScreen = Reflect.findField(minecraft.getClass(), "screen");
        screenOwner = ownScreen != null ? minecraft : Reflect.get(Reflect.field(minecraft.getClass(), "gui"), minecraft);
        screen = ownScreen != null ? ownScreen : Reflect.field(screenOwner.getClass(), "screen");
        setOverlay = Reflect.method(screenOwner.getClass(),
                new Class<?>[]{Reflect.type(loader, "net.minecraft.client.gui.screens.Overlay")}, "setOverlay");
        titleScreen = Reflect.type(loader, "net.minecraft.client.gui.screens.TitleScreen");
        renderScreen = findRender(screen.getType());
        intro = new Intro(Stage.create(minecraft));
    }

    /** Not when the resources are loaded again later. */
    static boolean isFirst(Object overlay) throws ReflectiveOperationException {
        return !(Boolean) Reflect.get(Reflect.field(overlay.getClass(), "fadeIn"), overlay);
    }

    private static Method findRender(Class<?> screen) throws NoSuchMethodException {
        for (String name : new String[]{"extractRenderStateWithTooltipAndSubtitles", "renderWithTooltipAndSubtitles", "renderWithTooltip", "render"}) {
            for (Method method : screen.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.isBridge()) continue;
                method.setAccessible(true);
                return method;
            }
        }
        throw new NoSuchMethodException(screen.getName() + ".render");
    }

    Intro intro() {
        return intro;
    }

    /** Before the loading screen is drawn. Returns true if the game must not draw it. */
    boolean before(Object context) throws ReflectiveOperationException {
        if (intro.isOver() || (Long) Reflect.get(fadeOutStart, overlay) < 0) return false;
        Object shown = Reflect.get(screen, screenOwner);
        if (!titleScreen.isInstance(shown)) { // the fade of the game
            intro.close();
            return false;
        }
        if (!intro.isReady()) {
            draw(shown, context);
            intro.ready();
        }
        if (!intro.render(context)) {
            Reflect.call(setOverlay, screenOwner, (Object) null);
            draw(shown, context);
        }
        return true;
    }

    /** After it. Up to 1.21.8, the loading only goes on when the game draws its screen: ours covers it. */
    void after(Object context) throws ReflectiveOperationException {
        if (!intro.isReady()) intro.render(context);
    }

    /** The parameters are the drawing object, the mouse and the time: not all of them on every version. */
    private void draw(Object shown, Object context) {
        Class<?>[] types = renderScreen.getParameterTypes();
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            args[i] = types[i] == int.class ? (Object) (-1) : types[i] == float.class ? (Object) 0f : context;
        }
        Reflect.call(renderScreen, shown, args);
    }
}
