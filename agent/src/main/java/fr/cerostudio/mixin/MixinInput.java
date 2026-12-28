package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public final class MixinInput {

    private MixinInput() {}

    /** Up to 1.12.2. The game calls this method for each key event, with or without a screen. */
    @Mixin(targets = "net.minecraft.client.Minecraft")
    public static class LegacyGame {

        @Inject(method = "func_152348_aa", at = @At("HEAD"))
        private void cero$onKey(CallbackInfo ci) {
            GameHooks.legacyKey();
        }

        @Inject(method = {"func_71407_l", "func_184124_aB"},
                at = @At(value = "INVOKE", target = "Lorg/lwjgl/input/Mouse;getEventButton()I", ordinal = 0))
        private void cero$onMouse(CallbackInfo ci) {
            GameHooks.legacyMouse();
        }
    }

    /** Up to 1.12.2: an open screen reads the mouse events itself. */
    @Mixin(targets = "net.minecraft.client.gui.GuiScreen")
    public static class LegacyScreen {

        @Inject(method = "func_146274_d", at = @At("HEAD"), cancellable = true)
        private void cero$onMouse(CallbackInfo ci) {
            // The buttons of the title are there, but the introduction still hides them.
            boolean hidden = GameHooks.isIntroPlaying();
            GameHooks.legacyMouse();
            if (hidden) ci.cancel();
        }
    }

    /** 1.13 to 1.21.8. */
    @Mixin(targets = "net.minecraft.client.KeyboardHandler")
    public static class KeyboardCodes {

        @Inject(method = "keyPress", at = @At("HEAD"))
        private void cero$onKey(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
            GameHooks.key(key, action);
        }
    }

    /** 1.13 to 1.21.8. */
    @Mixin(targets = "net.minecraft.client.MouseHandler")
    public static class MouseCodes {

        @Inject(method = "onPress", at = @At("HEAD"))
        private void cero$onButton(long window, int button, int action, int modifiers, CallbackInfo ci) {
            GameHooks.button(button, action);
        }
    }

    /** 1.21.9 and later. */
    @Mixin(targets = "net.minecraft.client.KeyboardHandler")
    public static class KeyboardObjects {

        @Inject(method = "keyPress", at = @At("HEAD"))
        private void cero$onKey(long window, int action, @Coerce Object event, CallbackInfo ci) {
            GameHooks.key(event, action);
        }
    }

    /** 1.21.9 and later. */
    @Mixin(targets = "net.minecraft.client.MouseHandler")
    public static class MouseObjects {

        @Inject(method = "onButton", at = @At("HEAD"))
        private void cero$onButton(long window, @Coerce Object info, int action, CallbackInfo ci) {
            GameHooks.button(info, action);
        }
    }

    /** 1.13 and later. */
    @Mixin(targets = "net.minecraft.client.MouseHandler")
    public static class MouseWheel {

        @Inject(method = "onScroll", at = @At("HEAD"))
        private void cero$onScroll(long window, double x, double y, CallbackInfo ci) {
            GameHooks.scroll(y);
        }
    }
}
