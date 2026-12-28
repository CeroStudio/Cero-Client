package fr.cerostudio.core.game;

import fr.cerostudio.core.social.Players;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * The logo of CeroClient before the names of its players. It is a letter of the font (see LogoPack and
 * LegacyLogo), so the game places it, moves it and hides it with the name.
 */
final class NameLogo {

    /** Private use area of Unicode. */
    static final char LETTER = '\uE0CE';

    private final Class<?> entityPlayer;
    private final Method entityProfile;
    private Method infoProfile;
    private Method uuid;
    private Method name;
    private Method literal;             // from 1.19
    private Constructor<?> newText;     // before
    private final Method append;

    NameLogo(ClassLoader loader) throws ReflectiveOperationException {
        entityPlayer = Reflect.type(loader, "net.minecraft.world.entity.player.Player", "net.minecraft.entity.player.EntityPlayer");
        entityProfile = Reflect.method(entityPlayer, "getGameProfile", "func_146103_bH");
        Class<?> component = Reflect.type(loader, "net.minecraft.network.chat.Component",
                "net.minecraft.util.text.ITextComponent", "net.minecraft.util.IChatComponent");
        literal = Reflect.findMethod(component, new Class<?>[]{String.class}, "literal");
        Class<?> text;
        if (literal != null) {
            text = literal.getReturnType();
        } else {
            text = Reflect.type(loader, "net.minecraft.network.chat.TextComponent",
                    "net.minecraft.util.text.TextComponentString", "net.minecraft.util.ChatComponentText");
            newText = text.getConstructor(String.class);
        }
        append = Reflect.method(text, new Class<?>[]{component}, "append", "func_150257_a");
    }

    /** @param info player in the list of the server */
    Object inList(Object info, Object shown) throws ReflectiveOperationException {
        if (infoProfile == null) infoProfile = Reflect.method(info.getClass(), "getProfile", "func_178845_a");
        return add(id(Reflect.call(infoProfile, info)), shown);
    }

    Object aboveHead(Object entity, Object shown) throws ReflectiveOperationException {
        return entityPlayer.isInstance(entity) ? add(id(Reflect.call(entityProfile, entity)), shown) : shown;
    }

    /** What Players knows about this player. */
    String of(Object player) throws ReflectiveOperationException {
        return id(Reflect.call(entityProfile, player));
    }

    /** @param id what Players knows, or a name in 1.7.10 where the list has nothing else */
    Object add(String id, Object shown) throws ReflectiveOperationException {
        if (shown == null || !Players.usesClient(id)) return shown;
        if (shown instanceof String) return LETTER + (String) shown;
        Object logo = literal != null ? Reflect.call(literal, null, String.valueOf(LETTER)) : newText.newInstance(String.valueOf(LETTER));
        return Reflect.call(append, logo, shown);
    }

    /** A server that does not check the accounts makes its own uuids: only the name is left. */
    private String id(Object profile) throws ReflectiveOperationException {
        if (uuid == null) {
            uuid = Reflect.method(profile.getClass(), "getId", "id");
            name = Reflect.method(profile.getClass(), "getName", "name");
        }
        UUID id = (UUID) Reflect.call(uuid, profile);
        return id != null && id.version() == 4 ? id.toString() : (String) Reflect.call(name, profile);
    }
}
