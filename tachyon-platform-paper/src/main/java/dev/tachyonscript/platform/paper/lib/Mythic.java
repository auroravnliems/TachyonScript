package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.platform.paper.integration.Integrations;
import dev.tachyonscript.platform.paper.integration.mythic.MythicHook;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.ArrayList;
import java.util.List;

/** {@code mythic.*}: MythicMobs mobs and skills. Reads are neutral and actions are errors without MythicMobs. */
public final class Mythic {

    private Mythic() {
    }

    private static MythicHook hook() {
        Integrations integrations = Integrations.current();
        return integrations == null ? null : integrations.mythic();
    }

    private static MythicHook required(String action) {
        MythicHook hook = hook();
        if (hook == null) {
            throw new ScriptError("Cannot " + action + ": MythicMobs is not installed.");
        }
        return hook;
    }

    public static boolean available() {
        return hook() != null;
    }

    public static Entity spawn(String type, Location location, double level) {
        if (!(level >= 1)) {
            throw new ScriptError("A MythicMobs level must be at least 1, not " + level + ".");
        }
        return required("spawn '" + type + "'").spawn(type, location, level);
    }

    public static boolean isMob(Entity entity) {
        MythicHook hook = hook();
        return hook != null && hook.isMob(entity);
    }

    public static String mobType(Entity entity) {
        MythicHook hook = hook();
        return hook == null ? null : hook.mobType(entity);
    }

    public static double level(Entity entity) {
        MythicHook hook = hook();
        return hook == null ? 0 : hook.level(entity);
    }

    public static List<Object> mobTypes() {
        MythicHook hook = hook();
        return hook == null ? new ArrayList<>() : new ArrayList<>(hook.mobTypes());
    }

    public static boolean castSkill(Entity caster, String skill, Entity target) {
        return required("cast skill '" + skill + "'").castSkill(caster, skill, target);
    }
}
