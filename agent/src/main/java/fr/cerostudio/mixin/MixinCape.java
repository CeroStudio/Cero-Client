package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** What the players wear: their skin and their cape. */
public final class MixinCape {

    private MixinCape() {}

    @Mixin(targets = "net.minecraft.client.entity.AbstractClientPlayer")
    public static class Legacy {

        @Inject(method = "func_110303_q", at = @At("RETURN"), cancellable = true)
        private void cero$cape(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.cape(this, cir.getReturnValue()));
        }

        @Inject(method = "func_110306_p", at = @At("RETURN"), cancellable = true)
        private void cero$skin(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.skinTexture(this, cir.getReturnValue()));
        }

        /** From 1.8. */
        @Inject(method = "func_175154_l", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$model(CallbackInfoReturnable<String> cir) {
            cir.setReturnValue(GameHooks.skinModel(this, cir.getReturnValue()));
        }

        /** 1.12.2. */
        @Inject(method = "func_184834_t", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$wings(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.wings(this, cir.getReturnValue()));
        }
    }

    /** 1.7.10 asks first. Later, this method only tells if the player is in the list. */
    @Mixin(targets = "net.minecraft.client.entity.AbstractClientPlayer")
    public static class OldQuestion {

        @Inject(method = "func_152122_n", at = @At("RETURN"), cancellable = true)
        private void cero$hasCape(CallbackInfoReturnable<Boolean> cir) {
            cir.setReturnValue(GameHooks.hasCape(this, cir.getReturnValue()));
        }
    }

    /** Two pictures up to 1.20.1, then a single object. */
    @Mixin(targets = "net.minecraft.client.player.AbstractClientPlayer")
    public static class Modern {

        @Group(name = "cape", min = 1)
        @Inject(method = "getCloakTextureLocation", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$cape(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.cape(this, cir.getReturnValue()));
        }

        @Inject(method = "getElytraTextureLocation", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$wings(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.wings(this, cir.getReturnValue()));
        }

        @Inject(method = "getSkinTextureLocation", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$texture(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.skinTexture(this, cir.getReturnValue()));
        }

        @Inject(method = "getModelName", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$model(CallbackInfoReturnable<String> cir) {
            cir.setReturnValue(GameHooks.skinModel(this, cir.getReturnValue()));
        }

        @Group(name = "cape", min = 1)
        @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$skin(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.skin(this, cir.getReturnValue()));
        }
    }
}
