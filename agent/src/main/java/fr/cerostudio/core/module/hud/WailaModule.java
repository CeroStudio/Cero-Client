package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.TargetInfo;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** What am I looking at: name of the block or of the entity in front of the player. */
public final class WailaModule extends RowHudModule {

    private final BooleanSetting icons = setting(new BooleanSetting("icons", true));
    private final BooleanSetting entities = setting(new BooleanSetting("entities", true));
    private final BooleanSetting distance = setting(new BooleanSetting("distance", false));
    private TargetInfo target;

    public WailaModule() {
        super("waila", false, Corner.TOP_CENTER, 0, 26);
        listen(ClientTickEvent.class, event -> {
            if (event.getPhase() != ClientTickEvent.Phase.END || !CeroApi.isGameReady()) return;
            GameApi game = CeroApi.game();
            target = game.inWorld() ? game.target() : null;
        });
    }

    @Override
    protected void onDeactivate() {
        target = null;
    }

    @Override
    List<Row> rows() {
        if (target == null || !entities.get() && target.getKind() == TargetInfo.Kind.ENTITY) return Collections.emptyList();
        String text = target.getName() + (distance.get() ? String.format(Locale.ROOT, "  %.1f m", target.getDistance()) : "");
        return Collections.singletonList(icons.get() && target.getItem() != null ? new Row(target.getItem(), text) : new Row(text));
    }

    @Override
    List<Row> sampleRows() {
        return Collections.singletonList(new Row("Diamond Ore" + (distance.get() ? "  3.2 m" : "")));
    }
}
