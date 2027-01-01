package me.gravityio.itemio.helper;

import me.gravityio.itemio.BlockRec;
import me.gravityio.itemio.ModConfig;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.gizmos.CuboidGizmo;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

public final class RenderHelper {
    private static final RenderStateDataKey<Overlay> OVERLAY = RenderStateDataKey.create();
    private static final int FULL_BRIGHT = 0xF000F0;

    private RenderHelper() {}

    public static void register(Minecraft client, Function<Minecraft, Selection> getSelection) {
        LevelExtractionEvents.END_EXTRACTION.register(context -> extract(client, context, getSelection.apply(client)));
        LevelRenderEvents.COLLECT_SUBMITS.register(RenderHelper::submit);
    }

    private static void extract(Minecraft client, LevelExtractionContext context, Selection selection) {
        FabricRenderState state = (FabricRenderState) context.levelState();
        state.setData(OVERLAY, null);
        if (selection == null) return;

        ModConfig config = ModConfig.INSTANCE;
        long now = System.currentTimeMillis();
        int color = Helper.reorder(config.rgba_outline_color, 3, 0, 1, 2);
        int alpha = ARGB.alpha(color);
        if (config.animate_opacity && alpha != 0) {
            double phase = (Math.sin(now / 250.0) + 1) / 2;
            alpha = (int) Mth.lerp(phase, Math.max(alpha, 30), Math.min(alpha + 50, 255));
        }

        ItemStackRenderState item = new ItemStackRenderState();
        String count = Integer.toString(selection.item().getCount() / selection.blocks().size());
        if (!selection.item().isEmpty()) {
            client.getItemModelResolver().updateForTopItem(item, selection.item(), ItemDisplayContext.GUI,
                    context.level(), null, 0);
        }

        DrawableGizmoPrimitives boxes = new DrawableGizmoPrimitives();
        DrawableGizmoPrimitives labels = new DrawableGizmoPrimitives();
        List<Vec3> itemPositions = new ArrayList<>();
        for (BlockRec block : selection.blocks()) {
            if (alpha != 0) {
                int rgb = block.isTooFar(client.player) ? color & 0xFF0000 : color & 0xFFFFFF;
                var box = new CuboidGizmo(new AABB(block.pos()).inflate(0.01), GizmoStyle.fill(ARGB.color(alpha, rgb)), false);
                box.emit(boxes, 1);
            }
            if (!selection.item().isEmpty()) {
                Vec3 position = block.getParticlePosition();
                if (config.animate_item) {
                    position = position.add(0, Math.sin(now / 1000.0 + block.pos().hashCode()) * 0.1, 0);
                }
                itemPositions.add(position);
                labels.addText(position.add(0, 0.25, 0), count, TextGizmo.Style.whiteAndCentered().withScale(0.2f));
            }
        }
        state.setData(OVERLAY, new Overlay(boxes, labels, item, itemPositions));
    }

    private static void submit(LevelSubmitContext context) {
        Overlay overlay = ((FabricRenderState) context.levelState()).getData(OVERLAY);
        if (overlay == null) return;

        var camera = context.levelState().cameraRenderState;
        var collector = context.submitNodeCollector();
        overlay.boxes().submit(collector, camera, true);
        overlay.labels().submit(collector, camera, false);

        var pose = context.poseStack();
        for (Vec3 position : overlay.itemPositions()) {
            Vec3 relative = position.subtract(camera.pos);
            pose.pushPose();
            pose.translate(relative.x, relative.y, relative.z);
            pose.mulPose(new Matrix4f().rotationY(Mth.PI - camera.yRot * Mth.DEG_TO_RAD));
            pose.scale(0.25f, 0.25f, 0.25f);
            overlay.item().submit(pose, collector, FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
            pose.popPose();
        }
    }

    public record Selection(Set<BlockRec> blocks, ItemStack item) {}

    private record Overlay(DrawableGizmoPrimitives boxes, DrawableGizmoPrimitives labels,
                           ItemStackRenderState item, List<Vec3> itemPositions) {}
}
