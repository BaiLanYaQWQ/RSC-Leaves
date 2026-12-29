package leavestest;

import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.permissions.PermissionDefault;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetCompatCommand;
import org.leavesmc.leaves.carpet.CarpetConfigLifecycle;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent;
import org.leavesmc.leaves.protocol.CarpetServerProtocol;
import org.leavesmc.leaves.protocol.core.LeavesProtocolManager;

import java.util.Set;

public final class CarpetTest implements Listener {
    @EventHandler
    public void onCommand(org.bukkit.event.player.PlayerCommandPreprocessEvent event) {
        if (!Boolean.getBoolean("carpet.testWire")) return;
        if (event.getMessage().equals("/rsc_test_cancel")) event.setCancelled(true);
        if (event.getMessage().equals("/rsc_test_redirect")) event.setMessage("/time query gametime");
    }

    @EventHandler
    public void onChange(CarpetRuleChangeEvent event) {
        Bukkit.getLogger().info("[CARPET-EVENT] " + event.getCause() + " " + event.getRuleName()
            + " " + event.getPreviousValue() + " -> " + event.getValue() + " main=" + Bukkit.isPrimaryThread());
    }

    public static String run() {
        if (Boolean.getBoolean("carpet.testPaperStartup")) {
            check(System.getProperty("paper.disableStartupVersionCheck") == null, "unexpected JVM override");
            check(!io.papermc.paper.configuration.GlobalConfiguration.get().updateChecker.enabled, "startup update checker enabled");
            Bukkit.getLogger().info("[PAPER] PASS startup version check disabled by configuration without a JVM override");
        }
        var names = CarpetRuleRegistry.names();
        check(names.size() == 495 && names.containsAll(Set.of("removed", "pushLimit", "creativeNoClip",
            "commandPlayer", "hopperCountersUnlimitedSpeed", "largeShulkerBox", "commandFinder")), "registry");
        check(Bukkit.getPluginManager().getPermission("leaves.command.carpet").getDefault() == PermissionDefault.OP, "permission");
        var data = new CompoundTag();
        CarpetServerProtocol.CarpetRules.write(data);
        var rules = data.getCompound("Rules").orElseThrow();
        int restart = 0;
        for (String name : names) {
            var binding = CarpetRuleRegistry.get(name);
            if (binding.restart()) restart++;
            check(binding.parse(CarpetRuleRegistry.format(binding.defaultValue())).equals(binding.defaultValue()), "default: " + name);
            check(CarpetConfigLifecycle.savedValue(name) != null, "saved: " + name);
            if (name.equals("removed")) continue;
            var nbt = rules.getCompound(name).orElseThrow();
            String expected = CarpetRuleRegistry.format(binding.value());
            if (name.equals("tickCommandPermission")) {
                expected = Integer.toString(org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig.normalizedTickCommandPermission());
            }
            if (name.equals("language") && expected.equals("auto")) {
                String server = LeavesConfig.mics.serverLang;
                expected = Set.of("en_us", "zh_cn", "zh_tw", "fr_fr", "pt_br", "es_ar").contains(server) ? server : "en_us";
                check(CarpetConfigLifecycle.savedValue(name).equals("auto"), "wire must not change saved language");
            }
            check(nbt.getString("Rule").orElseThrow().equals(name) && nbt.getString("Value").orElseThrow()
                .equals(expected), "sync: " + name);
        }
        check(restart == 2 && !rules.contains("removed") && rules.size() == 903
            && rules.contains("avoidAnvilTooExpensive") && rules.contains("pcaSyncPlayerEntity")
            && rules.contains("pcaSyncProtocol"), "wire inventory " + rules.size());
        var identities = new java.util.HashSet<String>();
        for (String wireKey : rules.keySet()) {
            var entry = rules.getCompound(wireKey).orElseThrow();
            String identity = entry.getString("Manager").orElseThrow() + "/" + entry.getString("Rule").orElseThrow();
            check(identities.add(identity), "duplicate manager/rule " + identity);
        }
        check(CarpetCompatCommand.run(Bukkit.getConsoleSender(), "list", CarpetRuleChangeEvent.Cause.COMMAND,
            line -> {}) == 495, "list");
        check(names.stream().filter(CarpetRuleRegistry::implemented).count() == 357, "implemented rule count");
        check(CarpetCompatCommand.run(Bukkit.getConsoleSender(), "list implemented", CarpetRuleChangeEvent.Cause.COMMAND,
            line -> {}) == names.stream().filter(CarpetRuleRegistry::implemented).count(), "implemented filter");
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            LeavesProtocolManager.encode(buffer, new CarpetServerProtocol.CarpetPayload(data));
            int bytes = buffer.readableBytes();
            var packet = LeavesProtocolManager.decode(buffer.readIdentifier(), buffer);
            check(packet instanceof CarpetServerProtocol.CarpetPayload full && full.nbt().equals(data), "hello roundtrip");
            buffer.clear();
            var edit = new CompoundTag();
            edit.putString("Rule", "pushLimit");
            edit.putString("Value", "13");
            LeavesProtocolManager.encode(buffer, new CarpetServerProtocol.RulePayload(edit));
            check(LeavesProtocolManager.decode(buffer.readIdentifier(), buffer) instanceof CarpetServerProtocol.RulePayload rule
                && rule.nbt().equals(edit), "rule roundtrip");
            return "[CARPET] PASS 495 entries, 494 logical rules, " + identities.size() + " wire identities incl. PCA, restart=2, NBT=" + bytes + " bytes\n";
        } finally {
            buffer.release();
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
