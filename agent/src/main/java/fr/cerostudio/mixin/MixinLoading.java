package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The loading screen of 1.21.11. */
@Mixin(targets = "net.minecraft.client.gui.screens.LoadingOverlay")
public class MixinLoading {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void cero$onLoading(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (GameHooks.loading(this, graphics, mouseX, mouseY, partialTick)) ci.cancel();
    }
}
