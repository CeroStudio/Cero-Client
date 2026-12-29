package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The pictures of the hotbar lose their width when another one is drawn. The items stay those of the game. */
public final class MixinHotbar {

    private MixinHotbar() {}

    /** 1.7.10 draws it in the middle of its HUD, before everything else in this file. */
    @Mixin(targets = "net.minecraft.client.gui.GuiIngame")
    public static class Oldest {

        private static final String BLIT = "Lnet/minecraft/client/gui/GuiIngame;func_73729_b(IIIIII)V";

        @Inject(method = "func_73830_a", at = @At(value = "INVOKE", target = BLIT, ordinal = 0))
        private void cero$onHotbar(CallbackInfo ci) {
            GameHooks.hotbar(null);
        }

        @ModifyArg(method = "func_73830_a", index = 4, at = @At(value = "INVOKE", target = BLIT, ordinal = 0))
        private int cero$bar(int width) {
            return GameHooks.hotbarWidth(width);
        }

        @ModifyArg(method = "func_73830_a", index = 4, at = @At(value = "INVOKE", target = BLIT, ordinal = 1))
        private int cero$selection(int width) {
            return GameHooks.hotbarWidth(width);
        }
    }

    /** 1.8.9 and 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiIngame")
    public static class Legacy {

        @Inject(method = "func_180479_a", at = @At("HEAD"))
        private void cero$onHotbar(CallbackInfo ci) {
            GameHooks.hotbar(null);
        }

        @ModifyArg(method = "func_180479_a", index = 4, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiIngame;func_73729_b(IIIIII)V"))
        private int cero$width(int width) {
            return GameHooks.hotbarWidth(width);
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Direct {

        @Inject(method = "renderHotbar", at = @At("HEAD"))
        private void cero$onHotbar(CallbackInfo ci) {
            GameHooks.hotbar(null);
        }

        @ModifyArg(method = "renderHotbar", index = 4, at = @At(value = "INVOKE", target = "blit(IIIIII)V"))
        private int cero$width(int width) {
            return GameHooks.hotbarWidth(width);
        }
    }

    /** 1.16.5 to 1.19.4. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Pose {

        @Inject(method = "renderHotbar", at = @At("HEAD"))
        private void cero$onHotbar(float partialTick, @Coerce Object pose, CallbackInfo ci) {
            GameHooks.hotbar(pose);
        }

        @ModifyArg(method = "renderHotbar", index = 5, at = @At(value = "INVOKE", target = "blit(Lcom/mojang/blaze3d/vertex/PoseStack;IIIIII)V"))
        private int cero$width(int width) {
            return GameHooks.hotbarWidth(width);
        }
    }

    /** 1.20 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class Graphics {

        private static final String FLOAT = "renderHotbar(FLnet/minecraft/client/gui/GuiGraphics;)V";
        private static final String DELTA = "renderItemHotbar(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V";

        @Group(name = "hotbar", min = 1)
        @Inject(method = FLOAT, at = @At("HEAD"), require = 0)
        private void cero$onHotbar(float partialTick, @Coerce Object graphics, CallbackInfo ci) {
            GameHooks.hotbar(graphics);
        }

        @Group(name = "hotbar", min = 1)
        @Inject(method = DELTA, at = @At("HEAD"), require = 0)
        private void cero$onHotbarDelta(@Coerce Object graphics, @Coerce Object delta, CallbackInfo ci) {
            GameHooks.hotbar(graphics);
        }

        /** Until 1.20.1. */
        @Group(name = "width", min = 1)
        @ModifyArg(method = FLOAT, index = 5, require = 0, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/gui/GuiGraphics;blit(Lnet/minecraft/resources/ResourceLocation;IIIIII)V"))
        private int cero$width(int width) {
            return GameHooks.hotbarWidth(width);
        }

        /** Until 1.21.1. */
        @Group(name = "width", min = 1)
        @ModifyArg(method = {FLOAT, DELTA}, index = 3, require = 0, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lnet/minecraft/resources/ResourceLocation;IIII)V"))
        private int cero$spriteWidth(int width) {
            return GameHooks.hotbarWidth(width);
        }

        /** 1.21.4. */
        @Group(name = "width", min = 1)
        @ModifyArg(method = DELTA, index = 4, require = 0, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Ljava/util/function/Function;Lnet/minecraft/resources/ResourceLocation;IIII)V"))
        private int cero$typedWidth(int width) {
            return GameHooks.hotbarWidth(width);
        }

        /** 1.21.11. */
        @Group(name = "width", min = 1)
        @ModifyArg(method = DELTA, index = 4, require = 0, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
        private int cero$pipelineWidth(int width) {
            return GameHooks.hotbarWidth(width);
        }
    }

    /** Its first parameter changes in almost every version. */
    private static final String EXTRACTED_SPRITE = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite";

    /** 26.1. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class ExtractGui {

        @Inject(method = "extractItemHotbar", at = @At("HEAD"))
        private void cero$onHotbar(@Coerce Object graphics, @Coerce Object delta, CallbackInfo ci) {
            GameHooks.hotbar(graphics);
        }

        @ModifyArg(method = "extractItemHotbar", index = 4, at = @At(value = "INVOKE", target = EXTRACTED_SPRITE))
        private int cero$width(int width) {
            return GameHooks.hotbarWidth(width);
        }
    }

    /** 26.2 and later. The second parameter was removed in 26.4. */
    @Mixin(targets = "net.minecraft.client.gui.Hud")
    public static class ExtractHud {

        @Group(name = "hotbar", min = 1)
        @Inject(method = "extractItemHotbar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At("HEAD"), require = 0)
        private void cero$onHotbar(@Coerce Object graphics, CallbackInfo ci) {
            GameHooks.hotbar(graphics);
        }

        @Group(name = "hotbar", min = 1)
        @Inject(method = "extractItemHotbar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V", at = @At("HEAD"), require = 0)
        private void cero$onHotbarDelta(@Coerce Object graphics, @Coerce Object delta, CallbackInfo ci) {
            GameHooks.hotbar(graphics);
        }

        @ModifyArg(method = "extractItemHotbar", index = 4, at = @At(value = "INVOKE", target = EXTRACTED_SPRITE))
        private int cero$width(int width) {
            return GameHooks.hotbarWidth(width);
        }
    }
}
