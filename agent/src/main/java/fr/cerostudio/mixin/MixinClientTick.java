package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public final class MixinClientTick {

    private MixinClientTick() {}

    @Mixin(targets = "net.minecraft.client.Minecraft")
    public static class Legacy {

        @Inject(method = "func_71407_l", at = @At("HEAD"))
        private void cero$onTickStart(CallbackInfo ci) {
            GameHooks.tickStart();
        }

        @Inject(method = "func_71407_l", at = @At("RETURN"))
        private void cero$onTickEnd(CallbackInfo ci) {
            GameHooks.tickEnd(this);
        }
    }

    @Mixin(targets = "net.minecraft.client.Minecraft")
    public static class Modern {

        @Inject(method = "tick", at = @At("HEAD"))
        private void cero$onTickStart(CallbackInfo ci) {
            GameHooks.tickStart();
        }

        @Inject(method = "tick", at = @At("RETURN"))
        private void cero$onTickEnd(CallbackInfo ci) {
            GameHooks.tickEnd(this);
        }
    }
}
