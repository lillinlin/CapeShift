package dev.lillinlin.caperotator;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 服务端 → 客户端：确认披风外观是否已通过验证并保存。 */
public record CapeUploadResult(boolean accepted, String message) implements CustomPacketPayload {
    public static final Type<CapeUploadResult> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("caperotator", "upload_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CapeUploadResult> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, CapeUploadResult::accepted,
            ByteBufCodecs.stringUtf8(256), CapeUploadResult::message,
            CapeUploadResult::new);

    @Override
    public Type<CapeUploadResult> type() {
        return TYPE;
    }
}