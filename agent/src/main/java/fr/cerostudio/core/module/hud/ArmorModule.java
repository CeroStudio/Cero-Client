package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ArmorModule extends TextHudModule {

    private final BooleanSetting heldItem = setting(new BooleanSetting("held-item", true));
    private final BooleanSetting percent = setting(new BooleanSetting("percent", false));

    public ArmorModule() {
        super("armor", false, Corner.BOTTOM_RIGHT, 4, 50);
    }

    @Override
    List<String> lines() {
        GameApi game = CeroApi.game();
        List<ItemInfo> items = new ArrayList<>(game.armor());
        ItemInfo held = heldItem.get() ? game.heldItem() : null;
        if (held != null) items.add(held);

        List<String> lines = new ArrayList<>();
        for (ItemInfo item : items) lines.add(item.getName() + durability(item));
        return lines;
    }

    @Override
    List<String> sample() {
        return Arrays.asList("Diamond Helmet 363/363", "Diamond Boots 429/429");
    }

    private String durability(ItemInfo item) {
        if (item.getMaxDurability() <= 0) return item.getCount() > 1 ? " x" + item.getCount() : "";
        if (percent.get()) return " " + 100 * item.getDurability() / item.getMaxDurability() + "%";
        return " " + item.getDurability() + "/" + item.getMaxDurability();
    }
}
