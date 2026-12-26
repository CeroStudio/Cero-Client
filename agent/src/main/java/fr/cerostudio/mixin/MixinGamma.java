package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;

/** Brightness option, where the game reads it to compute the light: the option itself never changes. */
public final class MixinGamma {

    private MixinGamma() {}

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.renderer.EntityRenderer")
    public static class Legacy {

        @Redirect(method = "func_78472_g", at = @At(value = "FIELD", target = "Lnet/minecraft/client/settings/GameSettings;field_74333_Y:F"))
        private float cero$onGamma(@Coerce Object options) {
            return (float) GameHooks.gammaOf(options);
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.renderer.LightTexture")
    public static class Direct {

        @Redirect(method = "updateLightTexture", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;gamma:D"))
        private double cero$onGamma(@Coerce Object options) {
            return GameHooks.gammaOf(options);
        }
    }

    /** 1.16 to 1.19.4. The option became an object in 1.19. */
    @Mixin(targets = "net.minecraft.client.renderer.LightTexture")
    public static class FieldOrOption {

        @Group(name = "gamma", min = 1)
        @Redirect(method = "updateLightTexture", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;gamma:D"), require = 0)
        private double cero$onGammaField(@Coerce Object options) {
            return GameHooks.gammaOf(options);
        }

        @Group(name = "gamma", min = 1)
        @Redirect(method = "updateLightTexture", slice = @Slice(from = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/Options;gamma()Lnet/minecraft/client/OptionInstance;")),
                at = @At(value = "INVOKE", target = "Ljava/lang/Double;floatValue()F", ordinal = 0), require = 0)
        private float cero$onGammaOption(Double gamma) {
            return (float) GameHooks.gamma(gamma);
        }
    }

    /** 1.20 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.renderer.LightTexture")
    public static class Option {

        @Redirect(method = "updateLightTexture", slice = @Slice(from = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/Options;gamma()Lnet/minecraft/client/OptionInstance;")),
                at = @At(value = "INVOKE", target = "Ljava/lang/Double;floatValue()F", ordinal = 0))
        private float cero$onGamma(Double gamma) {
            return (float) GameHooks.gamma(gamma);
        }
    }

    /** 26.1 and later. */
    @Mixin(targets = "net.minecraft.client.renderer.LightmapRenderStateExtractor")
    public static class Extracted {

        @Redirect(method = "extract", slice = @Slice(from = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/Options;gamma()Lnet/minecraft/client/OptionInstance;")),
                at = @At(value = "INVOKE", target = "Ljava/lang/Double;floatValue()F", ordinal = 0))
        private float cero$onGamma(Double gamma) {
            return (float) GameHooks.gamma(gamma);
        }
    }
}
