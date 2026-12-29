package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The look of the buttons and sliders of the game, up to 1.20.1. Later, the pictures of our pack are enough. */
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
            GameHooks.sliderKnob();
        }
    }

    /** 1.8.9 and 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiSlider")
    public static class LegacyWorldSlider {

        @Inject(method = "func_146119_b", at = @At(value = "INVOKE", target = "func_73729_b(IIIIII)V", ordinal = 0))
        private void cero$onKnob(CallbackInfo ci) {
            GameHooks.sliderKnob();
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSliderButton")
    public static class DirectSlider {

        @Inject(method = "renderBg", at = @At(value = "INVOKE", target = "blit(IIIIII)V", ordinal = 0))
        private void cero$onKnob(CallbackInfo ci) {
            GameHooks.sliderKnob();
        }
    }

    /** 1.16.5 to 1.18.2. */
    @Mixin(targets = "net.minecraft.client.gui.components.AbstractSliderButton")
    public static class PoseSlider {

        @Inject(method = "renderBg", at = @At(value = "INVOKE", target = "blit(Lcom/mojang/blaze3d/vertex/PoseStack;IIIIII)V", ordinal = 0), require = 0)
        private void cero$onKnob(CallbackInfo ci) {
            GameHooks.sliderKnob();
        }
    }
}
