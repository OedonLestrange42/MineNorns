package dev.minenorns;

import dev.minenorns.api.NornEvents;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** A normal pathfinding mob. Only the server runs the tree and owns dialogue and schedules. */
public final class NornEntity extends PathfinderMob {
    private static final EntityDataAccessor<String> SKIN =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.STRING);
    private UUID profile;
    private Norn bound;
    private int nextLine;
    private Point walkingTo;
    private long lastHurtTick = Long.MIN_VALUE;

    public NornEntity(EntityType<? extends NornEntity> type, Level level) {
        super(type, level);
        setPersistenceRequired();
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new LookAtPlayerGoal(this, Player.class, 7.0f));
        goalSelector.addGoal(2, new RandomLookAroundGoal(this));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder data) {
        super.defineSynchedData(data);
        data.define(SKIN, "steve");
    }

    public String skin() { return entityData.get(SKIN); }
    Norn norn() { return bound; }
    UUID profile() { return profile; }

    boolean allowHurtReaction(long now) {
        if (now - lastHurtTick < 40) return false;
        lastHurtTick = now;
        return true;
    }

    Point point() {
        var pos = blockPosition();
        return new Point(pos.getX(), pos.getY(), pos.getZ());
    }

    void bind(Norn norn) {
        profile = norn.id();
        bound = norn;
        entityData.set(SKIN, norn.skin());
        setCustomName(Component.literal(norn.name()));
        setCustomNameVisible(true);
        getNavigation().stop();
        walkingTo = null;
        nextLine = 0;
    }

    void relocate(Point p) {
        stopRiding();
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
        if (bound != null && tickCount % 5 != 0) return;
        Roster roster = Roster.of(level);
        Roster.Row row = roster.get(profile);
        // A move/revival may have replaced this incarnation while its chunk was unloaded.
        if (row == null || !getUUID().equals(row.actor()) || !row.norn().alive()) {
            discard();
            return;
        }
        if (bound != row.norn()) bind(row.norn());
        Brain brain = new Brain(row.state());
        Mind mind = Jev.mind(profile);
        mind.sync(Math.floorDiv(level.getOverworldClockTime(), Brain.DAY_TICKS));
        double nearest = Double.POSITIVE_INFINITY;
        if (!bound.tree().isEmpty() || bound.event().enabled() && bound.event().radius() > 0) {
            for (ServerPlayer player : level.players()) {
                if (!player.isSpectator() && player.isAlive()) nearest = Math.min(nearest, distanceToSqr(player));
            }
        }
        Oracle oracle = (k, q, o) -> mind.ask(k, q, o, level.getGameTime(),
                () -> Situation.describe(level, this, bound, row.state(), mind), Jev.client());
        Brain.Impulse impulse = Jev.impulse(level, this, mind);
        Brain.Step step = brain.tick(bound, point(), level.getOverworldClockTime(), level.getGameTime(),
                Math.sqrt(nearest), level.isRaining(),
                () -> NornEvents.ALLOW_EXCURSION.invoker().allow(level, this, bound), oracle, impulse);
        if (step.line() > 0 && step.line() <= bound.dialogue().size()) {
            String lineText = bound.dialogue().get(step.line() - 1);
            mind.remember(level.getGameTime(), "You said: \"" + lineText + "\"");
            Component speech = dialogue(step.line() - 1);
            for (ServerPlayer player : level.players()) {
                if (distanceToSqr(player) <= 16 * 16) player.sendSystemMessage(speech);
            }
        }
        switch (step.action()) {
            case IDLE -> {
                getNavigation().stop();
                walkingTo = null;
            }
            case WANDER -> {
                if (walkingTo != null) getNavigation().stop();
                walkingTo = null;
                if (getNavigation().isDone() && getRandom().nextInt(18) == 0) {
                    var point = LandRandomPos.getPos(this, 9, 4);
                    if (point != null) getNavigation().moveTo(point.x, point.y, point.z, 0.85);
                }
            }
            case WALK -> {
                Point target = step.target();
                if (!target.equals(walkingTo) || getNavigation().isDone() && tickCount % 20 == 0) {
                    getNavigation().moveTo(target.x() + 0.5, target.y(), target.z() + 0.5, 1.0);
                    walkingTo = target;
                }
            }
            case CORRECT -> {
                getNavigation().stop();
                Point target = Ground.landing(level, step.target());
                if (target == null && !step.target().equals(bound.home())) {
                    target = Ground.landing(level, bound.home());
                    if (target != null) brain.reset();
                }
                if (target != null) relocate(target);
            }
        }
        roster.put(new Roster.Row(bound, getUUID(), point(), brain.state(), row.revision()));
        if (row.state().phase() != step.phase()) {
            NornEvents.PHASE_CHANGED.invoker().changed(level, this, bound, row.state().phase(), step.phase());
        }
    }

    @Override
    public void die(DamageSource source) {
        if (level() instanceof ServerLevel level) {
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
        if (hurt && source.getEntity() instanceof ServerPlayer player) {
            Conversation.hurt(level, this, player);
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
            player.sendSystemMessage(dialogue(nextLine));
            nextLine = (nextLine + 1) % bound.dialogue().size();
        } else {
            player.sendOverlayMessage(getName());
        }
    }

    Component dialogue(int index) {
        return Component.literal("<" + bound.name() + "> " + bound.dialogue().get(index));
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput out) {
        super.addAdditionalSaveData(out);
        if (profile != null) out.putString("MineNornsProfile", profile.toString());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput in) {
        super.readAdditionalSaveData(in);
        in.getString("MineNornsProfile").ifPresent(value -> profile = UUID.fromString(value));
    }
}
