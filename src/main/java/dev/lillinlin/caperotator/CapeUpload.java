package dev.lillinlin.caperotator;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 客户端 → 服务端：一份 Mojang 签名的外观。服务端会校验签名和账号。 */
public record CapeUpload(String value, String signature) implements CustomPacketPayload {
    public static final Type<CapeUpload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("caperotator", "upload"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CapeUpload> CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(8192), CapeUpload::value,
            ByteBufCodecs.stringUtf8(2048), CapeUpload::signature,
            CapeUpload::new);

    @Override
    public Type<CapeUpload> type() {
        return TYPE;
    }
}
