package fr.cerostudio.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 1.7.10 and 1.8.9 write the token of the account in their log, which players share to get help. Later
 * versions only write it in debug.
 */
@Mixin(targets = "net.minecraft.client.Minecraft")
public class MixinSessionLog {

    @ModifyArg(method = "<init>", require = 0, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/apache/logging/log4j/Logger;info(Ljava/lang/String;)V"))
    private String cero$hideToken(String line) {
        return line.startsWith("(Session ID is") ? "(Session ID is hidden)" : line;
    }
}
