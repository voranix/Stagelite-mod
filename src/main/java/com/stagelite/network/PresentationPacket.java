package com.stagelite.network;

import com.stagelite.config.StageLiteConfig;
import com.stagelite.item.VideoRemoteItem;
import com.stagelite.video.PresentationControl;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Cliente -> servidor: acciones del presentador (siguiente, anterior, ir a, play/pausa...). */
public class PresentationPacket {
    private final BlockPos pos;
    private final int action;
    private final int value;

    public PresentationPacket(BlockPos pos, int action, int value) {
        this.pos = pos;
        this.action = action;
        this.value = value;
    }

    public static void encode(PresentationPacket m, FriendlyByteBuf buf) {
        buf.writeBlockPos(m.pos);
        buf.writeVarInt(m.action);
        buf.writeVarInt(m.value);
    }

    public static PresentationPacket decode(FriendlyByteBuf buf) {
        return new PresentationPacket(buf.readBlockPos(), buf.readVarInt(), buf.readVarInt());
    }

    public static void handle(PresentationPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer sender = ctx.get().getSender();
            if (sender == null) {
                return;
            }
            if (!StageLiteConfig.canPresent(sender)) {
                sender.displayClientMessage(Component.translatable("message.stagelite.not_presenter"), true);
                return;
            }
            ServerLevel level = sender.serverLevel();
            if (!level.isLoaded(msg.pos)) {
                return;
            }
            double max = 24.0;
            List<ItemStack> stacks = new ArrayList<>(sender.getInventory().items);
            stacks.addAll(sender.getInventory().offhand);
            for (ItemStack s : stacks) {
                if (s.getItem() instanceof VideoRemoteItem && msg.pos.equals(VideoRemoteItem.linked(s, level))) {
                    max = VideoRemoteItem.CONTROL_RANGE;
                }
            }
            if (sender.distanceToSqr(Vec3.atCenterOf(msg.pos)) > max * max) {
                return;
            }
            PresentationControl.apply(sender, msg.pos, msg.action, msg.value);
        });
        ctx.get().setPacketHandled(true);
    }
}
