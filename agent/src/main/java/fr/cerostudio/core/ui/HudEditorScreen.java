package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.module.HudModule;
import fr.cerostudio.api.module.HudModule.Bounds;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.core.game.ScreenHost;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static fr.cerostudio.core.ui.Ui.CONTROL_HEIGHT;
import static fr.cerostudio.core.ui.Ui.tr;

/** Adds, moves, resizes, configures and removes the modules, on the real HUD. */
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
    private boolean adding;
    private final List<int[]> covers = new ArrayList<>(); // boxes of the last frame, in front of the modules

    HudEditorScreen() {
        HudModule.setEditing(true);
    }

    @Override
    public void onEscape() {
        if (selected != null || adding) {
            selected = null;
            adding = false;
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
                adding = false;
            }
            return null;
        }
        Bounds bounds = blocks.get(hovered);
        int[] box = box(ui, bounds);
        if (ui.click(box[0], box[1], box[2], box[3])) {
            selected = moved = hovered;
            adding = false;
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
        String add = tr("editor.add");
        String done = tr("editor.done");
        int addWidth = ui.buttonWidth(add) + 12;
        int doneWidth = ui.buttonWidth(done) + 12;
        int width = addWidth + doneWidth + 24;
        int x = (ui.width() - width) / 2;
        int y = ui.height() - Math.round(ui.fromGame(HOTBAR_HEIGHT)) - CONTROL_HEIGHT - 24;
        box(ui, x, y, width, CONTROL_HEIGHT + 16);
        if (ui.button("hud-add", add, x + 8, y + 8, addWidth, CONTROL_HEIGHT, Ui.Style.OUTLINED)) {
            adding = !adding;
            selected = null;
        }
        if (ui.button("hud-done", done, x + 16 + addWidth, y + 8, doneWidth, CONTROL_HEIGHT, Ui.Style.PRIMARY)) {
            ScreenHost.open(new MenuScreen());
        }
        if (adding) {
            addList(ui, y - 8);
        } else if (selected == null) {
            String help = tr(empty ? "editor.empty" : "editor.help");
            int helpWidth = ui.textWidth(help) + 28;
            box(ui, (ui.width() - helpWidth) / 2, y - 40, helpWidth, 32);
            ui.label(help, (ui.width() - helpWidth) / 2 + 14, y - 40, helpWidth, 32, ui.theme().muted);
        }
    }

    private void addList(Ui ui, int bottom) {
        List<HudModule> removed = new ArrayList<>();
        for (Module module : CeroApi.modules().all()) {
            if (module instanceof HudModule && !module.isEnabled() && !module.isBlocked()) removed.add((HudModule) module);
        }
        int width = 240;
        int row = 36;
        int height = Math.max(1, removed.size()) * row + 12;
        int x = (ui.width() - width) / 2;
        int y = bottom - height;
        box(ui, x, y, width, height);
        if (removed.isEmpty()) ui.label(tr("editor.all-shown"), x + 16, y + 6, width - 32, row, ui.theme().muted);
        for (HudModule module : removed) {
            int top = y + 6 + removed.indexOf(module) * row;
            if (ui.entry("add:" + module.id(), "", false, x + 6, top, width - 12, row)) {
                module.setEnabled(true);
                selected = module;
                adding = false;
            }
            int color = ui.hover(x + 6, top, width - 12, row) ? ui.theme().text : ui.theme().muted;
            ui.canvas().icon(module.id(), false, x + 16, top + 8, 20, color);
            ui.label(MenuScreen.name(module), x + 46, top, width - 60, row, color);
        }
    }
}
