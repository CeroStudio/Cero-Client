package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.Collections;
import java.util.List;

/** How many of the held item are left in the whole inventory. */
public final class ItemCountModule extends RowHudModule {

    private final BooleanSetting icons = setting(new BooleanSetting("icons", true));
    private ItemInfo held;
    private int total;

    public ItemCountModule() {
        super("item-count", false, Corner.BOTTOM_CENTER, 0, 70);
        listen(ClientTickEvent.class, event -> {
            if (event.getPhase() != ClientTickEvent.Phase.END || !CeroApi.isGameReady()) return;
            GameApi game = CeroApi.game();
            held = game.heldItem();
            // A tool is alone: only what is used up is worth counting.
            if (held != null && held.getMaxDurability() > 0) held = null;
            total = held == null ? 0 : game.heldItemTotal();
        });
    }

    @Override
    protected void onDeactivate() {
        held = null;
    }

    @Override
    List<Row> rows() {
        if (held == null) return Collections.emptyList();
        return Collections.singletonList(icons.get() ? new Row(held, String.valueOf(total)) : new Row(held.getName() + " x" + total));
    }

    @Override
    List<Row> sampleRows() {
        return Collections.singletonList(new Row("Golden Apple x24"));
    }
}
