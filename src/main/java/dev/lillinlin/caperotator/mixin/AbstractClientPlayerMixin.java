package dev.lillinlin.caperotator.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 原版客户端会一直缓存旧的 PlayerInfo；这里在它被替换后改用新的，无需重生。 */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerMixin {
    @Shadow
    private PlayerInfo playerInfo;

    @Inject(method = "getPlayerInfo", at = @At("HEAD"))
    private void caperotator$refreshPlayerInfo(CallbackInfoReturnable<PlayerInfo> cir) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (playerInfo == null || connection == null) return;
        PlayerInfo latest = connection.getPlayerInfo(((AbstractClientPlayer) (Object) this).getUUID());
        if (latest != null && latest != playerInfo) playerInfo = latest;
    }
}
