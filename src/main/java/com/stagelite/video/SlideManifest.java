package com.stagelite.video;

import com.stagelite.light.LightData;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lista de diapositivas de una pantalla. Puede venir de:
 *  - varios links separados por espacio, o un link con {nn} y la cantidad ("https://sitio/{nn}.jpg 84"), o
 *  - un archivo de lista (.txt) con una diapositiva por linea.
 *
 * Formato del .txt (lineas vacias y las que empiezan con # se ignoran):
 *   01.jpg                          imagen (relativa a la carpeta del .txt o link completo)
 *   03.jpg+03b.jpg+03c.jpg          animacion por pasos: cada "siguiente" muestra la imagen que sigue
 *   clip1.webm                      video (con sonido)
 *   https://youtu.be/xxxx           video de YouTube
 *   20.jpg zoom                     transicion: fade (por defecto), zoom, flash, cut. Tambien ms=600 (duracion)
 */
public final class SlideManifest {
    public enum Kind { IMAGE, VIDEO, PAGE }

    public static final class Entry {
        public final List<String> steps;
        public final Kind kind;
        public final String transition;
        public final int ms;

        Entry(List<String> steps, Kind kind, String transition, int ms) {
            this.steps = steps;
            this.kind = kind;
            this.transition = transition;
            this.ms = ms;
        }
    }

    private static final int MAX_ENTRIES = LightData.MAX_SLIDE + 1;
    private static final Map<String, List<Entry>> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, CompletableFuture<List<Entry>>> LOADING = new ConcurrentHashMap<>();
    private static final Map<String, Long> FAILED = new ConcurrentHashMap<>();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "stagelite-slides");
        t.setDaemon(true);
        return t;
    });
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6)).followRedirects(HttpClient.Redirect.NORMAL).build();

    private SlideManifest() {
    }

    private static String stripQuery(String u) {
        String p = u.toLowerCase(Locale.ROOT);
        int q = p.indexOf('?');
        if (q >= 0) {
            p = p.substring(0, q);
        }
        q = p.indexOf('#');
        return q >= 0 ? p.substring(0, q) : p;
    }

    public static Kind kindOf(String url) {
        String p = stripQuery(url);
        for (String e : new String[]{".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp"}) {
            if (p.endsWith(e)) {
                return Kind.IMAGE;
            }
        }
        for (String e : new String[]{".mp4", ".webm", ".ogv", ".ogg", ".mov", ".m4v"}) {
            if (p.endsWith(e)) {
                return Kind.VIDEO;
            }
        }
        return Kind.PAGE;
    }

    private static String[] tokens(String url) {
        return url == null || url.isBlank() ? new String[0] : url.trim().split("\\s+");
    }

    public static boolean isManifestUrl(String url) {
        String[] t = tokens(url);
        return t.length == 1 && stripQuery(t[0]).endsWith(".txt");
    }

    /** true = la pantalla funciona como presentacion (lista .txt, varios links o patron {nn}). */
    public static boolean isSlideshow(String url) {
        return isManifestUrl(url) || LightData.slideUrls(url).length >= 2;
    }

    /** Diapositivas ya conocidas (vacio mientras se descarga la lista). No bloquea. */
    public static List<Entry> entries(String url) {
        if (url == null || url.isBlank()) {
            return List.of();
        }
        List<Entry> cached = CACHE.get(url);
        if (cached != null) {
            return cached;
        }
        if (isManifestUrl(url)) {
            start(url.trim());
            return List.of();
        }
        String[] urls = LightData.slideUrls(url);
        if (urls.length < 2) {
            return List.of();
        }
        List<Entry> out = new ArrayList<>();
        for (String u : urls) {
            if (out.size() >= MAX_ENTRIES) {
                break;
            }
            out.add(new Entry(List.of(u), kindOf(u), "fade", 400));
        }
        CACHE.put(url, out);
        return out;
    }

    /** Igual que entries(), pero espera a que se descargue la lista. */
    public static CompletableFuture<List<Entry>> future(String url) {
        if (url != null && isManifestUrl(url)) {
            String u = url.trim();
            List<Entry> c = CACHE.get(u);
            if (c != null) {
                return CompletableFuture.completedFuture(c);
            }
            FAILED.remove(u);
            return start(u);
        }
        return CompletableFuture.completedFuture(entries(url));
    }

    public static void reload(String url) {
        if (url != null && isManifestUrl(url)) {
            String u = url.trim();
            CACHE.remove(u);
            FAILED.remove(u);
            start(u);
        }
    }

    private static CompletableFuture<List<Entry>> start(String manifestUrl) {
        CompletableFuture<List<Entry>> existing = LOADING.get(manifestUrl);
        if (existing != null) {
            return existing;
        }
        Long failedAt = FAILED.get(manifestUrl);
        if (failedAt != null && System.currentTimeMillis() - failedAt < 15000) {
            return CompletableFuture.completedFuture(List.of());
        }
        CompletableFuture<List<Entry>> f = CompletableFuture.supplyAsync(() -> {
            try {
                return parse(fetch(manifestUrl), manifestUrl);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        }, POOL);
        LOADING.put(manifestUrl, f);
        return f.handle((list, err) -> {
            LOADING.remove(manifestUrl);
            if (err != null || list == null) {
                FAILED.put(manifestUrl, System.currentTimeMillis());
                return List.<Entry>of();
            }
            CACHE.put(manifestUrl, list);
            return list;
        });
    }

    private static boolean safeHost(URI uri) throws Exception {
        String host = uri.getHost();
        if (host == null) {
            return false;
        }
        for (InetAddress a : InetAddress.getAllByName(host)) {
            byte[] b = a.getAddress();
            boolean ula = b.length == 16 && (b[0] & 0xFE) == 0xFC;
            if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || ula) {
                return false;
            }
        }
        return true;
    }

    private static String fetch(String url) throws Exception {
        URI uri = URI.create(url);
        if (!safeHost(uri)) {
            throw new IllegalArgumentException("host not allowed");
        }
        HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("User-Agent", "StageLite").GET().build();
        HttpResponse<InputStream> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("http " + resp.statusCode());
        }
        try (InputStream in = resp.body()) {
            return new String(in.readNBytes(512 * 1024), StandardCharsets.UTF_8);
        }
    }

    /** Convierte el texto de la lista en diapositivas. */
    public static List<Entry> parse(String text, String manifestUrl) {
        String base = manifestUrl.substring(0, manifestUrl.lastIndexOf('/') + 1);
        List<Entry> out = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.replace("\uFEFF", "");
            int c = line.indexOf(" #");
            if (c >= 0) {
                line = line.substring(0, c);
            }
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] tk = line.split("\\s+");
            List<String> steps = new ArrayList<>();
            boolean ok = true;
            for (String part : tk[0].split("\\+")) {
                if (part.isEmpty()) {
                    continue;
                }
                String full = part.regionMatches(true, 0, "http", 0, 4) ? part : base + part;
                String clean = LightData.cleanSingle(full);
                if (clean.isEmpty()) {
                    ok = false;
                    break;
                }
                steps.add(clean);
                if (steps.size() >= 10) {
                    break;
                }
            }
            if (!ok || steps.isEmpty()) {
                continue;
            }
            Kind kind = kindOf(steps.get(0));
            if (kind != Kind.IMAGE && steps.size() > 1) {
                steps = new ArrayList<>(steps.subList(0, 1));
            }
            String tr = "fade";
            int ms = 400;
            for (int i = 1; i < tk.length; i++) {
                String o = tk[i].toLowerCase(Locale.ROOT);
                if (o.equals("fade") || o.equals("zoom") || o.equals("flash") || o.equals("cut")) {
                    tr = o;
                } else if (o.startsWith("ms=")) {
                    try {
                        ms = Math.max(0, Math.min(3000, Integer.parseInt(o.substring(3))));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            out.add(new Entry(List.copyOf(steps), kind, tr, ms));
            if (out.size() >= MAX_ENTRIES) {
                break;
            }
        }
        return out;
    }
}
