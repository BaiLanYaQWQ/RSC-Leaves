package org.leavesmc.leaves.event.bot;

import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.entity.bot.Bot;

import java.util.UUID;

public abstract class BotActionEvent extends BotEvent {

    private final String actionName;
    private final UUID actionUUID;

    public BotActionEvent(@NotNull Bot who, @NotNull String actionName, @NotNull UUID actionUUID) {
        super(who);
        this.actionName = actionName;
        this.actionUUID = actionUUID;
    }

    @NotNull
    public String getActionName() {
        return actionName;
    }

    @NotNull
    public UUID getActionUUID() {
        return actionUUID;
    }
}
