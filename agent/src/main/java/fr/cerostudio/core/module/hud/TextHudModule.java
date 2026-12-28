package fr.cerostudio.core.module.hud;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A HUD module made of lines of text. */
abstract class TextHudModule extends RowHudModule {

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
    final List<Row> rows() {
        return rows(lines());
    }

    @Override
    final List<Row> sampleRows() {
        return rows(sample());
    }

    private static List<Row> rows(List<String> lines) {
        List<Row> rows = new ArrayList<>(lines.size());
        for (String line : lines) rows.add(new Row(line));
        return rows;
    }
}
