package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ArmorModule extends RowHudModule {

    private final BooleanSetting icons = setting(new BooleanSetting("icons", true));
    private final BooleanSetting heldItem = setting(new BooleanSetting("held-item", true));
    private final BooleanSetting percent = setting(new BooleanSetting("percent", false));

    public ArmorModule() {
        super("armor", false, Corner.BOTTOM_RIGHT, 4, 50);
    }

    @Override
    List<Row> rows() {
        GameApi game = CeroApi.game();
        List<ItemInfo> items = new ArrayList<>(game.armor());
        ItemInfo held = heldItem.get() ? game.heldItem() : null;
        if (held != null) items.add(held);
        List<Row> rows = new ArrayList<>();
        for (ItemInfo item : items) {
            rows.add(icons.get() ? new Row(item, state(item)) : new Row((item.getName() + " " + state(item)).trim()));
        }
        return rows;
    }

    @Override
    List<Row> sampleRows() {
        return Arrays.asList(new Row("Diamond Helmet 363/363"), new Row("Diamond Boots 429/429"));
    }

    private String state(ItemInfo item) {
        if (item.getMaxDurability() <= 0) return item.getCount() > 1 ? "x" + item.getCount() : "";
        if (percent.get()) return 100 * item.getDurability() / item.getMaxDurability() + "%";
        return item.getDurability() + "/" + item.getMaxDurability();
    }
}
