package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.jev.JevClient;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Handles player chat, right-click interaction, and hurt reactions using Jev. */
final class Conversation {
    private static final Set<String> CONVERSATIONAL = Set.of("heard", "sense", "reply", "choose");

    enum Kind { CHAT, TOUCH, HURT }

    private Conversation() {}

    static void chat(ServerPlayer sender, String text) {
        if (sender.isRemoved() || !sender.isAlive() || text == null || text.isBlank()) return;
        ServerLevel level = sender.level();
        int radius = Jev.client().config().hearingRadius();
        List<NornEntity> nearby = level.getEntitiesOfClass(NornEntity.class,
                sender.getBoundingBox().inflate(radius),
                e -> e.isAlive() && e.norn() != null && e.profile() != null
                        && e.distanceToSqr(sender) <= (double) radius * radius);
        if (nearby.isEmpty()) return;

        long now = level.getGameTime();
        if (Editor.canEdit(sender)) {
            if (text.equalsIgnoreCase("freeze all motor functions")) {
                for (NornEntity e : nearby) {
                    Jev.mind(e.profile()).setImpulse(
                            new Mind.ImpulseSpec(Brain.Impulse.Kind.PAUSE, sender.getUUID(), null, now + 400));
                }
                return;
            }
            if (text.equalsIgnoreCase("bring yourself back online")) {
                for (NornEntity e : nearby) Jev.mind(e.profile()).clearImpulse();
                return;
            }
        }

        String speaker = sender.getScoreboardName();
        String memoryLine = speaker + " said: \"" + text + "\"";
        for (NornEntity e : nearby) {
            Mind mind = Jev.mind(e.profile());
            mind.remember(now, memoryLine);
            mind.hear(sender.getUUID(), speaker, text, now);
        }

        nearby.sort(Comparator.comparingDouble(e -> e.distanceToSqr(sender)));
        String lower = text.toLowerCase(Locale.ROOT);
        NornEntity addressee = nearby.stream()
                .filter(e -> lower.contains(e.norn().name().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseGet(() -> nearby.stream()
                        .filter(e -> e.distanceToSqr(sender) <= 36.0)
                        .findFirst()
                        .orElse(null));
        if (addressee != null && !hasConversationalTree(addressee.norn())) {
            converse(level, addressee, sender, Kind.CHAT, text);
        }
    }

    private static boolean hasConversationalTree(Norn norn) {
        return norn.tree().stream().anyMatch(n -> CONVERSATIONAL.contains(n.kind()));
    }

    static void touch(ServerLevel level, NornEntity entity, ServerPlayer player) {
        if (entity.profile() == null || entity.norn() == null) return;
        Jev.mind(entity.profile()).remember(level.getGameTime(), player.getScoreboardName() + " came up to talk to you");
        converse(level, entity, player, Kind.TOUCH, "");
    }

    static void hurt(ServerLevel level, NornEntity entity, ServerPlayer player) {
        if (entity.profile() == null || entity.norn() == null) return;
        long now = level.getGameTime();
        if (!entity.allowHurtReaction(now)) return;
        Jev.mind(entity.profile()).remember(now, player.getScoreboardName() + " hurt you");
        converse(level, entity, player, Kind.HURT, "");
    }

    private static void converse(ServerLevel level, NornEntity entity, ServerPlayer player, Kind kind, String spokenText) {
        Norn norn = entity.norn();
        if (norn == null || entity.profile() == null) return;
        Mind mind = Jev.mind(entity.profile());
        JevClient client = Jev.client();
        if (mind.conversing() || !client.available()) {
            if (kind == Kind.TOUCH) entity.speakNext(player);
            return;
        }
        mind.conversing(true);

        Roster.Row row = Roster.of(level).get(entity.profile());
        Brain.State brainState = row != null ? row.state() : new Brain().state();
        String state = Situation.describe(level, entity, norn, brainState, mind);
        String pName = player.getScoreboardName();

        CompletableFuture<Integer> replyFut = replyDecision(client, state, pName, norn.dialogue(), kind, spokenText);
        List<String> reactOptions = List.of(
                "Carry on with what you were doing",
                "Stop and turn to face " + pName + " for a moment",
                "Walk over to " + pName,
                "Back away from " + pName
        );
        CompletableFuture<Integer> reactFut = client.decide(state, "How do you react to " + pName + "?", reactOptions)
                .thenApply(Conversation::argmax);

        CompletableFuture<Void> combined = CompletableFuture.allOf(replyFut, reactFut);
        if (kind == Kind.TOUCH) {
            combined = combined.orTimeout(1500, TimeUnit.MILLISECONDS);
        }

        combined.whenComplete((ignored, err) -> level.getServer().execute(() -> {
            mind.conversing(false);
            if (!entity.isAlive() || entity.isRemoved() || entity.norn() == null) return;
            if (err != null) {
                if (kind == Kind.TOUCH && player.isAlive() && !player.isRemoved()) {
                    entity.speakNext(player);
                }
                return;
            }

            long now = level.getGameTime();
            int linePick = replyFut.join();
            List<String> lines = entity.norn().dialogue();
            if (linePick >= 0 && linePick < lines.size() && now >= mind.speechAfter()) {
                Component speech = entity.dialogue(linePick);
                for (ServerPlayer listener : level.players()) {
                    if (entity.distanceToSqr(listener) <= 16.0 * 16.0) {
                        listener.sendSystemMessage(speech);
                    }
                }
                mind.remember(now, "You said: \"" + lines.get(linePick) + "\"");
                mind.speechAfter(now + 40);
            }

            int reactPick = reactFut.join();
            switch (reactPick) {
                case 1 -> {
                    mind.setImpulse(new Mind.ImpulseSpec(Brain.Impulse.Kind.PAUSE, player.getUUID(), null, now + 100));
                    if (player.isAlive() && !player.isRemoved()) {
                        entity.getLookControl().setLookAt(player);
                    }
                }
                case 2 -> mind.setImpulse(new Mind.ImpulseSpec(Brain.Impulse.Kind.APPROACH, player.getUUID(), null, now + 160));
                case 3 -> {
                    double dx = entity.getX() - player.getX();
                    double dz = entity.getZ() - player.getZ();
                    double len = Math.hypot(dx, dz);
                    if (len < 0.01) {
                        dx = 1.0;
                        dz = 0.0;
                        len = 1.0;
                    }
                    int tx = (int) Math.round(entity.getX() + (dx / len) * 8.0);
                    int tz = (int) Math.round(entity.getZ() + (dz / len) * 8.0);
                    Point away = new Point(tx, entity.blockPosition().getY(), tz);
                    mind.setImpulse(new Mind.ImpulseSpec(Brain.Impulse.Kind.AVOID, player.getUUID(), away, now + 100));
                }
                default -> { /* Carry on */ }
            }
        }));
    }

    private static CompletableFuture<Integer> replyDecision(JevClient client, String state, String pName,
                                                            List<String> dialogue, Kind kind, String spokenText) {
        if (dialogue.isEmpty()) return CompletableFuture.completedFuture(-1);
        if (kind == Kind.TOUCH && dialogue.size() == 1) return CompletableFuture.completedFuture(0);

        List<String> options = new ArrayList<>(dialogue.size() + 1);
        options.addAll(dialogue);
        if (kind != Kind.TOUCH) options.add("Say nothing");

        String question = switch (kind) {
            case CHAT -> pName + " just said to you: \"" + spokenText + "\". Which reply fits best?";
            case TOUCH -> pName + " walks up to you and wants to talk. Which line do you say?";
            case HURT -> pName + " just hit you. What do you say?";
        };

        return client.decide(state, question, options).thenApply(probs -> {
            int best = argmax(probs);
            if (kind != Kind.TOUCH && best == options.size() - 1) return -1;
            return best;
        });
    }

    private static int argmax(double[] probs) {
        int best = 0;
        for (int i = 1; i < probs.length; i++) {
            if (probs[i] > probs[best]) best = i;
        }
        return best;
    }
}
