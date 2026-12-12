package com.stagelite.client;

import com.stagelite.StageLite;
import com.stagelite.client.render.StageLightRenderer;
import com.stagelite.registry.ModBlockEntities;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = StageLite.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {
    private ClientSetup() {
    }

    /** Experimental: cambia el user-agent de MCEF antes de que arranque su navegador. */
    @SubscribeEvent
    public static void onClientSetup(net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent event) {
        if (!com.stagelite.config.ClientConfig.SPOOF_USER_AGENT.get()) {
            return;
        }
        try {
            Class<?> mcef = Class.forName("com.cinemamod.mcef.MCEF");
            Object settings = mcef.getMethod("getSettings").invoke(null);
            settings.getClass().getMethod("setUserAgent", String.class).invoke(settings, com.stagelite.config.ClientConfig.USER_AGENT.get());
            org.apache.logging.log4j.LogManager.getLogger("stagelite").info("StageLite: user-agent de MCEF cambiado");
        } catch (Throwable t) {
            org.apache.logging.log4j.LogManager.getLogger("stagelite").warn("StageLite: no se pudo cambiar el user-agent de MCEF: {}", t.toString());
        }
    }

    @SubscribeEvent
    public static void onItemColors(net.minecraftforge.client.event.RegisterColorHandlersEvent.Item event) {
        event.register((stack, tint) -> tint == 0 && stack.getItem() instanceof net.minecraft.world.item.DyeableLeatherItem d
                ? 0xFF000000 | d.getColor(stack) : -1,
                com.stagelite.registry.ModBlocks.WRISTBAND.get());
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.STAGE_LIGHT.get(), StageLightRenderer::new);
        event.registerEntityRenderer(com.stagelite.registry.ModEntities.SEAT.get(),
                net.minecraft.client.renderer.entity.NoopRenderer<com.stagelite.entity.SeatEntity>::new);
    }
}
