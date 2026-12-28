package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

public final class MixinLoading {

    private MixinLoading() {}

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.Minecraft")
    public static class LegacySplash {

        /** The only picture of the game while it loads. The first name is the one of 1.7.10. */
        @Inject(method = {"func_71357_I", "func_180510_a"}, at = @At("HEAD"), cancellable = true)
        private void cero$onSplash(CallbackInfo ci) {
            if (GameHooks.legacySplash()) ci.cancel();
        }

        /** 30 pictures per second in the menus: not enough for the introduction. */
        @Inject(method = "func_90020_K", at = @At("HEAD"), cancellable = true)
        private void cero$onFrameLimit(CallbackInfoReturnable<Integer> cir) {
            if (GameHooks.isIntroPlaying()) cir.setReturnValue(60);
        }
    }

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.resources.SimpleReloadableResourceManager")
    public static class LegacyFiles {

        @Inject(method = "func_110536_a", at = @At("HEAD"))
        private void cero$onFile(CallbackInfoReturnable<?> cir) {
            GameHooks.legacyLoading();
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.gui.screens.LoadingOverlay")
    public static class Direct {

        @Inject(method = "render", at = @At("HEAD"), cancellable = true)
        private void cero$beforeLoading(CallbackInfo ci) {
            if (GameHooks.beforeLoading(this, null)) ci.cancel();
        }

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$afterLoading(CallbackInfo ci) {
            GameHooks.afterLoading(null);
        }
    }

    /** 1.16 to 1.21.11: a PoseStack, then a GuiGraphics. */
    @Mixin(targets = "net.minecraft.client.gui.screens.LoadingOverlay")
    public static class Drawn {

        @Inject(method = "render", at = @At("HEAD"), cancellable = true)
        private void cero$beforeLoading(@Coerce Object context, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            if (GameHooks.beforeLoading(this, context)) ci.cancel();
        }

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$afterLoading(@Coerce Object context, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.afterLoading(context);
        }
    }

    /** 26.1 and later. The position of the mouse was removed in 26.4. */
    @Mixin(targets = "net.minecraft.client.gui.screens.LoadingOverlay")
    public static class Extract {

        private static final String ALONE = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V";
        private static final String WITH_MOUSE = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V";

        @Group(name = "before", min = 1)
        @Inject(method = ALONE, at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$beforeLoading(@Coerce Object graphics, CallbackInfo ci) {
            if (GameHooks.beforeLoading(this, graphics)) ci.cancel();
        }

        @Group(name = "before", min = 1)
        @Inject(method = WITH_MOUSE, at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$beforeLoadingMouse(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            if (GameHooks.beforeLoading(this, graphics)) ci.cancel();
        }

        @Group(name = "after", min = 1)
        @Inject(method = ALONE, at = @At("RETURN"), require = 0)
        private void cero$afterLoading(@Coerce Object graphics, CallbackInfo ci) {
            GameHooks.afterLoading(graphics);
        }

        @Group(name = "after", min = 1)
        @Inject(method = WITH_MOUSE, at = @At("RETURN"), require = 0)
        private void cero$afterLoadingMouse(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.afterLoading(graphics);
        }
    }
}
