package dev.lillinlin.caperotator;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.lillinlin.caperotator.mixin.ChunkMapAccessor;
import dev.lillinlin.caperotator.mixin.PlayerAccessor;
import dev.lillinlin.caperotator.mixin.TrackedEntityInvoker;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.effect.MobEffectInstance;

/** 所有依赖 Minecraft 内部接口的代码集中在这里，版本升级时只改这一处。 */
final class Appearance {
    static CapeStore.Look current(ServerPlayer player) {
        for (Property p : player.getGameProfile().properties().get("textures")) {
            return CapeStore.decode(p.value(), p.signature());
        }
        return null;
    }

    static void apply(ServerPlayer player, CapeStore.Look look, boolean vanillaSelfRefresh) {
        GameProfile old = player.getGameProfile();
        Multimap<String, Property> properties = LinkedHashMultimap.create(old.properties());
        properties.removeAll("textures");
        properties.put("textures", new Property("textures", look.value(), look.signature()));
        ((PlayerAccessor) player).caperotator$setGameProfile(
                new GameProfile(old.id(), old.name(), new PropertyMap(properties)));
        refresh(player, vanillaSelfRefresh);
    }

    private static void refresh(ServerPlayer player, boolean vanillaSelfRefresh) {
        ServerLevel level = player.level();
        PlayerList list = level.getServer().getPlayerList();
        boolean clientMod = ServerPlayNetworking.canSend(player, ClientPresent.TYPE);
        boolean respawn = !clientMod && vanillaSelfRefresh;

        // 没装客户端模组又不重生时，不动本人的玩家信息，避免其客户端状态不同步
        var remove = new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID()));
        var add = ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player));
        for (ServerPlayer viewer : list.getPlayers()) {
            if (viewer != player || clientMod || respawn) {
                viewer.connection.send(remove);
                viewer.connection.send(add);
            }
        }

        // 只让其他人重新生成该实体，本人的区块不受影响
        Object tracked = ((ChunkMapAccessor) level.getChunkSource().chunkMap)
                .caperotator$entityMap().get(player.getId());
        if (tracked != null) {
            TrackedEntityInvoker entity = (TrackedEntityInvoker) tracked;
            for (ServerPlayer viewer : level.players()) {
                if (viewer != player) {
                    entity.caperotator$removePlayer(viewer);
                    entity.caperotator$updatePlayer(viewer);
                }
            }
        }

        if (respawn) respawnSelf(player, level, list);
    }

    /** 原版客户端只有重生才能看到自己的新披风，代价是一次加载画面。 */
    private static void respawnSelf(ServerPlayer player, ServerLevel level, PlayerList list) {
        // 让玩家自己的客户端重建实体
        player.connection.send(new ClientboundRespawnPacket(
                player.createCommonSpawnInfo(level), ClientboundRespawnPacket.KEEP_ALL_DATA));
        level.getChunkSource().removeEntity(player);
        level.getChunkSource().addEntity(player);

        player.connection.teleport(player.getX(), player.getY(), player.getZ(),
                player.getYRot(), player.getXRot());
        player.connection.send(new ClientboundSetHeldSlotPacket(player.getInventory().getSelectedSlot()));
        list.sendPlayerPermissionLevel(player);
        list.sendLevelInfo(player, level);
        list.sendAllPlayerInfo(player);
        player.onUpdateAbilities();
        player.connection.send(new ClientboundSetExperiencePacket(
                player.experienceProgress, player.totalExperience, player.experienceLevel));
        for (MobEffectInstance effect : player.getActiveEffects()) {
            player.connection.send(new ClientboundUpdateMobEffectPacket(player.getId(), effect, false));
        }
    }
}
