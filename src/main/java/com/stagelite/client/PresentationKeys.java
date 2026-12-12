package com.stagelite.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.stagelite.StageLite;
import com.stagelite.client.video.VideoScreens;
import com.stagelite.network.ModNetwork;
import com.stagelite.network.PresentationPacket;
import com.stagelite.video.PresentationControl;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Teclas del presentador: funcionan sin abrir el panel (el servidor comprueba el permiso). */
public final class PresentationKeys {
    static final String CAT = "key.categories.stagelite";
    static final KeyMapping NEXT = new KeyMapping("key.stagelite.next", InputConstants.KEY_PAGEDOWN, CAT);
    static final KeyMapping PREV = new KeyMapping("key.stagelite.prev", InputConstants.KEY_PAGEUP, CAT);
    static final KeyMapping PLAY = new KeyMapping("key.stagelite.play", InputConstants.KEY_HOME, CAT);

    private PresentationKeys() {
    }

    @Mod.EventBusSubscriber(modid = StageLite.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Register {
        @SubscribeEvent
        public static void onKeys(RegisterKeyMappingsEvent e) {
            e.register(NEXT);
            e.register(PREV);
            e.register(PLAY);
        }
    }

    @Mod.EventBusSubscriber(modid = StageLite.MODID, value = Dist.CLIENT)
    public static final class Tick {
        @SubscribeEvent
        public static void onTick(TickEvent.ClientTickEvent e) {
            if (e.phase != TickEvent.Phase.END) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null) {
                return;
            }
            while (NEXT.consumeClick()) {
                send(mc, PresentationControl.NEXT);
            }
            while (PREV.consumeClick()) {
                send(mc, PresentationControl.PREV);
            }
            while (PLAY.consumeClick()) {
                send(mc, PresentationControl.TOGGLE);
            }
        }

        private static void send(Minecraft mc, int action) {
            BlockPos t = VideoScreens.presentationTarget(mc.player);
            if (t != null) {
                ModNetwork.CHANNEL.sendToServer(new PresentationPacket(t, action, 0));
            }
        }
    }
}
