// Adapted from Lophine 211e647, CarpetClientCommandResult and CarpetServerProtocol.
package org.leavesmc.leaves.carpet;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.command.CommandSender;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent;

/** A command reply has the permissions and identity of its player, never the console. */
public final class CarpetClientCommandResult implements CommandSource {
    private final ServerPlayer player;
    private final boolean legacyRule;
    private final ListTag output = new ListTag();
    private String error;
    private int value;

    public CarpetClientCommandResult(ServerPlayer player, boolean legacyRule) {
        this.player = player;
        this.legacyRule = legacyRule;
    }

    public ServerPlayer player() { return player; }

    /** Invoked after Paper's preprocess event so cancellation and redirection work as in chat. */
    public boolean runCarpet(String command) {
        if (!command.equals("carpet") && !command.startsWith("carpet ")) return false;
        this.value = CarpetCompatCommand.run(this.player.getBukkitEntity(), command.substring(6).strip(),
            CarpetRuleChangeEvent.Cause.PROTOCOL, this::message, this.legacyRule);
        return true;
    }

    private static String limit(String value) {
        return value.codePointCount(0, value.length()) <= 512 ? value : value.substring(0, value.offsetByCodePoints(0, 512));
    }

    public void message(String line) {
        if (output.size() < 12) output.add(StringTag.valueOf(limit(line)));
    }

    public void fail(String reason) {
        this.error = limit(reason == null ? "Command failed" : reason);
        this.value = 0;
    }

    public void returned(boolean success, int result) {
        if (this.error == null) this.value = success ? result : 0;
    }

    public CompoundTag snapshot(String id) {
        CompoundTag data = new CompoundTag();
        data.putString("id", id);
        data.putInt("return", this.value);
        if (error != null) data.putString("error", error);
        if (!output.isEmpty()) data.put("output", output.copy());
        return data;
    }

    @Override public void sendSystemMessage(Component message) { message(message.getString()); }
    @Override public boolean acceptsSuccess() { return true; }
    @Override public boolean acceptsFailure() { return true; }
    @Override public boolean shouldInformAdmins() { return false; }
    @Override public CommandSender getBukkitSender(CommandSourceStack stack) { return player.getBukkitEntity(); }
}
