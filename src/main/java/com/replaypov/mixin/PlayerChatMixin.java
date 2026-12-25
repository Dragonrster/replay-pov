package com.replaypov.mixin;

import com.replaypov.ReplayPovClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class PlayerChatMixin {

    @Inject(method = "handlePlayerChat", at = @At("HEAD"), cancellable = true)
    private void replaypov$dedupAndDisplayPlayerChat(ClientboundPlayerChatPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (!ReplayPovClient.isInReplayMod(mc)) {
            return;
        }
        ci.cancel();

        String rawContent = packet.body().content();
        long tsMs = packet.body().timeStamp().toEpochMilli();
        Component displayContent = packet.unsignedContent().orElseGet(() -> Component.literal(rawContent));

        mc.execute(() -> {
            if (ReplayPovClient.shouldShowPlayerChat(packet.sender(), packet.index(), tsMs, rawContent)) {
                mc.gui.chatListener().handleDisguisedChatMessage(displayContent, packet.chatType());
            }
        });
    }
}
