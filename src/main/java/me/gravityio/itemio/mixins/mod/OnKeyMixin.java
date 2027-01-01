package me.gravityio.itemio.mixins.mod;

import me.gravityio.itemio.ModEvents;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public class OnKeyMixin {
    @Inject(method = "keyPress", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/FramerateLimitTracker;onInputReceived()V"), cancellable = true)
    private void itemio$onKeyEvent(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (!ModEvents.ON_KEY.invoker().onKey(action, event)) return;
        ci.cancel();
    }
}
