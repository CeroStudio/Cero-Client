package fr.cerostudio.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.concurrent.Executor;

/**
 * Up to 1.18.2, the game prepares the conversion of every old world format while it starts, on all the
 * processors. Nobody waits for the result, and each conversion is prepared anyway when a world needs it.
 */
@Mixin(targets = "com.mojang.datafixers.DataFixerBuilder")
public class MixinOldWorlds {

    @ModifyVariable(method = "build(Ljava/util/concurrent/Executor;)Lcom/mojang/datafixers/DataFixer;", at = @At("HEAD"), argsOnly = true, require = 0)
    private Executor cero$onlyWhenNeeded(Executor executor) {
        return task -> { };
    }
}
