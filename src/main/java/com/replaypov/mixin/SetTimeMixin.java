package com.replaypov.mixin;

import com.replaypov.ReplayPovClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.clock.WorldClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

@Mixin(ClientPacketListener.class)
public abstract class SetTimeMixin {

    @Inject(method = "handleSetTime", at = @At("HEAD"), cancellable = true)
    private void replaypov$filterConflictingClocks(ClientboundSetTimePacket packet, CallbackInfo ci) {
        if (!ReplayPovClient.isInReplayMod(Minecraft.getInstance())) {
            return;
        }
        long gameTime = packet.gameTime();
        Map<Holder<WorldClock>, ClockNetworkState> updates = packet.clockUpdates();
        if (updates == null || updates.isEmpty()) {
            return;
        }
        for (Map.Entry<Holder<WorldClock>, ClockNetworkState> entry : updates.entrySet()) {
            if (!ReplayPovClient.shouldAcceptClockUpdate(entry.getKey(), gameTime, entry.getValue().totalTicks())) {
                ci.cancel();
                return;
            }
        }
    }
}
