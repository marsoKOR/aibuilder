package dev.aibuilder;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AiBuilderMod implements ModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("aibuilder");
    private static final String DEMO = """
        {"ops":[
        {"block":"cobblestone","from":[0,0,0],"to":[6,0,6]},
        {"block":"oak_planks","from":[0,1,0],"to":[6,3,6],"hollow":true},
        {"block":"air","from":[1,1,1],"to":[5,3,5]},
        {"block":"oak_log","from":[0,1,0],"to":[0,3,0]},
        {"block":"oak_log","from":[6,1,0],"to":[6,3,0]},
        {"block":"oak_log","from":[0,1,6],"to":[0,3,6]},
        {"block":"oak_log","from":[6,1,6],"to":[6,3,6]},
        {"block":"glass_pane","from":[0,2,3]},
        {"block":"glass_pane","from":[6,2,3]},
        {"block":"oak_door[facing=north,half=lower]","from":[3,1,6]},
        {"block":"oak_door[facing=north,half=upper]","from":[3,2,6]},
        {"block":"spruce_planks","from":[0,4,0],"to":[6,4,6]},
        {"block":"spruce_slab","from":[1,5,1],"to":[5,5,5]},
        {"block":"torch","from":[3,1,3]}
        ]}""";

    private BuildJob job;     // running build
    private BuildJob last;    // kept for undo
    private int generation;   // bumps on stop, so a late AI reply is ignored
    private boolean thinking;
    private CommandSourceStack owner;

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
            Commands.literal("aibuild")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("demo").executes(this::demo))
                .then(Commands.literal("stop").executes(this::stop))
                .then(Commands.literal("undo").executes(this::undo))
                .then(Commands.literal("make")
                    .then(Commands.argument("prompt", StringArgumentType.greedyString()).executes(this::make)))));

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (job != null && job.tick()) {
                say(owner, "Finished: placed " + job.placedCount() + " of " + job.total
                    + " blocks (" + job.skipped + " skipped).");
                job = null;
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            generation++;
            if (job != null) job.remove();
            job = null;
            last = null;
            thinking = false;
        });
    }

    private record Site(ServerLevel level, BlockPos position, Direction facing) {
        static Site of(CommandSourceStack source) {
            return new Site(source.getLevel(), BlockPos.containing(source.getPosition()),
                Direction.fromYRot(source.getRotation().y));
        }
    }

    private int make(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (busy(source)) return 0;
        Config config = config(source);
        if (config == null) return 0;
        String prompt = StringArgumentType.getString(context, "prompt");
        Site site = Site.of(source);
        MinecraftServer server = source.getServer();
        int mine = ++generation;
        thinking = true;
        say(source, "Designing \"" + prompt + "\"... this can take a minute or two.");
        try {
            AiClient.design(config, prompt)
                .thenApply(Blueprint::parse)
                .whenComplete((blueprint, error) -> server.execute(() -> {
                    if (mine != generation) return;
                    thinking = false;
                    if (error != null) fail(source, error);
                    else start(source, config, blueprint, site);
                }));
        } catch (RuntimeException e) { // bad URL or key in the config
            thinking = false;
            fail(source, e);
        }
        return 1;
    }

    private int demo(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (busy(source)) return 0;
        Config config = config(source);
        if (config == null) return 0;
        start(source, config, Blueprint.parse(DEMO), Site.of(source));
        return 1;
    }

    private void start(CommandSourceStack source, Config config, Blueprint blueprint, Site site) {
        // The blueprint's front is south (+z); turn it to face back towards the player.
        Rotation rotation = switch (site.facing) {
            case SOUTH -> Rotation.CLOCKWISE_180;
            case EAST -> Rotation.CLOCKWISE_90;
            case WEST -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
        int distance = Math.max(blueprint.width(), blueprint.depth()) / 2 + 4;
        BlockPos origin = site.position.relative(site.facing, distance);
        BuildJob next = new BuildJob(site.level, config, blueprint, origin, rotation);
        next.spawn(source.getServer());
        job = next;
        last = next;
        owner = source;
        say(source, "[v1.1.0] " + config.builderName + " is building " + next.total + " blocks. Reach: "
            + (config.reach <= 0 ? "unlimited" : config.reach + " blocks"));
    }

    private int stop(CommandContext<CommandSourceStack> context) {
        generation++;
        thinking = false;
        if (job != null) job.remove();
        job = null;
        say(context.getSource(), "Stopped.");
        return 1;
    }

    private int undo(CommandContext<CommandSourceStack> context) {
        if (last == null) {
            say(context.getSource(), "Nothing to undo.");
            return 0;
        }
        stop(context);
        last.undo();
        last = null;
        say(context.getSource(), "Removed the last build.");
        return 1;
    }

    private boolean busy(CommandSourceStack source) {
        if (job == null && !thinking) return false;
        source.sendFailure(Component.literal("Already working. Use /aibuild stop first."));
        return true;
    }

    private Config config(CommandSourceStack source) {
        try {
            return Config.load(FabricLoader.getInstance().getConfigDir().resolve("aibuilder.json"));
        } catch (Exception e) {
            fail(source, e);
            return null;
        }
    }

    private static void fail(CommandSourceStack source, Throwable error) {
        Throwable cause = error.getCause() != null ? error.getCause() : error;
        LOG.warn("Build failed", cause);
        source.sendFailure(Component.literal("Build failed: " + cause.getMessage()));
    }

    private static void say(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
    }
}
