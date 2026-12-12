package com.stagelite.light;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;

/**
 * Estado completo de una luz. Es la unica fuente de verdad: el servidor lo guarda
 * y el cliente lo usa para dibujar (efectos y movimiento se calculan con el tiempo
 * del juego, asi no hace falta enviar paquetes cada tick).
 */
public class LightData {
    public static final int MIN_LENGTH = 4;
    public static final int MAX_LENGTH = 64;

    public boolean on = true;
    /** Color RGB 0xRRGGBB. */
    public int color = 0xFFFFFF;
    /** 0..100 */
    public int intensity = 100;
    /** Semi-angulo del haz en grados, 1..40. */
    public int spread = 10;
    /** Largo del haz en bloques. */
    public int length = 24;
    public Effect effect = Effect.STATIC;
    public Movement movement = Movement.NONE;
    /** 1..10 */
    public int speed = 5;
    /** Amplitud del movimiento en grados, 0..90. */
    public int range = 40;
    /** Velocidad del movimiento (1..10), separada de la velocidad de los efectos. */
    public int moveSpeed = 4;
    /** 0 = sin grupo, 1..99 = grupo. */
    public int group = 0;
    /** Inclinacion fija en grados, -90..90 (positivo = hacia arriba). */
    public int tilt = 0;
    /** Giro fijo hacia un lado, en grados, -90..90. */
    public int yaw = 0;
    /** 1..10. Segun el dispositivo: rayos del laser, humo, altura del fuego, ritmo de fuegos, tamano del holograma... */
    public int extra = 5;
    /** Holograma: link directo a una imagen. */
    public String url = "";
    /** Holograma: true = siempre mira al jugador. */
    public boolean billboard = true;
    /** Parlante: musica que suena (0 = ninguna, 1..16 = discos del juego). */
    public int track = 0;
    public static final int MAX_TRACK = 16;
    /** Pantallas: proporcion 0=16:9, 1=9:16, 2=4:3, 3=1:1, 4=21:9. */
    public int aspect = 0;
    /** Video: salta/silencia los anuncios de YouTube. */
    public boolean skipAds = true;
    public static final int ASPECTS = 5;
    /** Parlante conectado a una pantalla: reproduce su audio (suma volumen y alcance). */
    public boolean linked = false;
    public long link = 0L;
    public static final int MAX_URL = 1024;
    /** Presentacion: diapositiva actual (los links de "url" separados por espacio son las diapositivas). */
    public int slide = 0;
    public static final int MAX_SLIDE = 199;
    /** Paso de animacion dentro de la diapositiva (0..9). */
    public int step = 0;
    /** Presentacion: el video esta (o debe estar) reproduciendose. */
    public boolean playing = false;
    /** Presentacion: tick del mundo en que arranca el video (para que todos empiecen a la vez). 0 = todavia no arranco. */
    public long playAt = 0L;
    /** Presentacion: contador de "reiniciar video". */
    public int vseq = 0;
    /** Paginas web (Canva, etc.): contador de "flecha" enviada y su direccion (+1 / -1). */
    public int navSeq = 0;
    public int navDir = 1;

    public void clamp() {
        color &= 0xFFFFFF;
        intensity = Mth.clamp(intensity, 0, 100);
        spread = Mth.clamp(spread, 1, 40);
        length = Mth.clamp(length, MIN_LENGTH, MAX_LENGTH);
        speed = Mth.clamp(speed, 1, 10);
        range = Mth.clamp(range, 0, 90);
        moveSpeed = Mth.clamp(moveSpeed, 1, 10);
        group = Mth.clamp(group, 0, 99);
        extra = Mth.clamp(extra, 1, 10);
        tilt = Mth.clamp(tilt, -90, 90);
        yaw = Mth.clamp(yaw, -90, 90);
        track = Mth.clamp(track, 0, MAX_TRACK);
        aspect = Mth.clamp(aspect, 0, ASPECTS - 1);
        slide = Mth.clamp(slide, 0, MAX_SLIDE);
        step = Mth.clamp(step, 0, 9);
        vseq = Math.floorMod(vseq, 10000);
        navSeq = Math.floorMod(navSeq, 1000000);
        navDir = navDir < 0 ? -1 : 1;
        if (playAt < 0) playAt = 0;
        url = cleanUrl(url);
    }

    /** Los links de la casilla separados por espacio (una presentacion). */
    public static String[] slideUrls(String url) {
        if (url == null || url.isBlank()) {
            return new String[0];
        }
        String[] parts = url.trim().split("\\s+");
        // Formato corto: "https://sitio/{nn}.jpg 84" = 84 diapositivas 01.jpg ... 84.jpg ({n} sin ceros)
        if (isPattern(parts)) {
            int count = Math.min(MAX_SLIDE + 1, Integer.parseInt(parts[1]));
            String[] out = new String[count];
            for (int i = 0; i < count; i++) {
                out[i] = parts[0].replace("{nn}", String.format("%02d", i + 1)).replace("{n}", Integer.toString(i + 1));
            }
            return out;
        }
        return parts;
    }

    private static boolean isPattern(String[] parts) {
        return parts.length == 2 && (parts[0].contains("{nn}") || parts[0].contains("{n}")) && parts[1].matches("[0-9]{1,3}")
                && Integer.parseInt(parts[1]) >= 1;
    }

    /** Link de la diapositiva actual. */
    public static String currentSlide(String url, int slide) {
        String[] all = slideUrls(url);
        if (all.length == 0) {
            return "";
        }
        return all[Mth.clamp(slide, 0, all.length - 1)];
    }

    /** Uno o varios links (separados por espacio); cada uno debe ser valido o todo queda vacio. */
    public static String cleanUrl(String u) {
        if (u == null) {
            return "";
        }
        u = u.trim();
        if (u.length() > MAX_URL) {
            return "";
        }
        String[] parts = u.isEmpty() ? new String[0] : u.split("\\s+");
        if (parts.length == 0) {
            return "";
        }
        if (isPattern(parts)) {
            String c = cleanOneUrl(parts[0]);
            return c.isEmpty() ? "" : c + " " + parts[1];
        }
        StringBuilder out = new StringBuilder();
        for (String p : parts) {
            String c = cleanOneUrl(p);
            if (c.isEmpty()) {
                return "";
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(c);
        }
        return out.toString();
    }

    /** Un solo link valido o "". */
    public static String cleanSingle(String u) {
        return u == null ? "" : cleanOneUrl(u.trim());
    }

    /** Solo http/https, sin espacios ni caracteres raros. Si no es valido queda vacio. */
    private static String cleanOneUrl(String u) {
        if (u.matches("local:[0-9a-f]{24}")) {
            return u;
        }
        if (u.isEmpty()) {
            return "";
        }
        String low = u.toLowerCase(java.util.Locale.ROOT);
        if (!(low.startsWith("http://") || low.startsWith("https://"))) {
            return "";
        }
        for (int i = 0; i < u.length(); i++) {
            char c = u.charAt(i);
            if (c <= 32 || c >= 127) {
                return "";
            }
        }
        return u;
    }

    public void copyFrom(LightData o) {
        copyLook(o);
        this.length = o.length;
        this.group = o.group;
        this.extra = o.extra;
        this.url = o.url;
        this.billboard = o.billboard;
        this.track = o.track;
        this.aspect = o.aspect;
        this.slide = o.slide;
        this.step = o.step;
        this.playing = o.playing;
        this.playAt = o.playAt;
        this.vseq = o.vseq;
        this.navSeq = o.navSeq;
        this.navDir = o.navDir;
        this.skipAds = o.skipAds;
        this.linked = o.linked;
        this.link = o.link;
    }

    /** Copia solo el "look" (lo que guarda una escena): no cambia el grupo ni el largo. */
    public void copyLook(LightData o) {
        this.on = o.on;
        this.color = o.color;
        this.intensity = o.intensity;
        this.spread = o.spread;
        this.effect = o.effect;
        this.movement = o.movement;
        this.speed = o.speed;
        this.range = o.range;
        this.moveSpeed = o.moveSpeed;
        this.tilt = o.tilt;
        this.yaw = o.yaw;
    }

    public CompoundTag toTag() {
        CompoundTag t = new CompoundTag();
        save(t);
        return t;
    }

    public void save(CompoundTag t) {
        t.putBoolean("on", on);
        t.putInt("color", color);
        t.putInt("intensity", intensity);
        t.putInt("spread", spread);
        t.putInt("length", length);
        t.putInt("effect", effect.ordinal());
        t.putInt("movement", movement.ordinal());
        t.putInt("speed", speed);
        t.putInt("range", range);
        t.putInt("moveSpeed", moveSpeed);
        t.putInt("group", group);
        t.putInt("extra", extra);
        t.putInt("tilt", tilt);
        t.putInt("yaw", yaw);
        t.putString("url", url);
        t.putBoolean("billboard", billboard);
        t.putInt("track", track);
        t.putInt("aspect", aspect);
        t.putInt("slide", slide);
        t.putInt("step", step);
        t.putBoolean("playing", playing);
        t.putLong("playAt", playAt);
        t.putInt("vseq", vseq);
        t.putInt("navSeq", navSeq);
        t.putInt("navDir", navDir);
        t.putBoolean("skipAds", skipAds);
        t.putBoolean("linked", linked);
        t.putLong("link", link);
    }

    public void load(CompoundTag t) {
        if (t.contains("on")) on = t.getBoolean("on");
        if (t.contains("color")) color = t.getInt("color");
        if (t.contains("intensity")) intensity = t.getInt("intensity");
        if (t.contains("spread")) spread = t.getInt("spread");
        if (t.contains("length")) length = t.getInt("length");
        if (t.contains("effect")) effect = Effect.byId(t.getInt("effect"));
        if (t.contains("movement")) movement = Movement.byId(t.getInt("movement"));
        if (t.contains("speed")) speed = t.getInt("speed");
        if (t.contains("range")) range = t.getInt("range");
        if (t.contains("moveSpeed")) moveSpeed = t.getInt("moveSpeed");
        if (t.contains("group")) group = t.getInt("group");
        if (t.contains("extra")) extra = t.getInt("extra");
        if (t.contains("tilt")) tilt = t.getInt("tilt");
        if (t.contains("yaw")) yaw = t.getInt("yaw");
        if (t.contains("url")) url = t.getString("url");
        if (t.contains("billboard")) billboard = t.getBoolean("billboard");
        if (t.contains("track")) track = t.getInt("track");
        if (t.contains("aspect")) aspect = t.getInt("aspect");
        if (t.contains("slide")) slide = t.getInt("slide");
        if (t.contains("step")) step = t.getInt("step");
        if (t.contains("playing")) playing = t.getBoolean("playing");
        if (t.contains("playAt")) playAt = t.getLong("playAt");
        if (t.contains("vseq")) vseq = t.getInt("vseq");
        if (t.contains("navSeq")) navSeq = t.getInt("navSeq");
        if (t.contains("navDir")) navDir = t.getInt("navDir");
        if (t.contains("skipAds")) skipAds = t.getBoolean("skipAds");
        if (t.contains("linked")) linked = t.getBoolean("linked");
        if (t.contains("link")) link = t.getLong("link");
        clamp();
    }

    public static LightData fromTag(CompoundTag t) {
        LightData d = new LightData();
        d.load(t);
        return d;
    }

    /** Nivel de luz de bloque (0..15) segun encendido e intensidad. */
    public int blockLightLevel() {
        return on ? Mth.ceil(intensity * 15 / 100f) : 0;
    }
}
