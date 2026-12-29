package fr.cerostudio.core.ui;

import fr.cerostudio.core.player.Portrait;
import fr.cerostudio.core.social.Social;
import fr.cerostudio.core.social.Wardrobe;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static fr.cerostudio.core.ui.Ui.CONTROL_HEIGHT;
import static fr.cerostudio.core.ui.Ui.tr;

/** The skins of the player, those of before, and the capes. The same page as in the launcher. */
final class SkinsPanel {

    private static final int CARD_WIDTH = 98;
    private static final int CARD_HEIGHT = 146;
    private static final int NAME_HEIGHT = 28;
    private static final int GAP = 10;
    private static final int PREVIEW_WIDTH = 168;
    private static final int BESIDE_WIDTH = 430; // from this width, the preview has its place
    private static final int MAX_PORTRAITS = 80;
    private static final int LINE_HEIGHT = 16;

    private enum Tab {
        SKINS, PREVIOUS, CAPES
    }

    private Tab tab = Tab.SKINS;
    private String selected;
    /** Drawn once: the oldest ones that are not on the screen are forgotten. */
    private final Map<List<Object>, BufferedImage> portraits = new LinkedHashMap<List<Object>, BufferedImage>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<List<Object>, BufferedImage> eldest) {
            return size() > MAX_PORTRAITS;
        }
    };
    private boolean drawnNow; // one at most in a frame

    void open() {
        Wardrobe.open();
        if (tab == Tab.PREVIOUS) Wardrobe.openPrevious();
    }

    void render(Ui ui, int x, int y, int width, int height) {
        drawnNow = false;
        String error = Wardrobe.error();
        if (!Social.isConnected() || !Wardrobe.isLoaded() && error.isEmpty()) {
            ui.label(tr(Social.isConnected() ? "social.loading" : "skins.no-launcher"), x, y, width, CONTROL_HEIGHT, ui.theme().muted);
            return;
        }
        int right = tabs(ui, x, y);
        ui.label(error, right + 12, y, x + width - right - 12, 32, 12, false, ui.theme().danger);
        y += 32 + 14;
        height -= 32 + 14;

        Wardrobe.Item chosen = chosen();
        if (width >= BESIDE_WIDTH) {
            preview(ui, chosen, x, y, PREVIEW_WIDTH, height);
            x += PREVIEW_WIDTH + 16;
            width -= PREVIEW_WIDTH + 16;
        } else if (chosen != null) {
            height -= CONTROL_HEIGHT + 4 + GAP;
            wear(ui, chosen, x, y + height + GAP, width);
        }
        cards(ui, x, y, width - 8, height);
    }

    private int tabs(Ui ui, int x, int y) {
        for (Tab one : Tab.values()) {
            String label = tr("skins.tab." + one.name().toLowerCase(Locale.ROOT));
            int width = ui.textWidth(label) + 24;
            if (ui.entry("skins:" + one.name().toLowerCase(Locale.ROOT), label, tab == one, x, y, width, 32) && tab != one) {
                tab = one;
                selected = null;
                if (one == Tab.PREVIOUS) Wardrobe.openPrevious();
            }
            x += width + 4;
        }
        return x;
    }

    private List<Wardrobe.Item> items() {
        return tab == Tab.SKINS ? Wardrobe.skins() : tab == Tab.PREVIOUS ? Wardrobe.previous() : Wardrobe.capes();
    }

    /** A cape is worn at once. */
    private Wardrobe.Item chosen() {
        if (tab == Tab.CAPES) return null;
        for (Wardrobe.Item item : items()) if (item.id.equals(selected)) return item;
        return null;
    }

    private void preview(Ui ui, Wardrobe.Item chosen, int x, int y, int width, int height) {
        Theme theme = ui.theme();
        ui.canvas().fill(x, y, width, height, theme.cardRadius, theme.card);
        ui.canvas().outline(x, y, width, height, theme.cardRadius, 1, theme.line);
        List<String> note = note(ui, width - 28);
        int bottom = y + height - 14;
        bottom -= note.size() * LINE_HEIGHT;
        for (int i = 0; i < note.size(); i++) ui.label(note.get(i), x + 14, bottom + i * LINE_HEIGHT, width - 28, LINE_HEIGHT, 11, false, theme.muted);
        if (!note.isEmpty()) bottom -= 10;
        if (chosen != null) {
            bottom -= CONTROL_HEIGHT + 4;
            wear(ui, chosen, x + 14, bottom, width - 28);
            bottom -= 10;
        }
        bottom -= 20;
        ui.label(chosen == null ? tr("skins.current") : chosen.name, x + 14, bottom, width - 28, 20, Ui.TEXT_SIZE, true, theme.text);
        BufferedImage skin = Wardrobe.picture(chosen == null ? "player" : chosen.id);
        int room = bottom - 8 - y - 12;
        if (skin == null || room < 40) return;
        BufferedImage cape = null;
        for (Wardrobe.Item item : Wardrobe.capes()) if (item.worn) cape = Wardrobe.picture(item.id);
        portrait(ui, skin, chosen == null ? isSlim(skin) : chosen.slim, cape, tab == Tab.CAPES, x + 8, y + 12, width - 16, Math.min(room, 300));
    }

    /** What the others see, once something changed. */
    private static List<String> note(Ui ui, int width) {
        return Wardrobe.skin() == null && Wardrobe.cape() == null ? Collections.emptyList() : ui.wrap(tr("skins.others"), width);
    }

    /** The arms of three pixels leave this column empty. */
    private static boolean isSlim(BufferedImage skin) {
        return skin.getRGB(54, 20) >>> 24 == 0;
    }

    private void wear(Ui ui, Wardrobe.Item item, int x, int y, int width) {
        boolean worn = item.worn && tab == Tab.SKINS;
        String label = tr(Wardrobe.isBusy() ? "skins.wearing" : worn ? "skins.worn" : "skins.wear");
        boolean ready = !worn && !Wardrobe.isBusy() && Wardrobe.picture(item.id) != null;
        if (ui.button("wear", label, x, y, width, CONTROL_HEIGHT + 4, ready ? Ui.Style.PRIMARY : Ui.Style.OUTLINED) && ready) Wardrobe.wear(item);
    }

    private void cards(Ui ui, int x, int y, int width, int height) {
        List<Wardrobe.Item> items = new ArrayList<>(items());
        if (items.isEmpty()) {
            String hint = tab == Tab.SKINS ? "skins.empty" : tab == Tab.CAPES ? "skins.no-cape" : Wardrobe.isPreviousLoaded() ? "skins.no-previous" : "social.loading";
            if (tab == Tab.PREVIOUS && !Wardrobe.isPreviousLoaded() && !Wardrobe.error().isEmpty()) return;
            int line = y;
            for (String text : ui.wrap(tr(hint), width)) {
                ui.label(text, x, line, width, 20, ui.theme().muted);
                line += 20;
            }
            return;
        }
        if (tab == Tab.CAPES) items.add(0, null); // none
        int columns = Math.max(1, (width + GAP) / (CARD_WIDTH + GAP));
        int cardWidth = (width - GAP * (columns - 1)) / columns;
        int rows = (items.size() + columns - 1) / columns;
        int up = ui.scrollArea("skins " + tab, x, y, width, height, rows * (CARD_HEIGHT + GAP) - GAP);
        for (int i = 0; i < items.size(); i++) {
            int top = y + i / columns * (CARD_HEIGHT + GAP) - up;
            if (top + CARD_HEIGHT > y && top < y + height) card(ui, items.get(i), x + i % columns * (cardWidth + GAP), top, cardWidth);
        }
        ui.unclip();
    }

    private void card(Ui ui, Wardrobe.Item item, int x, int y, int width) {
        Theme theme = ui.theme();
        Canvas canvas = ui.canvas();
        String id = item == null ? "cape-none" : item.id;
        ui.zone(id, x, y, width, CARD_HEIGHT);
        boolean worn = item == null ? noneWorn() : item.worn;
        boolean marked = tab == Tab.CAPES ? worn : id.equals(selected);
        float hover = ui.animate("hover " + id, marked || ui.hover(x, y, width, CARD_HEIGHT));
        canvas.fill(x, y, width, CARD_HEIGHT, theme.cardRadius, Theme.mix(theme.card, theme.raised, hover));
        canvas.outline(x, y, width, CARD_HEIGHT, theme.cardRadius, 1, marked ? theme.text : theme.line);
        int room = CARD_HEIGHT - NAME_HEIGHT - 10;
        BufferedImage picture = item == null ? null : Wardrobe.picture(id);
        if (item == null) {
            canvas.icon("close", false, x + width / 2f - 11, y + 10 + room / 2f - 11, 22, theme.muted);
        } else if (picture != null && tab == Tab.CAPES) {
            // The outside of the cape.
            int unit = picture.getWidth() / 64;
            float high = room - 14, wide = high * 10 / 16;
            canvas.image(id, picture.getSubimage(unit, unit, 10 * unit, 16 * unit), x + (width - wide) / 2, y + 17, wide, high);
        } else if (picture != null) {
            portrait(ui, picture, item.slim, null, false, x + 4, y + 10, width - 8, room);
        }
        ui.label(item == null ? tr("skins.none") : item.name, x + 10, y + CARD_HEIGHT - NAME_HEIGHT, width - 20, 20, 12, false, marked ? theme.text : theme.muted);
        if (worn && item != null) {
            String label = tr(tab == Tab.CAPES ? "skins.worn-cape" : "skins.worn");
            float badge = canvas.textWidth(label, 10, true) + 14;
            canvas.fill(x + 7, y + 7, badge, 18, 9, theme.text);
            canvas.text(label, x + 14, y + 9.6f, 10, true, Theme.on(theme.text));
        }
        if (!ui.click(x, y, width, CARD_HEIGHT)) return;
        if (tab != Tab.CAPES) selected = id;
        else if (item == null) Wardrobe.removeCape();
        else if (!worn) Wardrobe.wear(item);
    }

    private static boolean noneWorn() {
        for (Wardrobe.Item item : Wardrobe.capes()) if (item.worn) return false;
        return true;
    }

    private void portrait(Ui ui, BufferedImage skin, boolean slim, BufferedImage cape, boolean back, int x, int y, int width, int height) {
        // Twice the size, for the big screens.
        List<Object> key = Arrays.asList(System.identityHashCode(skin), slim, System.identityHashCode(cape), back, width, height);
        BufferedImage drawn = portraits.get(key);
        if (drawn == null) {
            if (drawnNow) return;
            drawnNow = true;
            drawn = Portrait.draw(skin, slim, cape, back, width * 2, height * 2);
            portraits.put(key, drawn);
        }
        ui.canvas().image("portrait", drawn, x, y, width, height);
    }
}
