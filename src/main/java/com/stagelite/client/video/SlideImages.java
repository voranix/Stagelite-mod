package com.stagelite.client.video;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Imagenes de las diapositivas para jugadores SIN el mod MCEF: se descargan con Java y se dibujan como textura.
 * Solo imagenes (jpg/png...). Los videos y paginas web si necesitan MCEF.
 */
public final class SlideImages {
    public static final class Entry {
        volatile boolean failed;
        volatile int[] pixels;
        volatile int w;
        volatile int h;
        public ResourceLocation tex;
        DynamicTexture dyn;
        long used;
    }

    private static final int MAX_SIDE = 1600;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ENTRIES = 10;
    private static final Map<String, Entry> CACHE = new HashMap<>();
    private static int counter;
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "stagelite-slide-images");
        t.setDaemon(true);
        return t;
    });

    private SlideImages() {
    }

    /** Solo desde el hilo de render. Devuelve la textura lista o null si aun carga / fallo. */
    public static ResourceLocation get(String url) {
        Entry e = CACHE.get(url);
        if (e == null) {
            evict();
            e = new Entry();
            CACHE.put(url, e);
            final Entry en = e;
            POOL.submit(() -> load(url, en));
        }
        e.used = System.nanoTime();
        if (e.tex == null && e.pixels != null) {
            NativeImage img = new NativeImage(e.w, e.h, false);
            int[] px = e.pixels;
            for (int y = 0; y < e.h; y++) {
                for (int x = 0; x < e.w; x++) {
                    int argb = px[y * e.w + x];
                    int abgr = (argb & 0xFF00FF00) | ((argb >> 16) & 0xFF) | ((argb & 0xFF) << 16);
                    img.setPixelRGBA(x, y, abgr);
                }
            }
            e.pixels = null;
            e.dyn = new DynamicTexture(img);
            e.tex = new ResourceLocation("stagelite", "slide/" + (counter++));
            Minecraft.getInstance().getTextureManager().register(e.tex, e.dyn);
        }
        return e.tex;
    }

    private static void evict() {
        if (CACHE.size() < MAX_ENTRIES) {
            return;
        }
        String oldest = null;
        long t = Long.MAX_VALUE;
        for (Map.Entry<String, Entry> me : CACHE.entrySet()) {
            if (me.getValue().used < t && (me.getValue().tex != null || me.getValue().failed)) {
                t = me.getValue().used;
                oldest = me.getKey();
            }
        }
        if (oldest != null) {
            Entry e = CACHE.remove(oldest);
            if (e.tex != null) {
                Minecraft.getInstance().getTextureManager().release(e.tex);
            }
        }
    }

    public static void clear() {
        for (Entry e : CACHE.values()) {
            if (e.tex != null) {
                Minecraft.getInstance().getTextureManager().release(e.tex);
            }
        }
        CACHE.clear();
    }

    private static void load(String url, Entry e) {
        try {
            String cur = url;
            byte[] data = null;
            for (int hop = 0; hop < 4 && data == null; hop++) {
                URI uri = URI.create(cur);
                if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
                    throw new IllegalArgumentException("scheme");
                }
                if (!com.stagelite.video.SlideManifest.safeHost(uri)) {
                    throw new IllegalArgumentException("host");
                }
                HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(15000);
                c.setRequestProperty("User-Agent", "StageLite");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    cur = new URL(new URL(cur), c.getHeaderField("Location")).toString();
                    c.disconnect();
                    continue;
                }
                if (code != 200) {
                    throw new IllegalStateException("http " + code);
                }
                try (InputStream in = c.getInputStream()) {
                    data = in.readNBytes(MAX_BYTES + 1);
                }
                c.disconnect();
                if (data.length > MAX_BYTES) {
                    throw new IllegalStateException("big");
                }
            }
            if (data == null) {
                throw new IllegalStateException("redirects");
            }
            BufferedImage src = ImageIO.read(new java.io.ByteArrayInputStream(data));
            if (src == null) {
                throw new IllegalStateException("format");
            }
            int w = src.getWidth();
            int h = src.getHeight();
            double s = Math.min(1.0, MAX_SIDE / (double) Math.max(w, h));
            int nw = Math.max(1, (int) Math.round(w * s));
            int nh = Math.max(1, (int) Math.round(h * s));
            BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = out.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, nw, nh, null);
            g.dispose();
            int[] px = out.getRGB(0, 0, nw, nh, null, 0, nw);
            e.w = nw;
            e.h = nh;
            e.pixels = px;
        } catch (Throwable t) {
            e.failed = true;
        }
    }
}
