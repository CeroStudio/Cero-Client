package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStream;

/** The font of the screens of the game, and the color of what is written on our buttons and panels. */
public final class MixinScreens {

    private MixinScreens() {}

    // --- When a screen opens: it measures its texts at once ---

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.Minecraft")
    public static class LegacyOpen {

        @Inject(method = "func_147108_a", at = @At("HEAD"))
        private void cero$onScreen(@Coerce Object screen, CallbackInfo ci) {
            GameHooks.screenChanges(screen);
        }
    }

    /** 1.14.4 to 26.1. */
    @Mixin(targets = "net.minecraft.client.Minecraft")
    public static class Open {

        @Inject(method = "setScreen", at = @At("HEAD"))
        private void cero$onScreen(@Coerce Object screen, CallbackInfo ci) {
            GameHooks.screenChanges(screen);
        }
    }

    /** 26.2 and later. */
    @Mixin(targets = "net.minecraft.client.gui.Gui")
    public static class OpenInGui {

        @Inject(method = "setScreen", at = @At("HEAD"))
        private void cero$onScreen(@Coerce Object screen, CallbackInfo ci) {
            GameHooks.screenChanges(screen);
        }
    }

    // --- The world behind a screen ---

    @Mixin(targets = "net.minecraft.client.renderer.EntityRenderer")
    public static class LegacyWorld {

        @Inject(method = "func_78471_a", at = @At("HEAD"))
        private void cero$start(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Inject(method = "func_78471_a", at = @At("RETURN"))
        private void cero$end(CallbackInfo ci) {
            GameHooks.away(false);
        }
    }

    @Mixin(targets = "net.minecraft.client.renderer.GameRenderer")
    public static class World {

        @Inject(method = "renderLevel", at = @At("HEAD"))
        private void cero$start(CallbackInfo ci) {
            GameHooks.away(true);
        }

        @Inject(method = "renderLevel", at = @At("RETURN"))
        private void cero$end(CallbackInfo ci) {
            GameHooks.away(false);
        }
    }

    // --- Texts ---

    /** Up to 1.12.2. The parameters are whole numbers in 1.7.10. */
    @Mixin(targets = "net.minecraft.client.gui.FontRenderer")
    public static class LegacyText {

        private static final String TEXT = "func_175065_a";
        private static final String OLD_TEXT = "func_85187_a";

        @Group(name = "color", min = 1)
        @ModifyVariable(method = TEXT, at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
        private int cero$color(int argb) {
            return GameHooks.textColor(argb);
        }

        @Group(name = "color", min = 1)
        @ModifyVariable(method = OLD_TEXT, at = @At("HEAD"), argsOnly = true, ordinal = 2, require = 0)
        private int cero$oldColor(int argb) {
            return GameHooks.textColor(argb);
        }

        @ModifyVariable(method = {TEXT, OLD_TEXT}, at = @At("HEAD"), argsOnly = true, ordinal = 0)
        private boolean cero$shadow(boolean shadow) {
            return GameHooks.textShadow(shadow);
        }

        @Inject(method = {TEXT, OLD_TEXT}, at = @At("RETURN"))
        private void cero$end(CallbackInfoReturnable<Integer> cir) {
            GameHooks.textDrawn();
        }

        @Inject(method = "func_78256_a", at = @At("HEAD"), cancellable = true)
        private void cero$width(String text, CallbackInfoReturnable<Integer> cir) {
            int width = GameHooks.textWidth(this, text);
            if (width >= 0) cir.setReturnValue(width);
        }
    }

    /** 1.14.4 to 1.21.4: every text ends in one of these methods. */
    @Mixin(targets = "net.minecraft.client.gui.Font")
    public static class Text {

        @ModifyVariable(method = "drawInternal*", at = @At("HEAD"), argsOnly = true, ordinal = 0)
        private int cero$color(int argb) {
            return GameHooks.textColor(argb);
        }

        @ModifyVariable(method = "drawInternal*", at = @At("HEAD"), argsOnly = true, ordinal = 0)
        private boolean cero$shadow(boolean shadow) {
            return GameHooks.textShadow(shadow);
        }
    }

    /** 1.21.6 and later. */
    @Mixin(targets = "net.minecraft.client.gui.Font")
    public static class PreparedText {

        @ModifyVariable(method = "prepareText*", at = @At("HEAD"), argsOnly = true, ordinal = 0)
        private int cero$color(int argb) {
            return GameHooks.textColor(argb);
        }

        @ModifyVariable(method = "prepareText*", at = @At("HEAD"), argsOnly = true, ordinal = 0)
        private boolean cero$shadow(boolean shadow) {
            return GameHooks.textShadow(shadow);
        }
    }

    /** 1.21.6 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.gui.render.state.GuiRenderState")
    public static class SubmittedText {

        @Inject(method = "submitText", at = @At("HEAD"))
        private void cero$onText(@Coerce Object text, CallbackInfo ci) {
            GameHooks.textAdded(text);
        }
    }

    /** 26.1 and later. */
    @Mixin(targets = "net.minecraft.client.renderer.state.gui.GuiRenderState")
    public static class AddedText {

        @Inject(method = "addText", at = @At("HEAD"))
        private void cero$onText(@Coerce Object text, CallbackInfo ci) {
            GameHooks.textAdded(text);
        }
    }

    // --- Pictures ---

    /** Up to 1.12.2: only the files of the game go through here, not those of the other packs. */
    @Mixin(targets = "net.minecraft.client.resources.DefaultResourcePack")
    public static class LegacyPictures {

        @Inject(method = "func_110590_a", at = @At("RETURN"), cancellable = true)
        private void cero$onFile(@Coerce Object id, CallbackInfoReturnable<InputStream> cir) {
            cir.setReturnValue(GameHooks.gamePicture(id, cir.getReturnValue()));
        }
    }
}
