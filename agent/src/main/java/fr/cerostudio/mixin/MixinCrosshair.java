package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

public final class MixinCrosshair {

    private MixinCrosshair() {}

    /** 1.7.10: the crosshair is the third picture of the HUD. Without a width, nothing is drawn. */
    @Mixin(targets = "net.minecraft.client.gui.GuiIngame")
    public static class Oldest {

        @ModifyArg(method = "func_73830_a", index = 4, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/gui/GuiIngame;func_73729_b(IIIIII)V", ordinal = 2))
        private int cero$widthOfCrosshair(int width) {
            return GameHooks.hidesCrosshair() ? 0 : width;
        }
    }

    /** 1.8.9 asks if there is a crosshair, 1.12.2 draws it with the attack indicator. */
    @Mixin(targets = "net.minecraft.client.gui.GuiIngame")
    public static class Legacy {

        @Group(name = "crosshair", min = 1)
        @Inject(method = "func_175183_b", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onCrosshairShown(CallbackInfoReturnable<Boolean> cir) {
            if (GameHooks.hidesCrosshair()) cir.setReturnValue(false);
        }

        @Group(name = "crosshair", min = 1)
        @Inject(method = "func_184045_a", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onCrosshair(CallbackInfo ci) {
            if (GameHooks.hidesCrosshair()) ci.cancel();
        }
    }

    /** 1.14.4 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Modern {

        @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
        private void cero$onCrosshair(CallbackInfo ci) {
            if (GameHooks.hidesCrosshair()) ci.cancel();
        }
    }

    /** 26.1, then 26.2 and later. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class ExtractGui {

        @Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
        private void cero$onCrosshair(CallbackInfo ci) {
            if (GameHooks.hidesCrosshair()) ci.cancel();
        }
    }

    @Mixin(targets = "net.minecraft.client.gui.Hud")
    public static class ExtractHud {

        @Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
        private void cero$onCrosshair(CallbackInfo ci) {
            if (GameHooks.hidesCrosshair()) ci.cancel();
        }
    }
}
