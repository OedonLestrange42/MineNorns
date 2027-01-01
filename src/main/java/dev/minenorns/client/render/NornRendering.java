package dev.minenorns.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.minenorns.MineNorns;
import dev.minenorns.NornEntity;
import dev.minenorns.NornEntity.Gesture;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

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
    private static final Map<NornEntity, Cue> CUES = new WeakHashMap<>();
    private static final Map<NornEntity, Performance> PERFORMANCES = new WeakHashMap<>();

    /** Interpolate locally. A long look costs two metadata changes, not a stream of pose packets. */
    private static final class Performance {
        private Gesture gesture = Gesture.NONE;
        private float start, last;

        void sample(NornModel.State state, Gesture next) {
            float t = state.ageInTicks;
            if (next != Gesture.NONE) {
                if (gesture != next || t < start || t - last > 8) start = t;
                last = t;
                gesture = next;
            } else if (t - last >= 8) gesture = Gesture.NONE;
            state.gesture = gesture;
            state.gestureAge = t - start;
            state.release = Math.clamp((t - last) / 8, 0f, 1f);
        }
    }

    private NornRendering() {}

    private record Cue(float speech, float nod, float reach, float ageInTicks) {}

    /**
     * Client thread only. Override one actor's performance until clearCue or unload.
     * Speech and main-hand reach run from 0 to 1. Nod runs from -1 (up) to 1 (down).
     * Ease nod and reach over several frames. Navigation and server state are untouched.
     */
    public static void cue(NornEntity actor, float speech, float nod, float reach) {
        cue(actor, speech, nod, reach, Float.NaN);
    }

    /** Sample the performance at a fractional 20 Hz timestamp for frame-accurate recording. */
    public static void cue(NornEntity actor, float speech, float nod, float reach, float ageInTicks) {
        CUES.put(actor, new Cue(Math.clamp(speech, 0f, 1f),
                Math.clamp(nod, -1f, 1f), Math.clamp(reach, 0f, 1f), ageInTicks));
    }

    public static void clearCue(NornEntity actor) {
        CUES.remove(actor);
    }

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

    // AvatarRenderState is redirected to the vanilla player renderer in 26.3.
    // A Norn-specific state keeps our model active without mixing into player code.
    private static final class Renderer extends HumanoidMobRenderer<NornEntity, NornModel.State, NornModel> {
        private final Renderer slimRenderer;

        Renderer(EntityRendererProvider.Context context) {
            this(context, false);
            PACK_SKINS.clear(); // Renderer providers run again after resource pack changes.
        }

        private Renderer(EntityRendererProvider.Context context, boolean slim) {
            super(context, new NornModel(slim), .5f);
            var armorLayers = slim ? ModelLayers.PLAYER_SLIM_ARMOR : ModelLayers.PLAYER_ARMOR;
            addLayer(new HumanoidArmorLayer<>(this, ArmorModelSet.bake(armorLayers, context.getModelSet(),
                    HumanoidModel<NornModel.State>::new), context.getEquipmentRenderer()));
            slimRenderer = slim ? null : new Renderer(context, true);
        }

        @Override
        public NornModel.State createRenderState() {
            return new NornModel.State();
        }

        @Override
        public void submit(NornModel.State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
            if (slimRenderer != null && state.skin.model() == PlayerModelType.SLIM) {
                slimRenderer.submit(state, stack, collector, camera);
            } else if (state.hasPose(Pose.SLEEPING)) {
                // A mob settles at the surface, so raise the centerline by half a torso.
                stack.pushPose();
                stack.translate(0, .125f, 0);
                super.submit(state, stack, collector, camera);
                stack.popPose();
            } else {
                super.submit(state, stack, collector, camera);
            }
        }

        @Override
        protected void scale(NornModel.State state, PoseStack stack) {
            stack.scale(.9375f, .9375f, .9375f); // Match the avatar renderer.
        }

        @Override
        protected HumanoidModel.ArmPose getArmPose(NornEntity entity, HumanoidArm arm) {
            var pose = super.getArmPose(entity, arm);
            return pose == HumanoidModel.ArmPose.EMPTY && !entity.getItemHeldByArm(arm).isEmpty()
                    ? HumanoidModel.ArmPose.ITEM : pose;
        }

        @Override
        public void extractRenderState(NornEntity entity, NornModel.State state, float partialTick) {
            super.extractRenderState(entity, state, partialTick);
            if (state.hasPose(Pose.SLEEPING) && state.bedOrientation == null) {
                // Vanilla uses eyeHeight - .1 as the distance from the feet to the
                // pillow. With no pillow, center the 1.875-block model on the actor.
                state.bedOrientation = entity.getDirection();
                state.eyeHeight = 1.0375f;
            }
            state.skin = forSkin(entity.skin());
            state.features = NornModel.Features.of(getTextureLocation(state));
            state.phase = Math.floorMod(entity.getUUID().hashCode(), 997);
            state.frozen = entity.isFrozen();
            Cue cue = CUES.get(entity);
            if (cue == null && !state.frozen && !entity.isTalking() && state.hasPose(Pose.STANDING)) {
                PERFORMANCES.computeIfAbsent(entity, ignored -> new Performance()).sample(state, entity.gesture());
            } else {
                PERFORMANCES.remove(entity);
                state.gesture = Gesture.NONE;
            }
            if (state.frozen) state.ageInTicks = 0;
            else if (cue != null && Float.isFinite(cue.ageInTicks())) state.ageInTicks = cue.ageInTicks();
            state.speech = cue == null ? (entity.isTalking() ? 1 : 0) : cue.speech();
            state.nod = cue == null ? 0 : cue.nod();
            state.reach = cue == null ? 0 : cue.reach();
            state.ride = 0;
            if (entity.getVehicle() instanceof AbstractHorse horse) {
                var gait = horse.walkAnimation;
                state.ride = .34f * gait.speed(partialTick) * (float) Math.sin(1.33f * gait.position(partialTick));
            }
            if (Minecraft.getInstance().gui.hud.isHidden()) state.nameTag = null;
        }

        @Override
        public Identifier getTextureLocation(NornModel.State state) {
            return state.skin.body().texturePath();
        }
    }
}
