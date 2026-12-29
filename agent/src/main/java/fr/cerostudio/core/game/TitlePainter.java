package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.core.player.Portrait;
import fr.cerostudio.core.player.Skins;
import fr.cerostudio.core.social.Wardrobe;
import fr.cerostudio.core.ui.Canvas;
import fr.cerostudio.core.ui.MenuScreen;
import fr.cerostudio.core.ui.Theme;
import fr.cerostudio.core.ui.Ui;

import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Covers the title screen of the game with ours. The buttons stay those of the game, at the same place: they
 * are only drawn again, so everything the game offers keeps working.
 */
final class TitlePainter {

    private static final String COPYRIGHT = "Copyright Mojang AB. Do not distribute!";
    private static final float SMALL = 12;
    private static final float PLAYER_RATIO = 0.72f; // width of its picture for a height of 1
    private static final float BRAND_RATIO = 998f / 159; // of title.png
    private static final double FRONT = 0.45;
    private static final double CAPE_SIDE = 2; // the same as in the launcher: the cape is seen
    private static final double TURN_STEP = 0.05;
    private static final int SHADE = 0xA6000000; // behind a button, above a background

    private final BaseGame game;
    private final Class<?> widgetType;
    private final Field x;
    private final Field y;
    private final Field width;
    private final Field height;
    private final Field visible;
    private final Field active;
    private final Field message;
    private final Field buttons;        // up to 1.12.2
    private final Method children;      // later
    private final Method focused;       // null if the version has none
    private final Method render;
    private final Method translate;     // null up to 1.12.2
    private Field friendRequests;       // from 26.2
    private final Method setTooltip;    // from 1.19.4
    private Method messageText;
    private boolean clicked;
    private boolean onScene;
    // The player at the right of the buttons, that the mouse turns.
    private Wardrobe.Look look;
    private BufferedImage player;
    private int playerSteps;            // angle of the picture
    private double turn;
    private boolean held;
    private boolean turning;
    private int lastMouse;
    private Ui ui;

    TitlePainter(BaseGame game) throws ReflectiveOperationException {
        this.game = game;
        widgetType = Reflect.type(game.loader, "net.minecraft.client.gui.components.AbstractWidget", "net.minecraft.client.gui.GuiButton");
        x = Reflect.field(widgetType, "x", "field_146128_h");
        y = Reflect.field(widgetType, "y", "field_146129_i");
        width = Reflect.field(widgetType, "width", "field_146120_f");
        height = Reflect.field(widgetType, "height", "field_146121_g");
        visible = Reflect.field(widgetType, "visible", "field_146125_m");
        active = Reflect.field(widgetType, "active", "field_146124_l");
        message = Reflect.field(widgetType, "message", "field_146126_j");
        focused = Reflect.findMethod(widgetType, new Class<?>[0], "isFocused");
        Class<?> screen = Reflect.type(game.loader, "net.minecraft.client.gui.screens.Screen", "net.minecraft.client.gui.GuiScreen");
        buttons = Reflect.findField(screen, "field_146292_n");
        children = buttons != null ? null : Reflect.method(screen, "children");
        render = findRender();
        Class<?> tooltip = Reflect.findType(game.loader, "net.minecraft.client.gui.components.Tooltip");
        setTooltip = tooltip == null ? null : Reflect.findMethod(widgetType, new Class<?>[]{tooltip}, "setTooltip");
        Class<?> language = Reflect.findType(game.loader, "net.minecraft.client.resources.language.I18n");
        translate = language == null ? null : Reflect.findMethod(language, new Class<?>[]{String.class, Object[].class}, "get");
        CeroApi.events().register(MouseButtonEvent.class, event -> {
            if (event.getButton() != MouseButtonEvent.LEFT) return;
            held = event.isPressed();
            if (held) clicked = true;
        });
    }

    private Method findRender() throws NoSuchMethodException {
        for (String name : new String[]{"extractRenderState", "render", "func_191745_a", "func_146112_a"}) {
            for (Method method : widgetType.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.isBridge()) continue;
                method.setAccessible(true);
                return method;
            }
        }
        throw new NoSuchMethodException(widgetType.getName() + ".render");
    }

    /** @param scene a background with the name is already there */
    void render(BaseDraw draw, Object context, Object screen, boolean scene) throws ReflectiveOperationException {
        List<Object> widgets = new ArrayList<>();
        Collection<?> all = (Collection<?>) (buttons != null ? Reflect.get(buttons, screen) : Reflect.call(children, screen));
        for (Object widget : all) if (widgetType.isInstance(widget) && (Boolean) Reflect.get(visible, widget)) widgets.add(widget);
        if (ui == null) ui = ScreenHost.createUi();
        ScreenHost.paint(game, draw, ui, target -> paint(widgets, scene));
        // An icon we do not know is drawn by the game, above.
        draw.pushFront();
        for (Object widget : widgets) {
            if (isIcon(widget) && icon(widget) == null) original(context, widget, game.mouseX(draw.screenWidth()), game.mouseY(draw.screenHeight()));
        }
        draw.pop();
        clicked = false;
    }

    private void paint(List<Object> widgets, boolean scene) {
        onScene = scene;
        Theme theme = ui.theme();
        Canvas canvas = ui.canvas();
        if (!scene) canvas.fill(0, 0, ui.width(), ui.height(), 0, theme.background | 0xFF000000);

        int firstButton = ui.height();
        boolean copyrightShown = false;
        for (Object widget : widgets) {
            if (text(widget).startsWith("Copyright")) copyrightShown = true;
            else firstButton = Math.min(firstButton, unit(y, widget));
        }
        if (!scene) brand(canvas, firstButton);
        Object named = null;
        for (Object widget : widgets) {
            if (!isIcon(widget)) widget(canvas, theme, widget);
            else if (icon(widget) != null && iconWidget(canvas, theme, widget)) named = widget;
        }

        String menu = CeroApi.lang().get("title.menu");
        int menuWidth = ui.buttonWidth(menu);
        int menuX = ui.width() - menuWidth - 16;
        if (scene) canvas.fill(menuX, 16, menuWidth, Ui.CONTROL_HEIGHT, theme.controlRadius, SHADE);
        ui.button("title-menu", menu, menuX, 16, menuWidth, Ui.CONTROL_HEIGHT, Ui.Style.OUTLINED);
        if (clicked && ui.hover(menuX, 16, menuWidth, Ui.CONTROL_HEIGHT)) ScreenHost.open(new MenuScreen());

        int bottom = ui.height() - 24;
        canvas.text("Minecraft " + CeroApi.minecraftVersion(), 12, bottom, SMALL, false, theme.muted);
        if (!copyrightShown) canvas.text(COPYRIGHT, ui.width() - canvas.textWidth(COPYRIGHT, SMALL, false) - 12, bottom, SMALL, false, theme.muted);
        player(canvas, theme, widgets);
        if (named != null) name(canvas, theme, named);
    }

    /** Only drawn again when it turns or changes. */
    private void player(Canvas canvas, Theme theme, List<Object> widgets) {
        Wardrobe.Look worn = Wardrobe.look();
        if (worn == null) return;
        int right = ui.width() / 2;
        int top = ui.height();
        int bottom = 0;
        for (Object widget : widgets) {
            if (text(widget).startsWith("Copyright") || widget.getClass().getSimpleName().equals("PlainTextButton")) continue;
            right = Math.max(right, unit(x, widget) + unit(width, widget));
            top = Math.min(top, unit(y, widget));
            bottom = Math.max(bottom, unit(y, widget) + unit(height, widget));
        }
        int room = ui.width() - right - 32;
        int h = Math.min(Math.min(Math.round(ui.height() * 0.5f), Math.round(room / PLAYER_RATIO)), 420);
        if (h < 130) return;
        int w = Math.round(h * PLAYER_RATIO);
        int left = right + 16 + (room - w) / 2;
        // Beside the buttons, above the line at the bottom.
        int playerTop = Math.max(64, Math.min((top + bottom - h) / 2, ui.height() - 60 - h));

        if (look == null || (look.cape == null) != (worn.cape == null)) turn = worn.cape == null ? FRONT : CAPE_SIDE;
        if (clicked && ui.hover(left, playerTop, w, h)) {
            turning = true;
            lastMouse = ui.mouseX();
        }
        turning &= held;
        if (turning) {
            turn -= (ui.mouseX() - lastMouse) * 0.012;
            lastMouse = ui.mouseX();
        }
        int steps = (int) Math.round(turn / TURN_STEP);
        int pixels = Math.round(h * canvas.scale());
        if (player == null || look != worn || steps != playerSteps || player.getHeight() != pixels) {
            player = Portrait.draw(worn.skin, Skins.isSlim(worn.skin), worn.cape, steps * TURN_STEP, Math.round(pixels * PLAYER_RATIO), pixels);
            look = worn;
            playerSteps = steps;
        }
        canvas.image("title-player", player, left, playerTop, w, h);
        float nameWidth = canvas.textWidth(worn.name, 14, true);
        canvas.text(worn.name, left + (w - nameWidth) / 2, playerTop + h + 4, 14, true, theme.text);
    }

    /** Centered between the top of the window and the first button. */
    private void brand(Canvas canvas, int bottom) {
        float w = Math.min(ui.width() * 0.7f, bottom * 0.62f * BRAND_RATIO);
        float h = w / BRAND_RATIO;
        canvas.picture("title.png", (ui.width() - w) / 2, bottom * 0.54f - h / 2, w, h, 0);
    }

    private int unit(Field field, Object widget) {
        return Math.round(ui.fromGame((Integer) Reflect.get(field, widget)));
    }

    private boolean isIcon(Object widget) {
        return (Integer) Reflect.get(width, widget) <= (Integer) Reflect.get(height, widget);
    }

    /** Name of our icon for a button of the game, or null. */
    private String icon(Object widget) {
        String type = widget.getClass().getSimpleName();
        if (type.equals("GuiButtonLanguage")) return "language";
        if (type.equals("FriendsButton")) return "friends";
        if (translate == null) return null;
        String label = text(widget);
        if (says(label, "narrator.button.language", "options.language")) return "language";
        if (says(label, "narrator.button.accessibility", "options.accessibility", "accessibility.onboarding.accessibility.button")) return "accessibility";
        return null;
    }

    private boolean says(String label, String... keys) {
        for (String key : keys) if (label.equals(Reflect.call(translate, null, key, new Object[0]))) return true;
        return false;
    }

    /** Returns true if the player points at it. */
    private boolean iconWidget(Canvas canvas, Theme theme, Object widget) {
        int left = unit(x, widget);
        int top = unit(y, widget);
        int w = unit(width, widget);
        int h = unit(height, widget);
        boolean pointed = ui.hover(left, top, w, h) || focused != null && (Boolean) Reflect.call(focused, widget);
        boolean enabled = (Boolean) Reflect.get(active, widget);
        // We write the name ourselves.
        if (setTooltip != null) Reflect.call(setTooltip, widget, (Object) null);
        float hover = ui.animate("title " + left + " " + top, enabled && pointed);
        if (onScene) canvas.fill(left, top, w, h, theme.controlRadius, SHADE);
        canvas.fill(left, top, w, h, theme.controlRadius, Theme.mix(theme.raised, theme.text, hover));
        float size = Math.min(w, h) * 0.5f;
        int color = enabled ? Theme.mix(theme.text, Theme.on(theme.text), hover) : theme.muted;
        canvas.icon(icon(widget), false, left + (w - size) / 2, top + (h - size) / 2, size, color);
        int requests = enabled ? friendRequests(widget) : 0;
        if (requests > 0) badge(canvas, theme, left + w, top, requests);
        return pointed;
    }

    /** Requests of Minecraft friends waiting for an answer. */
    private int friendRequests(Object widget) {
        if (!widget.getClass().getSimpleName().equals("FriendsButton")) return 0;
        if (friendRequests == null) friendRequests = Reflect.findField(widget.getClass(), "incomingRequestCount");
        return friendRequests == null ? 0 : (Integer) Reflect.get(friendRequests, widget);
    }

    private void badge(Canvas canvas, Theme theme, int right, int top, int count) {
        String label = count > 9 ? "9+" : String.valueOf(count);
        float w = Math.max(16, canvas.textWidth(label, 10, true) + 8);
        canvas.fill(right - w * 0.7f, top - 6, w, 16, 8, theme.accent);
        canvas.text(label, right - w * 0.7f + (w - canvas.textWidth(label, 10, true)) / 2, top - 4.4f, 10, true, Theme.on(theme.accent));
    }

    /** What an icon means, above it. */
    private void name(Canvas canvas, Theme theme, Object widget) {
        String label = CeroApi.lang().get("title." + icon(widget));
        float w = canvas.textWidth(label, SMALL, false) + 16;
        float left = unit(x, widget) + (unit(width, widget) - w) / 2;
        left = Math.max(8, Math.min(left, ui.width() - w - 8));
        float top = unit(y, widget) - 30;
        canvas.fill(left, top, w, 24, theme.controlRadius, theme.panel | 0xFF000000);
        canvas.outline(left, top, w, 24, theme.controlRadius, 1, theme.line);
        canvas.text(label, left + 8, top + (24 - SMALL * 1.28f) / 2, SMALL, false, theme.text);
    }

    private void widget(Canvas canvas, Theme theme, Object widget) {
        int left = unit(x, widget);
        int top = unit(y, widget);
        int w = unit(width, widget);
        int h = unit(height, widget);
        boolean enabled = (Boolean) Reflect.get(active, widget);
        boolean selected = enabled && (ui.hover(left, top, w, h) || focused != null && (Boolean) Reflect.call(focused, widget));
        String label = text(widget);
        if (widget.getClass().getSimpleName().equals("PlainTextButton")) {
            canvas.text(label, left + w - canvas.textWidth(label, SMALL, false), ui.height() - 24, SMALL, false, selected ? theme.text : theme.muted);
            return;
        }
        float hover = ui.animate("title " + left + " " + top, selected);
        if (onScene) canvas.fill(left, top, w, h, theme.controlRadius, SHADE);
        canvas.fill(left, top, w, h, theme.controlRadius, Theme.mix(theme.raised, theme.text, hover));
        int color = enabled ? Theme.mix(theme.text, Theme.on(theme.text), hover) : theme.muted;
        float size = Math.min(15, h * 0.42f);
        String shown = ui.fit(label, w - 12, size, false);
        canvas.text(shown, left + (w - canvas.textWidth(shown, size, false)) / 2, top + (h - size * 1.28f) / 2, size, false, color);
    }

    /** Plain text up to 1.15.2, then a component. */
    private String text(Object widget) {
        Object value = Reflect.get(message, widget);
        if (value == null || value instanceof String) return value == null ? "" : (String) value;
        if (messageText == null) messageText = Reflect.findMethod(Reflect.findType(game.loader, "net.minecraft.network.chat.Component"), new Class<?>[0], "getString");
        return (String) Reflect.call(messageText, value);
    }

    /** Lets the game draw the widget: the parameters are the drawing object or the game, the mouse and the time. */
    private void original(Object context, Object widget, int mouseX, int mouseY) {
        Class<?>[] types = render.getParameterTypes();
        Object[] args = new Object[types.length];
        boolean first = true;
        for (int i = 0; i < types.length; i++) {
            if (types[i] == float.class) {
                args[i] = 0f;
            } else if (types[i] == int.class) {
                args[i] = first ? mouseX : mouseY;
                first = false;
            } else {
                args[i] = types[i].isInstance(game.minecraft) ? game.minecraft : context;
            }
        }
        try {
            render.invoke(widget, args);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException(e);
        }
    }
}
