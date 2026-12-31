package dev.lillinlin.caperotator;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 只用来判断对方客户端是否装了本模组，不会真正发送。 */
public record ClientPresent() implements CustomPacketPayload {
    public static final Type<ClientPresent> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("caperotator", "client"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClientPresent> CODEC =
            StreamCodec.unit(new ClientPresent());

    @Override
    public Type<ClientPresent> type() {
        return TYPE;
    }
}
