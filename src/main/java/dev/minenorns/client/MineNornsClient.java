package dev.minenorns.client;

import dev.minenorns.MineNorns;
import dev.minenorns.Packets;
import dev.minenorns.client.render.NornRendering;
import dev.minenorns.client.ui.DashboardScreen;
import dev.minenorns.model.Edit;
import dev.minenorns.model.Atlas;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;

public final class MineNornsClient implements ClientModInitializer {
    private int watchTicks;

    @Override
    public void onInitializeClient() {
        NornRendering.register();
        KeyMapping key = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.minenorns.dashboard",
                InputConstants.KEY_N, KeyMapping.Category.register(MineNorns.id("main"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player != null && client.gui.screen() instanceof DashboardScreen screen
                    && ++watchTicks % 20 == 0 && ClientPlayNetworking.canSend(Packets.Watch.TYPE)) {
                var selected = screen.watching();
                if (selected != null) ClientPlayNetworking.send(new Packets.Watch(selected));
            }
            while (key.consumeClick()) {
                if (client.player != null && client.gui.screen() == null) send(new Edit("refresh", null, 0));
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(Packets.Activity.TYPE, (activity, context) -> {
            if (context.client().gui.screen() instanceof DashboardScreen screen)
                screen.updateActivity(activity);
        });
        ClientPlayNetworking.registerGlobalReceiver(Packets.Reply.TYPE, (packet, context) -> {
            var client = context.client();
            var data = Packets.JSON.fromJson(packet.json(), Packets.Snapshot.class);
            if (data.rejected() && client.gui.screen() instanceof DashboardScreen screen
                    && screen.reject(data.message())) return;
            var next = new DashboardScreen(data.entries(), data.selected(), data.message(),
                    MineNornsClient::send, data.atlas() == null ? Atlas.EMPTY : data.atlas());
            if ("minenorns.msg.network.saved".equals(data.message()) && client.gui.screen() instanceof DashboardScreen previous)
                next.showSavedNetwork(previous);
            client.gui.setScreen(next);
        });
    }

    private static void send(Edit edit) {
        if (ClientPlayNetworking.canSend(Packets.Request.TYPE))
            ClientPlayNetworking.send(new Packets.Request(Packets.JSON.toJson(edit)));
    }
}
