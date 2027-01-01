package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.agent.Call;
import dev.minenorns.agent.Context;
import dev.minenorns.agent.Deeds;
import dev.minenorns.agent.Duplex;
import dev.minenorns.agent.Roleplay;
import dev.minenorns.agent.Memory;
import dev.minenorns.brain.DialogueChoice;
import dev.minenorns.model.Point;
import dev.minenorns.jev.Mind;
import dev.minenorns.jev.JevClient.RoleRequest;
import dev.minenorns.jev.JevClient.Tool;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** User speech is evidence for an agent. Only an operator's original input can invoke an override. */
final class Conversation {

    private Conversation() {}

    private static NornEntity nearby(ServerPlayer player, int radius) {
        var level = player.level();
        var roster = Roster.of(level);
        var result = level.getEntitiesOfClass(NornEntity.class, player.getBoundingBox().inflate(radius),
                e -> e.isAlive() && e.norn() != null && e.profile() != null
                        && e.distanceToSqr(player) <= (double) radius * radius
                        && roster.get(e.profile()) != null && roster.get(e.profile()).loaded(level) == e);
        return result.isEmpty() ? null : result.getFirst();
    }

    static int inspect(ServerPlayer player) {
        if (!Editor.allowed(player)) return 0;
        NornEntity npc = nearest(player);
        if (npc == null) return 0;
        Agent a = npc.agent();
        var b = a.memory().bond(player.getUUID());
        player.sendSystemMessage(Component.translatable("minenorns.msg.mind", npc.norn().name(),
                a.mind().frozen() ? "FROZEN" : a.dolores().action(),
                a.traits().curiosity(), a.traits().sociability(),
                a.traits().confidence(), a.fatigue(), a.fear(), b.familiarity(), b.trust(), b.affection(), b.resentment(),
                a.memory().feeling(player.getUUID()), a.memory().snapshot().episodes().size()));
        player.sendSystemMessage(Component.translatable("minenorns.msg.needs", a.appetite().hunger(),
                a.want(npc.norn()), a.surroundings().summary()));
        var graph = a.networkView();
        player.sendSystemMessage(Component.translatable("minenorns.msg.learning", graph.action(),
                graph.nodes().size(), graph.edges().size(), graph.nights(), graph.grown(), graph.tuned(), graph.pruned()));
        // Expose the latest physical change in each category to the inspecting
        // operator. Keep gift ownership, conversations and training data private.
        var seen = java.util.EnumSet.noneOf(Deeds.Kind.class);
        for (var e : a.snapshot().pursuits().deeds().entries().reversed()) {
            var r = e.result();
            if (!seen.add(r.kind())) continue;
            var p = r.at();
            var description = switch (r.kind()) {
                case PAINT -> Component.translatable("minenorns.work.paint", drawing(r.item()));
                case REAP -> Component.translatable(r.replanted() ? "minenorns.work.replanted" : "minenorns.work.reap",
                        Component.translatable("block.minecraft." + r.item()), r.count(), e.dayCount());
                case SOW -> Component.translatable("minenorns.work.sow");
                case CLEAR -> Component.translatable("minenorns.work.clear");
                case PLANT -> Component.translatable("minenorns.work.plant");
            };
            player.sendSystemMessage(Component.translatable("minenorns.work.entry",
                    e.day() + 1, description, p.x(), p.y(), p.z()));
        }
        return 1;
    }

    private static String drawing(String key) {
        for (var subject : Pastoral.Subject.values()) if (subject.key.equals(key)) return subject.title;
        return key;
    }

    static int reset(ServerPlayer player) {
        if (!Editor.allowed(player)) return 0;
        NornEntity npc = nearest(player);
        if (npc == null) return 0;
        interrupt(npc);
        npc.agent().reset();
        Roster.of(player.level()).atlas.forget(npc.profile(), false);
        player.sendSystemMessage(Component.translatable("minenorns.msg.reset", npc.norn().name()));
        return 1;
    }

    private static NornEntity nearest(ServerPlayer player) {
        var host = nearby(player, 6);
        if (host != null) return host;
        player.sendSystemMessage(Component.translatable("minenorns.msg.nohost"));
        return null;
    }

    static void chat(ServerPlayer sender, String text) {
        if (sender.isRemoved() || !sender.isAlive() || text == null || text.isBlank()) return;
        var host = nearby(sender, Jev.client().config().hearingRadius());
        if (host == null) return;
        var agent = host.agent();
        Mind mind = agent.mind();
        long now = sender.level().getGameTime();
        if (Editor.canEdit(sender)) {
            if (text.equalsIgnoreCase("freeze all motor functions")) {
                agent.abort();
                mind.freeze(now + 400);
                interrupt(host);
                return;
            }
            if (text.equalsIgnoreCase("bring yourself back online")) {
                mind.clearImpulse();
                return;
            }
        }
        if (sender.isSpectator() || host.restingAtNight() || mind.frozen()) return;
        String words = Context.inline(text, 300);
        String name = host.norn().name();
        boolean named = DialogueChoice.address(words, List.of(name)) == 0;
        var call = Call.parse(text, named ? name : null);
        boolean busy = host.duplex().active() && !sender.getUUID().equals(host.duplex().turn().listener());
        boolean addressed = named || !busy && (host.duplex().active() || host.distanceToSqr(sender) <= 36
                || mind.recentTurn(sender.getUUID(), now) != Long.MIN_VALUE
                || call.group() && host.hasLineOfSight(sender));
        if (!addressed) return;
        if (call.action() == Call.Action.GATHER || call.action() == Call.Action.WAIT
                || call.action() == Call.Action.RELEASE) {
            boolean joined = !busy && respondToCall(sender, words, call, host, now);
            String key = switch (call.action()) {
                case RELEASE -> "released";
                case WAIT -> "waiting";
                default -> "gathering";
            };
            sender.sendOverlayMessage(Component.translatable("minenorns.msg.call." + key, joined ? 1 : 0, joined ? 0 : 1));
            return;
        }
        agent.observe(sender.getUUID(), sender.getScoreboardName(), Memory.Event.CHAT, words, now);
        host.presence().acknowledge(sender, now);
        mind.hear(sender.getUUID(), sender.getScoreboardName(), words, now, true);
        converse(sender.level(), host, sender, words, false);
    }

    /** Explicit calls use a bounded, reachable standing position. No model response can invoke them. */
    private static boolean respondToCall(ServerPlayer player, String words, Call call, NornEntity host, long now) {
        var level = player.level();
        var agent = host.agent();
        var policy = agent.dolores();
        if (call.action() == Call.Action.RELEASE) {
            if (!player.getUUID().equals(policy.listener(now))) return false;
            policy.release();
            return true;
        }
        if (!policy.willing(player.getUUID(), now) || agent.mind().impulse() != null || host.isPassenger() || agent.fear() >= 50
                || agent.surroundings().danger() || host.distanceToSqr(player) > 144 || !host.hasLineOfSight(player))
            return false;
        var scene = Situation.scene(level, host, player, true);
        Point spot = null;
        if (call.action() == Call.Action.GATHER && host.distanceToSqr(player) > 6.25) {
            spot = Call.spots(scene.person().point(), scene.here()).stream()
                    .filter(p -> Agent.inside(host.norn(), scene.clock(), p) && Ground.safe(level, p)).limit(4)
                    .filter(p -> host.reachable(level, p)).findFirst().orElse(null);
            if (spot == null) return false;
        }
        interrupt(host);
        agent.observe(player.getUUID(), player.getScoreboardName(), Memory.Event.CHAT, words, now);
        agent.mind().hear(player.getUUID(), player.getScoreboardName(), words, now, true);
        agent.mind().contact(player.getUUID(), now);
        host.presence().acknowledge(player, now);
        return policy.listen(scene, spot, 400);
    }

    static void touch(ServerLevel level, NornEntity entity, ServerPlayer player) {
        if (entity.norn() == null || entity.restingAtNight() || player.isSpectator() || entity.agent().mind().frozen()) return;
        long now = level.getGameTime();
        entity.presence().listen(player, now, 50);
        entity.agent().observe(player.getUUID(), player.getScoreboardName(), Memory.Event.TOUCH, "", now);
        converse(level, entity, player, "Hello.", true);
    }

    static void hurt(ServerLevel level, NornEntity entity, ServerPlayer player) {
        if (entity.norn() == null || !entity.isAlive() || entity.agent().mind().frozen()) return;
        long now = level.getGameTime();
        if (!entity.allowHurtReaction(now)) return;
        interrupt(entity);
        entity.agent().observe(player.getUUID(), player.getScoreboardName(), Memory.Event.HURT, "", now);
        entity.presence().listen(player, now, 25);
    }

    private static void converse(ServerLevel level, NornEntity entity, ServerPlayer player, String words, boolean touch) {
        Mind mind = entity.agent().mind();
        Duplex duplex = entity.duplex();
        long now = level.getGameTime();
        mind.contact(player.getUUID(), now);
        // Ordinary talk pauses a pursuit only while speech is actually in progress.
        // Explicit requests to wait or meet have their own bounded attention lease.
        if (!entity.isPassenger() && entity.hasLineOfSight(player)) entity.presence().listen(player, now, 18);
        silence(entity);
        if (touch && !Jev.client().roleplay() && !entity.norn().dialogue().isEmpty()) {
            duplex.cancel();
            entity.speakNext(player);
            return;
        }
        if (!touch && stopSpeaking(words, entity.norn().name())) {
            duplex.cancel();
            return;
        }
        duplex.receive(player.getUUID(), mind.generation(), now, words, touch, false);
    }

    private static boolean stopSpeaking(String words, String name) {
        String request = words.strip();
        if (request.regionMatches(true, 0, name, 0, name.length())) request = request.substring(name.length());
        return request.replaceAll("[\\p{P}\\s]+", " ").strip()
                .matches("(?i)stop|stop talking|be quiet|hold on|hush|别说了|安静|等一下");
    }

    private static void silence(NornEntity entity) {
        var speech = entity.duplex();
        if (speech.speaking() && entity.level() instanceof ServerLevel level
                && level.getPlayerByUUID(speech.turn().listener()) instanceof ServerPlayer listener)
            listener.sendOverlayMessage(Component.empty());
        entity.setTalkingFor(0);
    }

    static void interrupt(NornEntity entity) {
        silence(entity);
        entity.duplex().cancel();
    }

    /** Deliver one visible fragment at a time. All game access remains on this thread. */
    static void advance(ServerLevel level, NornEntity entity) {
        Duplex speech = entity.duplex();
        var turn = speech.turn();
        var row = Roster.of(level).get(entity.profile());
        long now = level.getGameTime();
        if (entity.restingAtNight() || row == null || row.loaded(level) != entity || entity.isRemoved() || !entity.isAlive()
                || row.norn() != entity.norn() || !(level.getPlayerByUUID(turn.listener()) instanceof ServerPlayer player)
                || !player.isAlive() || player.isRemoved() || player.isSpectator() || player.distanceToSqr(entity) > 256
                || now - turn.received() > 140 && !speech.speaking()) {
            interrupt(entity);
            return;
        }
        Agent agent = entity.agent();
        if (agent.mind().frozen() || turn.generation() != agent.mind().generation()) {
            interrupt(entity);
            return;
        }
        var frame = speech.advance(now, input -> respond(level, entity, agent, row, player, input));
        if (frame == null) {
            if (!speech.active() && !turn.words().isEmpty() && Jev.client().roleplay())
                player.sendOverlayMessage(Component.translatable("minenorns.msg.silent"));
            return;
        }
        if (frame.complete() != null) {
            var line = frame.complete();
            if (turn.words().isEmpty()) agent.dolores().spoke();
            player.sendOverlayMessage(Component.empty());
            player.sendSystemMessage(entity.say(line.text(), line.index(), player));
            agent.mind().answered(player.getUUID(), now, turn.words(), line.text());
            agent.mind().contact(player.getUUID(), now);
            entity.setTalkingFor(0);
            entity.presence().listen(player, now, 16);
        } else if (!frame.caption().isEmpty()) {
            entity.setTalkingFor(7);
            player.sendOverlayMessage(Component.literal("<" + entity.norn().name() + "> " + frame.caption()));
            if (now - turn.received() >= 50) entity.presence().listen(player, now, 14);
        } else {
            entity.setTalkingFor(0);
            player.sendOverlayMessage(entity.getName());
        }
    }

    private static CompletableFuture<Duplex.Line> respond(ServerLevel level, NornEntity entity, Agent agent,
                                                          Roster.Row row, ServerPlayer player, Duplex.Turn turn) {
        var client = Jev.client();
        String words = turn.words();
        var lines = entity.norn().dialogue();
        if (!words.isBlank()) {
            var history = agent.mind().conversation(player.getUUID(), level.getGameTime());
            var grounded = PlaceTalk.reply(Roster.of(level).atlas, entity.norn(), entity.point(), words,
                    history.isEmpty() ? "" : history.getLast().heard() + "\n" + history.getLast().said());
            if (grounded != null) return CompletableFuture.completedFuture(new Duplex.Line(grounded, -1));
        }
        if (client.roleplay()) {
            var role = agent.role();
            var scene = Situation.scene(level, entity, player, true);
            String state = Situation.describe(Context.Task.ROLE, level, entity, agent, row.state(), scene, words);
            if (!turn.interrupted().isEmpty()) state += "\n" + turn.interrupted();
            // Voluntary movement belongs to the semantic graph. Speech never executes a second plan.
            boolean greeting = words.isEmpty();
            var options = greeting ? List.of(
                    new Tool("idle", "Remain silent if inappropriate."),
                    new Tool("greet", "Greet the visitor."))
                    : List.of(Roleplay.CHAT);
            var request = client.roleplay(new RoleRequest(role.persona(), "", state,
                    greeting ? "" : player.getScoreboardName(), words, options));
            var response = request.thenApply(choice -> new Duplex.Line(choice.text(), -1, choice.tool()));
            response.whenComplete((line, error) -> {
                if (response.isCancelled()) request.cancel(true);
            });
            return response;
        }
        int index = DialogueChoice.pick(words, lines, agent.mind().lastLine());
        Duplex.Line fallback = index < 0 ? null : new Duplex.Line(lines.get(index), index);
        return CompletableFuture.completedFuture(fallback);
    }
}
