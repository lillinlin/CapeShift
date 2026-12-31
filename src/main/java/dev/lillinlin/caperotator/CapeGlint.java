package dev.lillinlin.caperotator;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 服务端 → 客户端：让某个实体的披风显示附魔光效。能接收它也代表对方装了本模组。 */
public record CapeGlint(int entityId, int ticks) implements CustomPacketPayload {
    public static final Type<CapeGlint> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("caperotator", "glint"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CapeGlint> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, CapeGlint::entityId,
            ByteBufCodecs.VAR_INT, CapeGlint::ticks,
            CapeGlint::new);

    @Override
    public Type<CapeGlint> type() {
        return TYPE;
    }
}
