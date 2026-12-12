package com.stagelite.client;

import com.stagelite.client.screen.ConsoleScreen;
import com.stagelite.client.screen.StageLightScreen;
import com.stagelite.network.ConsoleSnapshot;
import com.stagelite.light.FixtureType;
import com.stagelite.light.LightData;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/** Punto de entrada del lado cliente (solo se llama dentro de DistExecutor). */
public final class ClientHooks {
    private ClientHooks() {
    }

    public static void openLightScreen(BlockPos pos, int typeId, CompoundTag tag) {
        Minecraft.getInstance().setScreen(
                new StageLightScreen(pos, FixtureType.byId(typeId), LightData.fromTag(tag)));
    }

    public static void browserInput(com.stagelite.network.BrowserInputPacket m) {
        if (m.kind == com.stagelite.network.BrowserInputPacket.OPEN) {
            Minecraft.getInstance().setScreen(new com.stagelite.client.screen.BrowserScreen(m.pos));
        } else {
            com.stagelite.client.video.VideoScreens.applyInput(m.pos, m.kind, m.a, m.b, m.c);
        }
    }

    /** Abre la consola, o si ya esta abierta en ese bloque solo actualiza los datos. */
    public static void openConsole(BlockPos pos, ConsoleSnapshot snap) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ConsoleScreen open && open.pos().equals(pos)) {
            open.update(snap);
        } else {
            mc.setScreen(new ConsoleScreen(pos, snap));
        }
    }
}
