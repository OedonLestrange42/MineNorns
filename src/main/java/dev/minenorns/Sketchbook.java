package dev.minenorns;

import dev.minenorns.agent.Deeds;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.model.Point;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.Optional;

/** Finish a field study as a vanilla locked map, safe to carry or hang in a frame. */
final class Sketchbook {
    private Sketchbook() {}

    static Optional<Deeds.Result> draw(ServerLevel level, NornEntity host, Place place) {
        if (!host.isAlive() || host.level() != level || place == null || place.site() == null
                || place.point() == null || host.point().distance(place.point()) > 1
                || !Perception.valid(level, host, place)) return Optional.empty();
        var subject = switch (place.site()) {
            case OUTLOOK -> Pastoral.Subject.LANDSCAPE;
            case TREES -> Pastoral.Subject.TREES;
            case WATER -> Pastoral.Subject.WATER;
            case FLOWERS -> Pastoral.Subject.FLOWERS;
            default -> null;
        };
        if (subject == null) return Optional.empty();
        long clock = level.getOverworldClockTime();
        byte[] pixels = Pastoral.paint(subject, place.source(), clock, level.isRainingAt(host.blockPosition()));
        // A drawing does not track a player's movements or encode a location marker.
        var canvas = MapItemSavedData.createFresh(0, 0, (byte) 0, false, false, level.dimension()).locked();
        System.arraycopy(pixels, 0, canvas.colors, 0, pixels.length);
        canvas.setDirty();
        var id = level.getFreeMapId();
        var painting = new ItemStack(Items.FILLED_MAP);
        painting.set(DataComponents.MAP_ID, id);
        painting.set(DataComponents.CUSTOM_NAME, Component.literal("《" + subject.title + "》 · Dolores"));
        var drop = new ItemEntity(level, host.getX(), host.getY() + .35, host.getZ(), painting, 0, .10, 0);
        drop.setDefaultPickUpDelay();
        if (!level.addFreshEntity(drop) || drop.isRemoved()) return Optional.empty();
        level.setMapData(id, canvas);
        var p = drop.blockPosition();
        return Optional.of(new Deeds.Result(Deeds.Kind.PAINT,
                new Point(p.getX(), p.getY(), p.getZ()), subject.key, 1, false));
    }
}
