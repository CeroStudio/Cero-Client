package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.module.HudModule;

import java.util.Collections;
import java.util.List;

/** A HUD module made of rows: some lines of text, after a picture of the game if there is one. */
abstract class RowHudModule extends HudModule {

    private static final int PADDING = 3;
    private static final int SIDE_PADDING = 5; // the corners are rounded
    private static final int SPACING = 1;
    private static final int PICTURE_SPACING = 3;
    private static final int ITEM_SIZE = 16;

    static final class Row {
        private final ItemInfo item;
        private final EffectInfo.Icon icon;
        private final String[] lines;

        private Row(ItemInfo item, EffectInfo.Icon icon, String... lines) {
            this.item = item;
            this.icon = icon;
            this.lines = lines;
        }

        Row(String... lines) {
            this(null, null, lines);
        }

        Row(ItemInfo item, String... lines) {
            this(item, null, lines);
        }

        Row(EffectInfo.Icon icon, String... lines) {
            this(null, icon, lines);
        }

        private int pictureSize() {
            return item != null ? ITEM_SIZE : icon != null ? EffectInfo.Icon.SIZE : 0;
        }

        private int textHeight(Draw draw) {
            return lines.length * (draw.textHeight() + SPACING) - SPACING;
        }

        private int height(Draw draw) {
            return Math.max(pictureSize(), textHeight(draw));
        }
    }

    private List<Row> rows = Collections.emptyList();

    RowHudModule(String id, boolean enabledByDefault, Corner corner, int x, int y) {
        super(id, enabledByDefault, corner, x, y);
    }

    /** Called once per frame. An empty list hides the module. */
    abstract List<Row> rows();

    /** Shown in the HUD editor when there is nothing to display. */
    abstract List<Row> sampleRows();

    @Override
    protected int width(Draw draw) {
        rows = rows();
        if (rows.isEmpty() && isPreview()) rows = sampleRows();
        int width = 0;
        for (Row row : rows) {
            int picture = row.pictureSize() == 0 ? 0 : row.pictureSize() + PICTURE_SPACING;
            for (String line : row.lines) width = Math.max(width, picture + draw.textWidth(line));
        }
        return rows.isEmpty() ? 0 : width + 2 * SIDE_PADDING;
    }

    @Override
    protected int height(Draw draw) {
        int height = 2 * PADDING - SPACING;
        for (Row row : rows) height += row.height(draw) + SPACING;
        return height;
    }

    @Override
    protected void draw(Draw draw, int width, int height) {
        background(draw, 0, 0, width, height, backgroundColor.get());
        int y = PADDING;
        for (Row row : rows) {
            int rowHeight = row.height(draw);
            int x = SIDE_PADDING;
            if (row.item != null) draw.item(row.item, x, y + (rowHeight - ITEM_SIZE) / 2);
            if (row.icon != null) {
                draw.texture(row.icon.texture, x, y + (rowHeight - EffectInfo.Icon.SIZE) / 2, row.icon.u, row.icon.v,
                        EffectInfo.Icon.SIZE, EffectInfo.Icon.SIZE, row.icon.textureSize, row.icon.textureSize);
            }
            if (row.pictureSize() > 0) x += row.pictureSize() + PICTURE_SPACING;
            int lineY = y + (rowHeight - row.textHeight(draw) + 1) / 2;
            for (String line : row.lines) {
                drawText(draw, line, x, lineY);
                lineY += draw.textHeight() + SPACING;
            }
            y += rowHeight + SPACING;
        }
    }
}
