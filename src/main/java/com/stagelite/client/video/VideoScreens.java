package com.stagelite.client.video;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.stagelite.StageLite;
import com.stagelite.block.StageLightBlock;
import com.stagelite.blockentity.StageLightBlockEntity;
import com.stagelite.config.ClientConfig;
import com.stagelite.light.LightData;
import com.stagelite.video.DisplayPlane;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Pantallas de video. Todo es del cliente: el servidor solo guarda los datos.
 * Solo se reproducen las pantallas cercanas (maximo configurable) para no gastar rendimiento.
 */
@Mod.EventBusSubscriber(modid = StageLite.MODID, value = Dist.CLIENT)
public final class VideoScreens {
    private static final Set<StageLightBlockEntity> TRACKED = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<StageLightBlockEntity> SPEAKERS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<StageLightBlockEntity, Session> ACTIVE = new HashMap<>();
    private static final Map<StageLightBlockEntity, DisplayPlane> PLANES = new HashMap<>();

    private static final class Session {
        Object browser;
        String url = "";
        int restart;
        int tex = -1;
        String lastState = "";
        int age;
        int sinceSend;
        DisplayPlane plane;
        int w;
        int h;
    }

    private VideoScreens() {
    }

    public static void track(StageLightBlockEntity be) {
        if (be.type().isSpeaker()) {
            SPEAKERS.add(be);
        } else {
            TRACKED.add(be);
        }
    }

    public static void untrack(StageLightBlockEntity be) {
        SPEAKERS.remove(be);
        TRACKED.remove(be);
        Session s = ACTIVE.remove(be);
        if (s != null && s.browser != null) {
            McefBridge.close(s.browser);
        }
    }

    // ------------------------------------------------------------------ logica (cada 5 ticks)

    private static boolean hadActive;

    /** En cualquier menu (incluido ESC) el cursor debe verse normal; si algo lo oculto, se corrige. */
    private static void restoreCursor(Minecraft mc) {
        if (mc.screen == null) {
            return;
        }
        try {
            long w = mc.getWindow().getWindow();
            if (org.lwjgl.glfw.GLFW.glfwGetInputMode(w, org.lwjgl.glfw.GLFW.GLFW_CURSOR) != org.lwjgl.glfw.GLFW.GLFW_CURSOR_NORMAL) {
                org.lwjgl.glfw.GLFW.glfwSetInputMode(w, org.lwjgl.glfw.GLFW.GLFW_CURSOR, org.lwjgl.glfw.GLFW.GLFW_CURSOR_NORMAL);
            }
            org.lwjgl.glfw.GLFW.glfwSetCursor(w, 0L);
        } catch (Throwable ignored) {
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            closeAll();
            return;
        }
        // Chromium puede dejar el cursor oculto o cambiado (YouTube lo esconde al reproducir): lo devolvemos al normal en los menus
        if (!ACTIVE.isEmpty() || hadActive) {
            restoreCursor(mc);
            hadActive = !ACTIVE.isEmpty();
        }
        if (mc.level.getGameTime() % 5 != 0) {
            return;
        }
        if (!ClientConfig.VIDEOS_ENABLED.get()) {
            closeAll();
            return;
        }
        if ((TRACKED.isEmpty() && ACTIVE.isEmpty()) || !McefBridge.available()) {
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        PLANES.clear();

        // candidatas: encendidas, con link y dentro de alcance (+margen para no abrir/cerrar en el limite)
        List<StageLightBlockEntity> wanted = new ArrayList<>();
        for (StageLightBlockEntity be : new ArrayList<>(TRACKED)) {
            if (be.isRemoved() || be.getLevel() != mc.level) {
                continue;
            }
            LightData d = be.data;
            if (!d.on || d.url.isEmpty()) {
                continue;
            }
            DisplayPlane plane = DisplayPlane.of(mc.level, be);
            if (plane == null) {
                continue; // proyector sin superficie
            }
            PLANES.put(be, plane);
            double margin = ACTIVE.containsKey(be) ? 32 : 16;
            boolean near = plane.center.distanceTo(eye) <= d.length + margin;
            for (StageLightBlockEntity sp : speakersOf(be)) {
                if (com.stagelite.light.SpeakerGeometry.center(sp).distanceTo(eye) <= sp.data.extra * 8.0 + margin) {
                    near = true;
                }
            }
            if (near) {
                wanted.add(be);
            }
        }
        wanted.sort((a, b) -> Double.compare(PLANES.get(a).center.distanceToSqr(eye), PLANES.get(b).center.distanceToSqr(eye)));
        int max = ClientConfig.VIDEO_MAX_SCREENS.get();
        if (wanted.size() > max) {
            wanted = new ArrayList<>(wanted.subList(0, max));
        }

        // cerrar las que ya no corresponden
        for (StageLightBlockEntity be : new ArrayList<>(ACTIVE.keySet())) {
            if (!wanted.contains(be)) {
                Session s = ACTIVE.remove(be);
                if (s.browser != null) {
                    McefBridge.close(s.browser);
                }
            }
        }

        for (StageLightBlockEntity be : wanted) {
            LightData d = be.data;
            String cur = LightData.currentSlide(d.url, d.slide);
            String url = normalize(cur);
            if (url == null) {
                continue; // link corto de TikTok: se esta resolviendo
            }
            Session s = ACTIVE.get(be);
            if (s == null) {
                int[] size = browserSize(be);
                int w = size[0];
                Object browser = McefBridge.create(url, size[0], size[1]);
                if (browser == null) {
                    continue;
                }
                s = new Session();
                s.w = size[0];
                s.h = size[1];
                s.browser = browser;
                s.url = cur;
                s.restart = d.track;
                ACTIVE.put(be, s);
            } else if (!s.url.equals(cur) || s.restart != d.track) {
                s.url = cur;
                s.restart = d.track;
                s.age = 0;
                s.lastState = "";
                McefBridge.load(s.browser, url);
            }
            int[] want = browserSize(be);
            if (want[0] != s.w || want[1] != s.h) {
                s.w = want[0];
                s.h = want[1];
                McefBridge.resize(s.browser, s.w, s.h);
            }
            s.age += 5;
            s.sinceSend += 5;
            s.tex = McefBridge.textureId(s.browser);

            // gesto de usuario simulado para permitir sonido (cuando la pagina ya cargo)
            if (s.age == 60 || s.age == 150) {
                McefBridge.click(s.browser, 8, 8);
            }

            // volumen segun distancia, velocidad, bucle
            s.plane = PLANES.get(be);
            double dist = s.plane == null ? 0 : s.plane.center.distanceTo(eye);
            // La pantalla suena desde si misma y desde cada parlante conectado: mas parlantes cerca = mas fuerte
            double sum = falloff(dist, d.length);
            for (StageLightBlockEntity sp : speakersOf(be)) {
                sum += sp.type().audioGain() * sp.data.intensity / 100.0 * falloff(com.stagelite.light.SpeakerGeometry.center(sp).distanceTo(eye), sp.data.extra * 8.0);
            }
            double volume = Math.min(1.0, d.intensity / 100.0 * sum);
            String state = String.format(Locale.ROOT, "%.2f|%.2f|%b|%b", volume, rate(d.speed), d.billboard, d.skipAds);
            if (!state.equals(s.lastState) || s.sinceSend >= 40) {
                s.lastState = state;
                s.sinceSend = 0;
                McefBridge.js(s.browser, script(volume, rate(d.speed), d.billboard, d.skipAds));
            }
        }
    }

    /** Tamaño del navegador: 16:9 normal; los modulos de pantalla siguen la forma del rectangulo (el lado largo usa el ancho configurado). */
    private static int[] browserSize(StageLightBlockEntity be) {
        int base = ClientConfig.VIDEO_WIDTH.get();
        DisplayPlane p = PLANES.get(be);
        if (be.type() == com.stagelite.light.FixtureType.WALL && p != null && p.hw > 0 && p.hh > 0) {
            double ratio = p.hw / p.hh;
            if (ratio >= 1.0) {
                return new int[]{base, Math.max(120, (int) Math.round(base / ratio))};
            }
            return new int[]{Math.max(120, (int) Math.round(base * ratio)), base};
        }
        return new int[]{base, base * 9 / 16};
    }

    private static double falloff(double dist, double range) {
        double f = Math.max(0.0, 1.0 - dist / Math.max(1.0, range));
        return f * f;
    }

    /** Parlantes encendidos conectados a esta pantalla. */
    private static List<StageLightBlockEntity> speakersOf(StageLightBlockEntity screen) {
        List<StageLightBlockEntity> out = new ArrayList<>();
        long key = screen.getBlockPos().asLong();
        for (StageLightBlockEntity sp : SPEAKERS) {
            if (!sp.isRemoved() && sp.data.linked && sp.data.link == key && sp.data.on && sp.getLevel() == screen.getLevel()) {
                out.add(sp);
            }
        }
        return out;
    }

    private static void closeAll() {
        for (Session s : ACTIVE.values()) {
            if (s.browser != null) {
                McefBridge.close(s.browser);
            }
        }
        ACTIVE.clear();
    }

    private static double dist2(StageLightBlockEntity be, Vec3 p) {
        return be.getBlockPos().distToCenterSqr(p.x, p.y, p.z);
    }

    /** speed 1..10 -> velocidad de reproduccion (4 = normal). */
    static double rate(int speed) {
        double[] table = {0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 3.0, 4.0};
        return table[Math.max(0, Math.min(9, speed - 1))];
    }

    private static String script(double volume, double rate, boolean loop, boolean skipAds) {
        return "(function(){if(!document.getElementById('sl-cur')&&document.head){var cs=document.createElement('style');cs.id='sl-cur';"
                + "cs.textContent='*,*:hover,.ytp-autohide,.ytp-autohide *{cursor:default!important}';document.head.appendChild(cs);}"
                + "if(location.hostname.indexOf('youtube.com')>=0&&!document.getElementById('sl-style')){"
                + "var st=document.createElement('style');st.id='sl-style';"
                + "st.textContent='ytd-masthead,#masthead-container,#secondary,#below,#comments,#guide,tp-yt-app-drawer,ytd-miniplayer,"
                + ".ytp-chrome-bottom,.ytp-chrome-top,.ytp-gradient-top,.ytp-gradient-bottom,.ytp-pause-overlay,.ytp-endscreen-content,.ytp-ce-element,.ytp-cards-teaser,.ytp-ad-overlay-container,.ytp-ad-image-overlay,.ytp-ad-text-overlay,ytd-ad-slot-renderer,#player-ads,.ytp-suggested-action,.ytp-paid-content-overlay{display:none!important}"
                + "html,body{overflow:hidden!important;background:#000!important}"
                + "#movie_player{position:fixed!important;top:0!important;left:0!important;width:100vw!important;height:100vh!important;z-index:2147483647!important;background:#000!important}"
                + ".html5-video-container{width:100%!important;height:100%!important}"
                + "video{position:absolute!important;left:0!important;top:0!important;width:100%!important;height:100%!important;object-fit:contain!important}';"
                + "document.head.appendChild(st);}"
                + "var im=(document.contentType&&document.contentType.indexOf('image/')===0&&document.images.length===1)?document.images[0]:null;"
                + "if(im){document.documentElement.style.background='#000';document.body.style.cssText='margin:0;background:#000';"
                + "im.style.cssText='position:fixed;top:0;left:0;width:100vw;height:100vh;object-fit:contain;margin:0';return;}"
                + "window.__slSkip=" + skipAds + ";"
                + "if(location.hostname.indexOf('youtube.com')>=0&&!window.__slAdTimer){window.__slAdTimer=setInterval(function(){"
                + "var pl=document.getElementById('movie_player'),vv=document.querySelector('video');"
                + "var ad=!!(pl&&pl.classList.contains('ad-showing'));"
                + "if(window.__slSkip){var b=document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-container button');if(b)b.click();}"
                + "if(ad&&window.__slSkip&&vv){window.__slWasAd=true;vv.muted=true;vv.playbackRate=16;"
                + "if(isFinite(vv.duration)&&vv.duration>0&&vv.currentTime<vv.duration-0.1)vv.currentTime=vv.duration-0.05;}"
                + "else if(window.__slWasAd&&!ad&&vv){window.__slWasAd=false;vv.muted=window.__slMuted;vv.volume=window.__slVol;vv.playbackRate=window.__slRate;"
                + "if(vv.paused){var q=vv.play();if(q&&q.catch)q.catch(function(){});}}},250);}"
                + "var v=document.querySelector('video');if(!v)return;"
                + "window.__slMuted=" + (volume <= 0.001) + ";window.__slVol=" + String.format(Locale.ROOT, "%.3f", Math.max(0, Math.min(1, volume))) + ";window.__slRate=" + String.format(Locale.ROOT, "%.2f", rate) + ";"
                + "if(window.__slSkip&&window.__slWasAd)return;"
                + "document.documentElement.style.background='#000';if(document.body)document.body.style.background='#000';"
                + "v.controls=false;v.style.objectFit='contain';"
                + "v.muted=" + (volume <= 0.001) + ";v.volume=" + String.format(Locale.ROOT, "%.3f", Math.max(0, Math.min(1, volume))) + ";"
                + "v.playbackRate=" + String.format(Locale.ROOT, "%.2f", rate) + ";v.loop=" + loop + ";"
                + "if(v.paused){var p=v.play();if(p&&p.catch)p.catch(function(){});}})();";
    }

    private static final Map<String, String> SHORT_TIKTOK = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean isShortTikTok(String low) {
        return low.contains("vm.tiktok.com/") || low.contains("vt.tiktok.com/") || low.contains("tiktok.com/t/");
    }

    private static String tiktokPlayer(String id) {
        return "https://www.tiktok.com/player/v1/" + id + "?music_info=0&description=0&controls=0&autoplay=1&loop=1";
    }

    /** Sigue (en segundo plano) las redirecciones de un link corto de TikTok hasta el link completo. */
    private static void resolveShort(String url) {
        if (SHORT_TIKTOK.putIfAbsent(url, "") != null) {
            return;
        }
        Thread t = new Thread(() -> {
            String cur = url;
            try {
                for (int hop = 0; hop < 5; hop++) {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(cur).openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(5000);
                    c.setReadTimeout(5000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0");
                    int code = c.getResponseCode();
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (code >= 300 && code < 400 && loc != null) {
                        cur = loc.startsWith("http") ? loc : new java.net.URL(new java.net.URL(cur), loc).toString();
                        String id = tiktokId(cur);
                        if (id != null) {
                            SHORT_TIKTOK.put(url, tiktokPlayer(id));
                            return;
                        }
                    } else {
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
            SHORT_TIKTOK.put(url, url); // no se pudo: se intenta cargar tal cual
        }, "stagelite-tiktok");
        t.setDaemon(true);
        t.start();
    }

    private static String tiktokId(String u) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/(?:video|player/v1|embed/v2|embed)/(\\d{8,25})").matcher(u);
        return m.find() ? m.group(1) : null;
    }

    /** Convierte links de YouTube y TikTok a su reproductor embebido. Devuelve null mientras se resuelve un link corto. */
    static String normalize(String url) {
        String u = url.trim();
        String id = null;
        String low = u.toLowerCase(Locale.ROOT);
        if (low.contains("tiktok.com")) {
            if (isShortTikTok(low)) {
                String done = SHORT_TIKTOK.get(u);
                if (done == null) {
                    resolveShort(u);
                    return null;
                }
                return done.isEmpty() ? null : done;
            }
            String tid = tiktokId(u);
            if (tid != null) {
                return tiktokPlayer(tid);
            }
        }
        try {
            if (low.contains("youtube.com/watch")) {
                int i = u.indexOf("v=");
                if (i >= 0) {
                    id = cut(u.substring(i + 2));
                }
            } else if (low.contains("youtu.be/")) {
                id = cut(u.substring(low.indexOf("youtu.be/") + 9));
            } else if (low.contains("youtube.com/shorts/")) {
                id = cut(u.substring(low.indexOf("shorts/") + 7));
            } else if (low.contains("youtube.com/embed/")) {
                id = cut(u.substring(low.indexOf("embed/") + 6));
            }
        } catch (RuntimeException ignored) {
        }
        if (id != null && id.matches("[A-Za-z0-9_-]{6,20}")) {
            // La pagina normal funciona con cualquier video publico (el modo "embed" da el error 153)
            return "https://www.youtube.com/watch?v=" + id;
        }
        return u;
    }

    private static String cut(String s) {
        int end = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&' || c == '?' || c == '#' || c == '/') {
                end = i;
                break;
            }
        }
        return s.substring(0, end);
    }

    // ------------------------------------------------------------------ dibujado

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || ACTIVE.isEmpty()) {
            return;
        }
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        for (Map.Entry<StageLightBlockEntity, Session> e : ACTIVE.entrySet()) {
            StageLightBlockEntity be = e.getKey();
            Session s = e.getValue();
            if (s.tex < 0 || be.isRemoved()) {
                continue;
            }
            DisplayPlane pl = s.plane;
            if (pl == null) {
                continue;
            }

            pose.pushPose();
            pose.translate(-cam.x, -cam.y, -cam.z);
            Matrix4f m = pose.last().pose();
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, s.tex);
            RenderSystem.disableCull();
            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
            BufferBuilder bb = Tesselator.getInstance().getBuilder();
            bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            Vec3 rr = pl.right.scale(pl.hw);
            Vec3 uu = pl.up.scale(pl.hh);
            Vec3 c = pl.center;
            vtx(bb, m, c.x - rr.x + uu.x, c.y - rr.y + uu.y, c.z - rr.z + uu.z, 0f, 0f);
            vtx(bb, m, c.x + rr.x + uu.x, c.y + rr.y + uu.y, c.z + rr.z + uu.z, 1f, 0f);
            vtx(bb, m, c.x + rr.x - uu.x, c.y + rr.y - uu.y, c.z + rr.z - uu.z, 1f, 1f);
            vtx(bb, m, c.x - rr.x - uu.x, c.y - rr.y - uu.y, c.z - rr.z - uu.z, 0f, 1f);
            Tesselator.getInstance().end();
            RenderSystem.enableCull();
            pose.popPose();
        }
    }

    private static void vtx(BufferBuilder bb, Matrix4f m, double x, double y, double z, float u, float v) {
        bb.vertex(m, (float) x, (float) y, (float) z).uv(u, v).color(255, 255, 255, 255).endVertex();
    }
}
