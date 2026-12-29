package fr.cerostudio.core.game;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Up to 1.12.2: the resource packs chosen by the player, and the one of the server. */
final class LegacyPacks {

    private LegacyPacks() {}

    /** True if one of them has one of these files. */
    static boolean replace(ClassLoader loader, String... files) throws ReflectiveOperationException {
        Class<?> type = Reflect.type(loader, "net.minecraft.client.Minecraft");
        Object game = Reflect.call(Reflect.method(type, "func_71410_x"), null);
        Object repository = Reflect.call(Reflect.method(type, "func_110438_M"), game);
        if (repository == null) return false;
        List<Object> packs = new ArrayList<>();
        for (Object entry : (List<?>) Reflect.call(Reflect.method(repository.getClass(), "func_110613_c"), repository)) {
            packs.add(Reflect.call(Reflect.method(entry.getClass(), "func_110514_c"), entry));
        }
        packs.add(Reflect.call(Reflect.method(repository.getClass(), "func_148530_e"), repository));
        Class<?> idType = Reflect.type(loader, "net.minecraft.util.ResourceLocation");
        Method has = Reflect.method(Reflect.type(loader, "net.minecraft.client.resources.IResourcePack"), new Class<?>[]{idType}, "func_110589_b");
        for (Object pack : packs) {
            for (String file : files) {
                if (pack != null && (Boolean) Reflect.call(has, pack, idType.getConstructor(String.class).newInstance(file))) return true;
            }
        }
        return false;
    }
}
