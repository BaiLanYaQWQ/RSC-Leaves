package org.leavesmc.leaves.carpet.script;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.value.EntityValue;
import org.leavesmc.leaves.carpet.script.value.NumericValue;
import org.leavesmc.leaves.carpet.script.value.Value;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One in-memory global environment per app. Never retain a command sender in an app or its functions. */
public final class LeavesScriptHost extends ScriptHost {
    private static final Pattern NAME = Pattern.compile("[a-z0-9_]{1,64}");
    private static final int MAX_BYTES = 65536;
    private static final ScopedValue<Call> CALL = ScopedValue.newInstance();

    private static final class Call {
        final CommandSourceStack source;
        int prints;

        Call(CommandSourceStack source) { this.source = source; }
    }

    public LeavesScriptHost(Module main) { super(main); }

    public static <T> T execute(CommandSourceStack source, Supplier<T> action) {
        if (!source.getServer().isSameThread()) throw new IllegalStateException("Scarpet requires the server thread");
        return ScopedValue.where(CALL, new Call(source)).call(() -> ExecutionBudget.evaluate(action));
    }

    private static Path directory(CommandSourceStack source) {
        return source.getServer().getWorldPath(LevelResource.ROOT).resolve("scripts");
    }

    public static List<String> availableApps(CommandSourceStack source) {
        Path directory = directory(source);
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return List.of();
        try (var entries = Files.list(directory)) {
            return entries.filter(p -> p.getFileName().toString().endsWith(".sc") && Files.isRegularFile(p, NOFOLLOW_LINKS))
                .map(p -> p.getFileName().toString()).map(s -> s.substring(0, s.length() - 3))
                .filter(name -> NAME.matcher(name).matches()).limit(256).sorted().toList();
        } catch (IOException | UncheckedIOException ignored) {
            return List.of();
        }
    }

    private static Module read(String name, boolean library) {
        Path directory = directory(CALL.get().source);
        if (!NAME.matcher(name).matches() || !Files.isDirectory(directory, NOFOLLOW_LINKS)) return null;
        Path path = directory.resolve(name + (library ? ".scl" : ".sc"));
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) return null;
            return new Module(name, StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), library);
        } catch (IOException ignored) {
            return null;
        }
    }

    public static LeavesScriptHost load(String name) {
        Module module = read(name, false);
        if (module == null) return null;
        var host = new LeavesScriptHost(module);
        host.evaluate(module.code(), module, true);
        return host;
    }

    @Override protected Module getModuleOrLibraryByName(String name) {
        Module library = read(name, true);
        if (library == null) throw new InternalExpressionException("Cannot read local library: " + name);
        return library;
    }

    @Override protected void runModuleCode(Context caller, Module module) {
        evaluate(module.code(), module, true);
    }

    public Context context() {
        var position = source().getPosition();
        // A console has no entity. Never attach a variable name to the shared null singleton.
        Value player = EntityValue.of(source().getEntity()).reboundedTo("p");
        // Function signatures and assignments look up the variable name on the value itself.
        return new Context(this)
            .with("p", (c, t) -> player)
            .with("x", (c, t) -> NumericValue.of(position.x).bindTo("x"))
            .with("y", (c, t) -> NumericValue.of(position.y).bindTo("y"))
            .with("z", (c, t) -> NumericValue.of(position.z).bindTo("z"));
    }

    public Value run(String code) { return evaluate(code, main, false); }

    // Functions saved in an app must see the invoker's dimension, even after a world change.
    static CommandSourceStack source() { return CALL.get().source; }
    static ServerLevel level() { return source().getLevel(); }

    private Value evaluate(String code, Module module, boolean file) {
        ExecutionBudget.size(code.length());
        Expression expression = new Expression(code);
        expression.asAModule(module);
        if (file) expression.asATextSource();
        expression.addContextFunction("print", 1, (c, t, args) -> {
            Call call = CALL.get();
            if (++call.prints > 32) throw new InternalExpressionException("Too many print calls");
            String text = display(args.getFirst().getString());
            call.source.sendSuccess(() -> Component.literal(text), false);
            return args.getFirst();
        });
        WorldAccess.apply(expression);
        EnvironmentAccess.apply(expression);
        BlockIterators.apply(expression);
        EntityAccess.apply(expression);
        InventoryAccess.apply(expression);
        ScoreboardAccess.apply(expression);
        var result = expression.executeAndEvaluate(context(), GeneralCompatConfig.scriptsOptimization,
            Expression.LoadOverride.DEFAULT, GeneralCompatConfig.scriptsDebugging ? LOG::info : null);
        if (file && module == main) root = result.getRight();
        return result.getLeft();
    }

    public static String display(String text) {
        return text.length() > 1024 ? text.substring(0, 1023) + "…" : text;
    }
}
