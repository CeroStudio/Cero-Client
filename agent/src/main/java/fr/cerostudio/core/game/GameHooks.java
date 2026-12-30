package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.capability.GameCapability;
import fr.cerostudio.api.event.client.ChatEvent;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.event.client.CrosshairEvent;
import fr.cerostudio.api.event.client.EffectsHudEvent;
import fr.cerostudio.api.event.client.FovEvent;
import fr.cerostudio.api.event.client.GammaEvent;
import fr.cerostudio.api.event.client.HotbarEvent;
import fr.cerostudio.api.event.client.KeyEvent;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.event.client.MouseScrollEvent;
import fr.cerostudio.api.event.client.RenderHudEvent;
import fr.cerostudio.api.event.client.ScreenCloseEvent;
import fr.cerostudio.api.event.client.ScreenOpenEvent;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.core.player.BodyPart;
import fr.cerostudio.core.player.SkinHolder;
import fr.cerostudio.core.social.Players;
import fr.cerostudio.core.social.Social;
import fr.cerostudio.core.social.Wardrobe;
import fr.cerostudio.core.social.Worlds;
import fr.cerostudio.core.world.WorldTracker;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Entry points of the mixins, all on the game thread. A hook that fails is turned off and logged once:
 * an unexpected change in the game must never crash it.
 */
public final class GameHooks {

    private static final Logger LOGGER = Logger.getLogger("CeroClient-Game");

    private enum Hook {
        GAME, HUD, MENU, TITLE, KEYBOARD, MOUSE, CHAT, SCREEN, LOGO, WORLD, PLAYER, CAPE, INTRO, MENU_BACKGROUND, WIDGETS, FONT, HOTBAR
    }

    private interface Action {
        void run() throws ReflectiveOperationException;
    }

    private static final Set<Hook> FAILED = EnumSet.noneOf(Hook.class);
    private static final int GLFW_REPEAT = 2;

    private static BaseGame game;
    private static BaseDraw draw;
    private static LegacyInput legacyInput;
    private static Object lastScreen;
    private static TitlePainter title;
    private static Intro intro;
    private static MenuBackground menuBackground;
    private static LoadingScreen loading;
    private static LegacyLoading legacyLoading;
    private static Field gammaField;
    private static NameLogo nameLogo;
    private static LegacyLogo legacyLogo;
    private static LegacyMenuFont legacyFont;
    private static SliderPainter sliders;
    private static boolean hotbarReplaced;
    private static Object playerRenderer;
    private static OldPlayer oldPlayer;
    private static PlayerShape playerShape;
    private static Capes capes;
    private static Thread nameAboveHead; // thread that draws a player

    private GameHooks() {}

    private static void guard(Hook hook, Action action) {
        if (FAILED.contains(hook)) return;
        try {
            action.run();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            FAILED.add(hook);
            LOGGER.log(Level.SEVERE, "Game access disabled (" + hook + ") on this version", e);
        }
    }

    private static boolean isLegacy() {
        return CeroApi.capabilities().has(GameCapability.LWJGL2_DISPLAY);
    }

    private static boolean isSdl() {
        return CeroApi.capabilities().has(GameCapability.LWJGL3_SDL);
    }

    // --- Tick ---

    public static void tickStart() {
        CeroApi.events().post(new ClientTickEvent(ClientTickEvent.Phase.START));
    }

    public static void tickEnd(Object minecraft) {
        if (game == null) {
            guard(Hook.GAME, () -> {
                game = BaseGame.create(minecraft, isLegacy());
                CeroApi.bindGame(game);
            });
            if (game != null) guard(Hook.WORLD, () -> Worlds.start(new WorldAccess(game), CeroApi.minecraftVersion()));
            // The invitations can arrive at once.
            if (game != null) guard(Hook.GAME, Social::start);
        }
        if (game != null) guard(Hook.GAME, () -> {
            String language = game.language();
            if (language != null) CeroApi.followLanguage(language);
        });
        CeroApi.events().post(new ClientTickEvent(ClientTickEvent.Phase.END));
        WorldTracker.onClientTick(minecraft);
        if (game == null) return;
        guard(Hook.MENU, () -> ScreenHost.tick(game));
        guard(Hook.SCREEN, GameHooks::checkScreen);
        guard(Hook.LOGO, Players::tick);
        guard(Hook.WORLD, Worlds::tick);
    }

    private static void checkScreen() {
        Object screen = game.screen();
        if (screen == lastScreen) return;
        lastScreen = screen;
        if (screen == null) {
            CeroApi.events().post(new ScreenCloseEvent());
        } else {
            String name = screen.getClass().getName();
            ScreenOpenEvent.Type type = screenType(name.substring(name.lastIndexOf('.') + 1));
            // The game goes straight to a server: no introduction when the player comes back to the title.
            if (isLegacy() && intro != null && type != ScreenOpenEvent.Type.TITLE) {
                legacyLoading = null;
                guardIntro(intro::close);
            }
            CeroApi.events().post(new ScreenOpenEvent(type, name));
        }
    }

    public static boolean hidesCrosshair() {
        return CeroApi.events().post(new CrosshairEvent()).isCancelled();
    }

    public static boolean hidesEffects() {
        return CeroApi.events().post(new EffectsHudEvent()).isCancelled();
    }

    static ScreenOpenEvent.Type screenType(String simpleName) {
        switch (simpleName) {
            case "TitleScreen":
            case "GuiMainMenu":
                return ScreenOpenEvent.Type.TITLE;
            case "PauseScreen":
            case "GuiIngameMenu":
                return ScreenOpenEvent.Type.PAUSE;
            case "ChatScreen":
            case "GuiChat":
                return ScreenOpenEvent.Type.CHAT;
            case "InventoryScreen":
            case "CreativeModeInventoryScreen":
            case "GuiInventory":
            case "GuiContainerCreative":
                return ScreenOpenEvent.Type.INVENTORY;
            default:
                return ScreenOpenEvent.Type.OTHER;
        }
    }

    // --- HUD ---

    /** @param context the drawing object of the game, or null before 1.16 */
    public static void hud(Object context) {
        away(false);
        if (game == null) return;
        guard(Hook.HUD, () -> {
            if (!game.inWorld() || game.isHudHidden()) return;
            paint(context, draw -> {
                CeroApi.events().post(new RenderHudEvent(draw));
                ScreenHost.renderNotices(game, draw);
            });
        });
    }

    /** Before the game draws the background of its hotbar. */
    public static void hotbar(Object context) {
        hotbarReplaced = false;
        if (game == null) return;
        guard(Hook.HOTBAR, () -> paint(context, draw ->
                hotbarReplaced = CeroApi.events().post(new HotbarEvent(draw, game.selectedSlot(), game.offHandSide())).isCancelled()));
    }

    /** Width of a picture of the hotbar: the bar, the selection and the other hand, but not the attack indicator. */
    public static int hotbarWidth(int width) {
        return hotbarReplaced && (width == 182 || width == 24 || width == 29) ? 0 : width;
    }

    // --- Font and colors of the screens of the game ---

    public static void screenChanges(Object next) {
        guardFont(() -> MenuFont.screen(next, isLegacy()));
    }

    /** Around the world and the HUD, which keep the font of the game. */
    public static void away(boolean starts) {
        guardFont(() -> MenuFont.away(starts));
    }

    private static void guardFont(Action action) {
        guard(Hook.FONT, action);
    }

    public static int textColor(int argb) {
        return FAILED.contains(Hook.FONT) ? argb : MenuFont.color(argb);
    }

    public static boolean textShadow(boolean shadow) {
        return FAILED.contains(Hook.FONT) ? shadow : MenuFont.shadow(shadow);
    }

    /** From 1.21.6, the texts are only made at the end of the frame: too late to know where they are from. */
    public static void textAdded(Object text) {
        if (!MenuFont.isOpen()) return;
        guardFont(() -> Reflect.call(Reflect.method(text.getClass(), "ensurePrepared"), text));
    }

    /** The button becomes white when the mouse is on it. */
    public static void button(Object button) {
        guard(Hook.WIDGETS, () -> {
            Method pointed = Reflect.method(button.getClass(), "isHighlighted", "isHoveredOrFocused", "isHovered");
            boolean enabled = (Boolean) Reflect.get(Reflect.field(button.getClass(), "active"), button);
            MenuFont.onLight(enabled && !isSlider(button) && (Boolean) Reflect.call(pointed, button));
        });
    }

    private static boolean isSlider(Object button) {
        for (Class<?> type = button.getClass(); type != null; type = type.getSuperclass()) if (type.getSimpleName().equals("AbstractSliderButton")) return true;
        return false;
    }

    public static void legacyButton(Object button) {
        guard(Hook.WIDGETS, () -> {
            boolean pointed = (Boolean) Reflect.get(Reflect.field(button.getClass(), "field_146123_n"), button);
            // The game always answers 0 for its sliders.
            MenuFont.onLight(Reflect.callInt(Reflect.method(button.getClass(), new Class<?>[]{boolean.class}, "func_146114_a"), button, pointed) == 2);
        });
    }

    public static void afterButton() {
        MenuFont.onLight(false);
    }

    /** Up to 1.12.2. */
    public static InputStream gamePicture(Object id, InputStream own) {
        if (!DarkPictures.changes(id.toString()) || !usesDarkPictures()) return own;
        InputStream dark = DarkPictures.stream(id.toString());
        return dark == null ? own : dark;
    }

    private static boolean usesDarkPictures() {
        guard(Hook.WIDGETS, () -> DarkPictures.use(!LegacyPacks.replace(GameHooks.class.getClassLoader(), DarkPictures.WITNESSES)));
        return DarkPictures.isActive();
    }

    // --- Screens ---

    /** Called by the screen of {@link ScreenFactory}. */
    public static void screen(Object context) {
        guard(Hook.MENU, () -> paint(context, draw -> ScreenHost.render(game, draw, menuBackground(context, false))));
        if (FAILED.contains(Hook.MENU)) game.setScreen(null);
    }

    public static void screenClosed() {
        guard(Hook.MENU, ScreenHost::closed);
    }

    public static void typed(int codePoint) {
        ScreenHost.typed(codePoint);
    }

    // --- Loading and title ---

    /** From 1.14.4, before the loading screen is drawn. Returns true if the game must not draw it. */
    public static boolean beforeLoading(Object overlay, Object context) {
        boolean[] replaced = new boolean[1];
        guardIntro(() -> {
            if (loading == null) {
                if (!LoadingScreen.isFirst(overlay)) return;
                loading = new LoadingScreen(overlay);
                intro = loading.intro();
            }
            replaced[0] = loading.before(context);
        });
        return replaced[0];
    }

    public static void afterLoading(Object context) {
        if (loading != null) guardIntro(() -> loading.after(context));
    }

    /** Up to 1.12.2: the first picture. Returns true if the game must not draw its own. */
    public static boolean legacySplash() {
        boolean[] replaced = new boolean[1];
        guardIntro(() -> {
            legacyLoading = new LegacyLoading();
            intro = legacyLoading.intro();
            legacyLoading.draw();
            replaced[0] = true;
        });
        return replaced[0];
    }

    /** Up to 1.12.2: the game opens a file. */
    public static void legacyLoading() {
        if (legacyLoading != null && legacyLoading.isTime()) guardIntro(legacyLoading::draw);
    }

    /** Up to 1.12.2: above the title, which is already open. */
    public static boolean isIntroPlaying() {
        return isLegacy() && intro != null && intro.isReady() && !intro.isOver();
    }

    private static void guardIntro(Action action) {
        guard(Hook.INTRO, action);
        if (FAILED.contains(Hook.INTRO) && intro != null) intro.stop();
    }

    /** After the game has drawn its title screen. */
    public static void title(Object context, Object screen) {
        if (!isLegacy() || intro == null || intro.isOver()) {
            paintTitle(context, screen);
            return;
        }
        legacyLoading = null;
        // Once behind the logo, as soon as possible: the first time takes a moment.
        if (title == null) paintTitle(context, screen);
        intro.ready();
        boolean[] covered = new boolean[1];
        guardIntro(() -> covered[0] = intro.render(context));
        if (!covered[0]) paintTitle(context, screen);
    }

    private static void paintTitle(Object context, Object screen) {
        if (game == null) return;
        guard(Hook.TITLE, () -> {
            if (title == null) {
                title = new TitlePainter(game);
                Method ready = Reflect.findMethod(game.loader.getClass(), new Class<?>[0], "gameReady");
                if (ready != null) Reflect.call(ready, game.loader);
            }
            paint(context, draw -> {
                draw.pushFront();
                boolean[] scene = new boolean[1];
                if (intro != null) guardIntro(() -> scene[0] = intro.background(context, 0));
                title.render(draw, context, screen, scene[0]);
                if (scene[0]) guardIntro(() -> intro.foreground(context));
                draw.pop();
            });
        });
    }

    /** Before the game draws the background of a screen. Returns true if ours replaces it. */
    public static boolean menuBackground(Object context, Object screen) {
        return menuBackground(context, true);
    }

    /** From 1.21. The game makes it darker itself. The title is covered later. */
    public static boolean panorama(Object context, Object screen) {
        return !screen.getClass().getSimpleName().equals("TitleScreen") && menuBackground(context, false);
    }

    private static boolean menuBackground(Object context, boolean shaded) {
        boolean[] drawn = new boolean[1];
        onMenu(background -> drawn[0] = background.screen(context, shaded));
        return drawn[0];
    }

    /** Around the drawing of a list, up to 1.20.4. */
    public static void beforeList(Object context, Object list) {
        onMenu(background -> background.beforeList(context, list));
    }

    public static void insideList(Object list) {
        onMenu(background -> background.insideList(list));
    }

    public static void afterList(Object list) {
        onMenu(background -> background.afterList(list));
    }

    private interface MenuAction {
        void run(MenuBackground background) throws ReflectiveOperationException;
    }

    private static void onMenu(MenuAction action) {
        if (game == null || intro == null || Reflect.get(game.level, game.minecraft) != null) return;
        guard(Hook.MENU_BACKGROUND, () -> {
            if (menuBackground == null) menuBackground = new MenuBackground(game, intro);
            action.run(menuBackground);
        });
    }

    private interface Painter {
        void paint(BaseDraw draw) throws ReflectiveOperationException;
    }

    private static void paint(Object context, Painter painter) throws ReflectiveOperationException {
        draw().begin(context);
        try {
            painter.paint(draw);
        } finally {
            draw.end();
        }
    }

    private static BaseDraw draw() throws ReflectiveOperationException {
        if (draw == null) draw = BaseDraw.create(game.minecraft, isLegacy());
        return draw;
    }

    // --- Look of the buttons ---

    /** When the first button is made: the main menu can be drawn before the first tick. */
    public static String buttons() {
        // Up to 1.12.2, there is no pack to give the picture.
        if (isLegacy()) guard(Hook.WIDGETS, () -> {
            if (draw == null) {
                Class<?> type = Reflect.type(GameHooks.class.getClassLoader(), "net.minecraft.client.Minecraft");
                draw = BaseDraw.create(Reflect.call(Reflect.method(type, "func_71410_x"), null), true);
            }
            draw.textureId(Widgets.BUTTONS);
        });
        return Widgets.BUTTONS;
    }

    /** Before the game draws the knob of a slider, which is transparent: ours is drawn here. */
    public static void sliderKnob(Object context, Object slider) {
        if (game == null) return;
        guard(Hook.WIDGETS, () -> {
            if (sliders == null) sliders = new SliderPainter(game.loader);
            paint(context, draw -> sliders.draw(draw, slider));
            draw.bind(Widgets.KNOB);
        });
    }

    // --- Camera and light ---

    public static double fov(double fov) {
        FovEvent event = new FovEvent(fov);
        CeroApi.events().post(event);
        return event.getFov();
    }

    public static double gamma(double gamma) {
        GammaEvent event = new GammaEvent(gamma);
        CeroApi.events().post(event);
        return event.getGamma();
    }

    /** Up to 1.18.2, the option is a plain field of this object. */
    public static double gammaOf(Object options) {
        if (gammaField == null) gammaField = Reflect.findField(options.getClass(), "gamma", "field_74333_Y");
        return gamma(((Number) Reflect.get(gammaField, options)).doubleValue());
    }

    // --- Keyboard and mouse ---

    /** Up to 1.12.2: the event is read from LWJGL. */
    public static void legacyKey() {
        guard(Hook.KEYBOARD, () -> {
            LegacyInput input = legacyInput();
            KeyEvent.Action action = !input.keyPressed() ? KeyEvent.Action.RELEASE
                    : input.keyRepeated() ? KeyEvent.Action.REPEAT : KeyEvent.Action.PRESS;
            CeroApi.events().post(new KeyEvent(Key.fromLwjgl2(input.key()), action));
        });
    }

    /** 1.13 to 1.21.8. */
    public static void key(int code, int action) {
        CeroApi.events().post(new KeyEvent(Key.fromGlfw(code), action == 0 ? KeyEvent.Action.RELEASE
                : action == GLFW_REPEAT ? KeyEvent.Action.REPEAT : KeyEvent.Action.PRESS));
    }

    /** From 1.21.9, the key is in an object, which also tells the repetitions from 26.4. */
    public static void key(Object event, int action) {
        guard(Hook.KEYBOARD, () -> {
            int code = Reflect.callInt(Reflect.method(event.getClass(), "key"), event);
            if (!isSdl()) {
                key(code, action);
                return;
            }
            Method repeat = Reflect.findMethod(event.getClass(), new Class<?>[0], "repeat");
            boolean repeated = action < 0 || (repeat != null && (Boolean) Reflect.call(repeat, event));
            CeroApi.events().post(new KeyEvent(Key.fromSdl(code), action == 0 ? KeyEvent.Action.RELEASE
                    : repeated ? KeyEvent.Action.REPEAT : KeyEvent.Action.PRESS));
        });
    }

    /** Up to 1.12.2: the event is read from LWJGL. */
    public static void legacyMouse() {
        guard(Hook.MOUSE, () -> {
            LegacyInput input = legacyInput();
            if (input.button() >= 0) button(input.button(), input.buttonPressed() ? 1 : 0);
            if (input.wheel() != 0) scroll(input.wheel() / 120.0);
        });
    }

    public static void button(int button, int action) {
        CeroApi.events().post(new MouseButtonEvent(button, action != 0));
    }

    /** From 1.21.9, the button is in an object. */
    public static void button(Object info, int action) {
        guard(Hook.MOUSE, () -> {
            int button = Reflect.callInt(Reflect.method(info.getClass(), "button"), info);
            button(isSdl() ? fromSdlButton(button) : button, action);
        });
    }

    /** SDL starts at 1 and puts the middle button before the right one. */
    static int fromSdlButton(int button) {
        switch (button) {
            case 2:
                return MouseButtonEvent.MIDDLE;
            case 3:
                return MouseButtonEvent.RIGHT;
            default:
                return button - 1;
        }
    }

    public static void scroll(double amount) {
        if (amount != 0) CeroApi.events().post(new MouseScrollEvent(amount));
    }

    private static LegacyInput legacyInput() throws ReflectiveOperationException {
        if (legacyInput == null) legacyInput = new LegacyInput(GameHooks.class.getClassLoader());
        return legacyInput;
    }

    // --- Logo before the names ---

    private interface Naming {
        Object name(NameLogo logo) throws ReflectiveOperationException;
    }

    private static Object named(Object shown, Naming naming) {
        Object[] result = {shown};
        guard(Hook.LOGO, () -> {
            if (nameLogo == null) nameLogo = new NameLogo(GameHooks.class.getClassLoader());
            result[0] = naming.name(nameLogo);
        });
        return result[0];
    }

    /** @param info player in the list of the server, or its name in 1.7.10 */
    public static Object nameInList(Object info, Object shown) {
        return named(shown, logo -> info instanceof String ? logo.add((String) info, shown) : logo.inList(info, shown));
    }

    public static Object nameAboveHead(Object entity, Object shown) {
        return named(shown, logo -> logo.aboveHead(entity, shown));
    }

    /** Up to 1.21.1, the game asks the name of a player while it draws it, and at many other moments. */
    public static void drawingPlayer(boolean drawing) {
        nameAboveHead = drawing ? Thread.currentThread() : null;
    }

    public static Object displayName(Object player, Object shown) {
        return nameAboveHead == Thread.currentThread() ? nameAboveHead(player, shown) : shown;
    }

    /** From 1.14. */
    public static List<?> packs(List<?> packs) {
        Object[] result = {packs};
        guard(Hook.LOGO, () -> {
            try {
                result[0] = LogoPack.addTo(packs);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        return (List<?>) result[0];
    }

    /** 1.14.4. */
    public static void firstPacks(Object manager) {
        guard(Hook.LOGO, () -> {
            try {
                LogoPack.addToManager(manager);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** Up to 1.12.2: width of the letter if it is the logo or if the font is ours, or 0. */
    public static float letter(Object font, char letter, boolean draw) {
        float[] width = {0};
        if (letter != NameLogo.LETTER) {
            if (MenuFont.isActive()) guardFont(() -> {
                LegacyMenuFont own = legacyFont();
                if (own.has(font, letter)) width[0] = draw ? own.draw(letter) : own.width(letter);
            });
            return width[0];
        }
        guard(Hook.LOGO, () -> {
            if (legacyLogo == null) legacyLogo = new LegacyLogo(GameHooks.class.getClassLoader(), font.getClass());
            width[0] = draw ? legacyLogo.draw(font) : LegacyLogo.WIDTH;
        });
        return width[0];
    }

    private static LegacyMenuFont legacyFont() throws ReflectiveOperationException {
        if (legacyFont == null) {
            ClassLoader loader = GameHooks.class.getClassLoader();
            Object minecraft = Reflect.call(Reflect.method(Reflect.type(loader, "net.minecraft.client.Minecraft"), "func_71410_x"), null);
            if (draw == null) draw = BaseDraw.create(minecraft, true);
            legacyFont = new LegacyMenuFont(loader, draw, minecraft);
        }
        return legacyFont;
    }

    /** Up to 1.12.2. */
    public static void textDrawn() {
        if (legacyFont != null) guardFont(legacyFont::end);
    }

    /** Up to 1.12.2: the game would add whole numbers. Negative to let it do so. */
    public static int textWidth(Object font, String text) {
        int[] result = {-1};
        if (text != null && MenuFont.isActive()) guardFont(() -> result[0] = legacyFont().width(font, text));
        return result[0];
    }

    // --- Capes ---

    private interface Dressing {
        Object dress(Capes capes) throws ReflectiveOperationException;
    }

    private static Object dressed(Object own, Dressing dressing) {
        Object[] result = {own};
        guard(Hook.CAPE, () -> {
            if (capes == null) {
                ClassLoader loader = GameHooks.class.getClassLoader();
                capes = new Capes(loader, new NameLogo(loader), isLegacy());
            }
            result[0] = dressing.dress(capes);
        });
        return result[0];
    }

    /** Up to 1.20.1. */
    public static Object cape(Object player, Object own) {
        return dressed(own, capes -> capes.cape(player, own));
    }

    /** 1.7.10 asks before it takes the picture. */
    public static boolean hasCape(Object player, boolean own) {
        return dressed(own ? player : null, capes -> capes.cape(player, own ? player : null)) != null;
    }

    public static Object skinTexture(Object player, Object own) {
        // 1.7.10 only knows a part of a skin: OldPlayer draws it.
        return playerRenderer != null ? own : dressed(own, capes -> capes.skinTexture(player, own));
    }

    public static String skinModel(Object player, String own) {
        return (String) dressed(own, capes -> capes.model(player, own));
    }

    public static Object wings(Object player, Object own) {
        return dressed(own, capes -> capes.wings(player, own));
    }

    /** From 1.20.2. */
    public static Object skin(Object player, Object own) {
        return dressed(own, capes -> capes.skin(player, own));
    }

    // --- Shape of the players, from 1.8 ---

    public static void playerShape(Object renderer, boolean slim) {
        guard(Hook.PLAYER, () -> {
            if (playerShape == null) playerShape = new PlayerShape(GameHooks.class.getClassLoader(), isLegacy());
            playerShape.fill(Reflect.get(Reflect.field(renderer.getClass(), "model", "field_77045_g"), renderer), slim);
        });
    }

    // --- Players of 1.7.10 ---

    public static void playerRenderer(Object renderer) {
        playerRenderer = renderer;
        oldPlayer = null;
    }

    /** The pose is ready. True if the game has nothing left to draw. */
    public static boolean drawPlayer(Object model, Object entity) {
        return entity instanceof SkinHolder && drawPlayer(model, entity, null);
    }

    public static boolean drawArm(Object player) {
        return drawPlayer(null, player, BodyPart.RIGHT_ARM);
    }

    private static boolean drawPlayer(Object model, Object player, BodyPart only) {
        boolean[] drawn = {false};
        guard(Hook.PLAYER, () -> {
            if (playerRenderer == null) return;
            if (oldPlayer == null) oldPlayer = new OldPlayer(GameHooks.class.getClassLoader(), playerRenderer);
            if (only == null && !oldPlayer.draws(model)) return;
            oldPlayer.draw(player, only, (Wardrobe.Worn) dressed(null, capes -> capes.skinOf(player)));
            drawn[0] = true;
        });
        return drawn[0];
    }

    /** On the thread of the download. */
    public static void skinReceived(BufferedImage sent, BufferedImage kept) {
        OldPlayer.received(sent, kept);
    }

    /** @param player who asked for this image, or null */
    public static void skinDetails(Object texture, Object type, Object player) {
        if (!(player instanceof SkinHolder) || !"SKIN".equals(String.valueOf(type))) return;
        guard(Hook.PLAYER, () -> {
            Method details = Reflect.method(texture.getClass(), new Class<?>[]{String.class}, "getMetadata");
            ((SkinHolder) player).cero$setSlim("slim".equals(Reflect.call(details, texture, "model")));
        });
    }

    // --- Chat ---

    public static void chat(Object component) {
        guard(Hook.CHAT, () -> {
            Method text = Reflect.method(component.getClass(), "getString", "func_150260_c");
            CeroApi.events().post(new ChatEvent((String) Reflect.call(text, component)));
        });
    }
}
