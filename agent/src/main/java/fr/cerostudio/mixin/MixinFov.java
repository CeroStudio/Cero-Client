package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Field of view of the world. The one of the hand, computed apart, is left alone. */
public final class MixinFov {

    private MixinFov() {}

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.renderer.EntityRenderer")
    public static class Legacy {

        @Inject(method = "func_78481_a", at = @At("RETURN"), cancellable = true)
        private void cero$onFov(float partialTick, boolean useSetting, CallbackInfoReturnable<Float> cir) {
            if (useSetting) cir.setReturnValue((float) GameHooks.fov(cir.getReturnValue()));
        }
    }

    /** 1.14 to 1.21.11. The result became a float in 1.21.2. */
    @Mixin(targets = "net.minecraft.client.renderer.GameRenderer")
    public static class Modern {

        @Group(name = "fov", min = 1)
        @Inject(method = "getFov(Lnet/minecraft/client/Camera;FZ)D", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$onFovDouble(@Coerce Object camera, float partialTick, boolean useSetting, CallbackInfoReturnable<Double> cir) {
            if (useSetting) cir.setReturnValue(GameHooks.fov(cir.getReturnValue()));
        }

        @Group(name = "fov", min = 1)
        @Inject(method = "getFov(Lnet/minecraft/client/Camera;FZ)F", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$onFovFloat(@Coerce Object camera, float partialTick, boolean useSetting, CallbackInfoReturnable<Float> cir) {
            if (useSetting) cir.setReturnValue((float) GameHooks.fov(cir.getReturnValue()));
        }
    }

    /** 26.1 and later. */
    @Mixin(targets = "net.minecraft.client.Camera")
    public static class InCamera {

        @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
        private void cero$onFov(float partialTick, CallbackInfoReturnable<Float> cir) {
            cir.setReturnValue((float) GameHooks.fov(cir.getReturnValue()));
        }
    }
}
