package willow.train.hexie.render.door;

// split from willow/train/hexie/client/render/blockentity/CustomRenderedDoorRenderer.java

import com.mojang.blaze3d.vertex.PoseStack;
import net.createmod.catnip.render.CachedBuffers;
import net.createmod.catnip.render.SuperByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView;
import willow.train.hexie.bridge.world.PartBlockBridge.ModelRenderBoundsView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.render.carriage.CarriageBlockVisual;
import willow.train.hexie.render.carriage.CarriageTransparencyCompat;
import willow.train.hexie.render.rendererbridge.HexieRendererBridge;

import static willow.train.hexie.render.door.CarriageDoorParts.drawParts;
import static willow.train.hexie.render.door.CarriageDoorParts.isShellDoor;
import static willow.train.hexie.render.door.DoorShellLighting.shellBuffers;

public class CustomRenderedDoorRenderer implements BlockEntityRenderer<BlockEntity> {

    // On by default while the physics-plot door regression is being chased; -Dhexie.debug.door=false silences it.
    private static final boolean DEBUG = Boolean.parseBoolean(System.getProperty("hexie.debug.door", "false"));
    private static final java.util.Map<Long, Long> DEBUG_STAMPS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<Long> DEBUG_DUMPED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.atomic.AtomicInteger DEBUG_COUNT = new java.util.concurrent.atomic.AtomicInteger();

    public CustomRenderedDoorRenderer(BlockEntityRendererProvider.Context pContext) {}

    @Override
    public void render(
            BlockEntity blockEntity,
            float partial,
            PoseStack pose,
            MultiBufferSource buffer,
            int light,
            int overlay) {
        if (!(blockEntity instanceof CustomRenderedDoorEntityView entity)) {
            debugForeign(blockEntity);
            return;
        }
        BlockState state = entity.asBlockEntity().getBlockState();
        boolean lower = entity.isLowerSide(state);
        if (!lower) {
            debug(entity, state, light, partial, false, false, false, false);
            return;
        }
        boolean handedOff = HexieRendererBridge.handleDoorRender(entity);
        boolean shell = !handedOff && isShellDoor(state);
        boolean glassOnly = CarriageBlockVisual.ownsParts(entity.asBlockEntity());
        // A Sable plot renders inside Veil batch pass: the fabulous item-entity target of the
        // display glass is not flushed there, so the pane silently disappears. Keep the plain
        // translucent layer for plots and reserve the custom target for the primary level.
        boolean plot = entity.asBlockEntity().getLevel() != Minecraft.getInstance().level;
        debug(entity, state, light, partial, handedOff, shell, glassOnly, true);
        if (handedOff) return;
        final java.util.List<String> dump = debugDump(entity, state) ? new java.util.ArrayList<>(4) : null;
        MultiBufferSource materials = shell ? shellBuffers(entity, pose, buffer) : buffer;
        pose.pushPose();
        drawParts(entity, entity.crh2Progress(partial), pose, (model, layer, transform) -> {
            if (dump != null) {
                var m = transform.last().pose();
                dump.add(layerTag(layer) + " " + (model.modelLocation() == null ? "<nullloc>" : model.modelLocation().toString())
                        + " baked=" + (model.get() != null)
                        + " t=" + Math.round(m.m30() * 1000) / 1000.0 + "," + Math.round(m.m31() * 1000) / 1000.0 + "," + Math.round(m.m32() * 1000) / 1000.0);
            }
            if (glassOnly && layer != RenderType.translucent()) return;
            SuperByteBuffer part = CachedBuffers.partial(model, state);
            if (shell) part.disableDiffuse();
            RenderType output = layer == RenderType.translucent() && CarriageTransparencyCompat.required() && !plot
                    ? CarriageTransparencyCompat.glassLayer() : layer;
            part.light(light).overlay(overlay).renderInto(transform, materials.getBuffer(output));
        });
        pose.popPose();
        if (dump != null) {
            HexieConstants.LOGGER.info("[hexie-door] parts pos={} state={} parts={}",
                    entity.asBlockEntity().getBlockPos(), state, dump);
        }
    }


    private static String layerTag(RenderType layer) {
        if (layer == RenderType.translucent()) return "translucent";
        if (layer == RenderType.solid()) return "solid";
        if (layer == RenderType.cutout()) return "cutout";
        if (layer == RenderType.cutoutMipped()) return "cutoutMipped";
        return String.valueOf(layer);
    }

    /** True once per position, so every distinct door dumps its parts exactly once. */
    private static boolean debugDump(CustomRenderedDoorEntityView entity, BlockState state) {
        if (!DEBUG) return false;
        BlockEntity be = entity.asBlockEntity();
        return DEBUG_DUMPED.add(be.getBlockPos().asLong() * 2L + 1L);
    }

    /** A door block whose block entity is not the expected type never reaches the renderer normally; log it if it does. */
    private static void debugForeign(BlockEntity be) {
        if (!DEBUG || be == null) return;
        if (be.getLevel() == Minecraft.getInstance().level) return;
        if (!DEBUG_DUMPED.add(-be.getBlockPos().asLong() - 1L)) return;
        HexieConstants.LOGGER.info("[hexie-door] foreign-be pos={} class={} state={}",
                be.getBlockPos(), be.getClass().getName(), be.getBlockState());
    }

    /** One throttled line per position and half, whichever level the door is rendered from. */
    private static void debug(CustomRenderedDoorEntityView entity, BlockState state, int light, float partial,
                              boolean handedOff, boolean shell, boolean glassOnly, boolean lower) {
        if (!DEBUG) return;
        BlockEntity be = entity.asBlockEntity();
        long now = System.currentTimeMillis();
        long key = be.getBlockPos().asLong() * 2L + (lower ? 1L : 0L);
        Long previous = DEBUG_STAMPS.get(key);
        if (previous != null && now - previous < 1500L) return;
        if (DEBUG_COUNT.incrementAndGet() > 4000) return;
        DEBUG_STAMPS.put(key, now);
        Minecraft mc = Minecraft.getInstance();
        BlockPos pos = be.getBlockPos();
        boolean primaryLevel = be.getLevel() == mc.level;
        boolean sameBe = mc.level != null && mc.level.getBlockEntity(pos) == be;
        boolean hasChunk = mc.level != null && mc.level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
        HexieConstants.LOGGER.info(
                "[hexie-door] door pos={} lower={} state={} handedOff={} shell={} glassOnly={} light={} progress={} required={} primaryLevel={} sameBe={} hasChunk={} engine={} tracked={}",
                pos, lower, state, handedOff, shell, glassOnly,
                Integer.toHexString(light), entity.crh2Progress(partial), CarriageTransparencyCompat.required(),
                primaryLevel, sameBe, hasChunk, HexieRendererBridge.isDoorPipelineActive(), HexieRendererBridge.trackedDoorCount());
    }

    @Override public net.minecraft.world.phys.AABB getRenderBoundingBox(BlockEntity entity) {
        net.minecraft.world.phys.AABB box;
        if (entity.getBlockState().getBlock() instanceof ModelRenderBoundsView model)
            box = model.modelRenderBounds(entity.getBlockState()).move(entity.getBlockPos());
        else box = new net.minecraft.world.phys.AABB(entity.getBlockPos()).inflate(1.5);
        debugBox(entity, box);
        return box;
    }

    private static void debugBox(BlockEntity be, net.minecraft.world.phys.AABB box) {
        if (!DEBUG || be == null) return;
        if (be.getLevel() == Minecraft.getInstance().level) return;
        if (!DEBUG_DUMPED.add(be.getBlockPos().asLong() ^ 0x5DEECE66DL)) return;
        HexieConstants.LOGGER.info("[hexie-door] bbox pos={} state={} box={}",
                be.getBlockPos(), be.getBlockState(), box);
    }

}
