package dev.tachyonscript.security;

import dev.tachyonscript.api.declaration.Effect;
import dev.tachyonscript.api.declaration.NativeDeclaration;

import java.util.Set;
import java.util.stream.Stream;

/** Classification is based on the bound declaration, never an unresolved source name. */
public final class CapabilityCatalog {
    /** A command block runs its command with operator rights, so filling one is like using the console. */
    private static final Set<String> CONSOLE = Set.of("server.dispatch", "CommandSender.dispatch", "Block.command:set",
            "ServerCommandEvent.command:set");
    private static final Set<String> PLAYER = Set.of("Player.performCommand", "Player.chat");
    private static final Set<String> PRIVILEGE = Set.of("Player.addPermission", "Player.removePermission",
            "permissions.addGroup", "permissions.removeGroup", "OfflinePlayer.setOp");
    private static final Set<String> READ = Set.of("files.read", "files.lines", "files.exists", "files.list");
    private static final Set<String> QUERY = Set.of("Database.execute", "Database.update", "Database.updateSync", "Database.query",
            "Database.queryFirst", "Database.querySync");
    private static final Set<String> CANCEL = Set.of("Cancellable.cancel", "Cancellable.uncancel", "Cancellable.cancelled:set");

    private CapabilityCatalog() { }

    /** Every function this catalogue names, for the check that they exist. */
    static Stream<String> names() {
        return Stream.of(CONSOLE, PLAYER, PRIVILEGE, READ, QUERY, CANCEL).flatMap(Set::stream);
    }

    public static Capability resolve(NativeDeclaration declaration, SecurityOptions options) {
        Capability override = options.additionalCapabilities().get(declaration.key());
        if (override != null) return override;
        String name = name(declaration.key());
        if (CONSOLE.contains(name)) return Capability.CONSOLE_COMMAND;
        if (PLAYER.contains(name)) return Capability.PLAYER_COMMAND;
        if (PRIVILEGE.contains(name)) return Capability.PRIVILEGE;
        if (name.equals("server.shutdown")) return Capability.SERVER_CONTROL;
        if (name.equals("web.get") || name.equals("web.post")) return Capability.NETWORK;
        if (READ.contains(name)) return Capability.FILE_READ;
        if (name.equals("files.write") || name.equals("files.append")) return Capability.FILE_WRITE;
        if (name.equals("files.delete")) return Capability.FILE_DELETE;
        if (QUERY.contains(name)) return Capability.DATABASE_QUERY;
        if (name.equals("Database") || name.equals("Database.sqlite")) return Capability.DATABASE_OPEN;
        if (name.startsWith("$sched.")) return Capability.SCHEDULE;
        if (name.endsWith(".hasPermission")) return Capability.PERMISSION_CHECK;
        if (CANCEL.contains(name)) return Capability.EVENT_CANCEL;
        if (name.startsWith("Row.") || name.endsWith(".tag") || name.equals("papi.parse"))
            return Capability.EXTERNAL_DATA;
        if (declaration.isPure()) return Capability.PURE;
        if (declaration.effects().contains(Effect.IO)) return Capability.IO;
        if (declaration.effects().contains(Effect.MODIFIES_WORLD)) return Capability.WORLD_WRITE;
        if (declaration.effects().contains(Effect.READS_WORLD)) return Capability.WORLD_READ;
        return Capability.UNKNOWN;
    }

    public static String name(String key) {
        int at = key.indexOf('(');
        return at < 0 ? key : key.substring(0, at);
    }
}
