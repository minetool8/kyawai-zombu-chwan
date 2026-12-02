package com.example.zombieai.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Server -> client: this zombie lies on the ground and gets up now; the client plays the rise pose. */
public class RisePacket {
    public final int entityId;
    public final int ticks;
    public final int variant;

    public RisePacket(int entityId, int ticks, int variant) {
        this.entityId = entityId;
        this.ticks = ticks;
        this.variant = variant;
    }

    public static void encode(RisePacket p, FriendlyByteBuf buf) {
        buf.writeVarInt(p.entityId);
        buf.writeVarInt(p.ticks);
        buf.writeByte(p.variant);
    }

    public static RisePacket decode(FriendlyByteBuf buf) {
        return new RisePacket(buf.readVarInt(), buf.readVarInt(), buf.readByte());
    }

    public static void handle(RisePacket p, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.example.zombieai.client.RiseClient.accept(p)));
        ctx.get().setPacketHandled(true);
    }
}
