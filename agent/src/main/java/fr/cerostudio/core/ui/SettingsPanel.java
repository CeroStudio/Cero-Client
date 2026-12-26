package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.module.HudModule;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ChoiceSetting;
import fr.cerostudio.api.module.setting.ColorSetting;
import fr.cerostudio.api.module.setting.KeySetting;
import fr.cerostudio.api.module.setting.NumberSetting;
import fr.cerostudio.api.module.setting.Setting;

import java.util.ArrayList;
import java.util.List;

import static fr.cerostudio.core.ui.Ui.CONTROL_HEIGHT;
import static fr.cerostudio.core.ui.Ui.tr;

/** Settings of one module, with a preview if it is on the HUD. */
final class SettingsPanel {

    private static final int PREVIEW_HEIGHT = 96;
    private static final int SMALL_PREVIEW_HEIGHT = 56;
    private static final int SMALL_PANEL = 500;
    private static final int STACKED_HEIGHT = 64; // name above the control
    private static final int VALUE_WIDTH = 44;
    static final int[] PALETTE = {
            0xFFFFFFFF, 0xFFA1A1AA, 0xFF000000, 0xFFF87171, 0xFFFB923C, 0xFFFACC15,
            0xFF4ADE80, 0xFF22D3EE, 0xFF60A5FA, 0xFF8B5CF6, 0xFFF472B6
    };

    private ColorSetting color; // color shown instead of the settings
    private Module owner;
    private String colorText = "";

    /** Closes the color. Returns false if there was none. */
    boolean back() {
        boolean open = color != null;
        color = null;
        return open;
    }

    /** @param onBack shows a button to leave, or null */
    void render(Ui ui, Module module, Runnable onBack, int x, int y, int width, int height) {
        if (owner != module) color = null;
        owner = module;
        int bottom = y + height;
        if (module instanceof HudModule) {
            int previewHeight = height < SMALL_PANEL ? SMALL_PREVIEW_HEIGHT : PREVIEW_HEIGHT;
            preview(ui, (HudModule) module, x, y, width, previewHeight);
            y += previewHeight + 12;
        }
        String title = color != null ? MenuScreen.settingName(color) : MenuScreen.name(module);
        int titleX = x;
        if (color != null || onBack != null) {
            if (ui.iconButton("back", "back", x, y, 28, false, ui.theme().text)) {
                if (color == null) onBack.run();
                color = null;
            }
            titleX += 36;
        }
        ui.label(title, titleX, y, x + width - titleX, 28, 16, true, ui.theme().text);
        y += 36;
        int listHeight = bottom - y - CONTROL_HEIGHT - 12;
        if (color != null) {
            colorPage(ui, x, y, width, listHeight);
        } else {
            settings(ui, module, x, y, width, listHeight);
        }
        if (ui.button("reset", tr("menu.reset"), x, bottom - CONTROL_HEIGHT, width, CONTROL_HEIGHT, Ui.Style.OUTLINED)) {
            if (color != null) color.reset();
            else module.resetSettings();
        }
    }

    private static void preview(Ui ui, HudModule module, int x, int y, int width, int height) {
        Theme theme = ui.theme();
        ui.canvas().fill(x, y, width, height, theme.controlRadius, 0xFF6B7F8C);
        ui.canvas().fill(x, y + height * 0.62f, width, height * 0.38f, theme.controlRadius, 0xFF56713F);
        ui.canvas().fill(x, y + height * 0.62f, width, height * 0.2f, 0, 0xFF56713F);
        ui.over(draw -> module.renderSample(draw, ui.toGame(x), ui.toGame(y), ui.toGame(width), ui.toGame(height)));
    }

    private void settings(Ui ui, Module module, int x, int y, int width, int height) {
        List<Setting<?>> settings = new ArrayList<>(module.settings());
        if (module instanceof HudModule) {
            // The HUD editor sets the distances.
            settings.remove(((HudModule) module).x);
            settings.remove(((HudModule) module).y);
        }
        int total = 0;
        for (Setting<?> setting : settings) total += heightOf(setting);
        int top = y - ui.scrollArea("settings " + module.id(), x, y, width, height, total);
        for (Setting<?> setting : settings) {
            edit(ui, setting, x, top, width);
            top += heightOf(setting);
        }
        ui.unclip();
    }

    private static int heightOf(Setting<?> setting) {
        return setting instanceof BooleanSetting ? CONTROL_HEIGHT + 4 : STACKED_HEIGHT;
    }

    private void edit(Ui ui, Setting<?> setting, int x, int y, int width) {
        String id = "setting:" + setting.id();
        String name = MenuScreen.settingName(setting);
        if (setting instanceof BooleanSetting) {
            BooleanSetting value = (BooleanSetting) setting;
            value.set(ui.toggle(id, name, value.get(), x, y, width));
            return;
        }
        ui.label(name, x, y, width, 22, ui.theme().muted);
        int control = y + 25;
        int controlHeight = 30;
        if (setting instanceof NumberSetting) {
            number(ui, id, (NumberSetting) setting, x, control, width, controlHeight);
        } else if (setting instanceof ColorSetting) {
            ui.zone(id, x, control, width, controlHeight);
            swatch(ui, ((ColorSetting) setting).get(), x, control, width, controlHeight);
            if (ui.click(x, control, width, controlHeight)) color = (ColorSetting) setting;
        } else if (setting instanceof ChoiceSetting) {
            choice(ui, id, (ChoiceSetting<?>) setting, x, control, width, controlHeight);
        } else if (setting instanceof KeySetting) {
            KeySetting value = (KeySetting) setting;
            Key key = ui.keyButton(id, value.get(), x, control, width, controlHeight);
            if (key != value.get()) value.set(key);
        }
    }

    static void number(Ui ui, String id, NumberSetting setting, int x, int y, int width, int height) {
        double range = setting.max() - setting.min();
        double position = (setting.get() - setting.min()) / range;
        double moved = ui.slider(id, position, x, y, width - VALUE_WIDTH, height);
        if (moved != position) setting.set(setting.min() + moved * range);
        String text = setting.save();
        ui.label(text, x + width - ui.textWidth(text), y, VALUE_WIDTH, height, ui.theme().text);
    }

    private static <E extends Enum<E>> void choice(Ui ui, String id, ChoiceSetting<E> setting, int x, int y, int width, int height) {
        List<E> choices = setting.choices();
        String label = CeroApi.lang().get("choice." + setting.save(), setting.save());
        if (ui.button(id, label, x, y, width, height, Ui.Style.OUTLINED)) {
            setting.set(choices.get((choices.indexOf(setting.get()) + 1) % choices.size()));
        }
    }

    /** Shown on two grays, to see its transparency. */
    private static void swatch(Ui ui, int argb, int x, int y, int width, int height) {
        float radius = ui.theme().controlRadius;
        ui.canvas().fill(x, y, width, height, radius, 0xFFBBBBBB);
        ui.canvas().fill(x + width / 3f, y, width / 3f, height, 0, 0xFF666666);
        ui.canvas().fill(x, y, width, height, radius, argb);
        ui.canvas().outline(x, y, width, height, radius, 1, ui.theme().line);
    }

    private void colorPage(Ui ui, int x, int y, int width, int height) {
        ColorSetting shown = color;
        int top = y - ui.scrollArea("color", x, y, width, height, 2 * CONTROL_HEIGHT + 4 * 34 + 60);
        if (!ui.isWriting()) colorText = shown.save();
        String text = ui.field("color-text", colorText, "#AARRGGBB", x, top, 116, 9);
        if (!text.equals(colorText)) {
            colorText = text;
            if (text.matches("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")) shown.load(text);
        }
        swatch(ui, shown.get(), x + 124, top, width - 124, CONTROL_HEIGHT);
        top += CONTROL_HEIGHT + 10;
        String[] names = {"red", "green", "blue", "opacity"};
        int[] shifts = {16, 8, 0, 24};
        for (int i = 0; i < names.length; i++) {
            int part = shown.get() >>> shifts[i] & 0xFF;
            ui.label(tr("menu.color." + names[i]), x, top, 60, 30, ui.theme().muted);
            int moved = (int) Math.round(ui.slider("color:" + names[i], part / 255.0, x + 64, top, width - 100, 30) * 255);
            if (moved != part) shown.set(shown.get() & ~(0xFF << shifts[i]) | moved << shifts[i]);
            String value = String.valueOf(part);
            ui.label(value, x + width - ui.textWidth(value), top, 40, 30, ui.theme().text);
            top += 34;
        }
        palette(ui, shown, PALETTE, x, top + 6, width);
        ui.unclip();
    }

    /** Round colors, on several lines if needed. */
    static void palette(Ui ui, ColorSetting setting, int[] colors, int x, int y, int width) {
        int step = 28;
        int columns = Math.max(1, width / step);
        for (int i = 0; i < colors.length; i++) {
            int left = x + i % columns * step;
            int top = y + i / columns * step;
            boolean used = (setting.get() & 0xFFFFFF) == (colors[i] & 0xFFFFFF);
            ui.zone("palette:" + i, left, top, 22, 22);
            ui.canvas().fill(left, top, 22, 22, 11, colors[i]);
            ui.canvas().outline(left, top, 22, 22, 11, used ? 2 : 1, used ? ui.theme().text : ui.theme().line);
            // Keeps the opacity, except for an invisible color.
            int alpha = setting.get() >>> 24 == 0 ? 0xFF000000 : setting.get() & 0xFF000000;
            if (ui.click(left, top, 22, 22)) setting.set(colors[i] & 0xFFFFFF | alpha);
        }
    }
}
