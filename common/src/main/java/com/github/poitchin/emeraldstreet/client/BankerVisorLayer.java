package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshTransformer;
import net.minecraft.client.model.monster.zombie.ZombieVillagerModel;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.VillagerDataHolderRenderState;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.client.renderer.entity.state.ZombieVillagerRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;

/**
 * The visor of the Banker's eyeshade: a flat plane with no thickness, tilted down from the band that the profession overlay paints on
 * the hat. The vanilla hat's rim is a box a pixel deep, so a rounded visor painted on it had no walls where its outline steps in; a
 * plane has no edges to leave open, and its top and underside are each drawn from their own side. That needs back faces culled:
 * vanilla's profession layer draws with {@code entityCutout}, which draws both sides of every face, and the plane's two faces in one
 * place would fight over every pixel, so the visor is drawn with {@code entityCutoutCull}.
 *
 * <p>The plane is a part of a copy of the villager's (or zombie villager's) own model, under its head, with every other part's cubes
 * skipped, so it follows the head as vanilla animates it: turning, nodding, shaking when unhappy, swimming. It is drawn when vanilla's
 * profession layer draws the Banker's coat: not on babies or the invisible. Its texture is {@code banker_visor.png} beside the coat's.
 * Each loader adds it to the villager's and the zombie villager's renderers.
 */
public final class BankerVisorLayer<S extends LivingEntityRenderState & VillagerDataHolderRenderState, M extends EntityModel<? super S>>
        extends RenderLayer<S, M> {
    private static final ResourceKey<VillagerProfession> BANKER = ResourceKey.create(Registries.VILLAGER_PROFESSION, ModContent.BANKER_ID);
    /** How far the visor dips from level, in radians: enough that it shows from a player's eye height, which is the brow's. */
    private static final float TILT = 0.35F;
    /** The order vanilla's profession layer draws the coat in, so the visor goes with it. */
    private static final int PROFESSION_ORDER = 2;
    private static final float VILLAGER_SCALE = 0.9375F;

    private final EntityModel<? super S> model;
    private final Identifier texture;

    private BankerVisorLayer(RenderLayerParent<S, M> parent, EntityModel<? super S> model, Identifier texture) {
        super(parent);
        this.model = model;
        this.texture = texture;
    }

    /** The villager's model is its mesh shrunk to 15/16, as vanilla's {@code LayerDefinitions} builds it; the zombie's isn't shrunk. */
    public static BankerVisorLayer<VillagerRenderState, VillagerModel> villager(RenderLayerParent<VillagerRenderState, VillagerModel> parent) {
        LayerDefinition layer = LayerDefinition.create(VillagerModel.createBodyModel(), 64, 64).apply(MeshTransformer.scaling(VILLAGER_SCALE));
        return new BankerVisorLayer<>(parent, new VillagerModel(withVisor(layer)),
                Constants.id("textures/entity/villager/profession/banker_visor.png"));
    }

    public static BankerVisorLayer<ZombieVillagerRenderState, ZombieVillagerModel<ZombieVillagerRenderState>> zombieVillager(
            RenderLayerParent<ZombieVillagerRenderState, ZombieVillagerModel<ZombieVillagerRenderState>> parent) {
        return new BankerVisorLayer<>(parent, new ZombieVillagerModel<>(withVisor(ZombieVillagerModel.createBodyLayer())),
                Constants.id("textures/entity/zombie_villager/profession/banker_visor.png"));
    }

    /**
     * The model with the visor added under its head and nothing else drawn. The plane is 10 by 4 pixels, hinged at the front of the
     * band's top edge (y -6, where the hat's fourth row starts, and z -4.5, the hat's face) and reaching forward; its texture is at
     * (0, 0), top and underside side by side.
     */
    private static ModelPart withVisor(LayerDefinition layer) {
        ModelPart root = layer.apply(mesh -> {
            mesh.getRoot().getChild("head").addOrReplaceChild("banker_visor",
                    CubeListBuilder.create().texOffs(0, 0).addBox(-5.0F, 0.0F, -4.0F, 10.0F, 0.0F, 4.0F),
                    PartPose.offsetAndRotation(0.0F, -6.0F, -4.5F, TILT, 0.0F, 0.0F));
            return mesh;
        }).bakeRoot();
        for (ModelPart part : root.getAllParts()) {
            part.skipDraw = true;
        }
        root.getChild("head").getChild("banker_visor").skipDraw = false;
        return root;
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light, S state, float yRot, float xRot) {
        if (state.isInvisible || state.isBaby) {
            return;
        }
        VillagerData data = state.getVillagerData();
        if (data != null && data.profession().is(BANKER)) {
            collector.order(PROFESSION_ORDER).submitModel(model, state, poseStack, RenderTypes.entityCutoutCull(texture), light,
                    LivingEntityRenderer.getOverlayCoords(state, 0.0F), -1, null, state.outlineColor);
        }
    }
}
