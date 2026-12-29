package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The icons of the effects on the HUD of the game. There were none before 1.9. */
public final class MixinEffects {

    private MixinEffects() {}

    /** 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiIngame")
    public static class Legacy {

        @Inject(method = "func_184048_a", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onEffects(CallbackInfo ci) {
            if (GameHooks.hidesEffects()) ci.cancel();
        }
    }

    /** 1.14.4 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Modern {

        @Inject(method = "renderEffects", at = @At("HEAD"), cancellable = true)
        private void cero$onEffects(CallbackInfo ci) {
            if (GameHooks.hidesEffects()) ci.cancel();
        }
    }

    /** 26.1, then 26.2 and later. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class ExtractGui {

        @Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
        private void cero$onEffects(CallbackInfo ci) {
            if (GameHooks.hidesEffects()) ci.cancel();
        }
    }

    @Mixin(targets = "net.minecraft.client.gui.Hud")
    public static class ExtractHud {

        @Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
        private void cero$onEffects(CallbackInfo ci) {
            if (GameHooks.hidesEffects()) ci.cancel();
        }
    }
}
