package dev.aibuilder;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Drives one mannequin through one blueprint, one server tick at a time. */
public final class BuildJob {
    private static final Set<String> BANNED = Set.of("tnt", "lava", "water", "fire", "soul_fire",
        "command_block", "chain_command_block", "repeating_command_block", "structure_block",
        "jigsaw", "bedrock", "barrier", "end_portal", "nether_portal", "spawner", "trial_spawner");
    private static final double REACH = 4.5;
    // Send to clients without neighbour shape updates, so half-built doors do not pop off.
    private static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private record Step(BlockPos pos, BlockState state) {}

    private final ServerLevel level;
    private final Config config;
    private final UUID id = UUID.randomUUID();
    private final Deque<Step> todo = new ArrayDeque<>();
    private final List<BlockPos> placed = new ArrayList<>();
    private final Deque<PathFinder.Cell> path = new ArrayDeque<>();
    private final Random random = new Random();

    private Vec3 position;
    private float yaw, pitch, bodyYaw;
    private double speed;
    private int wait = 20;
    private int missing;
    private boolean planned;
    private Vec3 flyTarget;
    private Vec3 glance;
    public int skipped;
    public final int total;

    public BuildJob(ServerLevel level, Config config, Blueprint blueprint, BlockPos origin, Rotation rotation) {
        this.level = level;
        this.config = config;
        for (Blueprint.Entry e : blueprint.blocks()) {
            BlockState state = parse(e.state());
            if (state == null) {
                skipped++;
                continue;
            }
            // Centre the footprint on x/z, then turn it so the front faces the player.
            BlockPos local = new BlockPos(e.x() - blueprint.width() / 2, e.y(), e.z() - blueprint.depth() / 2);
            todo.add(new Step(origin.offset(local.rotate(rotation)), state.rotate(rotation)));
        }
        total = todo.size();
        int back = Math.max(blueprint.width(), blueprint.depth()) / 2 + 2;
        BlockPos start = origin.offset(new BlockPos(0, 0, back).rotate(rotation));
        position = new Vec3(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
    }

    private static BlockState parse(String text) {
        try {
            BlockState state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
            String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            return state.isAir() || BANNED.contains(name) ? null : state;
        } catch (CommandSyntaxException e) {
            return null;
        }
    }

    public void spawn(MinecraftServer server) {
        long hi = id.getMostSignificantBits(), lo = id.getLeastSignificantBits();
        String name = clean(config.builderName, "[^A-Za-z0-9_ ]");
        String skin = clean(config.skin, "[^A-Za-z0-9_]");
        String nbt = "{UUID:[I;" + (int) (hi >> 32) + "," + (int) hi + "," + (int) (lo >> 32) + "," + (int) lo + "],"
            + "NoGravity:1b,Invulnerable:1b,hide_description:1b,CustomNameVisible:1b,CustomName:\"" + name + "\""
            + (skin.isEmpty() ? "" : ",profile:\"" + skin + "\"") + "}";
        server.getCommands().performPrefixedCommand(
            server.createCommandSourceStack().withLevel(level).withSuppressedOutput(),
            "summon minecraft:mannequin " + position.x + " " + position.y + " " + position.z + " " + nbt);
    }

    private static String clean(String text, String illegal) {
        return text == null ? "" : text.replaceAll(illegal, "");
    }

    public void remove() {
        Entity entity = level.getEntity(id);
        if (entity != null) entity.discard();
    }

    public int placedCount() { return placed.size(); }

    /** Returns true when the job is over. */
    public boolean tick() {
        Entity entity = level.getEntity(id);
        if (!(entity instanceof LivingEntity body)) {
            // Give the entity a few seconds to appear; give up if it is gone.
            return ++missing > 100;
        }
        missing = 0;
        Step step = todo.peek();
        if (step == null) {
            finish();
            body.discard();
            return true;
        }
        if (!level.isLoaded(step.pos)) return false;

        if (!planned) plan(step);

        boolean walking = !path.isEmpty() || flyTarget != null;
        if (walking) {
            walk();
            Vec3 next = nextPoint();
            lookAt(next == null ? Vec3.atCenterOf(step.pos) : next.add(0, 1.4, 0), 14);
            body.setPose(Pose.STANDING);
        } else {
            speed = 0;
            ItemStack held = new ItemStack(step.state.getBlock());
            if (!ItemStack.isSameItem(body.getItemBySlot(EquipmentSlot.MAINHAND), held)) {
                body.setItemSlot(EquipmentSlot.MAINHAND, held);
                wait = Math.max(wait, 4 + random.nextInt(5));
            }
            lookAt(glance != null ? glance : Vec3.atCenterOf(step.pos), 22);
            if (wait > 0) {
                wait--;
            } else {
                place(body, step);
            }
        }
        apply(body);
        return false;
    }

    private void place(LivingEntity body, Step step) {
        todo.poll();
        planned = false;
        glance = null;
        BlockState existing = level.getBlockState(step.pos);
        if (level.isOutsideBuildHeight(step.pos) || !existing.canBeReplaced()) {
            skipped++; // never overwrite what is already there
            return;
        }
        body.swing(InteractionHand.MAIN_HAND, true);
        level.setBlock(step.pos, step.state, PLACE_FLAGS);
        SoundType sound = step.state.getSoundType();
        level.playSound(null, step.pos, sound.getPlaceSound(), SoundSource.BLOCKS,
            (sound.getVolume() + 1f) / 2f, sound.getPitch() * 0.8f);
        placed.add(step.pos);

        int min = Math.max(1, config.minTicksPerBlock);
        int max = Math.max(min, config.maxTicksPerBlock);
        wait = min + random.nextInt(max - min + 1);
        if (random.nextInt(35) == 0) { // stop to look over the work or at a nearby player
            wait += 20 + random.nextInt(30);
            Player player = level.getNearestPlayer(position.x, position.y, position.z, 12, false);
            glance = player != null && random.nextBoolean()
                ? player.getEyePosition()
                : position.add(random.nextInt(9) - 4, 2, random.nextInt(9) - 4);
        }
    }

    private void plan(Step step) {
        planned = true;
        path.clear();
        flyTarget = null;
        Vec3 target = Vec3.atCenterOf(step.pos);
        if (canWorkFrom(position, step.pos, target)) return;

        PathFinder.Cell start = new PathFinder.Cell((int) Math.floor(position.x),
            (int) Math.floor(position.y + 0.01), (int) Math.floor(position.z));
        List<PathFinder.Cell> spots = new ArrayList<>();
        for (int dx = -3; dx <= 3; dx++)
            for (int dz = -3; dz <= 3; dz++)
                for (int dy = -4; dy <= 2; dy++) {
                    PathFinder.Cell c = new PathFinder.Cell(step.pos.getX() + dx, step.pos.getY() + dy, step.pos.getZ() + dz);
                    if (standable(c) && canWorkFrom(centre(c), step.pos, target)) spots.add(c);
                }
        spots.sort(Comparator.comparingDouble((PathFinder.Cell c) -> c.distance(start)));
        for (int i = 0; i < Math.min(3, spots.size()); i++) {
            List<PathFinder.Cell> found = PathFinder.find(this::standable, start, spots.get(i), 1500);
            if (found != null) {
                path.addAll(found);
                return;
            }
        }
        // Nothing reachable on foot (a roof, say): fly there like a creative-mode player.
        Vec3 away = position.subtract(target).multiply(1, 0, 1);
        away = away.lengthSqr() < 0.01 ? new Vec3(1, 0, 0) : away.normalize();
        flyTarget = target.add(away.scale(2)).add(0, 0.5, 0);
    }

    private boolean canWorkFrom(Vec3 feet, BlockPos block, Vec3 target) {
        boolean insideBlock = Math.abs(feet.x - target.x) < 0.8 && Math.abs(feet.z - target.z) < 0.8
            && block.getY() > feet.y - 1 && block.getY() < feet.y + 1.8;
        return !insideBlock && feet.add(0, 1.62, 0).distanceTo(target) <= REACH;
    }

    private boolean standable(PathFinder.Cell c) {
        BlockPos feet = new BlockPos(c.x(), c.y(), c.z());
        return level.isLoaded(feet) && empty(feet) && empty(feet.above()) && !empty(feet.below());
    }

    private boolean empty(BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    private static Vec3 centre(PathFinder.Cell c) {
        return new Vec3(c.x() + 0.5, c.y(), c.z() + 0.5);
    }

    private Vec3 nextPoint() {
        if (!path.isEmpty()) return centre(path.peek());
        return flyTarget;
    }

    private void walk() {
        Vec3 next = nextPoint();
        speed = Math.min(0.21, speed + 0.035); // ease into a normal walking pace
        Vec3 delta = next.subtract(position);
        double distance = delta.length();
        if (distance <= speed) {
            position = next;
            if (!path.isEmpty()) path.poll();
            else flyTarget = null;
            if (path.isEmpty() && flyTarget == null) wait = Math.max(wait, 3);
        } else {
            position = position.add(delta.scale(speed / distance));
        }
    }

    /** Turn the head gradually, with the body trailing behind it. */
    private void lookAt(Vec3 target, float maxTurn) {
        Vec3 d = target.subtract(position.add(0, 1.62, 0));
        float wantYaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float wantPitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        yaw += clamp(wrap(wantYaw - yaw) * 0.45f, maxTurn);
        pitch += clamp((wantPitch - pitch) * 0.45f, maxTurn);
        float lag = wrap(yaw - bodyYaw);
        if (speed > 0) bodyYaw += lag * 0.35f;
        else if (Math.abs(lag) > 40) bodyYaw += lag - Math.copySign(40, lag);
    }

    private static float clamp(float v, float limit) {
        return Math.max(-limit, Math.min(limit, v));
    }

    private static float wrap(float degrees) {
        float d = degrees % 360;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    private void apply(LivingEntity body) {
        body.setDeltaMovement(Vec3.ZERO);
        body.setPos(position.x, position.y, position.z);
        body.setYRot(yaw);
        body.setXRot(pitch);
        body.setYHeadRot(yaw);
        body.setYBodyRot(bodyYaw);
    }

    /** Connect fences, panes and stairs once everything is in place. */
    private void finish() {
        for (BlockPos pos : placed) {
            BlockState state = level.getBlockState(pos);
            BlockState updated = Block.updateFromNeighbourShapes(state, level, pos);
            if (!updated.isAir() && updated != state) level.setBlock(pos, updated, PLACE_FLAGS);
        }
    }

    /** Remove the blocks this job placed. */
    public void undo() {
        for (int i = placed.size() - 1; i >= 0; i--) {
            level.setBlock(placed.get(i), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), PLACE_FLAGS);
        }
        placed.clear();
    }
}
