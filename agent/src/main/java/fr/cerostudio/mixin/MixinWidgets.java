package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The look of the buttons and sliders of the game. From 1.20.2, our pack is enough for their backgrounds. */
public final class MixinWidgets {

    private MixinWidgets() {}

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiButton")
    public static class LegacyButton {

        @ModifyConstant(method = "<clinit>", constant = @Constant(stringValue = "textures/gui/widgets.png"))
        private static String cero$buttons(String file) {
            return GameHooks.buttons();
        }
    }

    /** From 1.14.4 to 1.20.1. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractWidget")
    public static class Button {

        @ModifyConstant(method = "<clinit>", constant = @Constant(stringValue = "textures/gui/widgets.png"), require = 0)
        private static String cero$buttons(String file) {
            return GameHooks.buttons();
        }
    }

    /** Up to 1.12.2. */
    @Mixin(targets = {"net.minecraft.client.gui.GuiOptionSlider", "net.minecraft.client.gui.GuiScreenOptionsSounds$Button"})
    public static class LegacySlider {

        @Inject(method = "func_146119_b", at = @At(value = "INVOKE", target = "func_73729_b(IIIIII)V", ordinal = 0))
        private void cero$onKnob(CallbackInfo ci) {
            GameHooks.sliderKnob(null, this);
        }
    }

    /** 1.8.9 and 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiSlider")
    public static class LegacyWorldSlider {

        @Inject(method = "func_146119_b", at = @At(value = "INVOKE", target = "func_73729_b(IIIIII)V", ordinal = 0))
        private void cero$onKnob(CallbackInfo ci) {
            GameHooks.sliderKnob(null, this);
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSliderButton")
    public static class DirectSlider {

        @Inject(method = "renderBg", at = @At(value = "INVOKE", target = "blit(IIIIII)V", ordinal = 0))
        private void cero$onKnob(CallbackInfo ci) {
            GameHooks.sliderKnob(null, this);
        }
    }

    /** 1.16.5 to 1.18.2. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSliderButton")
    public static class PoseSlider {

        @Inject(method = "renderBg", at = @At(value = "INVOKE", target = "blit(Lcom/mojang/blaze3d/vertex/PoseStack;IIIIII)V", ordinal = 0), require = 0)
        private void cero$onKnob(@Coerce Object pose, @Coerce Object minecraft, int mouseX, int mouseY, CallbackInfo ci) {
            GameHooks.sliderKnob(pose, this);
        }
    }

    /** 1.19.4. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSliderButton")
    public static class SlicedSlider {

        @Inject(method = "renderWidget", at = @At(value = "INVOKE", target = "blitNineSliced", ordinal = 1), require = 0)
        private void cero$onKnob(@Coerce Object pose, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.sliderKnob(pose, this);
        }
    }

    /** 1.20 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSliderButton")
    public static class GraphicsSlider {

        @Group(name = "knob", min = 1)
        @Inject(method = "renderWidget", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;blitNineSliced", ordinal = 1), require = 0)
        private void cero$onOldKnob(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.sliderKnob(graphics, this);
        }

        @Group(name = "knob", min = 1)
        @Inject(method = "renderWidget", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite", ordinal = 1), require = 0)
        private void cero$onKnob(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.sliderKnob(graphics, this);
        }
    }

    /** 26.1 and later. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSliderButton")
    public static class ExtractSlider {

        private static final String SPRITE = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite";

        @Group(name = "knob", min = 1)
        @Inject(method = "extractWidgetRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At(value = "INVOKE", target = SPRITE, ordinal = 1), require = 0)
        private void cero$onKnob(@Coerce Object graphics, CallbackInfo ci) {
            GameHooks.sliderKnob(graphics, this);
        }

        @Group(name = "knob", min = 1)
        @Inject(method = "extractWidgetRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At(value = "INVOKE", target = SPRITE, ordinal = 1), require = 0)
        private void cero$onKnobMouse(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.sliderKnob(graphics, this);
        }
    }

    // --- The text of a button that becomes white ---

    /** Up to 1.12.2: between the background and the text. */
    @Mixin(targets = "net.minecraft.client.gui.GuiButton")
    public static class LegacyLabel {

        private static final String KNOB = "Lnet/minecraft/client/gui/GuiButton;func_146119_b(Lnet/minecraft/client/Minecraft;II)V";

        @Inject(method = {"func_146112_a", "func_191745_a"}, at = @At(value = "INVOKE", target = KNOB, shift = At.Shift.AFTER))
        private void cero$start(CallbackInfo ci) {
            GameHooks.legacyButton(this);
        }

        @Inject(method = {"func_146112_a", "func_191745_a"}, at = @At("RETURN"))
        private void cero$end(CallbackInfo ci) {
            GameHooks.afterButton();
        }
    }

    /** 1.14.4 to 1.18.2. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractWidget")
    public static class Label {

        @Inject(method = "renderButton", at = @At("HEAD"), require = 0)
        private void cero$start(CallbackInfo ci) {
            GameHooks.button(this);
        }

        @Inject(method = "renderButton", at = @At("RETURN"), require = 0)
        private void cero$end(CallbackInfo ci) {
            GameHooks.afterButton();
        }
    }

    /** 1.19.4 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractButton")
    public static class ButtonLabel {

        @Inject(method = "renderWidget", at = @At("HEAD"), require = 0)
        private void cero$start(CallbackInfo ci) {
            GameHooks.button(this);
        }

        @Inject(method = "renderWidget", at = @At("RETURN"), require = 0)
        private void cero$end(CallbackInfo ci) {
            GameHooks.afterButton();
        }
    }

    /** 26.1 and later. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractButton")
    public static class ExtractLabel {

        @Inject(method = "extractDefaultSprite", at = @At("HEAD"))
        private void cero$start(CallbackInfo ci) {
            GameHooks.button(this);
        }

        @Inject(method = "extractWidgetRenderState", at = @At("RETURN"))
        private void cero$end(CallbackInfo ci) {
            GameHooks.afterButton();
        }
    }
}
