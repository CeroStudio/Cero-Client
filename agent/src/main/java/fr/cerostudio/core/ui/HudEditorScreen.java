package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.module.HudModule;
import fr.cerostudio.api.module.HudModule.Bounds;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.setting.Setting;
import fr.cerostudio.core.game.ScreenHost;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static fr.cerostudio.core.ui.Ui.CONTROL_HEIGHT;
import static fr.cerostudio.core.ui.Ui.tr;

/** Moves, resizes, configures and removes the modules, on the real HUD. They are turned on in the menu. */
final class HudEditorScreen extends UiScreen {

    private static final int HANDLE = 14;
    private static final int POPUP_WIDTH = 252;
    private static final int POPUP_PADDING = 14;
    private static final int MARGIN = 16;
    private static final int HOTBAR_HEIGHT = 50; // with the hearts, in units of the game
    private static final int DEFAULT_BACKGROUND = 0x80000000;
    private static final double WHEEL_STEP = 0.1;

    private HudModule selected;
    private HudModule moved;
    private HudModule resized;
    private int grabX;
    private int grabY;
    private final Map<HudModule, Map<Setting<?>, String>> before = new LinkedHashMap<>(); // to cancel
    private final Set<HudModule> enabledBefore = new HashSet<>();
    private final List<int[]> covers = new ArrayList<>(); // boxes of the last frame, in front of the modules

    HudEditorScreen() {
        HudModule.setEditing(true);
        for (Module module : CeroApi.modules().all()) {
            if (!(module instanceof HudModule)) continue;
            Map<Setting<?>, String> values = new LinkedHashMap<>();
            for (Setting<?> setting : module.settings()) values.put(setting, setting.save());
            before.put((HudModule) module, values);
            if (module.isEnabled()) enabledBefore.add((HudModule) module);
        }
    }

    @Override
    public void onEscape() {
        if (selected != null) {
            selected = null;
        } else {
            ScreenHost.open(new MenuScreen());
        }
    }

    @Override
    public void onClose() {
        HudModule.setEditing(false);
    }

    @Override
    public void render(Ui ui) {
        Draw draw = ui.draw();
        int screenWidth = draw.screenWidth();
        int screenHeight = draw.screenHeight();
        draw.rect(0, 0, screenWidth, screenHeight, 0x50000000);
        Map<HudModule, Bounds> blocks = new LinkedHashMap<>();
        for (Module module : CeroApi.modules().all()) {
            if (!(module instanceof HudModule) || !module.isActive()) continue;
            Bounds bounds = ((HudModule) module).renderPreview(draw);
            if (bounds != null) blocks.put((HudModule) module, bounds);
        }
        if (selected != null && !blocks.containsKey(selected)) selected = null;
        if (selected != null && (ui.pressed(Key.DELETE) || ui.pressed(Key.BACKSPACE))) {
            remove(selected);
            return;
        }

        HudModule hovered = handleMouse(ui, blocks, screenWidth, screenHeight);
        for (Map.Entry<HudModule, Bounds> block : blocks.entrySet()) frame(ui, block.getKey(), block.getValue(), block.getKey() == hovered);
        if (moved != null && blocks.containsKey(moved)) move(ui, blocks, screenWidth, screenHeight);
        if (resized != null && blocks.containsKey(resized)) {
            Bounds bounds = blocks.get(resized);
            double unscaled = bounds.width / resized.scale.get();
            resize(resized, bounds, (ui.toGame(ui.mouseX()) - bounds.x) / unscaled, screenWidth, screenHeight);
        }

        covers.clear();
        if (moved != null || resized != null) return;
        if (selected != null) popup(ui, blocks.get(selected));
        bar(ui, blocks.isEmpty());
    }

    // --- Mouse on the modules ---

    private HudModule handleMouse(Ui ui, Map<HudModule, Bounds> blocks, int screenWidth, int screenHeight) {
        if (!ui.isLeftDown()) moved = resized = null;
        for (int[] box : covers) if (ui.hover(box[0], box[1], box[2], box[3])) return null;

        HudModule hovered = null;
        for (HudModule module : blocks.keySet()) {
            int[] box = box(ui, blocks.get(module));
            if (ui.hover(box[0], box[1], box[2], box[3])) hovered = module; // the last one is on top
        }
        // The handle of the selected module sticks out of it.
        if (selected != null) {
            int[] box = box(ui, blocks.get(selected));
            if (ui.click(box[0] + box[2] - HANDLE / 2, box[1] + box[3] - HANDLE / 2, HANDLE, HANDLE)) {
                resized = selected;
                return selected;
            }
        }
        if (hovered == null) {
            if (ui.click(0, 0, ui.width(), ui.height())) {
                selected = null;
            }
            return null;
        }
        Bounds bounds = blocks.get(hovered);
        int[] box = box(ui, bounds);
        if (ui.click(box[0], box[1], box[2], box[3])) {
            selected = moved = hovered;
            grabX = ui.toGame(ui.mouseX()) - bounds.x;
            grabY = ui.toGame(ui.mouseY()) - bounds.y;
        }
        double wheel = ui.scrollIn(box[0], box[1], box[2], box[3]);
        if (wheel != 0) resize(hovered, bounds, hovered.scale.get() + Math.signum(wheel) * WHEEL_STEP, screenWidth, screenHeight);
        return hovered;
    }

    /** Place of a module in units of the interface: x, y, width, height. */
    private static int[] box(Ui ui, Bounds bounds) {
        int x = Math.round(ui.fromGame(bounds.x));
        int y = Math.round(ui.fromGame(bounds.y));
        return new int[]{x, y, Math.round(ui.fromGame(bounds.x + bounds.width)) - x, Math.round(ui.fromGame(bounds.y + bounds.height)) - y};
    }

    private void frame(Ui ui, HudModule module, Bounds bounds, boolean hovered) {
        int[] box = box(ui, bounds);
        Theme theme = ui.theme();
        ui.zone("hud:" + module.id(), box[0], box[1], box[2], box[3]);
        boolean active = module == selected;
        int color = active ? theme.text : hovered ? theme.text & 0xFFFFFF | 0xC0000000 : theme.text & 0xFFFFFF | 0x50000000;
        ui.canvas().outline(box[0] - 3, box[1] - 3, box[2] + 6, box[3] + 6, Math.min(4, theme.controlRadius), active ? 2 : 1, color);
        if (active) {
            int left = box[0] + box[2] - HANDLE / 2;
            int top = box[1] + box[3] - HANDLE / 2;
            ui.zone("hud-resize", left, top, HANDLE, HANDLE);
            ui.canvas().fill(left, top, HANDLE, HANDLE, Math.min(4, theme.controlRadius), theme.text);
        }
    }

    private void move(Ui ui, Map<HudModule, Bounds> blocks, int screenWidth, int screenHeight) {
        Snap horizontal = new Snap(screenWidth);
        Snap vertical = new Snap(screenHeight);
        for (Map.Entry<HudModule, Bounds> block : blocks.entrySet()) {
            if (block.getKey() == moved) continue;
            Bounds other = block.getValue();
            horizontal.add(other.x, other.width);
            vertical.add(other.y, other.height);
        }
        Bounds bounds = blocks.get(moved);
        int x = horizontal.apply(ui.toGame(ui.mouseX()) - grabX, bounds.width);
        int y = vertical.apply(ui.toGame(ui.mouseY()) - grabY, bounds.height);
        moved.moveTo(new Bounds(x, y, bounds.width, bounds.height), horizontal.centered, screenWidth, screenHeight);
        if (horizontal.guide >= 0) ui.canvas().fill(ui.fromGame(horizontal.guide), 0, 1, ui.height(), 0, ui.theme().accent);
        if (vertical.guide >= 0) ui.canvas().fill(0, ui.fromGame(vertical.guide), ui.width(), 1, 0, ui.theme().accent);
    }

    /** Keeps the top left corner in place, or the center of a centered block. */
    private static void resize(HudModule module, Bounds bounds, double scale, int screenWidth, int screenHeight) {
        double before = module.scale.get();
        module.scale.set(scale);
        double ratio = module.scale.get() / before;
        int width = (int) Math.round(bounds.width * ratio);
        int height = (int) Math.round(bounds.height * ratio);
        boolean centered = module.corner.get() == HudModule.Corner.TOP_CENTER || module.corner.get() == HudModule.Corner.BOTTOM_CENTER;
        int x = centered ? (screenWidth - width) / 2 : Math.max(0, Math.min(bounds.x, screenWidth - width));
        int y = Math.max(0, Math.min(bounds.y, screenHeight - height));
        module.moveTo(new Bounds(x, y, width, height), centered, screenWidth, screenHeight);
    }

    /** The module is only turned off: its settings are kept. */
    private void remove(HudModule module) {
        module.setEnabled(false);
        selected = null;
    }

    /** Everything as it was when the editor opened. */
    private void cancel() {
        before.forEach((module, values) -> {
            values.forEach(Setting::load);
            module.setEnabled(enabledBefore.contains(module));
        });
    }

    // --- Boxes ---

    private void box(Ui ui, int x, int y, int width, int height) {
        covers.add(new int[]{x, y, width, height});
        ui.canvas().fill(x, y, width, height, ui.theme().cardRadius, ui.theme().panel);
        ui.canvas().outline(x, y, width, height, ui.theme().cardRadius, 1, ui.theme().line);
    }

    private void popup(Ui ui, Bounds bounds) {
        HudModule module = selected;
        Theme theme = ui.theme();
        int[] target = box(ui, bounds);
        int height = 2 * POPUP_PADDING + 28 + 2 * 54 + 2 * 36 + 2 * CONTROL_HEIGHT + 16;
        int x = target[0] + target[2] + MARGIN;
        if (x + POPUP_WIDTH > ui.width() - 8) x = Math.max(8, target[0] - MARGIN - POPUP_WIDTH);
        int y = Math.max(8, Math.min(target[1], ui.height() - height - 8));
        box(ui, x, y, POPUP_WIDTH, height);

        int left = x + POPUP_PADDING;
        int width = POPUP_WIDTH - 2 * POPUP_PADDING;
        int top = y + POPUP_PADDING;
        ui.label(MenuScreen.name(module), left, top, width - 64, 28, 14, true, theme.text);
        if (ui.iconButton("hud-settings", "settings", left + width - 60, top, 28, false, theme.muted)) {
            ScreenHost.open(new MenuScreen(module));
            return;
        }
        if (ui.iconButton("hud-close", "close", left + width - 28, top, 28, false, theme.muted)) selected = null;
        top += 32;
        ui.label(tr("setting.scale"), left, top, width, 20, theme.muted);
        SettingsPanel.number(ui, "hud-scale", module.scale, left, top + 20, width, 28);
        top += 54;
        ui.label(tr("setting.text-color"), left, top, width, 20, theme.muted);
        SettingsPanel.palette(ui, module.textColor, Arrays.copyOf(SettingsPanel.PALETTE, width / 28), left, top + 24, width);
        top += 54;
        boolean background = module.backgroundColor.get() >>> 24 != 0;
        boolean wanted = ui.toggle("hud-background", tr("editor.background"), background, left, top, width);
        if (wanted != background) module.backgroundColor.set(wanted ? DEFAULT_BACKGROUND : 0);
        top += 36;
        module.shadow.set(ui.toggle("hud-shadow", tr("setting.shadow"), module.shadow.get(), left, top, width));
        top += 40;
        if (ui.button("hud-reset", tr("menu.reset"), left, top, width, CONTROL_HEIGHT, Ui.Style.OUTLINED)) module.resetSettings();
        top += CONTROL_HEIGHT + 4;
        ui.zone("hud-remove", left, top, width, CONTROL_HEIGHT);
        ui.canvas().icon("trash", false, left, top + 8, 18, theme.danger);
        ui.label(tr("editor.remove"), left + 26, top, width - 26, CONTROL_HEIGHT, theme.danger);
        if (ui.click(left, top, width, CONTROL_HEIGHT)) remove(module);
    }

    private void bar(Ui ui, boolean empty) {
        String cancel = tr("editor.cancel");
        String done = tr("editor.done");
        int cancelWidth = ui.buttonWidth(cancel) + 12;
        int doneWidth = ui.buttonWidth(done) + 12;
        int width = cancelWidth + doneWidth + 24;
        int x = (ui.width() - width) / 2;
        int y = ui.height() - Math.round(ui.fromGame(HOTBAR_HEIGHT)) - CONTROL_HEIGHT - 24;
        box(ui, x, y, width, CONTROL_HEIGHT + 16);
        if (ui.button("hud-cancel", cancel, x + 8, y + 8, cancelWidth, CONTROL_HEIGHT, Ui.Style.OUTLINED)) {
            cancel();
            ScreenHost.open(new MenuScreen());
            return;
        }
        if (ui.button("hud-done", done, x + 16 + cancelWidth, y + 8, doneWidth, CONTROL_HEIGHT, Ui.Style.PRIMARY)) {
            ScreenHost.open(new MenuScreen());
        }
        if (selected == null) {
            String help = tr(empty ? "editor.empty" : "editor.help");
            int helpWidth = ui.textWidth(help) + 28;
            box(ui, (ui.width() - helpWidth) / 2, y - 40, helpWidth, 32);
            ui.label(help, (ui.width() - helpWidth) / 2 + 14, y - 40, helpWidth, 32, ui.theme().muted);
        }
    }
}
