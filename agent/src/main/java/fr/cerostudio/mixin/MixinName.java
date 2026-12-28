package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Names of the players in the list and above their heads. */
public final class MixinName {

    private MixinName() {}

    // --- Up to 1.12.2 ---

    /** 1.7.10: the list is drawn with the HUD. The name is all it knows. */
    @Mixin(targets = "net.minecraft.client.gui.GuiIngame")
    public static class OldList {

        @ModifyArg(method = "func_73830_a", index = 1, require = 0, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/scoreboard/ScorePlayerTeam;func_96667_a(Lnet/minecraft/scoreboard/Team;Ljava/lang/String;)Ljava/lang/String;"))
        private String cero$nameInList(String name) {
            return (String) GameHooks.nameInList(name, name);
        }
    }

    @Pseudo
    @Mixin(targets = "net.minecraft.client.gui.GuiPlayerTabOverlay")
    public static class LegacyList {

        @Inject(method = "func_175243_a", at = @At("RETURN"), cancellable = true)
        private void cero$nameInList(@Coerce Object info, CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.nameInList(info, cir.getReturnValue()));
        }
    }

    @Mixin(targets = "net.minecraft.client.renderer.entity.RenderPlayer")
    public static class LegacyDrawing {

        private static final String DRAW = "func_76986_a(Lnet/minecraft/client/entity/AbstractClientPlayer;DDDFF)V";

        @Inject(method = DRAW, at = @At("HEAD"))
        private void cero$start(CallbackInfo ci) {
            GameHooks.drawingPlayer(true);
        }

        @Inject(method = DRAW, at = @At("RETURN"))
        private void cero$end(CallbackInfo ci) {
            GameHooks.drawingPlayer(false);
        }
    }

    @Mixin(targets = "net.minecraft.entity.player.EntityPlayer")
    public static class LegacyPlayer {

        @Inject(method = "func_145748_c_", at = @At("RETURN"), cancellable = true)
        private void cero$displayName(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.displayName(this, cir.getReturnValue()));
        }
    }

    @Mixin(targets = "net.minecraft.client.gui.FontRenderer")
    public static class LegacyFont {

        /** 1.8 and later. */
        @Group(name = "letter", min = 1)
        @Inject(method = "func_181559_a", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$draw(char letter, boolean italic, CallbackInfoReturnable<Float> cir) {
            float width = GameHooks.letter(this, letter, true);
            if (width > 0) cir.setReturnValue(width);
        }

        /** 1.7.10. */
        @Group(name = "letter", min = 1)
        @Inject(method = "func_78278_a", at = @At("HEAD"), cancellable = true, require = 0)
        private void cero$drawOld(int index, char letter, boolean italic, CallbackInfoReturnable<Float> cir) {
            float width = GameHooks.letter(this, letter, true);
            if (width > 0) cir.setReturnValue(width);
        }

        @Inject(method = "func_78263_a", at = @At("HEAD"), cancellable = true)
        private void cero$width(char letter, CallbackInfoReturnable<Integer> cir) {
            float width = GameHooks.letter(this, letter, false);
            if (width > 0) cir.setReturnValue((int) width);
        }
    }

    // --- From 1.14 ---

    @Mixin(targets = "net.minecraft.client.gui.components.PlayerTabOverlay")
    public static class ModernList {

        @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true)
        private void cero$nameInList(@Coerce Object info, CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.nameInList(info, cir.getReturnValue()));
        }
    }

    /** 1.14 to 1.21.1. */
    @Mixin(targets = "net.minecraft.client.renderer.entity.player.PlayerRenderer")
    public static class ModernDrawing {

        private static final String DIRECT = "render(Lnet/minecraft/client/player/AbstractClientPlayer;DDDFF)V";
        private static final String BUFFERED = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FF"
                + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V";

        @Inject(method = {DIRECT, BUFFERED}, at = @At("HEAD"), require = 0)
        private void cero$start(CallbackInfo ci) {
            GameHooks.drawingPlayer(true);
        }

        @Inject(method = {DIRECT, BUFFERED}, at = @At("RETURN"), require = 0)
        private void cero$end(CallbackInfo ci) {
            GameHooks.drawingPlayer(false);
        }
    }

    @Mixin(targets = "net.minecraft.world.entity.player.Player")
    public static class ModernPlayer {

        @Inject(method = "getDisplayName", at = @At("RETURN"), cancellable = true)
        private void cero$displayName(CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.displayName(this, cir.getReturnValue()));
        }
    }

    /** 1.21.2 and later. */
    @Mixin(targets = "net.minecraft.client.renderer.entity.EntityRenderer")
    public static class NameTag {

        @Inject(method = "getNameTag", at = @At("RETURN"), cancellable = true, require = 0)
        private void cero$nameTag(@Coerce Object entity, CallbackInfoReturnable<Object> cir) {
            cir.setReturnValue(GameHooks.nameAboveHead(entity, cir.getReturnValue()));
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.server.packs.resources.SimpleReloadableResourceManager")
    public static class GivenPacks {

        @ModifyVariable(method = "createFullReload", at = @At("HEAD"), argsOnly = true)
        private List<?> cero$packs(List<?> packs) {
            return GameHooks.packs(packs);
        }

        /** 1.14.4 gives its packs one by one when it starts. */
        @Inject(method = "createQueuedReload", at = @At("HEAD"), require = 0)
        private void cero$firstPacks(CallbackInfoReturnable<Object> cir) {
            GameHooks.firstPacks(this);
        }
    }

    /** 1.16 and later. */
    @Mixin(targets = "net.minecraft.server.packs.repository.PackRepository")
    public static class OpenedPacks {

        @Inject(method = "openAllSelected", at = @At("RETURN"), cancellable = true)
        private void cero$packs(CallbackInfoReturnable<List<?>> cir) {
            cir.setReturnValue(GameHooks.packs(cir.getReturnValue()));
        }
    }
}
