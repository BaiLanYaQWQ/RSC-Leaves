package org.leavesmc.leaves.event.carpet;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Main-thread notification after a live rule changes. Startup and restart-only saves are excluded. */
public final class CarpetRuleChangeEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final String name;
    private final String previousValue;
    private final String value;
    private final Cause cause;

    public enum Cause { COMMAND, PROTOCOL, CONFIGURATION, RELOAD, API }

    public CarpetRuleChangeEvent(@NotNull String name, @NotNull String previousValue, @NotNull String value, @NotNull Cause cause) {
        this.name = name;
        this.previousValue = previousValue;
        this.value = value;
        this.cause = cause;
    }

    public @NotNull String getRuleName() { return name; }
    public @NotNull String getPreviousValue() { return previousValue; }
    public @NotNull String getValue() { return value; }
    public @NotNull Cause getCause() { return cause; }

    @Override
    public @NotNull HandlerList getHandlers() { return HANDLERS; }
    public static @NotNull HandlerList getHandlerList() { return HANDLERS; }
}
