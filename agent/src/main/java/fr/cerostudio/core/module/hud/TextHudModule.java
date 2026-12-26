package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.module.HudModule;

import java.util.Collections;
import java.util.List;

/** A HUD module made of lines of text. */
abstract class TextHudModule extends HudModule {

    private static final int PADDING = 3;
    private static final int LINE_SPACING = 1;

    private List<String> lines = Collections.emptyList();

    TextHudModule(String id, boolean enabledByDefault, Corner corner, int x, int y) {
        super(id, enabledByDefault, corner, x, y);
    }

    /** Called once per frame. An empty list hides the module. */
    abstract List<String> lines();

    /** Shown in the HUD editor when there is nothing to display. */
    List<String> sample() {
        return Collections.emptyList();
    }

    @Override
    protected final int width(Draw draw) {
        lines = lines();
        if (lines.isEmpty() && isPreview()) lines = sample();
        int width = 0;
        for (String line : lines) width = Math.max(width, draw.textWidth(line));
        return lines.isEmpty() ? 0 : width + 2 * PADDING;
    }

    @Override
    protected final int height(Draw draw) {
        return lines.size() * (draw.textHeight() + LINE_SPACING) - LINE_SPACING + 2 * PADDING;
    }

    @Override
    protected final void draw(Draw draw, int width, int height) {
        draw.rect(0, 0, width, height, backgroundColor.get());
        int y = PADDING;
        for (String line : lines) {
            drawText(draw, line, PADDING, y);
            y += draw.textHeight() + LINE_SPACING;
        }
    }
}
