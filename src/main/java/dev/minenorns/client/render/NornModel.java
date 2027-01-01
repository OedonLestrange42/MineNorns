package dev.minenorns.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.minenorns.NornEntity.Gesture;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.Set;

/** In-place acting layered on the vanilla player mesh. Never displaces an actor's feet. */
final class NornModel extends HumanoidModel<NornModel.State> {
    static final class State extends HumanoidRenderState {
        PlayerSkin skin;
        Features features;
        float phase, ride, speech, nod, reach;
        Gesture gesture = Gesture.NONE;
        float gestureAge, release;
        boolean frozen;
    }

    // Only these pack skins share the exact eyes, mouth, hair and hat UVs below.
    // Other resource packs and online skins retain their own full, unmodified faces.
    enum Features {
        DEFAULT, FACE, BRIM, HAIR;

        static Features of(Identifier file) {
            if (!file.getNamespace().equals("westworld")) return DEFAULT;
            return switch (file.getPath()) {
                case "textures/entity/sheriff.png", "textures/entity/roughneck.png",
                        "textures/entity/kid.png", "textures/entity/deputy.png" -> BRIM;
                case "textures/entity/slim/dolores.png", "textures/entity/slim/clementine.png",
                        "textures/entity/slim/maeve.png", "textures/entity/slim/newcomer_f.png" -> HAIR;
                case "textures/entity/bartender.png", "textures/entity/drunk.png",
                        "textures/entity/newcomer_m.png", "textures/entity/townsman.png" -> FACE;
                default -> DEFAULT;
            };
        }
    }

    private final boolean slim;
    private final ModelPart lids, alexLids, lashes, brows, lips, brim, locks, hair, eyes;

    NornModel(boolean slim) {
        super(mesh(slim), RenderTypes::entityTranslucent);
        this.slim = slim;
        lids = head.getChild("lids");
        alexLids = head.getChild("alex_lids");
        lashes = head.getChild("lashes");
        brows = head.getChild("brows");
        lips = head.getChild("lips");
        brim = head.getChild("brim");
        locks = head.getChild("locks");
        hair = body.getChild("hair");
        eyes = head.getChild("eyes");
    }

    private static ModelPart mesh(boolean slim) {
        var root = PlayerModel.createMesh(CubeDeformation.NONE, slim).getRoot();
        var head = root.getChild("head");
        // Sample the actor's existing skin. A pair of small shutters travel down over
        // the eyes. A dark line trails their leading edge, as in a pixel-art blink.
        var eyes = head.addOrReplaceChild("eyes", CubeListBuilder.create()
                        .texOffs(4, 30).addBox(-1.83f, 0, 0, .51f, .86f, 0, Set.of(Direction.NORTH))
                        .texOffs(4, 30).addBox(1.32f, 0, 0, .51f, .86f, 0, Set.of(Direction.NORTH)),
                PartPose.offset(0, -4, -4.024f));
        eyes.addOrReplaceChild("light", CubeListBuilder.create().texOffs(9, 12)
                        .addBox(-1.91f, .08f, 0, .28f, .26f, 0, Set.of(Direction.NORTH))
                        .addBox(1.24f, .08f, 0, .28f, .26f, 0, Set.of(Direction.NORTH)),
                PartPose.offset(0, 0, -.02f));
        head.addOrReplaceChild("lids", CubeListBuilder.create().texOffs(9, 11)
                        .addBox(-3.09f, 0, 0, 2.18f, 1, 0, Set.of(Direction.NORTH))
                        .addBox(.91f, 0, 0, 2.18f, 1, 0, Set.of(Direction.NORTH)),
                PartPose.ZERO.scaled(1, 1.14f, 1).translated(0, -5.19f, -4.07f));
        // The default Alex preset has hair above the eyes. Sample the cheeks instead.
        pair(head, "alex_lids", 9, 13, -4.04f, 1.08f);
        pair(head, "lashes", 4, 30, -4.06f, .16f);
        pair(head, "brows", 9, 8, -4.75f, .26f);
        head.addOrReplaceChild("lips", CubeListBuilder.create().texOffs(4, 30)
                        .addBox(-1, 0, 0, 2, 1, 0, Set.of(Direction.NORTH)),
                PartPose.ZERO.scaled(.82f, .48f, 1).translated(0, -1.73f, -4.04f));
        // The hat's 8x8 top and bottom and the hair block at the top of the atlas.
        var brim = head.addOrReplaceChild("brim", CubeListBuilder.create().texOffs(32, 0)
                        .addBox(-4, 0, -4, 8, 1, 8),
                PartPose.ZERO.scaled(1.48f, .48f, 1.41f).translated(0, -5.53f, 0));
        brim.addOrReplaceChild("crown", CubeListBuilder.create().texOffs(32, 0)
                        .addBox(-4, 0, -4, 8, 2, 8),
                PartPose.ZERO.scaled(.69f, 1, .69f).translated(0, -7.9f, 0));
        for (int side : new int[]{-1, 1}) {
            brim.addOrReplaceChild("curl" + side, CubeListBuilder.create().texOffs(32, 0)
                            .addBox(side < 0 ? -8 : 0, 0, -4, 8, 1, 8),
                    PartPose.ZERO.scaled(.104f, .9f, .94f).translated(3.88f * side, .08f, 0));
        }
        var locks = head.addOrReplaceChild("locks", CubeListBuilder.create()
                        .texOffs(8, 0).addBox(-4.25f, -7.65f, -4.23f, 1.26f, 6.8f, 1)
                        .texOffs(8, 0).addBox(3.07f, -7.65f, -4.23f, 1.18f, 7.15f, 1)
                        .texOffs(8, 0).addBox(-3.11f, -7.94f, -4.18f, 1.53f, 2.65f, 1),
                PartPose.ZERO);
        locks.addOrReplaceChild("sides", CubeListBuilder.create().texOffs(8, 0)
                        .addBox(-4.17f, 0, -1, 1, 5, 2)
                        .addBox(3.17f, 0, -1, 1, 5, 2),
                PartPose.ZERO.scaled(1, 1.5f, 3.82f).translated(0, -7.88f, .17f));
        root.getChild("body").addOrReplaceChild("hair", CubeListBuilder.create()
                        .texOffs(8, 0).addBox(-3.86f, -.32f, -2.54f, 1.68f, 3.78f, 1)
                        .texOffs(8, 0).addBox(-3.31f, 3.38f, -2.52f, 1, 1.32f, 1)
                        .texOffs(8, 0).addBox(-3, -.34f, 1.95f, 2, 5.21f, 1)
                        .texOffs(8, 0).addBox(-1, -.34f, 1.93f, 2, 6.53f, 1)
                        .texOffs(8, 0).addBox(1, -.34f, 1.95f, 2, 5.61f, 1),
                PartPose.ZERO);
        return root.bake(64, 64);
    }

    private static void pair(PartDefinition head, String name, int u, int v, float y, float height) {
        head.addOrReplaceChild(name, CubeListBuilder.create().texOffs(u, v)
                        .addBox(-3, 0, 0, 2, 1, 0, Set.of(Direction.NORTH))
                        .addBox(1, 0, 0, 2, 1, 0, Set.of(Direction.NORTH)),
                PartPose.ZERO.scaled(1, height, 1).translated(0, y, -4.1f));
    }

    @Override
    public void setupAnim(State s) {
        super.setupAnim(s);
        boolean face = s.features != Features.DEFAULT;
        brim.visible = s.features == Features.BRIM && s.headEquipment.isEmpty();
        locks.visible = s.features == Features.HAIR && s.headEquipment.isEmpty();
        hair.visible = locks.visible && s.chestEquipment.isEmpty();
        if (brim.visible) {
            brim.getChild("curl-1").zRot = .68f;
            brim.getChild("curl1").zRot = -.68f;
        }
        eyes.visible = brows.visible = lashes.visible = face && s.distanceToCameraSq < 22 * 22;
        lids.visible = alexLids.visible = lips.visible = false;
        if (s.hasPose(Pose.SLEEPING)) {
            // Only cover eyes at known UVs. Leave arbitrary skins alone.
            eyes.visible = false;
            lids.visible = face;
            alexLids.visible = s.skin == NornRendering.forSkin("alex");
            lashes.visible = face || alexLids.visible;
            lids.y += 1;
            lashes.y += .91f;
            lashes.z -= .04f;
            head.xRot = head.yRot = 0;
            head.z -= 1.5f;
            float breath = .024f * wave((s.ageInTicks + s.phase) * .063f);
            body.xRot = breath;
            rightArm.xRot = leftArm.xRot = -.06f + breath;
            rightArm.zRot = .08f;
            leftArm.zRot = -.08f;
            rightLeg.xRot = leftLeg.xRot = 0;
            return;
        }
        if (s.frozen || s.deathTime > 0) return;

        float t = s.ageInTicks + s.phase;
        float breath = wave(.083f * t + .22f * wave(.031f * t));
        float phrase = s.speech * (.5f + .5f * wave(.31f * t + .5f * wave(.107f * t)));
        if (eyes.visible) {
            // Two irregularly spaced blinks. Quick closure, a pause, slower reopening.
            float cycle = t % 177;
            float since = cycle < 81 ? cycle : cycle - 81;
            float blink = smooth(since / 1.1f) * smooth((3.9f - since) / 2.1f);
            eyes.visible = blink < .9f;
            lids.visible = blink > 0;
            lids.y += blink;
            lashes.y += .91f * blink;
            brows.y -= .18f * phrase;
            lips.visible = s.speech > .1f && wave(1.32f * t + .62f * wave(.5f * t)) > -.12f;
        }

        if (s.isVisuallySwimming || s.swimAmount > 0 || s.isFallFlying || s.isAutoSpinAttack) return;
        float rest = s.isPassenger ? 0 : 1 - smooth(s.walkAnimationSpeed * 2.6f);
        float lean = rest * (.018f * wave(t * .038f) + .009f * wave(t * .072f));
        float rise = .083f * breath + s.ride;
        // A slight shift onto one leg. Keep the pelvis anchored and tilt the
        // shoulders together. The head responds a few frames after the chest.
        body.zRot += lean;
        body.x += 12 * lean;
        head.x += 12 * lean;
        leftArm.x += 10 * lean;
        rightArm.x += 10 * lean;
        leftArm.y += 5 * lean - rise;
        rightArm.y -= 5 * lean + rise;
        head.y -= .84f * rise;
        head.xRot += .015f * breath + .22f * s.nod + .07f * phrase;
        head.zRot += lean + .028f * rest * wave(.067f * t);
        head.yRot += .031f * rest * wave(.052f * t + .62f * wave(.119f * t));

        if (s.isUsingItem || s.currentSwing != null || s.swingAnimation > 0) return;
        ModelPart main = getArm(s.mainArm);
        ModelPart other = main == rightArm ? leftArm : rightArm;
        float side = main == rightArm ? 1 : -1;
        if (s.isPassenger) {
            // Elbows forward over the reins, following the mount's pace.
            rightArm.xRot -= .44f - .18f * s.ride;
            leftArm.xRot -= .38f - .15f * s.ride;
            rightArm.yRot -= .24f;
            leftArm.yRot += .24f;
        } else {
            if (!s.getMainHandItemStack().isEmpty() && s.getArmPose(s.mainArm) == ArmPose.ITEM) {
                main.xRot -= .23f * rest;
            }
            other.xRot -= .05f * rest + .23f * phrase;
            other.zRot -= side * (.03f * rest + .09f * phrase);
        }
        main.xRot += (-1.31f - main.xRot) * s.reach;
        main.yRot -= side * .27f * s.reach;
        main.zRot *= 1 - s.reach;
        if (s.gesture != Gesture.NONE && rest > 0 && s.speech == 0 && s.reach == 0
                && s.getMainHandItemStack().isEmpty()) observe(s, main, other, rest, side);
    }

    /** Alternate holding a pose and relaxing it. Anchor the tilt at the hips so
     * that the feet stay still while the shoulders follow the chest forward. */
    private void observe(State s, ModelPart main, ModelPart other, float rest, float side) {
        float age = s.gestureAge;
        float weight = rest * smooth(age / 10) * (1 - smooth(s.release));
        float phase = age % 126;
        float hold = weight * smooth((phase - 6) / 14) * smooth((93 - phase) / 20);
        float scan = wave(age * .063f);
        float tilt;
        switch (s.gesture) {
            case SHADE -> {
                tilt = .04f * hold;
                // Keep the rigid sleeve outside the temple as the head scans.
                main.x -= side * .75f * hold;
                main.xRot += (-2.37f - main.xRot + .04f * scan) * hold;
                main.yRot -= side * .07f * hold;
                main.zRot += (.11f * side - main.zRot) * hold;
                other.xRot += .12f * hold;
            }
            case INSPECT -> {
                tilt = .07f * weight + .14f * hold;
                head.zRot += (.11f + .05f * scan) * hold * side;
                main.xRot -= .42f * hold;
                main.yRot -= .22f * hold * side;
                other.xRot += .21f * weight;
            }
            case REACH -> {
                tilt = .10f * hold;
                float pitch = Math.clamp(head.xRot - 1.4f, -1.5f, -.57f);
                main.xRot += (pitch - main.xRot + .05f * scan) * hold;
                main.yRot -= (.26f + .12f * scan) * hold * side;
                head.zRot -= .065f * hold * side;
            }
            case WATCH -> {
                tilt = .075f * hold;
                head.zRot += .09f * scan * weight;
                main.xRot -= .40f * hold;
                other.xRot -= .21f * hold;
            }
            default -> { return; }
        }
        body.xRot += tilt;
        float forward = wave(tilt);
        float down = 1 - (float) Math.cos(tilt);
        body.z -= 12 * forward;
        head.z -= 12 * forward;
        rightArm.z -= 10 * forward;
        leftArm.z -= 10 * forward;
        body.y += 12 * down;
        head.y += 12 * down;
        rightArm.y += 10 * down;
        leftArm.y += 10 * down;
    }

    private static float smooth(float x) {
        x = Math.clamp(x, 0f, 1f);
        return x * x * (3 - 2 * x);
    }

    private static float wave(float t) { return (float) Math.sin(t); }

    @Override
    public void translateToHand(State state, HumanoidArm arm, PoseStack stack) {
        // Match PlayerModel's half-pixel offset for the narrow arm.
        root().translateAndRotate(stack);
        if (slim) stack.translate((arm == HumanoidArm.RIGHT ? .5f : -.5f) / 16, 0, 0);
        getArm(arm).translateAndRotate(stack);
    }
}
