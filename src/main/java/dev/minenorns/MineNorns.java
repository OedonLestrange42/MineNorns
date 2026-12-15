package dev.minenorns;

import dev.minenorns.jev.JevClient;
import dev.minenorns.model.Edit;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.Locale;

public final class MineNorns implements ModInitializer {
    private static final ResourceKey<EntityType<?>> KEY =
            ResourceKey.create(Registries.ENTITY_TYPE, id("norn"));
    public static final EntityType<NornEntity> NORN = Registry.register(BuiltInRegistries.ENTITY_TYPE, KEY,
            EntityType.Builder.of(NornEntity::new, MobCategory.CREATURE)
                    .sized(0.6f, 1.8f).eyeHeight(1.62f).noSummon().noLootTable()
                    .clientTrackingRange(10).build(KEY));

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("minenorns", path);
    }

    @Override
    public void onInitialize() {
        Jev.init();
        FabricDefaultAttributeRegistry.register(NORN, Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20).add(Attributes.MOVEMENT_SPEED, 0.28)
                .add(Attributes.FOLLOW_RANGE, 40));
        Packets.register();
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> Jev.clear());
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String content = message.signedContent();
            sender.level().getServer().execute(() -> Conversation.chat(sender, content));
        });
        ServerPlayNetworking.registerGlobalReceiver(Packets.Watch.TYPE, (request, context) -> {
            var player = context.player();
            if (!Editor.allowed(player) || !ServerPlayNetworking.canSend(player, Packets.Activity.TYPE)) return;
            var row = Roster.of(player.level()).get(request.id());
            if (row == null) return;
            var entry = row.snapshot(player.level());
            ServerPlayNetworking.send(player, new Packets.Activity(request.id(), entry.revision(),
                    entry.activeNode(), entry.phase(), entry.position()));
        });
        ServerPlayNetworking.registerGlobalReceiver(Packets.Request.TYPE, (request, context) -> {
            var player = context.player();
            if (!Editor.allowed(player)) return;
            Edit edit;
            try {
                edit = Packets.JSON.fromJson(request.json(), Edit.class);
            } catch (RuntimeException malformed) {
                edit = null;
            }
            Editor.handle(player, edit);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) ->
                dispatcher.register(Commands.literal("minenorns")
                        .executes(context -> {
                            Editor.open(context.getSource().getPlayerOrException(), null);
                            return 1;
                        })
                        .then(Commands.literal("jev").executes(context -> {
                            ServerPlayer player = context.getSource().getPlayerOrException();
                            if (!Editor.allowed(player)) return 0;
                            JevClient client = Jev.client();
                            var server = player.level().getServer();
                            client.ping().thenAccept(ok -> server.execute(() -> {
                                if (player.isRemoved()) return;
                                if (ok) {
                                    player.sendSystemMessage(Component.translatable("minenorns.msg.jev.online",
                                            client.config().url(), client.decisions(),
                                            String.format(Locale.ROOT, "%.1f", client.avgMs())));
                                } else {
                                    player.sendSystemMessage(Component.translatable("minenorns.msg.jev.offline",
                                            client.config().url()));
                                }
                            }));
                            return 1;
                        }))));
    }
}
