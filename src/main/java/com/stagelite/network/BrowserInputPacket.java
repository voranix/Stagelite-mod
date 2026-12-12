package com.stagelite.network;

import com.stagelite.blockentity.StageLightBlockEntity;
import com.stagelite.client.ClientHooks;
import com.stagelite.config.StageLiteConfig;
import com.stagelite.light.LightData;
import com.stagelite.video.SlideManifest;
import com.stagelite.video.WallScreens;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import java.util.function.Supplier;

/**
 * Navegador interactivo de una pantalla. Cliente -> servidor: lo que hace el presentador (mouse, scroll, teclas, direccion);
 * el servidor lo reenvia a los demas jugadores, cuyas paginas repiten lo mismo. Servidor -> cliente: OPEN abre la vista del navegador.
 * Las coordenadas viajan normalizadas (0..10000) para que cada cliente las escale a su propio tamano.
 */
public class BrowserInputPacket {
    public static final int MOVE = 1, DOWN = 2, UP = 3, WHEEL = 4, KEY_DOWN = 5, KEY_UP = 6, CHAR = 7, NAV = 8, OPEN = 9;

    public final BlockPos pos;
    public final int kind;
    public final int a;
    public final int b;
    public final int c;
    public final String s;

    public BrowserInputPacket(BlockPos pos, int kind, int a, int b, int c, String s) {
        this.pos = pos;
        this.kind = kind;
        this.a = a;
        this.b = b;
        this.c = c;
        this.s = s == null ? "" : s;
    }

    public static void encode(BrowserInputPacket m, FriendlyByteBuf buf) {
        buf.writeBlockPos(m.pos);
        buf.writeVarInt(m.kind);
        buf.writeInt(m.a);
        buf.writeInt(m.b);
        buf.writeInt(m.c);
        buf.writeUtf(m.s, 1100);
    }

    public static BrowserInputPacket decode(FriendlyByteBuf buf) {
        return new BrowserInputPacket(buf.readBlockPos(), buf.readVarInt(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readUtf(1100));
    }

    public static void handle(BrowserInputPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context c = ctx.get();
        if (c.getDirection().getReceptionSide().isServer()) {
            c.enqueueWork(() -> {
                ServerPlayer sender = c.getSender();
                if (sender != null) {
                    onServer(sender, msg);
                }
            });
        } else {
            c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientHooks.browserInput(msg)));
        }
        c.setPacketHandled(true);
    }

    private static void onServer(ServerPlayer sender, BrowserInputPacket msg) {
        if (msg.kind == OPEN || !StageLiteConfig.canPresent(sender)) {
            return;
        }
        ServerLevel level = sender.serverLevel();
        if (!level.isLoaded(msg.pos) || sender.distanceToSqr(Vec3.atCenterOf(msg.pos)) > 40.0 * 40.0) {
            return;
        }
        if (!(level.getBlockEntity(msg.pos) instanceof StageLightBlockEntity be) || !be.type().isVideo()) {
            return;
        }
        if (msg.kind == NAV) {
            String u = msg.s.trim();
            if (!u.isEmpty() && !u.regionMatches(true, 0, "http", 0, 4)) {
                u = "https://" + u;
            }
            u = LightData.cleanSingle(u);
            if (u.isEmpty() || SlideManifest.isSlideshow(u)) {
                return;
            }
            LightData d = new LightData();
            d.copyFrom(be.data);
            d.url = u;
            d.slide = 0;
            d.step = 0;
            d.playing = false;
            d.playAt = 0L;
            be.applyAndSync(d);
            return;
        }
        for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) {
            if (p != sender && p.level() == level && p.distanceToSqr(Vec3.atCenterOf(msg.pos)) < 192.0 * 192.0) {
                ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), msg);
            }
        }
    }
}
