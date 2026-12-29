package org.leavesmc.leaves.carpet;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.permissions.Permissions;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.Locale;

public final class CarpetCommandPermissions {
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
