package com.replaypov.mixin;

import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Scoreboard.class)
public abstract class ScoreboardMixin {

    @Shadow
    public abstract PlayerTeam getPlayersTeam(String player);

    @Inject(
            method = "removePlayerFromTeam(Ljava/lang/String;Lnet/minecraft/world/scores/PlayerTeam;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void replaypov$ignoreMissingTeamMember(String player, PlayerTeam team, CallbackInfo ci) {
        if (this.getPlayersTeam(player) != team) {
            ci.cancel();
        }
    }
}
