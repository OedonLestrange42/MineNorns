package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.agent.Duplex;
import dev.minenorns.agent.Dolores;
import dev.minenorns.agent.Memory;
import dev.minenorns.agent.Surroundings;
import dev.minenorns.brain.Brain;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** Server adapter for an agent. Only this adapter may perform physical actions. */
public final class NornEntity extends PathfinderMob {
    private static final EntityDataAccessor<String> SKIN =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> TALKING =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> FROZEN =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.BOOLEAN);
    /** Only a visible gesture is shared with spectators, never the project or its location. */
    public enum Gesture { NONE, SHADE, INSPECT, REACH, WATCH }
    private static final Gesture[] GESTURES = Gesture.values();
    private static final EntityDataAccessor<Byte> GESTURE =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.BYTE);
    private int speechTicks;
    private final Duplex duplex = new Duplex();
    private final Sleep sleep = new Sleep();
    private long awakeUntil;
    private UUID profile;
    private Norn bound;
    private int nextLine;
    private Point walkingTo;
    private BlockPos hitch;
    private Presence presence;
    private long nextSense;
    private long lastHurtTick = Long.MIN_VALUE;

    public NornEntity(EntityType<? extends NornEntity> type, Level level) {
        super(type, level);
        setPersistenceRequired();
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder data) {
        super.defineSynchedData(data);
        data.define(SKIN, "steve");
        data.define(TALKING, false);
        data.define(FROZEN, false);
        data.define(GESTURE, (byte) 0);
    }

    public String skin() { return entityData.get(SKIN); }
    public boolean isTalking() { return entityData.get(TALKING); }
    public boolean isFrozen() { return entityData.get(FROZEN); }
    public Gesture gesture() { return GESTURES[entityData.get(GESTURE)]; }

    /** May also be called on the server for directed scenes with recorded dialogue. */
    public void setTalkingFor(int ticks) {
        speechTicks = Math.max(0, ticks);
        entityData.set(TALKING, speechTicks > 0);
    }

    @Override
    public void tick() {
        super.tick();
        if (speechTicks > 0 && --speechTicks == 0) entityData.set(TALKING, false);
        if (duplex.active() && level() instanceof ServerLevel level) Conversation.advance(level, this);
        if (level() instanceof ServerLevel level && presence != null) {
            Gesture gesture = restingAtNight() || !isAlive() ? Gesture.NONE : presence.gesture(level.getGameTime());
            if (gesture != gesture()) entityData.set(GESTURE, (byte) gesture.ordinal());
        }
    }

    Norn norn() { return bound; }
    UUID profile() { return profile; }
    Presence presence() { return presence; }
    Duplex duplex() { return duplex; }
    Agent agent() {
        ServerLevel server = (ServerLevel) level();
        return Roster.of(server).agent(profile, server.getOverworldClockTime(), server.getGameTime());
    }

    boolean allowHurtReaction(long now) {
        if (lastHurtTick != Long.MIN_VALUE && now - lastHurtTick < 40) return false;
        lastHurtTick = now;
        return true;
    }

    Point point() {
        var pos = blockPosition();
        return new Point(pos.getX(), pos.getY(), pos.getZ());
    }

    void bind(Norn norn) {
        if (duplex.active()) Conversation.interrupt(this);
        if (bound != null) wakeUpNow();
        profile = norn.id();
        bound = norn;
        nextSense = 0;
        presence = new Presence(this);
        entityData.set(SKIN, norn.skin());
        setCustomName(Component.literal(norn.name()));
        setCustomNameVisible(true);
        getNavigation().stop();
        walkingTo = null;
        nextLine = 0;
    }

    boolean restingAtNight() { return hasPose(Pose.SLEEPING); }

    void wakeUpNow() {
        sleep.wake(this);
        walkingTo = null;
    }

    void relocate(Point p) {
        wakeUpNow();
        dismountAtPost();
        getNavigation().stop();
        setDeltaMovement(Vec3.ZERO);
        resetFallDistance();
        teleportTo(p.x() + 0.5, p.y(), p.z() + 0.5);
        walkingTo = null;
    }

    @Override public boolean canUsePortal(boolean passengers) { return false; }
    @Override public boolean canBeLeashed() { return false; }

    @Override
    protected void customServerAiStep(ServerLevel level) {
        super.customServerAiStep(level);
        if (bound != null && tickCount % 5 != 0) {
            if (!restingAtNight()) presence.track(level.getGameTime());
            return;
        }
        Roster roster = Roster.of(level);
        Roster.Row row = roster.get(profile);
        // A move/revival may have replaced this incarnation while its chunk was unloaded.
        if (row == null || !getUUID().equals(row.actor()) || !row.norn().alive()) {
            wakeUpNow();
            discard();
            return;
        }
        if (bound != row.norn()) bind(row.norn());
        // Retire any in-flight mounted sequence from an earlier save.
        if (isPassenger()) dismountAtPost();
        Agent agent = agent();
        Mind mind = agent.mind();
        long now = level.getGameTime();
        double nearest = Double.POSITIVE_INFINITY;
        ServerPlayer nearestPlayer = null;
        for (ServerPlayer player : level.players()) {
            if (!player.isSpectator() && player.isAlive()) {
                double d2 = distanceToSqr(player);
                if (d2 < nearest) {
                    nearest = d2;
                    nearestPlayer = player;
                }
            }
        }
        entityData.set(FROZEN, mind.frozen());
        Mind.Heard heard = mind.heard(now);
        ServerPlayer speaker = nearestPlayer;
        UUID listening = agent.dolores().listener(now);
        if (listening == null && heard != null && heard.addressed() && now - heard.tick() <= 100)
            listening = heard.speakerId();
        if (listening != null && level.getPlayerByUUID(listening) instanceof ServerPlayer addressed
                && !addressed.isSpectator() && addressed.isAlive() && distanceToSqr(addressed) <= 256) speaker = addressed;
        var scene = Situation.scene(level, this,
                speaker != null && distanceToSqr(speaker) <= 144 && hasLineOfSight(speaker) ? speaker : null,
                nearest <= 24 * 24);
        if (!mind.frozen() && (now >= nextSense || agent.surroundings() == Surroundings.EMPTY)) {
            agent.surroundings(Perception.sense(level, this));
            nextSense = now + 80;
        }
        boolean late = Dolores.late(scene.clock()) && now >= awakeUntil && !mind.frozen()
                && !agent.surroundings().danger() && agent.fear() < 50;
        Sleep.Phase phase = sleep.tick(this, level, late);
        if (phase != Sleep.Phase.AWAKE) {
            if (duplex.active() || isTalking()) Conversation.interrupt(this);
            boolean asleep = phase == Sleep.Phase.SLEEPING;
            walkingTo = null;
            agent.dolores().suspend(scene.clock(), asleep, false);
            agent.metabolism(scene, asleep);
        } else {
            agent.metabolism(scene, false);
            var motion = agent.dolores().tick(scene, new PhysicalChoices(level, this, scene, row.state()),
                    duplex.active() || isTalking());
            if (motion.watch()) presence.listen(speaker, now, 12);
            if (motion.goal() == null || !walkSafely(level, motion.goal())) {
                if (motion.goal() != null) agent.dolores().blocked(now);
                getNavigation().stop();
                walkingTo = null;
            }
            presence.track(now);
        }
        roster.put(new Roster.Row(bound, getUUID(), point(), row.state(), row.revision()));
    }

    /** Recheck loaded terrain and the entire remaining path, including any vanilla re-path. */
    private boolean walkSafely(ServerLevel level, Point target) {
        return walkSafely(level, target, false);
    }

    boolean reachable(ServerLevel level, Point target) {
        return point().equals(target) || walkSafely(level, target, true);
    }

    private boolean walkSafely(ServerLevel level, Point target, boolean checkOnly) {
        long clock = level.getOverworldClockTime();
        if (isPassenger() || !Agent.inside(bound, clock, target) || !Ground.safe(level, target)) return false;
        var navigation = getNavigation();
        boolean start = !target.equals(walkingTo) || navigation.isDone();
        var path = start ? pathTowards(level, target, clock, checkOnly) : navigation.getPath();
        if (path == null || !path.canReach()) return false;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            var pos = path.getNodePos(i);
            Point node = new Point(pos.getX(), pos.getY(), pos.getZ());
            if (!Agent.inside(bound, clock, node) || !Ground.inside(level, node)
                    || !level.getChunkSource().hasChunk(node.x() >> 4, node.z() >> 4)) return false;
        }
        if (checkOnly) return true;
        walkingTo = target;
        return !start || navigation.moveTo(path, 0.88);
    }

    /** A pin can be further than vanilla's search radius. Walk one loaded leg at
     * a time. The next leg is planned only once this one is complete. */
    private net.minecraft.world.level.pathfinder.Path pathTowards(ServerLevel level, Point target, long clock,
                                                                boolean checkOnly) {
        var here = point();
        var end = new BlockPos(target.x(), target.y(), target.z());
        if (!Perception.loaded(level, blockPosition(), end)) return null;
        double distance = here.distance(target);
        if (distance <= 32 || checkOnly) return getNavigation().createPath(end, 0);
        double dx = (target.x() - here.x()) / distance, dz = (target.z() - here.z()) / distance;
        double dy = (target.y() - here.y()) / distance;
        var goals = new java.util.HashSet<BlockPos>();
        for (int length : new int[]{24, 18}) for (int offset : new int[]{0, -3, 3}) {
            int x = (int)Math.round(here.x() + length * dx - offset * dz);
            int z = (int)Math.round(here.z() + length * dz + offset * dx);
            int y = (int)Math.round(here.y() + length * dy);
            for (int shift : new int[]{0, 1, -1, 2, -2, 3, -3, 4, -4}) {
                var sample = new Point(x, y + shift, z);
                if (sample.distance(target) + 6 < distance && Agent.inside(bound, clock, sample)
                        && Ground.safe(level, sample)) {
                    goals.add(new BlockPos(x, sample.y(), z));
                    break;
                }
            }
        }
        return goals.isEmpty() ? null : getNavigation().createPath(goals, 0);
    }

    @Override
    public void die(DamageSource source) {
        if (level() instanceof ServerLevel level) {
            wakeUpNow();
            if (duplex.active()) Conversation.interrupt(this);
            Roster roster = Roster.of(level);
            Roster.Row row = roster.get(profile);
            if (row != null && getUUID().equals(row.actor())) {
                Brain brain = new Brain(row.state());
                brain.reset();
                roster.put(new Roster.Row(row.norn().withLife(false), null, point(), brain.state(), row.revision() + 1));
            }
        }
        super.die(source);
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        boolean hurt = super.hurtServer(level, source, amount);
        if (hurt && isAlive()) {
            wakeUpNow();
            awakeUntil = level.getGameTime() + 160;
            if (source.getEntity() instanceof ServerPlayer player) Conversation.hurt(level, this, player);
            else if (bound != null) agent().dolores().blocked(level.getGameTime());
        }
        return hurt;
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer serverPlayer && bound != null) {
            if (player.isShiftKeyDown()) Editor.open(serverPlayer, profile);
            else Conversation.touch(serverPlayer.level(), this, serverPlayer);
        }
        return InteractionResult.SUCCESS;
    }

    void speakNext(ServerPlayer player) {
        if (bound == null) return;
        if (!bound.dialogue().isEmpty()) {
            player.sendSystemMessage(say(bound.dialogue().get(nextLine), nextLine, player));
            nextLine = (nextLine + 1) % bound.dialogue().size();
        } else {
            player.sendOverlayMessage(getName());
        }
    }

    Component say(String text, int index, ServerPlayer listener) {
        Agent agent = agent();
        long now = level().getGameTime();
        agent.mind().spoke(index, now);
        if (index >= 0 && listener != null) {
            agent.observe(listener.getUUID(), listener.getScoreboardName(), Memory.Event.SPOKE, text, now);
        } else {
            // Keep improvised lines in this exchange only. They are not durable facts.
            agent.mind().remember(listener == null ? null : listener.getUUID(), now, "You said “" + text + "”");
        }
        setTalkingFor(Math.clamp(12 + text.length(), 22, 110));
        return Component.literal("<" + bound.name() + "> " + text);
    }

    private void dismountAtPost() {
        var mount = getVehicle();
        stopRiding();
        if (hitch != null && mount instanceof AbstractHorse horse && !horse.isLeashed()
                && horse.position().distanceToSqr(Vec3.atCenterOf(hitch)) <= 5.5 * 5.5
                && level().getBlockState(hitch).is(BlockTags.FENCES)) {
            horse.getNavigation().stop();
            horse.setLeashedTo(LeashFenceKnotEntity.getOrCreateKnot(level(), hitch), true);
        }
        hitch = null;
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput out) {
        super.addAdditionalSaveData(out);
        if (profile != null) out.putString("MineNornsProfile", profile.toString());
        if (hitch != null && isPassenger()) out.store("MineNornsHitch", BlockPos.CODEC, hitch);
    }

    @Override
    protected void readAdditionalSaveData(ValueInput in) {
        super.readAdditionalSaveData(in);
        in.getString("MineNornsProfile").ifPresent(value -> profile = UUID.fromString(value));
        hitch = in.read("MineNornsHitch", BlockPos.CODEC).orElse(null);
    }
}
