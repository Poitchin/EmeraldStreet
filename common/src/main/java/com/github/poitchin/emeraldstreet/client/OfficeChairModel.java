package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;

import java.util.EnumSet;
import java.util.Set;

import static net.minecraft.core.Direction.DOWN;
import static net.minecraft.core.Direction.EAST;
import static net.minecraft.core.Direction.NORTH;
import static net.minecraft.core.Direction.SOUTH;
import static net.minecraft.core.Direction.UP;
import static net.minecraft.core.Direction.WEST;

/**
 * The executive chair: the swivel base (a dark oak cross foot on brass castors, under a dark iron column) and, turning on it, the seat
 * with its rolled arms, the buttoned high back and the crest on it. Model space is the chair's own, facing north, centred on the
 * column at the floor, in pixels, y down and z turned round: a pixel at (x, y, z) of the chair as a block is at (x - 8, -y, 8 - z)
 * here, so the seat's front is at +z and the cube faces called north here are its back. Only the faces that show are built, as on
 * the block it was, so nothing hidden is drawn. The UV layout matches {@code textures/entity/office_chair.png}.
 */
public class OfficeChairModel extends EntityModel<OfficeChairRenderer.State> {
    public static final ModelLayerLocation LAYER = new ModelLayerLocation(Constants.id("office_chair"), "main");

    private final ModelPart seat;

    public OfficeChairModel(ModelPart root) {
        super(root, RenderTypes::entityCutoutCull);
        this.seat = root.getChild("seat");
    }

    public static LayerDefinition createBodyLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild("base", CubeListBuilder.create()
                // The cross foot, its spokes ending in brass castors, and the column.
                .texOffs(34, 5).addBox(-6.0F, -1.0F, -1.0F, 12.0F, 1.0F, 2.0F, faces(DOWN, UP, WEST, NORTH, EAST, SOUTH))
                .texOffs(34, 8).addBox(-1.0F, -1.0F, 1.0F, 2.0F, 1.0F, 5.0F, faces(DOWN, UP, WEST, EAST, SOUTH))
                .texOffs(48, 8).addBox(-1.0F, -1.0F, -6.0F, 2.0F, 1.0F, 5.0F, faces(DOWN, UP, WEST, NORTH, EAST))
                .texOffs(34, 14).addBox(-1.0F, -4.0F, -1.0F, 2.0F, 3.0F, 2.0F, faces(WEST, NORTH, EAST, SOUTH)),
                PartPose.ZERO);
        root.addOrReplaceChild("seat", CubeListBuilder.create()
                // The seat, its top the sitter's seat height; its sides are the arms'.
                .texOffs(0, 21).addBox(-5.0F, -9.0F, -4.0F, 10.0F, 5.0F, 10.0F, faces(DOWN, UP, SOUTH))
                // The arms, their fronts flush with the seat's.
                .texOffs(40, 21).addBox(-7.0F, -13.0F, -4.0F, 2.0F, 9.0F, 10.0F, faces(DOWN, UP, WEST, EAST, SOUTH))
                .texOffs(40, 40).addBox(5.0F, -13.0F, -4.0F, 2.0F, 9.0F, 10.0F, faces(DOWN, UP, WEST, EAST, SOUTH))
                // The back, and the crest on it.
                .texOffs(0, 0).addBox(-7.0F, -22.0F, -7.0F, 14.0F, 18.0F, 3.0F, faces(DOWN, UP, WEST, NORTH, EAST, SOUTH))
                .texOffs(34, 0).addBox(-5.0F, -24.0F, -7.0F, 10.0F, 2.0F, 3.0F, faces(DOWN, WEST, NORTH, EAST, SOUTH)),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64);
    }

    private static Set<Direction> faces(Direction... faces) {
        return EnumSet.of(faces[0], faces);
    }

    /** The seat turns on the column by how far it's swivelled from the base. */
    @Override
    public void setupAnim(OfficeChairRenderer.State state) {
        super.setupAnim(state);
        seat.yRot = (state.seatYaw - state.baseYaw) * Mth.DEG_TO_RAD;
    }
}
