package me.gravityio.itemio.mixins.mod;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.prediction.PredictiveAction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MultiPlayerGameMode.class)
public interface GameModeAccessor {
    @Invoker("ensureHasSentCarriedItem")
    void itemio$syncSelectedSlot();

    @Invoker("startPrediction")
    void itemio$sendInteraction(ClientLevel level, PredictiveAction action);
}
