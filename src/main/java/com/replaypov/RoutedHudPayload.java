package com.replaypov;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.UUID;

public record RoutedHudPayload(
        Type<RoutedHudPayload> payloadType,
        UUID sourceUuid,
        int sourceEntityId,
        byte flags,
        String stateKey,
        byte[] innerPacketBytes
) implements CustomPacketPayload {

    public static final int FLAG_STATEFUL = 0x01;
    public static final int FLAG_BOSS_EVENT = 0x02;
    public static final int FLAG_SCREEN = 0x04;

    public static final Type<RoutedHudPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("replaypov", "routed"));

    public static final Type<RoutedHudPayload> LEGACY_TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("mcprhud", "routed"));

    public static StreamCodec<RegistryFriendlyByteBuf, RoutedHudPayload> codecFor(Type<RoutedHudPayload> type) {
        return StreamCodec.of(RoutedHudPayload::encode, buf -> decode(type, buf));
    }

    private static void encode(RegistryFriendlyByteBuf buf, RoutedHudPayload payload) {
        buf.writeLong(payload.sourceUuid.getMostSignificantBits());
        buf.writeLong(payload.sourceUuid.getLeastSignificantBits());
        buf.writeInt(payload.sourceEntityId);
        buf.writeByte(payload.flags);
        buf.writeUtf(payload.stateKey);
        buf.writeBytes(payload.innerPacketBytes);
    }

    private static RoutedHudPayload decode(Type<RoutedHudPayload> type, RegistryFriendlyByteBuf buf) {
        long msb = buf.readLong();
        long lsb = buf.readLong();
        UUID uuid = new UUID(msb, lsb);
        int eid = buf.readInt();
        byte flags = buf.readByte();
        String stateKey = buf.readUtf();
        byte[] inner = new byte[buf.readableBytes()];
        buf.readBytes(inner);
        return new RoutedHudPayload(type, uuid, eid, flags, stateKey, inner);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return payloadType;
    }

    public boolean isStateful() {
        return (flags & FLAG_STATEFUL) != 0;
    }

    public boolean isBossEvent() {
        return (flags & FLAG_BOSS_EVENT) != 0;
    }

    public boolean isScreen() {
        return (flags & FLAG_SCREEN) != 0;
    }
}
