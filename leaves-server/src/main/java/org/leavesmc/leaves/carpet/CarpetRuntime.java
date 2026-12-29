package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import org.leavesmc.leaves.protocol.CarpetLoggerProtocol;
import org.leavesmc.leaves.protocol.CarpetServerProtocol;

import java.util.HashSet;
import java.util.Set;

/** Called explicitly after Leaves has loaded its settings. No module initializes another in a static block. */
public final class CarpetRuntime {
    private static boolean started;

    private CarpetRuntime() {}

    /** Return only the new roots that also get a carpet: alias. Script, tick and counter retain their original namespaces. */
    public static Set<String> register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context, boolean dedicated) {
        var original = new HashSet<String>();
        dispatcher.getRoot().getChildren().forEach(node -> original.add(node.getName()));
        CarpetDistanceCommand.register(dispatcher);
        CarpetInfoCommand.register(dispatcher);
        if (dedicated) {
            registerDedicated(dispatcher, context);
            // Resolve aliases after every command has been registered, before Paper copies the trees.
            CarpetOrgCommandSettings.apply(dispatcher);
        }
        // The counter registrar also supplies TIS xcounter. Only counter is a pre-existing Paper root upstream.
        original.add("counter");
        var added = new HashSet<String>();
        for (var node : dispatcher.getRoot().getChildren()) {
            if (!original.contains(node.getName())) added.add(node.getName());
        }
        return added;
    }

    private static void registerDedicated(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        CarpetPlayerCommand.register(dispatcher);
        CarpetProfileCommand.register(dispatcher);
        CarpetLogCommand.register(dispatcher);
        CarpetCounterCommand.register(dispatcher, context);
        CarpetSpawnCommand.register(dispatcher, context);
        CarpetPerimeterInfoCommand.register(dispatcher, context);
        CarpetMobAICommand.register(dispatcher, context);
        CarpetDrawCommand.register(dispatcher, context);
        CarpetFakeCommands.register(dispatcher, context);
        CarpetCreeperCommand.register(dispatcher, context);
        CarpetOrgCommands.register(dispatcher, context);
        org.leavesmc.leaves.carpet.ams.CarpetAMSCommands.register(dispatcher);
        org.leavesmc.leaves.carpet.ams.AmsBlockLoaderCommands.register(dispatcher, context);
        org.leavesmc.leaves.carpet.ams.AmsLocationTagCommands.register(dispatcher);
        org.leavesmc.leaves.carpet.ams.AmsPlayerChunkLoading.register(dispatcher);
        org.leavesmc.leaves.carpet.ams.AmsClientQueryCommands.register(dispatcher);
        org.leavesmc.leaves.carpet.ams.AmsManagementCommands.register(dispatcher, context);
        org.leavesmc.leaves.carpet.ams.CarpetPortalCommand.register(dispatcher);
        org.leavesmc.leaves.carpet.tis.TisUtilityCommands.register(dispatcher, context);
    }

    static void start() {
        CarpetLoggerProtocol.refreshConfiguredDefaults(true);
        CarpetServerProtocol.initializeSessions();
        org.leavesmc.leaves.util.VillagerInfiniteDiscountHelper.carpet(
                org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig.stackableDiscounts);
        started = true;
    }

    public static void tick(MinecraftServer server) {
        if (!started) return;
        carpet.script.external.ScarpetRuntime.tickIfEnabled(server, CarpetScriptCommand.fullEnabled());
        CarpetServerClock.refresh(server);
        CarpetPerimeterInfoCommand.tick(server);
        CarpetCreeperCommand.tick(server);
        org.leavesmc.leaves.carpet.ams.AmsRecipeLifecycle.tick(server);
        org.leavesmc.leaves.carpet.ams.AmsCommandPermissionLevels.tick(server, server.getTickCount());
        org.leavesmc.leaves.carpet.ams.AmsManagementCommands.tick(server, server.getTickCount());
        org.leavesmc.leaves.carpet.tis.TisUtilityCommands.tick(server);
    }

    public static void shutdown() {
        if (!started) return;
        started = false;
        var server = MinecraftServer.getServer();
        org.leavesmc.leaves.carpet.ams.AmsClientQueryCommands.stopAtShutdown();
        org.leavesmc.leaves.carpet.ams.AmsManagementCommands.reset();
        org.leavesmc.leaves.carpet.ams.AmsPlayerChunkLoading.reset();
        org.leavesmc.leaves.protocol.AmsNetworkProtocol.denyAll();
        org.leavesmc.leaves.carpet.ams.AmsManagementSettings.flushAtShutdown();
        CarpetCommandContextContinuations.shutdown(server);
        carpet.script.external.ScarpetRuntime.close(server);
        org.leavesmc.leaves.carpet.api.LeavesCarpetApi.shutdown();
        CarpetPerimeterInfoCommand.reset();
        CarpetCreeperCommand.reset();
        org.leavesmc.leaves.carpet.ams.CarpetPortalCommand.reset();
        org.leavesmc.leaves.carpet.tis.TisUtilityCommands.reset();
        CarpetMobAI.resetTrackers();
        CarpetCounterCommand.reset();
        CarpetSpawnReporter.reset();
        CarpetLoggerProtocol.shutdown();
        org.leavesmc.leaves.protocol.tiscm.TISCMProtocol.reset();
        CarpetServerProtocol.shutdown();
    }
}
