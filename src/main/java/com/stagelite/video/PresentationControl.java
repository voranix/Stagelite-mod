package com.stagelite.video;

import com.stagelite.blockentity.StageLightBlockEntity;
import com.stagelite.config.StageLiteConfig;
import com.stagelite.item.VideoRemoteItem;
import com.stagelite.light.FixtureType;
import com.stagelite.light.LightData;
import com.stagelite.light.LightRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.List;

/** Acciones de la presentacion (siguiente, anterior, ir a, play/pausa...). Solo en el servidor. */
public final class PresentationControl {
    public static final int NEXT = 0;
    public static final int PREV = 1;
    public static final int GOTO = 2;
    public static final int PLAY = 3;
    public static final int PAUSE = 4;
    public static final int TOGGLE = 5;
    public static final int RESTART = 6;
    public static final int RELOAD = 7;

    private PresentationControl() {
    }

    /** Pantalla que maneja el jugador: la del control remoto enlazado o, si no, la presentacion mas cercana. */
    @Nullable
    public static BlockPos findTarget(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        java.util.List<ItemStack> stacks = new java.util.ArrayList<>(p.getInventory().items);
        stacks.addAll(p.getInventory().offhand);
        stacks.add(0, p.getMainHandItem());
        for (ItemStack s : stacks) {
            if (s.getItem() instanceof VideoRemoteItem) {
                BlockPos l = VideoRemoteItem.linked(s, level);
                if (l != null && level.isLoaded(l)) {
                    return l;
                }
            }
        }
        BlockPos best = null;
        double bestD = 128.0 * 128.0;
        for (StageLightBlockEntity be : LightRegistry.all()) {
            if (be.getLevel() != level || !be.type().isVideo() || be.data.url.isBlank()) {
                continue;
            }
            if (be.type() == FixtureType.WALL && !WallScreens.isMaster(level, be.getBlockPos(), WallScreens.facing(be.getBlockState()))) {
                continue;
            }
            double d = be.getBlockPos().distSqr(p.blockPosition());
            if (d < bestD) {
                bestD = d;
                best = be.getBlockPos();
            }
        }
        return best;
    }

    public static void apply(ServerPlayer player, BlockPos pos, int action, int value) {
        ServerLevel level = player.serverLevel();
        BlockPos target = level.getBlockEntity(pos) instanceof StageLightBlockEntity b && b.type() == FixtureType.WALL
                ? WallScreens.master(level, pos) : pos;
        if (!(level.getBlockEntity(target) instanceof StageLightBlockEntity be) || !be.type().isVideo()) {
            return;
        }
        String url = be.data.url;
        if (!SlideManifest.isSlideshow(url) && !url.isBlank() && (action == NEXT || action == PREV)) {
            // Pagina web (por ejemplo Canva): se envia la flecha derecha / izquierda a la pagina de cada jugador
            LightData d = new LightData();
            d.copyFrom(be.data);
            d.navDir = action == NEXT ? 1 : -1;
            d.navSeq = d.navSeq + 1;
            be.applyAndSync(d);
            return;
        }
        if (!SlideManifest.isSlideshow(url)) {
            player.displayClientMessage(Component.translatable("message.stagelite.not_slideshow"), true);
            return;
        }
        if (action == RELOAD) {
            SlideManifest.reload(url);
            player.displayClientMessage(Component.translatable("message.stagelite.list_reloaded"), true);
            return;
        }
        SlideManifest.future(url).thenAccept(list -> level.getServer().execute(() -> run(player, level, target, action, value, list)));
    }

    private static void run(ServerPlayer player, ServerLevel level, BlockPos target, int action, int value, List<SlideManifest.Entry> list) {
        if (!(level.getBlockEntity(target) instanceof StageLightBlockEntity be)) {
            return;
        }
        int n = list.size();
        if (n == 0) {
            player.displayClientMessage(Component.translatable("message.stagelite.list_empty"), true);
            return;
        }
        LightData d = new LightData();
        d.copyFrom(be.data);
        int slide = Math.max(0, Math.min(d.slide, n - 1));
        SlideManifest.Entry e = list.get(slide);
        long now = level.getGameTime();
        boolean changed = false;
        Component msg = null;
        int act = action == TOGGLE ? (d.playing ? PAUSE : PLAY) : action;
        switch (act) {
            case NEXT:
                if (d.step < e.steps.size() - 1) {
                    d.step++;
                    changed = true;
                } else if (slide < n - 1) {
                    d.slide = slide + 1;
                    d.step = 0;
                    changed = true;
                } else {
                    msg = Component.translatable("message.stagelite.last_slide");
                }
                break;
            case PREV:
                if (d.step > 0) {
                    d.step--;
                    changed = true;
                } else if (slide > 0) {
                    d.slide = slide - 1;
                    d.step = list.get(slide - 1).steps.size() - 1;
                    changed = true;
                } else {
                    msg = Component.translatable("message.stagelite.first_slide");
                }
                break;
            case GOTO:
                d.slide = Math.max(0, Math.min(n - 1, value - 1));
                d.step = 0;
                changed = true;
                break;
            case PLAY:
                if (e.kind == SlideManifest.Kind.IMAGE) {
                    msg = Component.translatable("message.stagelite.no_video_here");
                } else if (!d.playing) {
                    d.playing = true;
                    int cd = StageLiteConfig.VIDEO_COUNTDOWN.get();
                    d.playAt = d.playAt == 0L ? now + cd * 20L : now;
                    msg = d.playAt > now ? Component.translatable("message.stagelite.video_countdown", cd) : Component.translatable("message.stagelite.video_play");
                    changed = true;
                }
                break;
            case PAUSE:
                if (d.playing) {
                    d.playing = false;
                    msg = Component.translatable("message.stagelite.video_pause");
                    changed = true;
                }
                break;
            case RESTART:
                d.vseq = d.vseq + 1;
                d.playing = false;
                d.playAt = 0L;
                msg = Component.translatable("message.stagelite.video_restart");
                changed = true;
                break;
            default:
                return;
        }
        if (changed && (act == NEXT || act == PREV || act == GOTO)) {
            d.playing = false;
            d.playAt = 0L;
            int s2 = Math.max(0, Math.min(d.slide, n - 1));
            msg = Component.translatable("message.stagelite.slide_now", s2 + 1, n,
                    list.get(s2).steps.size() > 1 ? " (" + (d.step + 1) + "/" + list.get(s2).steps.size() + ")" : "");
        }
        if (changed) {
            be.applyAndSync(d);
        }
        if (msg != null) {
            player.displayClientMessage(msg, true);
        }
    }
}
