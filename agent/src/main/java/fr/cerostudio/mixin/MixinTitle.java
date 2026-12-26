package fr.cerostudio.mixin;

import fr.cerostudio.core.game.GameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public final class MixinTitle {

    private MixinTitle() {}

    /** Up to 1.12.2. */
    @Mixin(targets = "net.minecraft.client.gui.GuiMainMenu")
    public static class Legacy {

        @Inject(method = "func_73863_a", at = @At("RETURN"))
        private void cero$onTitle(CallbackInfo ci) {
            GameHooks.title(null, this);
        }
    }

    /** 1.14.4 and 1.15.2. */
    @Mixin(targets = "net.minecraft.client.gui.screens.TitleScreen")
    public static class Direct {

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$onTitle(CallbackInfo ci) {
            GameHooks.title(null, this);
        }
    }

    /** 1.16 to 1.19.4. */
    @Mixin(targets = "net.minecraft.client.gui.screens.TitleScreen")
    public static class Pose {

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$onTitle(@Coerce Object pose, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.title(pose, this);
        }
    }

    /** 1.20 to 1.21.11. */
    @Mixin(targets = "net.minecraft.client.gui.screens.TitleScreen")
    public static class Graphics {

        @Inject(method = "render", at = @At("RETURN"))
        private void cero$onTitle(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.title(graphics, this);
        }
    }

    /** 26.1 and later. The position of the mouse was removed in 26.4. */
    @Mixin(targets = "net.minecraft.client.gui.screens.TitleScreen")
    public static class Extract {

        @Group(name = "title", min = 1)
        @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At("RETURN"), require = 0)
        private void cero$onTitle(@Coerce Object graphics, CallbackInfo ci) {
            GameHooks.title(graphics, this);
        }

        @Group(name = "title", min = 1)
        @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("RETURN"), require = 0)
        private void cero$onTitleMouse(@Coerce Object graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
            GameHooks.title(graphics, this);
        }
    }
}
