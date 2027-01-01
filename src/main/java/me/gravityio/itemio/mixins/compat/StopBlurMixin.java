package me.gravityio.itemio.mixins.compat;

import me.gravityio.itemio.ItemIO;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public class StopBlurMixin {

    @Inject(method = "extractBlurredBackground", at = @At("HEAD"), cancellable = true)
    private void itemio$applyBlurToHandledScreen(CallbackInfo ci) {
        var screen = (Screen) (Object) this;
        if (ItemIO.INSTANCE == null || !ItemIO.INSTANCE.waiting || !(screen instanceof AbstractContainerScreen<?>)) return;
        ci.cancel();
    }

}
