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
    /** Degrees the body starts turned onto its side about its long axis (a corpse that lay on its side), 0 = flat. */
    public final float roll;
    /** Seed of the procedural get-up (each zombie gets up in its own way). */
    public final int seed;

    public RisePacket(int entityId, int ticks, int variant) {
        this(entityId, ticks, variant, 0.0F);
    }

    public RisePacket(int entityId, int ticks, int variant, float roll) {
        this(entityId, ticks, variant, roll, 0);
    }

    public RisePacket(int entityId, int ticks, int variant, float roll, int seed) {
        this.seed = seed;
        this.entityId = entityId;
        this.ticks = ticks;
        this.variant = variant;
        this.roll = roll;
    }

    public static void encode(RisePacket p, FriendlyByteBuf buf) {
        buf.writeVarInt(p.entityId);
        buf.writeVarInt(p.ticks);
        buf.writeByte(p.variant);
        buf.writeByte(Math.max(-90, Math.min(90, Math.round(p.roll))));
        buf.writeInt(p.seed);
    }

    public static RisePacket decode(FriendlyByteBuf buf) {
        return new RisePacket(buf.readVarInt(), buf.readVarInt(), buf.readByte(), buf.readByte(), buf.readInt());
    }

    public static void handle(RisePacket p, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.example.zombieai.client.RiseClient.accept(p)));
        ctx.get().setPacketHandled(true);
    }
}
