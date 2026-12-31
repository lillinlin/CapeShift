package dev.lillinlin.caperotator;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 客户端 → 服务端：同步 Mojang 账号披风列表中的官方显示名称。 */
public record CapeNameSync(String cape, String name) implements CustomPacketPayload {
    public static final Type<CapeNameSync> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("caperotator", "cape_name"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CapeNameSync> CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(256), CapeNameSync::cape,
            ByteBufCodecs.stringUtf8(128), CapeNameSync::name,
            CapeNameSync::new);

    @Override
    public Type<CapeNameSync> type() {
        return TYPE;
    }
}