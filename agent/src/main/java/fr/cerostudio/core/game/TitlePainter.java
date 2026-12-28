package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.core.ui.Canvas;
import fr.cerostudio.core.ui.MenuScreen;
import fr.cerostudio.core.ui.Theme;
import fr.cerostudio.core.ui.Ui;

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
            if (event.getButton() == MouseButtonEvent.LEFT && event.isPressed()) clicked = true;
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
        if (!scene) brand(canvas, theme, firstButton);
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
        if (named != null) name(canvas, theme, named);
    }

    /** Centered between the top of the window and the first button. */
    private void brand(Canvas canvas, Theme theme, int bottom) {
        float size = Math.max(24, Math.min(46, bottom * 0.3f));
        float logo = size * 1.5f;
        float textWidth = canvas.textWidth("CeroClient", size, true);
        float left = (ui.width() - logo - size * 0.4f - textWidth) / 2;
        float middle = bottom * 0.54f;
        canvas.logo(left, middle - logo / 2, logo);
        canvas.text("CeroClient", left + logo + size * 0.4f, middle - size * 0.64f, size, true, theme.text);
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
