package dev.minenorns;

import dev.minenorns.api.NornEvents;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;

/** A normal pathfinding mob. Only the server runs the tree and owns dialogue and schedules. */
public final class NornEntity extends PathfinderMob {
    private static final EntityDataAccessor<String> SKIN =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> TALKING =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> FROZEN =
            SynchedEntityData.defineId(NornEntity.class, EntityDataSerializers.BOOLEAN);
    private int speechTicks;
    private boolean timedCrouch;
    private UUID profile;
    private Norn bound;
    private int nextLine;
    private Point walkingTo;
    private BlockPos hitch;
    private Presence presence;
    private final Roaming roaming = new Roaming();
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
    }

    public String skin() { return entityData.get(SKIN); }
    public boolean isTalking() { return entityData.get(TALKING); }
    public boolean isFrozen() { return entityData.get(FROZEN); }

    /** May also be called on the server for directed scenes with recorded dialogue. */
    public void setTalkingFor(int ticks) {
        speechTicks = Math.max(0, ticks);
        entityData.set(TALKING, speechTicks > 0);
    }

    @Override
    public void tick() {
        super.tick();
        if (speechTicks > 0 && --speechTicks == 0) entityData.set(TALKING, false);
    }

    Norn norn() { return bound; }
    UUID profile() { return profile; }
    Presence presence() { return presence; }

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
        profile = norn.id();
        bound = norn;
        presence = new Presence(this);
        roaming.reset();
        entityData.set(SKIN, norn.skin());
        setCustomName(Component.literal(norn.name()));
        setCustomNameVisible(true);
        getNavigation().stop();
        walkingTo = null;
        nextLine = 0;
    }

    void relocate(Point p) {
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
            presence.track(level.getGameTime());
            return;
        }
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
        long now = level.getGameTime();
        mind.sync(Math.floorDiv(level.getOverworldClockTime(), Brain.DAY_TICKS));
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
        Oracle oracle = (k, q, o) -> mind.ask(k, q, o, now,
                () -> Situation.describe(level, this, bound, row.state(), mind), Jev.client());
        Brain.Impulse impulse = Jev.impulse(level, this, mind);
        if (!bound.determined() && impulse != null && impulse.target() != null
                && !presence.habits.inside(impulse.target(), Math.min(bound.tolerance(), 14))) {
            impulse = null;
        }
        entityData.set(FROZEN, mind.frozen());
        Mind.Heard heard = mind.heard(now);
        Point playerPos = nearestPlayer == null ? null : new Point(
                nearestPlayer.blockPosition().getX(),
                nearestPlayer.blockPosition().getY(),
                nearestPlayer.blockPosition().getZ());
        Sense sense = new Sense(
                heard == null ? "" : heard.text(),
                heard == null ? Long.MAX_VALUE : now - heard.tick(),
                playerPos,
                (radius, query) -> playerHasItem(level, radius, query),
                isPassenger(), heard != null && heard.addressed(), mind.lastLine(),
                radius -> {
                    var horse = nearestHorse(level, radius);
                    if (horse == null) return null;
                    var pos = horse.blockPosition();
                    return new Sense.Horse(new Point(pos.getX(), pos.getY(), pos.getZ()), distanceTo(horse));
                });
        Brain.Step step = brain.tick(bound, point(), level.getOverworldClockTime(), now,
                Math.sqrt(nearest), level.isRaining(),
                () -> NornEvents.ALLOW_EXCURSION.invoker().allow(level, this, bound), oracle, impulse, sense);
        ServerPlayer speaker = nearestPlayer;
        if (heard != null && heard.addressed() && now - heard.tick() <= 100
                && level.getPlayerByUUID(heard.speakerId()) instanceof ServerPlayer addressed
                && addressed.isAlive() && distanceToSqr(addressed) <= 256) speaker = addressed;
        if (step.line() > 0 && step.line() <= bound.dialogue().size()) {
            String lineText = bound.dialogue().get(step.line() - 1);
            mind.remember(now, "You said: \"" + lineText + "\"");
            Component speech = dialogue(step.line() - 1);
            presence.listen(speaker, now, speechTicks);
            for (ServerPlayer player : level.players()) {
                if (distanceToSqr(player) <= 16 * 16) player.sendSystemMessage(speech);
            }
        }
        if (timedCrouch && !isFrozen() && (step.effect() == null || !step.effect().arg().equals("crouch"))) {
            setShiftKeyDown(false);
            setPose(Pose.STANDING);
            timedCrouch = false;
        }
        if (step.effect() != null) applyEffect(level, step.effect(), speaker);
        Mob mover = getVehicle() instanceof Mob mount ? mount : this;
        boolean everyday = impulse == null && step.effect() == null && step.line() == 0
                && (step.phase() == Brain.Phase.FREE || step.phase() == Brain.Phase.ROUTINE)
                && presence.habits.everyday(brain.state().activeNode());
        boolean displaced = everyday && step.phase() == Brain.Phase.FREE && step.action() == Brain.Action.IDLE
                && mover == this && !presence.habits.atAllowedStop(point());
        Brain.Action movement = displaced ? Brain.Action.WANDER : step.action();
        if (movement != Brain.Action.WANDER) roaming.reset();
        switch (movement) {
            case IDLE -> {
                mover.getNavigation().stop();
                walkingTo = null;
            }
            case WANDER -> {
                if (walkingTo != null) mover.getNavigation().stop();
                walkingTo = null;
                roaming.tick(level, this, mover, presence.habits);
            }
            case WALK -> {
                Point target = step.target();
                if (!target.equals(walkingTo) || mover.getNavigation().isDone() && tickCount % (mover == this ? 20 : 10) == 0) {
                    double speed = mover != this ? 1.55 : everyday ? presence.habits.pace(level.isRaining()) : 1.0;
                    mover.getNavigation().moveTo(target.x() + 0.5, target.y(), target.z() + 0.5, speed);
                    walkingTo = target;
                }
            }
            case CORRECT -> {
                mover.getNavigation().stop();
                Point target = Ground.landing(level, step.target());
                if (target == null && !step.target().equals(bound.home())) {
                    target = Ground.landing(level, bound.home());
                    if (target != null) brain.reset();
                }
                if (target != null) relocate(target);
            }
        }
        presence.decide(level, now, nearestPlayer, everyday && mover.getNavigation().isDone()
                && (step.action() == Brain.Action.IDLE || step.action() == Brain.Action.WANDER));
        presence.track(now);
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
        String text = bound.dialogue().get(index);
        Jev.mind(profile).spoke(index, level().getGameTime());
        setTalkingFor(Math.clamp(12 + text.length(), 22, 110));
        return Component.literal("<" + bound.name() + "> " + text);
    }

    private AbstractHorse nearestHorse(ServerLevel level, double radius) {
        return level.getEntitiesOfClass(AbstractHorse.class, getBoundingBox().inflate(radius),
                        h -> h.isAlive() && !h.isBaby() && !h.isVehicle() && distanceToSqr(h) <= radius * radius
                                && h.getOwnerReference() == null
                                && (!h.isLeashed() || h.getLeashHolder() instanceof LeashFenceKnotEntity)
                                && hasLineOfSight(h))
                .stream().min(Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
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

    private void applyEffect(ServerLevel level, Brain.Effect effect, ServerPlayer nearestPlayer) {
        switch (effect.kind()) {
            case "hold" -> setItemSlot(EquipmentSlot.MAINHAND, parseItem(effect.arg()));
            case "drop" -> {
                ItemStack stack = parseItem(effect.arg());
                if (!stack.isEmpty()) {
                    swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
                    Vec3 dir = nearestPlayer != null
                            ? nearestPlayer.position().subtract(position()).multiply(1, 0, 1)
                            : getLookAngle().multiply(1, 0, 1);
                    if (dir.lengthSqr() < 1e-4) dir = new Vec3(0, 0, 1);
                    else dir = dir.normalize();
                    var item = new ItemEntity(level, getX(), getY() + 1.0, getZ(), stack,
                            dir.x * 0.22, 0.12, dir.z * 0.22);
                    item.setPickUpDelay(10);
                    level.addFreshEntity(item);
                }
            }
            case "emote" -> {
                switch (effect.arg()) {
                    case "swing" -> swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
                    case "face" -> {
                        presence.listen(nearestPlayer, level.getGameTime(), 24);
                    }
                    case "crouch" -> {
                        timedCrouch = effect.value() > 0;
                        setShiftKeyDown(true);
                        setPose(Pose.CROUCHING);
                    }
                    case "stand" -> {
                        setShiftKeyDown(false);
                        setPose(Pose.STANDING);
                    }
                }
            }
            case "mount" -> {
                if (!isPassenger()) {
                    AbstractHorse horse = nearestHorse(level, Math.min(2.2, effect.value()));
                    if (horse != null) {
                        var holder = horse.getLeashHolder();
                        horse.setTamed(true);
                        if (startRiding(horse, true, true)) {
                            hitch = holder instanceof LeashFenceKnotEntity knot ? knot.getPos() : null;
                            if (hitch != null) horse.removeLeash();
                        }
                    }
                }
            }
            case "dismount" -> dismountAtPost();
        }
    }

    private boolean playerHasItem(ServerLevel level, double radius, String query) {
        if (query == null || query.isBlank()) return false;
        String q = query.strip().toLowerCase(Locale.ROOT);
        double r2 = radius * radius;
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || !player.isAlive() || distanceToSqr(player) > r2) continue;
            if (matchesItem(player.getMainHandItem(), q) || matchesItem(player.getOffhandItem(), q)) return true;
            Inventory inv = player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                if (matchesItem(inv.getItem(i), q)) return true;
            }
        }
        return false;
    }

    private static boolean matchesItem(ItemStack stack, String query) {
        if (stack.isEmpty()) return false;
        if (stack.getHoverName().getString().toLowerCase(Locale.ROOT).contains(query)) return true;
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().toLowerCase(Locale.ROOT).contains(query);
    }

    private static ItemStack parseItem(String spec) {
        if (spec == null || spec.isBlank() || spec.equalsIgnoreCase("empty")) return ItemStack.EMPTY;
        int bar = spec.indexOf('|');
        String itemPart = (bar >= 0 ? spec.substring(0, bar) : spec).strip();
        String customName = bar >= 0 ? spec.substring(bar + 1).strip() : "";
        Identifier id = Identifier.tryParse(itemPart.contains(":") ? itemPart : "minecraft:" + itemPart);
        if (id == null) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(item);
        if (!customName.isEmpty()) stack.set(DataComponents.CUSTOM_NAME, Component.literal(customName));
        return stack;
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
