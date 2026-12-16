package dev.minenorns;

import dev.minenorns.api.NornEvents;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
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
                isPassenger());
        Brain.Step step = brain.tick(bound, point(), level.getOverworldClockTime(), now,
                Math.sqrt(nearest), level.isRaining(),
                () -> NornEvents.ALLOW_EXCURSION.invoker().allow(level, this, bound), oracle, impulse, sense);
        if (step.line() > 0 && step.line() <= bound.dialogue().size()) {
            String lineText = bound.dialogue().get(step.line() - 1);
            mind.remember(now, "You said: \"" + lineText + "\"");
            Component speech = dialogue(step.line() - 1);
            for (ServerPlayer player : level.players()) {
                if (distanceToSqr(player) <= 16 * 16) player.sendSystemMessage(speech);
            }
        }
        if (step.effect() != null) {
            applyEffect(level, step.effect(), nearestPlayer);
        }
        Mob mover = getVehicle() instanceof Mob mount ? mount : this;
        double speed = mover == this ? 1.0 : 1.55;
        switch (step.action()) {
            case IDLE -> {
                mover.getNavigation().stop();
                walkingTo = null;
            }
            case WANDER -> {
                if (walkingTo != null) mover.getNavigation().stop();
                walkingTo = null;
                if (mover.getNavigation().isDone() && getRandom().nextInt(18) == 0) {
                    var point = LandRandomPos.getPos(mover instanceof PathfinderMob pm ? pm : this, 9, 4);
                    if (point != null) mover.getNavigation().moveTo(point.x, point.y, point.z, mover == this ? 0.85 : 1.15);
                }
            }
            case WALK -> {
                Point target = step.target();
                if (!target.equals(walkingTo) || mover.getNavigation().isDone() && tickCount % (mover == this ? 20 : 10) == 0) {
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
                        if (nearestPlayer != null) getLookControl().setLookAt(nearestPlayer, 30f, 30f);
                    }
                    case "crouch" -> {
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
                    double r = Math.max(1.0, effect.value());
                    AbstractHorse horse = level.getEntitiesOfClass(AbstractHorse.class, getBoundingBox().inflate(r),
                            h -> h.isAlive() && !h.isVehicle() && distanceToSqr(h) <= r * r)
                            .stream()
                            .min(Comparator.comparingDouble(this::distanceToSqr))
                            .orElse(null);
                    if (horse != null) {
                        if (horse.isLeashed()) horse.dropLeash();
                        horse.setTamed(true);
                        startRiding(horse, true, true);
                    }
                }
            }
            case "dismount" -> stopRiding();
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
    }

    @Override
    protected void readAdditionalSaveData(ValueInput in) {
        super.readAdditionalSaveData(in);
        in.getString("MineNornsProfile").ifPresent(value -> profile = UUID.fromString(value));
    }
}
