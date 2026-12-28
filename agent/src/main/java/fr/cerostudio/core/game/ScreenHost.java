package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.KeyEvent;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.event.client.MouseScrollEvent;
import fr.cerostudio.api.event.client.ScreenOpenEvent;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.core.ui.Canvas;
import fr.cerostudio.core.ui.Icons;
import fr.cerostudio.core.ui.MenuScreen;
import fr.cerostudio.core.ui.Notices;
import fr.cerostudio.core.ui.Surface;
import fr.cerostudio.core.ui.Themes;
import fr.cerostudio.core.ui.Ui;
import fr.cerostudio.core.ui.UiScreen;

import java.util.function.Consumer;

/** Shows the screens of CeroClient in the game and gives them the input. All on the game thread. */
public final class ScreenHost {

    private static final Key MENU_KEY = Key.RIGHT_SHIFT;

    private static Canvas canvas;
    private static Themes themes;
    private static Surface surface;
    private static Ui ui;
    private static ScreenFactory factory;
    private static UiScreen current;
    private static UiScreen requested;
    private static boolean closeRequested;
    private static boolean registered;
    private static boolean textInput;

    private ScreenHost() {}

    /** Opens a screen at the end of the tick, or replaces the current one at once. */
    public static void open(UiScreen screen) {
        if (current != null) {
            current.onClose();
            current = screen;
            ui().reset();
        } else {
            requested = screen;
        }
    }

    static boolean isOpen() {
        return current != null || requested != null;
    }

    /** Never closes at once: the game would still handle the current key, and open its pause menu on Escape. */
    public static void close() {
        closeRequested = true;
    }

    static void tick(BaseGame game) throws ReflectiveOperationException {
        if (!registered) {
            registered = true;
            register(game);
        }
        if (closeRequested) {
            closeRequested = false;
            if (current != null) game.setScreen(null);
        }
        if (requested != null) {
            if (factory == null) factory = new ScreenFactory(game.loader);
            current = requested;
            requested = null;
            ui().reset();
            game.setScreen(factory.create());
        }
        boolean writing = current != null && ui().isWriting();
        if (writing != textInput) {
            textInput = writing;
            game.setTextInput(writing);
        }
    }

    private static void register(BaseGame game) {
        CeroApi.events().register(KeyEvent.class, event -> {
            if (current != null) {
                if (event.getAction() == KeyEvent.Action.RELEASE) {
                    ui().released(event.getKey());
                    return;
                }
                boolean closes = event.getKey() == Key.ESCAPE || event.getKey() == MENU_KEY && !ui().isWriting();
                if (event.getAction() == KeyEvent.Action.PRESS && closes && !ui().isCapturingKey()) {
                    current.onEscape();
                } else {
                    ui().key(event.getKey());
                }
            } else if (event.getKey() == MENU_KEY && event.getAction() == KeyEvent.Action.PRESS && canOpen(game)) {
                open(new MenuScreen());
            }
        });
        CeroApi.events().register(MouseButtonEvent.class, event -> {
            if (current != null) ui().button(event.getButton(), event.isPressed());
        });
        CeroApi.events().register(MouseScrollEvent.class, event -> {
            if (current != null) ui().scroll(event.getAmount());
        });
    }

    /** Not while the player writes in the chat or uses a chest. */
    private static boolean canOpen(BaseGame game) {
        Object screen = game.screen();
        if (screen == null) return game.inWorld();
        String name = screen.getClass().getName();
        ScreenOpenEvent.Type type = GameHooks.screenType(name.substring(name.lastIndexOf('.') + 1));
        return type == ScreenOpenEvent.Type.TITLE || type == ScreenOpenEvent.Type.PAUSE;
    }

    /** @param scene the background of the title is already there */
    static void render(BaseGame game, BaseDraw draw, boolean scene) throws ReflectiveOperationException {
        if (current == null) return;
        ui().setScene(scene);
        paint(game, draw, ui(), target -> {
            current.render(target);
            if (!(current instanceof MenuScreen)) Notices.render(target); // it has the number of messages
        });
    }

    /** What CeroClient shows above the HUD while playing. */
    static void renderNotices(BaseGame game, BaseDraw draw) throws ReflectiveOperationException {
        if (current == null && !game.isDebugScreenOpen() && !Notices.isEmpty()) paint(game, draw, ui(), Notices::render);
    }

    /** Draws an interface at the real size of the window, above what is already on the screen. */
    static void paint(BaseGame game, BaseDraw draw, Ui target, Consumer<Ui> content) throws ReflectiveOperationException {
        int pixelWidth = draw.pixelWidth();
        int pixelHeight = draw.pixelHeight();
        if (pixelWidth <= 0 || pixelHeight <= 0) return; // minimized window
        if (surface == null) surface = new GameSurface(game.minecraft, draw);
        float scale = scale(pixelHeight, target.theme().scale);
        int width = Math.round(pixelWidth / scale);
        int height = Math.round(pixelHeight / scale);
        double gameScale = draw.guiScale();
        target.canvas().begin(pixelWidth, pixelHeight, scale);
        target.begin(draw, width, height, (float) (scale / gameScale), game.mouseX(width), game.mouseY(height));
        content.accept(target);
        target.end();
        draw.pushFront();
        draw.push();
        draw.scale((float) (1 / gameScale));
        target.canvas().end(surface);
        draw.pop();
        draw.pushFront();
        target.drawOverlays();
        draw.pop();
        draw.pop();
    }

    /** Real pixels in a unit of the interface: the window is always about 720 units high, by steps of a quarter. */
    static float scale(int pixelHeight, float themeScale) {
        float steps = Math.round(pixelHeight / 720f * 4) / 4f;
        return Math.max(0.8f, steps) * themeScale;
    }

    /** Created with the first screen: reading the fonts takes a moment. */
    static Ui ui() {
        if (ui == null) ui = createUi();
        return ui;
    }

    /** Another set of controls on the same picture: only one screen is shown at a time. */
    static Ui createUi() {
        if (canvas == null) {
            // On macOS, the drawing classes of Java would open their own application next to the window of the game.
            boolean ownWindow = CeroApi.minecraftVersion().matches("1\\.([7-9]|1[0-2])(\\..*)?");
            if (!ownWindow && System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true");
            Icons icons = new Icons();
            canvas = new Canvas(icons);
            themes = Themes.create(icons);
        }
        return new Ui(canvas, themes);
    }

    /** Center of a control in units of the game, or null: lets the tests use the interface whatever the layout. */
    public static int[] find(String id) {
        return current == null ? null : ui().find(id);
    }

    static void typed(int codePoint) {
        if (current != null) ui().typed(codePoint);
    }

    /** The game closed the screen, for example because the player died. */
    static void closed() {
        if (current == null) return;
        current.onClose();
        current = null;
        CeroApi.modules().save();
    }
}
