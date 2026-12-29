package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public final class MixinHud {

    private MixinHud() {}

    /** Up to 1.12.2. The method was renamed after 1.7.10. */
    @Mixin(targets = "net.minecraft.client.gui.GuiIngame")
    public static class Legacy {

        @Inject(method = {"func_175180_a", "func_73830_a"}, at = @At("HEAD"))
        private void cero$beforeHud(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Inject(method = {"func_175180_a", "func_73830_a"}, at = @At("RETURN"))
        private void cero$onHud(CallbackInfo ci) {
            GameHooks.hud(null);
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Direct {

        @Inject(method = "render", at = @At("HEAD"))
        private void cero$beforeHud(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$onHud(CallbackInfo ci) {
            GameHooks.hud(null);
        }
    }

    /** 1.16 to 1.19.4. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Pose {

        @Inject(method = "render", at = @At("HEAD"))
        private void cero$beforeHud(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$onHud(@Coerce Object pose, float partialTick, CallbackInfo ci) {
            GameHooks.hud(pose);
        }
    }

    /** 1.20 to 1.21.11. The second parameter changed in 1.21. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Graphics {

        @Inject(method = "render", at = @At("HEAD"))
        private void cero$beforeHud(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Group(name = "hud", min = 1)
        @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;F)V", at = @At("RETURN"), require = 0)
        private void cero$onHudFloat(@Coerce Object graphics, float partialTick, CallbackInfo ci) {
            GameHooks.hud(graphics);
        }

        @Group(name = "hud", min = 1)
        @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V",
                at = @At("RETURN"), require = 0)
        private void cero$onHudDelta(@Coerce Object graphics, @Coerce Object delta, CallbackInfo ci) {
            GameHooks.hud(graphics);
        }
    }

    /** 26.1. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class ExtractGui {

        @Inject(method = "extractRenderState", at = @At("HEAD"))
        private void cero$beforeHud(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Inject(method = "extractRenderState", at = @At("RETURN"))
        private void cero$onHud(@Coerce Object graphics, @Coerce Object delta, CallbackInfo ci) {
            GameHooks.hud(graphics);
        }
    }

    /** 26.2 and later. The second parameter was removed in 26.4. */
    @Mixin(targets = "net.minecraft.client.gui.Hud")
    public static class ExtractHud {

        @Inject(method = "extractRenderState", at = @At("HEAD"))
        private void cero$beforeHud(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Group(name = "hud", min = 1)
        @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
                at = @At("RETURN"), require = 0)
        private void cero$onHud(@Coerce Object graphics, CallbackInfo ci) {
            GameHooks.hud(graphics);
        }

        @Group(name = "hud", min = 1)
        @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
                at = @At("RETURN"), require = 0)
        private void cero$onHudDelta(@Coerce Object graphics, @Coerce Object delta, CallbackInfo ci) {
            GameHooks.hud(graphics);
        }
    }
}
