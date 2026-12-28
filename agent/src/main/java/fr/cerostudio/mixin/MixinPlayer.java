package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import fr.cerostudio.core.player.SkinHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.awt.image.BufferedImage;

/** The players drawn with our model. 1.7.10 needs more: it knows neither the second layers nor the slim arms. */
public final class MixinPlayer {

    private MixinPlayer() {}

    private static final String POSE = "Lnet/minecraft/client/model/ModelBiped;func_78087_a(FFFFFFLnet/minecraft/entity/Entity;)V";

    @Mixin(targets = "net.minecraft.client.renderer.entity.RenderPlayer")
    public static class Renderer {

        @Inject(method = "<init>", at = @At("RETURN"))
        private void cero$created(CallbackInfo ci) {
            GameHooks.playerRenderer(this);
        }

        /** The arm in first person. */
        @Inject(method = "func_82441_a", cancellable = true, at = @At(value = "INVOKE", target = POSE, shift = At.Shift.AFTER))
        private void cero$arm(@Coerce Object player, CallbackInfo ci) {
            if (GameHooks.drawArm(player)) ci.cancel();
        }
    }

    @Mixin(targets = "net.minecraft.client.model.ModelBiped")
    public static class Model {

        @Inject(method = "func_78088_a", cancellable = true, at = @At(value = "INVOKE", target = POSE, shift = At.Shift.AFTER))
        private void cero$draw(@Coerce Object entity, float walk, float speed, float age, float yaw, float pitch, float scale, CallbackInfo ci) {
            if (GameHooks.drawPlayer(this, entity)) ci.cancel();
        }
    }

    @Mixin(targets = "net.minecraft.client.renderer.ImageBufferDownload")
    public static class SkinImage {

        @Inject(method = "func_78432_a", at = @At("RETURN"))
        private void cero$received(BufferedImage sent, CallbackInfoReturnable<BufferedImage> cir) {
            GameHooks.skinReceived(sent, cir.getReturnValue());
        }
    }

    @Mixin(targets = "net.minecraft.client.resources.SkinManager")
    public static class SkinDetails {

        @Inject(method = "func_152789_a", at = @At("HEAD"))
        private void cero$details(@Coerce Object texture, @Coerce Object type, @Coerce Object player, CallbackInfoReturnable<Object> cir) {
            GameHooks.skinDetails(texture, type, player);
        }
    }

    @Mixin(targets = "net.minecraft.client.entity.AbstractClientPlayer")
    public static class Player implements SkinHolder {

        @Unique
        private boolean cero$slim;

        @Override
        public void cero$setSlim(boolean slim) {
            cero$slim = slim;
        }

        @Override
        public boolean cero$isSlim() {
            return cero$slim;
        }
    }

    /** 1.8.9 and 1.12.2: one renderer for each width of arms. */
    @Mixin(targets = "net.minecraft.client.renderer.entity.RenderPlayer")
    public static class LegacyShape {

        @Inject(method = "<init>(Lnet/minecraft/client/renderer/entity/RenderManager;Z)V", at = @At("RETURN"))
        private void cero$created(@Coerce Object manager, boolean slim, CallbackInfo ci) {
            GameHooks.playerShape(this, slim);
        }
    }

    /** From 1.21.9. */
    @Mixin(targets = "net.minecraft.client.renderer.entity.player.AvatarRenderer")
    public static class AvatarShape {

        @Inject(method = "<init>", at = @At("RETURN"))
        private void cero$created(@Coerce Object context, boolean slim, CallbackInfo ci) {
            GameHooks.playerShape(this, slim);
        }
    }
}
