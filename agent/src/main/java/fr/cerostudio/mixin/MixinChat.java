package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public final class MixinChat {

    private MixinChat() {}

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiNewChat")
    public static class Legacy {

        @Inject(method = "func_146234_a", at = @At("HEAD"))
        private void cero$onMessage(@Coerce Object message, int id, CallbackInfo ci) {
            GameHooks.chat(message);
        }
    }

    /** 1.13 to 1.21.11. The signature arrived in 1.19. */
    @Mixin(targets = "net.minecraft.client.gui.components.ChatComponent")
    public static class Modern {

        @Group(name = "chat", min = 1)
        @Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;I)V", at = @At("HEAD"), require = 0)
        private void cero$onMessage(@Coerce Object message, int id, CallbackInfo ci) {
            GameHooks.chat(message);
        }

        @Group(name = "chat", min = 1)
        @Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;"
                + "Lnet/minecraft/client/GuiMessageTag;)V", at = @At("HEAD"), require = 0)
        private void cero$onSignedMessage(@Coerce Object message, @Coerce Object signature, @Coerce Object tag, CallbackInfo ci) {
            GameHooks.chat(message);
        }
    }

    /** 26.1 and later. */
    @Mixin(targets = "net.minecraft.client.gui.components.ChatComponent")
    public static class Sourced {

        @Inject(method = "addMessage", at = @At("HEAD"))
        private void cero$onMessage(@Coerce Object message, @Coerce Object signature, @Coerce Object source,
                                    @Coerce Object tag, CallbackInfo ci) {
            GameHooks.chat(message);
        }
    }
}
