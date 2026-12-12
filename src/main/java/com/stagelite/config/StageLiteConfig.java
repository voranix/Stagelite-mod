package com.stagelite.config;

import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.ForgeConfigSpec;

/** Configuracion comun (servidor). */
public final class StageLiteConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.IntValue PERMISSION_LEVEL;
    public static final ForgeConfigSpec.BooleanValue FIREWORKS_ENABLED;
    public static final ForgeConfigSpec.IntValue MAX_IMAGE_KB;
    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> PRESENTERS;
    public static final ForgeConfigSpec.IntValue VIDEO_COUNTDOWN;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        PERMISSION_LEVEL = b
                .comment("Nivel de permiso necesario para editar luces y usar /stagelite.",
                        "2 = operadores (por defecto). Puedes darle OP a tu staff o usar un plugin de permisos que lo mapee.")
                .defineInRange("permissionLevel", 2, 0, 4);
        FIREWORKS_ENABLED = b
                .comment("Permite que los lanzadores de fuegos artificiales disparen cohetes reales (hacen dano cerca de la explosion).")
                .define("fireworksEnabled", true);
        MAX_IMAGE_KB = b
                .comment("Tamano maximo (en KB) de las imagenes locales que el staff sube al holograma. Se guardan en la carpeta stagelite_images del mundo.")
                .defineInRange("maxImageKB", 2048, 64, 8192);
        PRESENTERS = b
                .comment("Presentaciones: nombres de los jugadores que pueden pasar diapositivas y dar play/pausa.",
                        "Si la lista esta vacia, puede quien tenga el permiso de edicion (permissionLevel). Si tiene nombres, solo ellos (y el nivel 4 / consola).",
                        "Ejemplo: presenters = [\"NombreDelPresentador\"]")
                .defineList("presenters", java.util.List.of(), o -> o instanceof String);
        VIDEO_COUNTDOWN = b
                .comment("Segundos de cuenta atras antes de que arranque un video de una presentacion (todos lo ven empezar a la vez). 0 = de inmediato.")
                .defineInRange("videoCountdown", 3, 0, 10);
        SPEC = b.build();
    }

    private StageLiteConfig() {
    }

    /** Puede pasar diapositivas y dar play/pausa a una presentacion. */
    public static boolean canPresent(Player player) {
        java.util.List<? extends String> names = PRESENTERS.get();
        if (names.isEmpty()) {
            return canEdit(player);
        }
        if (player.hasPermissions(4)) {
            return true;
        }
        String me = player.getGameProfile().getName();
        for (String n : names) {
            if (n != null && n.equalsIgnoreCase(me)) {
                return true;
            }
        }
        return false;
    }

    public static boolean canEdit(Player player) {
        return player.hasPermissions(PERMISSION_LEVEL.get());
    }
}
