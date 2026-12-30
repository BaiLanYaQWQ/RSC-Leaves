package carpet.script;

import carpet.script.value.Value;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

public class CarpetContext extends Context {
    /**
     * @deprecated Use {@link #source()} or the new methods to access stuff in it instead
     */
    @Deprecated(forRemoval = true)
    public CommandSourceStack s;
    private final BlockPos origin;
    // An event may execute as a different player from the one who loaded the app.
    final CommandSourceStack errorSource;

    public CarpetContext(CarpetScriptHost host, CommandSourceStack source) {
        this(host, source, BlockPos.ZERO);
    }

    public CarpetContext(ScriptHost host, CommandSourceStack source, BlockPos origin) {
        this(host, source, origin, host == null ? null : host.errorSnooper,
                host instanceof CarpetScriptHost app ? app.responsibleSource : null);
    }

    private CarpetContext(ScriptHost host, CommandSourceStack source, BlockPos origin, ScriptHost.ErrorSnooper errorRecipient,
                           CommandSourceStack errorSource) {
        super(host, errorRecipient);
        s = source;
        this.origin = origin;
        this.errorSource = errorSource;
    }

    @Override
    public CarpetContext duplicate() {
        return new CarpetContext(this.host, this.s, this.origin, getErrorSnooper(), errorSource);
    }

    @Override
    protected void initialize() {
        super.initialize();
        variables.put("_x", (c, t) -> Value.ZERO);
        variables.put("_y", (c, t) -> Value.ZERO);
        variables.put("_z", (c, t) -> Value.ZERO);
    }

    public MinecraftServer server() {
        return s.getServer();
    }

    public ServerLevel level() {
        return s.getLevel();
    }

    public RegistryAccess registryAccess() {
        return s.getLevel().registryAccess();
    }

    public <T> Registry<T> registry(ResourceKey<? extends Registry<? extends T>> resourceKey) {
        return registryAccess().lookupOrThrow(resourceKey);
    }

    public CommandSourceStack source() {
        return s;
    }

    public BlockPos origin() {
        return origin;
    }

    public void swapSource(CommandSourceStack source) {
        s = source;
    }
}
