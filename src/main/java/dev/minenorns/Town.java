package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.agent.Society;
import dev.minenorns.agent.Society.Resident;
import dev.minenorns.agent.Surroundings;
import dev.minenorns.brain.Brain;
import dev.minenorns.jev.JevClient.PeerRequest;
import dev.minenorns.jev.JevClient.RoleResponse;
import dev.minenorns.model.Point;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** One level tick's view. No world or entity reference survives in a pending model request. */
final class Town implements Society.World {
    private final ServerLevel level;
    private final Map<UUID, NornEntity> actors = new HashMap<>();

    Town(ServerLevel level) { this.level = level; }

    void advance(Roster roster, Society society, Collection<Roster.Row> rows) {
        long now = level.getGameTime(), clock = level.getOverworldClockTime();
        var residents = new ArrayList<Resident>();
        for (var row : rows) {
            var npc = row.norn();
            if (!npc.alive()) continue;
            var host = row.loaded(level);
            boolean ticking = host != null && level.isPositionEntityTicking(host.blockPosition());
            if (ticking) actors.put(npc.id(), host);
            var phase = row.state().phase();
            boolean free = (phase == Brain.Phase.FREE || phase == Brain.Phase.ROUTINE)
                    && (npc.tree().isEmpty() || Jev.client().roleplay())
                    && (host == null || host.isAlive() && host.norn() == npc && !host.duplex().active()
                    && !host.isPassenger() && !host.isSleeping());
            var scene = new Agent.Scene(clock, now, ticking ? host.point() : row.position(), level.isRaining(), null, false);
            var agent = roster.agent(npc.id(), clock, now);
            if (!ticking) agent.surroundings(Surroundings.EMPTY);
            residents.add(new Resident(npc, agent, scene, ticking, free));
        }
        var client = Jev.client();
        society.tick(now, residents, this, client.roleplay() && client.available() ? client::intention : null);
    }

    @Override public boolean visible(Resident a, Resident b) {
        var first = actors.get(a.id());
        var second = actors.get(b.id());
        return Perception.loaded(level, first.blockPosition(), second.blockPosition())
                && first.hasLineOfSight(second) && second.hasLineOfSight(first);
    }

    @Override public boolean safe(Resident a, Point target, Surroundings.Place landmark) {
        return landmark == null ? Ground.safe(level, target)
                : target.equals(landmark.point()) && Perception.stillThere(level, landmark);
    }

    @Override public void say(Resident speaker, Resident listener, String line) {
        var host = actors.get(speaker.id());
        var other = actors.get(listener.id());
        long now = level.getGameTime();
        host.setTalkingFor(36);
        host.presence().facePeer(other, now, 40, false);
        other.presence().facePeer(host, now, 40, true);
        var speech = Component.literal("<" + speaker.npc().name() + " → " + listener.npc().name() + "> " + line);
        for (var player : level.players())
            if (player.distanceToSqr(host) <= 16 * 16) player.sendSystemMessage(speech);
    }

    @Override public void greet(Resident a, Resident b) {
        var first = actors.get(a.id());
        var second = actors.get(b.id());
        long now = level.getGameTime();
        first.presence().facePeer(second, now, 65, true);
        second.presence().facePeer(first, now + 7, 58, true);
    }

    @Override public CompletableFuture<RoleResponse> ask(PeerRequest request) {
        if (Jev.client().roleplay()) return Jev.client().peer(request);
        return CompletableFuture.failedFuture(new IllegalStateException("Local dialogue"));
    }
}
