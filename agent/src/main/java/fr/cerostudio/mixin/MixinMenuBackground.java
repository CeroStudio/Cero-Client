package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The background of the screens opened from the title, and of their lists. */
public final class MixinMenuBackground {

    private MixinMenuBackground() {}

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiScreen")
    public static class Legacy {

        @Inject(method = "func_146278_c", at = @At("HEAD"), cancellable = true)
        private void cero$onBackground(CallbackInfo ci) {
            if (GameHooks.menuBackground(null, this)) ci.cancel();
        }
    }

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiSlot")
    public static class LegacyList {

        @Inject(method = "func_148128_a", at = @At("HEAD"))
        private void cero$beforeList(CallbackInfo ci) {
            GameHooks.beforeList(null, this);
        }

        @Inject(method = "func_148128_a", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Tessellator;func_78381_a", ordinal = 0, shift = At.Shift.AFTER))
        private void cero$insideList(CallbackInfo ci) {
            GameHooks.insideList(this);
        }

        @Inject(method = "func_148128_a", at = @At("RETURN"))
        private void cero$afterList(CallbackInfo ci) {
            GameHooks.afterList(this);
        }
    }

    /** 1.14.4 to 1.18.2, without the drawing object. */
    @Mixin(targets = "net.minecraft.client.gui.screens.Screen")
    public static class Direct {

        @Inject(method = "renderDirtBackground(I)V", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onBackground(CallbackInfo ci) {
            if (GameHooks.menuBackground(null, this)) ci.cancel();
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSelectionList")
    public static class DirectList {

        @Inject(method = "render", at = @At("HEAD"))
        private void cero$beforeList(CallbackInfo ci) {
            GameHooks.beforeList(null, this);
        }

        @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/AbstractSelectionList;getRowLeft()I", ordinal = 0))
        private void cero$insideList(CallbackInfo ci) {
            GameHooks.insideList(this);
        }

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$afterList(CallbackInfo ci) {
            GameHooks.afterList(this);
        }
    }

    /** 1.19.4. The screen that creates a world has its own dirt until 1.20.4. */
    @Mixin(targets = {"net.minecraft.client.gui.screens.Screen", "net.minecraft.client.gui.screens.worldselection.CreateWorldScreen"})
    public static class Pose {

        @Inject(method = "renderDirtBackground(Lcom/mojang/blaze3d/vertex/PoseStack;)V", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onBackground(@Coerce Object pose, CallbackInfo ci) {
            if (GameHooks.menuBackground(pose, this)) ci.cancel();
        }
    }

    /** 1.16.5 to 1.19.4. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSelectionList")
    public static class PoseList {

        @Inject(method = "render", at = @At("HEAD"))
        private void cero$beforeList(@Coerce Object pose, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.beforeList(pose, this);
        }

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$afterList(CallbackInfo ci) {
            GameHooks.afterList(this);
        }
    }

    /** 1.20 to 1.20.4. */
    @Mixin(targets = {"net.minecraft.client.gui.screens.Screen", "net.minecraft.client.gui.screens.worldselection.CreateWorldScreen"})
    public static class Graphics {

        @Inject(method = "renderDirtBackground(Lnet/minecraft/client/gui/GuiGraphics;)V", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onBackground(@Coerce Object graphics, CallbackInfo ci) {
            if (GameHooks.menuBackground(graphics, this)) ci.cancel();
        }
    }

    /** 1.20 to 1.20.4. The lists have no dirt later. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSelectionList")
    public static class GraphicsList {

        @Group(name = "list", min = 2)
        @Inject(method = {"render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V", "renderWidget(Lnet/minecraft/client/gui/GuiGraphics;IIF)V"}, at = @At("HEAD"), require = 0)
        private void cero$beforeList(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.beforeList(graphics, this);
        }

        @Group(name = "list", min = 2)
        @Inject(method = {"render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V", "renderWidget(Lnet/minecraft/client/gui/GuiGraphics;IIF)V"}, at = @At("RETURN"), require = 0)
        private void cero$afterList(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.afterList(this);
        }
    }

    /** From 1.21: the game has its panorama there, that it then blurs. */
    @Mixin(targets = "net.minecraft.client.gui.screens.Screen")
    public static class Panorama {

        @Inject(method = "renderPanorama(Lnet/minecraft/client/gui/GuiGraphics;F)V", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onPanorama(@Coerce Object graphics, float partialTick, CallbackInfo ci) {
            if (GameHooks.panorama(graphics, this)) ci.cancel();
        }
    }

    /** 26.1 and later. */
    @Mixin(targets = "net.minecraft.client.gui.screens.Screen")
    public static class Extract {

        @Group(name = "panorama", min = 1)
        @Inject(method = "extractPanorama(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onPanorama(@Coerce Object graphics, CallbackInfo ci) {
            if (GameHooks.panorama(graphics, this)) ci.cancel();
        }

        @Group(name = "panorama", min = 1)
        @Inject(method = "extractPanorama(Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$onPanoramaTime(@Coerce Object graphics, float partialTick, CallbackInfo ci) {
            if (GameHooks.panorama(graphics, this)) ci.cancel();
        }
    }
}
