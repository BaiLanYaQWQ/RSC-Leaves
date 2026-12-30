package org.leavesmc.leaves.carpet;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.permissions.Permissions;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.util.permissions.DefaultPermissions;

import java.util.Locale;
import java.util.Set;

public final class CarpetCommandPermissions {
    // Bukkit builds its permission tree independently of the dispatcher. Keep the default
    // command labels stable when Org renames a command or Paper copies a namespace.
    // MinecraftCommandPermissionsTest checks for both missing and unused nodes.
    private static final Set<String> COMMANDS = Set.of(
        "@", "amsloc", "amsp", "amsupdatesuppressioncrashfixforcemode", "anvilinteractiondisabled",
        "blockchunkloader", "carpet", "carpetextensionmodwikihyperlink", "counter", "creeper",
        "customantifireitems", "customblockblastresistance", "customblockhardness",
        "customcommandpermissionlevel", "custommovableblock", "distance", "draw", "finder",
        "getclientplayerfps", "gethelditemid", "getplayerskull", "getsavesize", "getsysteminfo", "goto",
        "here", "info", "itemshadowing", "killme", "leader", "lifetime", "locations", "log", "mail",
        "manipulate", "navigate", "orange", "perimeterinfo", "pings", "player", "playeraction",
        "playerchunkloading", "playermanager", "playernonetherportalteleport", "playerpose", "possess", "possession",
        "profile", "raid", "raycast", "refresh", "removeentity", "rulesearch", "script", "sleep", "spawn",
        "spectator", "speedtest", "track", "where", "xcounter", "xptransfer"
    );

    public static void register(Permission parent) {
        for (String name : COMMANDS) {
            DefaultPermissions.registerPermission("minecraft.command." + name,
                "Allows the user to run the Carpet command /" + name, PermissionDefault.OP, parent);
        }
    }

    public static String commandName(String label) {
        String name = label.startsWith("minecraft:") ? label.substring("minecraft:".length())
            : label.startsWith("carpet:") ? label.substring("carpet:".length()) : label;
        if (name.equals("playernonetherportalteleport")) return "playerNoNetherPortalTeleport";
        return CarpetOrgCommandSettings.originalName(name);
    }

    /** Older files used the active alias. Only unqualified labels could take effect.
     * Keep stable Org keys intact even when an administrator swaps two root labels. */
    public static String storedCommandName(String label) {
        return label.indexOf(':') >= 0 || CarpetOrgCommandSettings.isOriginal(label) ? label : commandName(label);
    }

    public static String permissionName(String label) {
        String name = commandName(label).toLowerCase(Locale.ROOT);
        return COMMANDS.contains(name) ? name : label;
    }

    private CarpetCommandPermissions() {
    }

    // Preserve Paper's vanilla permission node and level 3 for the default tick command.
    public static boolean canTick(CommandSourceStack source) {
        String rule = GeneralCompatConfig.commandTick;
        String override = GeneralCompatConfig.tickCommandPermission;
        if ("false".equalsIgnoreCase(rule) || "false".equalsIgnoreCase(override)) return false;
        if ("3".equals(override) && !GeneralCompatConfig.tickCommandCarpetfied) {
            return "ops".equals(rule) ? source.hasPermission(Permissions.COMMANDS_ADMIN, "minecraft.command.tick") : canUse(source, rule);
        }
        // TIS overrides the vanilla level. A non-default Leaves permission still applies.
        return ("ops".equals(rule) || canUse(source, rule))
            && canUse(source, Integer.toString(GeneralCompatConfig.normalizedTickCommandPermission()));
    }

    public static boolean canUse(CommandSourceStack source, String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "true", "0" -> true;
            case "1" -> Commands.LEVEL_MODERATORS.check(source.permissions());
            case "ops", "2" -> Commands.LEVEL_GAMEMASTERS.check(source.permissions());
            case "3" -> Commands.LEVEL_ADMINS.check(source.permissions());
            case "4" -> Commands.LEVEL_OWNERS.check(source.permissions());
            default -> false;
        };
    }
}
