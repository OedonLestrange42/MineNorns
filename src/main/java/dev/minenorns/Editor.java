package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.agent.NetworkRules;
import dev.minenorns.model.Edit;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.Level;

import java.util.Set;
import java.util.UUID;

/** All mutations run on the game server thread, including single-player edits. */
final class Editor {
    private static final Set<String> ACTIONS = Set.of("create", "save", "move", "delete", "network", "atlas");
    private static final String DOLORES_ONLY = "minenorns.msg.doloresOnly";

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
        if (!allowed(player)) return;
        if (player.level().dimension() != Level.OVERWORLD) {
            player.sendSystemMessage(Component.translatable(DOLORES_ONLY));
            return;
        }
        reply(player, selected, "", false);
    }

    private static void reply(ServerPlayer player, UUID selected, String message, boolean rejected) {
        if (!ServerPlayNetworking.canSend(player, Packets.Reply.TYPE)) return;
        var level = player.level();
        var roster = Roster.of(level);
        var snapshot = new Packets.Snapshot(roster.entries(level), selected, message, rejected, roster.editorAtlas());
        ServerPlayNetworking.send(player, new Packets.Reply(Packets.JSON.toJson(snapshot)));
    }

    static void handle(ServerPlayer player, Edit edit) {
        if (!allowed(player)) return;
        if (edit != null && "refresh".equals(edit.action())) {
            open(player, null);
            return;
        }
        String result = apply(player.level(), edit);
        boolean success = switch (result) {
            case "created", "saved", "deleted", "network.saved", "atlas.saved" -> true;
            default -> false;
        };
        var id = edit == null || edit.norn() == null || result.equals("deleted") ? null : edit.norn().id();
        if (edit != null && edit.network() != null) id = edit.network().id();
        reply(player, id, result.startsWith("minenorns.") ? result : "minenorns.msg." + result,
                !success && !result.equals("stale") && !result.equals("missing"));
    }

    static String apply(ServerLevel level, Edit edit) {
        if (edit == null || edit.action() == null || !ACTIONS.contains(edit.action())) return "invalid";
        if ("network".equals(edit.action())) {
            var update = edit.network();
            if (update == null || update.id() == null || edit.norn() != null || edit.atlas() != null) return "invalid";
            if (level.dimension() != Level.OVERWORLD) return DOLORES_ONLY;
            var roster = Roster.of(level);
            var row = roster.get(update.id());
            if (row == null || row.revision() != edit.revision()) return "network.stale";
            try {
                roster.agent(update.id(), level.getOverworldClockTime(), level.getGameTime())
                        .dolores().editNetwork(update);
                return "network.saved";
            } catch (NetworkRules.Invalid error) {
                return error.getMessage();
            }
        }
        if (edit.network() != null) return "invalid";
        if (level.dimension() != Level.OVERWORLD) return DOLORES_ONLY;
        var roster = Roster.of(level);
        Norn norn = edit.norn();
        if ("atlas".equals(edit.action())) {
            if (norn != null || edit.atlas() == null || edit.revision() != 0) return "invalid";
            if (roster.size() != 0) return "atlas.stale";
            String problem = checkPlaces(level, roster, edit);
            if (!problem.isEmpty()) return problem;
            roster.atlas.commit(null, edit.atlas());
            return "atlas.saved";
        }
        if (norn == null || norn.id() == null) return "invalid";
        if (!DoloresProfile.matches(norn.name())) return DOLORES_ONLY;
        Roster.Row old = roster.get(norn.id());
        boolean create = edit.action().equals("create");
        if (create) {
            if (old != null || edit.revision() != 0) return "stale";
            if (roster.size() != 0) return DOLORES_ONLY;
        } else {
            if (old == null) return "missing";
            if (old.revision() != edit.revision()) return "stale";
        }

        boolean delete = edit.action().equals("delete");
        if (!create && !delete) norn = edit.preservingBriefOf(old.norn());
        String problem = Packets.validate(norn);
        if (!problem.isEmpty()) return problem;
        NornEntity entity = create ? null : old.loaded(level);
        if (delete) {
            if (edit.atlas() != null) return "invalid";
            if (entity != null) dismiss(entity);
            roster.remove(norn.id());
            return "deleted";
        }
        problem = checkPlaces(level, roster, edit);
        if (!problem.isEmpty()) return problem;
        norn = DoloresProfile.profile(norn);
        if (!Ground.inside(level, norn.home())
                || norn.route().stream().anyMatch(stop -> !Ground.inside(level, stop.point())))
            return "bounds";

        boolean move = norn.alive() && (create || !old.norn().alive() || edit.action().equals("move"));
        if (move && !Ground.safe(level, norn.home())) return "blocked";
        Point position = create || move ? norn.home() : entity == null ? old.position() : entity.point();
        UUID actor = create ? null : old.actor();
        if (!norn.alive()) {
            if (entity != null) dismiss(entity);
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
        roster.put(new Roster.Row(norn, actor, position, new Brain().state(), edit.revision() + 1));
        roster.atlas.commit(norn, edit.atlas());
        return create ? "created" : "saved";
    }

    private static String checkPlaces(ServerLevel level, Roster roster, Edit edit) {
        var changes = edit.atlas();
        if (changes != null) {
            String problem = Packets.validate(edit);
            if (!problem.isEmpty()) return problem;
            for (var p : changes.places()) if (!Ground.inside(level, p.point())) return "bounds";
        }
        return roster.atlas.check(edit.norn(), changes);
    }

    private static void dismiss(NornEntity entity) {
        if (entity.norn() != null) Conversation.interrupt(entity);
        // A bed can be occupied as soon as the chunk loads, before the first bind.
        entity.wakeUpNow();
        entity.discard();
    }
}
