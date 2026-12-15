package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.model.Edit;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Rules;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.EntitySpawnReason;

import java.util.Set;
import java.util.UUID;

/** All mutations run on the game server thread, including single-player edits. */
final class Editor {
    private static final Set<String> ACTIONS = Set.of("create", "save", "move", "delete");
    private static final int MAX_NORNS = 32;

    private Editor() {}

    static boolean canEdit(ServerPlayer player) {
        return player.level().getServer().isSingleplayerOwner(player.nameAndId())
                || player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    static boolean allowed(ServerPlayer player) {
        if (canEdit(player)) return true;
        player.sendSystemMessage(Component.translatable("minenorns.msg.denied"));
        return false;
    }

    static void open(ServerPlayer player, UUID selected) {
        if (allowed(player)) reply(player, selected, "", false);
    }

    private static void reply(ServerPlayer player, UUID selected, String message, boolean rejected) {
        if (!ServerPlayNetworking.canSend(player, Packets.Reply.TYPE)) return;
        var level = player.level();
        var snapshot = new Packets.Snapshot(Roster.of(level).entries(level), selected, message, rejected);
        ServerPlayNetworking.send(player, new Packets.Reply(Packets.JSON.toJson(snapshot)));
    }

    static void handle(ServerPlayer player, Edit edit) {
        if (edit != null && "refresh".equals(edit.action())) {
            reply(player, null, "", false);
            return;
        }
        String result = apply(player.level(), edit);
        boolean success = switch (result) {
            case "created", "saved", "deleted" -> true;
            default -> false;
        };
        var id = edit == null || edit.norn() == null || result.equals("deleted") ? null : edit.norn().id();
        reply(player, id, result.startsWith("minenorns.") ? result : "minenorns.msg." + result,
                !success && !result.equals("stale") && !result.equals("missing"));
    }

    static String apply(ServerLevel level, Edit edit) {
        if (edit == null || edit.action() == null || !ACTIONS.contains(edit.action())) return "invalid";
        Norn norn = edit.norn();
        String problem = Rules.validate(norn);
        if (!problem.isEmpty()) return problem;
        Roster roster = Roster.of(level);
        Roster.Row old = roster.get(norn.id());
        boolean create = edit.action().equals("create");
        if (create) {
            if (old != null || edit.revision() != 0) return "stale";
            if (roster.size() >= MAX_NORNS) return "full";
        } else {
            if (old == null) return "missing";
            if (old.revision() != edit.revision()) return "stale";
        }

        NornEntity entity = create ? null : old.loaded(level);
        if (edit.action().equals("delete")) {
            roster.remove(norn.id());
            if (entity != null) entity.discard();
            return "deleted";
        }
        if (!Ground.inside(level, norn.home()) || !Ground.inside(level, norn.event().destination())
                || norn.route().stream().anyMatch(stop -> !Ground.inside(level, stop.point()))
                || norn.tree().stream().anyMatch(node -> node.point() != null && !Ground.inside(level, node.point())))
            return "bounds";

        boolean move = norn.alive() && (create || !old.norn().alive() || edit.action().equals("move"));
        if (move && !Ground.safe(level, norn.home())) return "blocked";
        Brain brain = new Brain(create ? null : old.state());
        if (move || !norn.alive() || !samePlan(norn, old.norn())) brain.reset();
        Point position = create || move ? norn.home() : entity == null ? old.position() : entity.point();
        UUID actor = create ? null : old.actor();
        if (!norn.alive()) {
            if (entity != null) entity.discard();
            actor = null;
        } else if (entity == null && move) {
            entity = MineNorns.NORN.create(level, EntitySpawnReason.COMMAND);
            if (entity == null) return "unavailable";
            entity.bind(norn);
            entity.snapTo(position.x() + 0.5, position.y(), position.z() + 0.5);
            if (!level.addFreshEntity(entity)) return "unavailable";
            actor = entity.getUUID();
        } else if (entity != null) {
            entity.bind(norn);
            if (move) entity.relocate(position);
        }
        roster.put(new Roster.Row(norn, actor, position, brain.state(), edit.revision() + 1));
        return create ? "created" : "saved";
    }

    private static boolean samePlan(Norn a, Norn b) {
        return a.determined() == b.determined() && a.home().equals(b.home()) && a.route().equals(b.route())
                && a.tolerance() == b.tolerance() && a.event().equals(b.event()) && a.tree().equals(b.tree());
    }
}
