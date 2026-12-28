package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** What the players wear on their back. */
public final class MixinCape {

    private MixinCape() {}

    @Mixin(targets = "net.minecraft.client.entity.AbstractClientPlayer")
    public static class Legacy {

        @Inject(method = "func_110303_q", at = @At("RETURN"), cancellable = true)
        private void cero$cape(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.cape(this, cir.getReturnValue()));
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
            if (!cir.getReturnValue() && GameHooks.cape(this, null) != null) cir.setReturnValue(true);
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

        @Group(name = "cape", min = 1)
        @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$skin(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.skin(this, cir.getReturnValue()));
        }
    }
}
