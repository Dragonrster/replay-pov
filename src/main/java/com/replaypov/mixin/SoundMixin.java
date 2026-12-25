package com.replaypov.mixin;

import com.replaypov.ReplayPovClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class SoundMixin {

    @Inject(method = "handleSoundEntityEvent", at = @At("HEAD"), cancellable = true)
    private void replaypov$filterPlayerBoundSounds(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (!ReplayPovClient.isInReplayMod(mc)) {
            return;
        }
        int targetEid = packet.getId();
        Entity cam = mc.getCameraEntity();
        Entity target = mc.level != null ? mc.level.getEntity(targetEid) : null;

        boolean isPlayerTarget = (target instanceof Player) || ReplayPovClient.isKnownRoutedPlayerEid(targetEid);
        if (isPlayerTarget) {
            if (cam == null || cam.getId() != targetEid) {
                ci.cancel();
            }
            return;
        }

        SoundSource src = packet.getSource();
        if (src == SoundSource.MUSIC || src == SoundSource.RECORDS) {
            ci.cancel();
            return;
        }
        if (cam != null && target != null && cam.distanceToSqr(target) > 32.0 * 32.0) {
            ci.cancel();
        }
    }

    @Inject(method = "handleSoundEvent", at = @At("HEAD"), cancellable = true)
    private void replaypov$filterDistantPositionalSounds(ClientboundSoundPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (!ReplayPovClient.isInReplayMod(mc)) {
            return;
        }
        Entity cam = mc.getCameraEntity();
        if (cam == null) {
            return;
        }
        double distSq = cam.distanceToSqr(packet.getX(), packet.getY(), packet.getZ());
        SoundSource src = packet.getSource();

        if (src == SoundSource.MUSIC || src == SoundSource.RECORDS) {
            if (distSq > 16.0 * 16.0) {
                ci.cancel();
            }
            return;
        }
        if (src == SoundSource.MASTER && distSq > 20.0 * 20.0) {
            ci.cancel();
            return;
        }
        if (packet.getVolume() > 1.5f && distSq > 32.0 * 32.0) {
            ci.cancel();
        }
    }

    @Inject(method = "handleStopSoundEvent", at = @At("HEAD"), cancellable = true)
    private void replaypov$ignoreGlobalStopSound(ClientboundStopSoundPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (!ReplayPovClient.isInReplayMod(mc)) {
            return;
        }
        if (!ReplayPovClient.isDispatchingRouted()) {
            ci.cancel();
        }
    }
}
