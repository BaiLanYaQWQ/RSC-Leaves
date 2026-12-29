package org.leavesmc.leaves.carpet;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;

import java.util.Map;

import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.format;
import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.get;

/** One mutation path for Brigadier, clientCommand and carpet:rule. */
public final class CarpetRuleChanges {
    private CarpetRuleChanges() {}

    public static void changeFromApi(String name, String value, boolean persist) {
        if (name.equals("ultraSecretSetting") && "mixin_audit".equalsIgnoreCase(value)) {
            if (!org.leavesmc.leaves.carpet.tis.TisDebugSettings.audit(null)) throw new IllegalStateException("Carpet audit failed");
            return;
        }
        change(name, value, Cause.API, CarpetTranslations.forSender(Bukkit.getConsoleSender()), persist);
    }

    // /execute as replaces the executor, not the original CommandSource. Require both identities,
    // the live player's permissions and the actual stack's permissions (which may be reduced).
    private static boolean isOwner(@Nullable CommandSourceStack source) {
        if (!(source instanceof net.minecraft.commands.CommandSourceStack stack)
            || !Commands.LEVEL_OWNERS.check(stack.permissions())) return false;
        var server = stack.getServer();
        if (stack.source == server) return stack.getEntity() == null && stack.getSender() == Bukkit.getConsoleSender();
        if (!(stack.getEntity() instanceof ServerPlayer player) || stack.source != player.commandSource()
            || stack.getSender() != player.getBukkitEntity() || player.isRemoved() || player.connection == null
            || player.connection.player != player || !player.connection.isAcceptingMessages() || player.hasDisconnected()) return false;
        var list = server.getPlayerList();
        return list.getPlayersByUUID().get(player.getUUID()) == player && list.realPlayers.contains(player)
            && Commands.LEVEL_OWNERS.check(server.getProfilePermissions(player.nameAndId()));
    }

    static boolean readOnly(String name, @Nullable CommandSourceStack source) {
        return name.equals("removed") || name.equals("carpetCommandPermissionLevel") && !isOwner(source);
    }

    static String change(String name, String text, Cause cause, CarpetTranslations language, boolean persist) {
        return change(name, text, cause, language, persist, null);
    }

    static String change(String name, String text, Cause cause, CarpetTranslations language, boolean persist,
                         @Nullable CommandSourceStack source) {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("Carpet requires the server thread");
        var binding = get(name);
        if (readOnly(name, source)) {
            if (name.equals("carpetCommandPermissionLevel")) throw new CarpetTranslations.RuleError("error.ownerOnly");
            throw new CarpetTranslations.RuleError("error.readOnly", name);
        }
        Object value;
        try {
            value = text == null ? binding.defaultValue() : binding.parse(text);
        } catch (NumberFormatException invalid) {
            throw new CarpetTranslations.RuleError("error.invalidValue", name);
        }
        if (org.leavesmc.leaves.protocol.AmsNetworkProtocol.blocksNetworkRuleChange(name, value,
                binding.defaultValue(), org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig.amsNetworkProtocol,
                net.minecraft.server.MinecraftServer.getServer().isRunning())) {
            Object old = binding.value();
            if (!old.equals(binding.defaultValue())) {
                binding.apply(binding.defaultValue());
                CarpetRuleObservers.changed(Map.of(name, old), cause);
            }
            throw new CarpetTranslations.RuleError("error.amsNetwork", name);
        }
        if (name.equals("microTimingDyeMarker") && value.equals("clear")) {
            return "microTimingDyeMarker = clear (" + org.leavesmc.leaves.carpet.tis.TisMicroTimingMarkers.clear() + ")";
        }
        if (binding.restart() && !persist) {
            throw new IllegalArgumentException(name + " requires setDefault and a restart");
        }
        Object old = binding.value();
        boolean save = persist && !value.equals(CarpetConfigLifecycle.savedValue(name));
        boolean apply = !binding.restart() && !old.equals(value);
        if (apply) CarpetConfigLifecycle.validateLive(name, value);
        if (save || apply) {
            if (CarpetConfigHooks.SHARED.containsKey(name)) {
                CarpetConfigHooks.shared(name).set(format(value), cause, save);
            } else {
                if (save) CarpetConfigLifecycle.save(binding, value);
                if (apply) {
                    binding.apply(value);
                    CarpetRuleObservers.changed(Map.of(name, old), cause);
                }
            }
        }
        return name + " = " + format(value) + (binding.restart() && !value.equals(old) ? " (" + language.tr("menu.restart") + ")" : "");
    }

    static void applyShared(String name, Object value, Cause cause, boolean persist) {
        var binding = get(name);
        Object old = binding.value();
        if (persist) CarpetConfigLifecycle.sharedChanged(name, value);
        if (old.equals(value)) return;
        binding.apply(value);
        CarpetRuleObservers.changed(Map.of(name, old), cause);
    }
}
