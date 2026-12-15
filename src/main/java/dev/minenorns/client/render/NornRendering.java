package dev.minenorns.client.render;

import dev.minenorns.MineNorns;
import dev.minenorns.NornEntity;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.LinkedHashMap;
import java.util.Map;

/** Resolves both dashboard portraits and in-world characters from the same client resources. */
public final class NornRendering {
    private static final Map<String, PlayerSkin> BUILT_INS = Map.of(
            "steve", preset("wide/steve"),
            "alex", preset("slim/alex"),
            "ari", preset("wide/ari"),
            "efe", preset("slim/efe"),
            "kai", preset("wide/kai"),
            "makena", preset("wide/makena"),
            "noor", preset("slim/noor"),
            "sunny", preset("wide/sunny"),
            "zuri", preset("slim/zuri"));
    private static final PlayerSkin FALLBACK = BUILT_INS.get("steve");
    private static final LinkedHashMap<String, PlayerSkin> PACK_SKINS = new LinkedHashMap<>();

    private NornRendering() {}

    // The replacement EntityRenderers.register is private when compiling without Loom.
    @SuppressWarnings("deprecation")
    public static void register() {
        EntityRendererRegistry.register(MineNorns.NORN, Renderer::new);
    }

    public static PlayerSkin forSkin(String skin) {
        if (skin == null) return FALLBACK;
        PlayerSkin preset = BUILT_INS.get(skin);
        if (preset != null) return preset;
        if (skin.startsWith("@")) {
            // The online roster owns skin loading and privacy settings. Never request a supplied URL.
            var connection = Minecraft.getInstance().getConnection();
            var player = connection == null ? null : connection.getPlayerInfoIgnoreCase(skin.substring(1));
            return player == null ? FALLBACK : player.getSkin();
        }
        if (!skin.endsWith(".png") || skin.indexOf(':') < 1) return FALLBACK;
        PlayerSkin resolved = PACK_SKINS.computeIfAbsent(skin, NornRendering::packSkin);
        if (PACK_SKINS.size() > 256) PACK_SKINS.pollFirstEntry();
        return resolved;
    }

    private static PlayerSkin preset(String path) {
        return texture(Identifier.withDefaultNamespace("entity/player/" + path));
    }

    private static PlayerSkin packSkin(String key) {
        Identifier file = Identifier.tryParse(key);
        if (file == null || !file.getPath().startsWith("textures/") || key.contains("..")
                || key.contains("/./") || key.contains("//") || file.getNamespace().equals(".")) return FALLBACK;
        if (Minecraft.getInstance().getResourceManager().getResource(file).isEmpty()) return FALLBACK;
        return texture(file.withPath(path -> path.substring("textures/".length(), path.length() - 4)));
    }

    private static PlayerSkin texture(Identifier asset) {
        boolean slim = ("/" + asset.getPath()).contains("/slim/");
        return PlayerSkin.insecure(new ClientAsset.ResourceTexture(asset), null, null,
                slim ? PlayerModelType.SLIM : PlayerModelType.WIDE);
    }

    // In 26.3 the dispatcher submits AvatarRenderState to the vanilla player renderer, which
    // selects wide/slim geometry and draws the outer skin layers. Extract movement as a mob.
    private static final class Renderer extends HumanoidMobRenderer<NornEntity, AvatarRenderState, PlayerModel> {
        Renderer(EntityRendererProvider.Context context) {
            super(context, new PlayerModel(context.bakeLayer(ModelLayers.PLAYER), false), 0.5f);
            PACK_SKINS.clear(); // Renderer providers run again after resource pack changes.
        }

        @Override
        public AvatarRenderState createRenderState() {
            return new AvatarRenderState();
        }

        @Override
        public void extractRenderState(NornEntity entity, AvatarRenderState state, float partialTick) {
            super.extractRenderState(entity, state, partialTick);
            state.id = entity.getId();
            state.skin = forSkin(entity.skin());
            state.showCape = false;
        }

        @Override
        public Identifier getTextureLocation(AvatarRenderState state) {
            return state.skin.body().texturePath();
        }
    }
}
