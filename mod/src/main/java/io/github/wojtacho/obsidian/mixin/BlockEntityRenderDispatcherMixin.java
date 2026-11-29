package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lowers the draw distance of ordinary block entities (vanilla: 64 blocks). Skipping them here also skips
 * building their render state, which is where most of their per-frame CPU cost is.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRenderDispatcherMixin {
	private static final int VANILLA_VIEW_DISTANCE = 64;

	@Shadow
	private Vec3 cameraPos;

	@Shadow
	public abstract <E extends BlockEntity, S extends BlockEntityRenderState> BlockEntityRenderer<E, S> getRenderer(E blockEntity);

	@Inject(
			method = "tryExtractRenderState(Lnet/minecraft/world/level/block/entity/BlockEntity;FLnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;Z)Lnet/minecraft/client/renderer/blockentity/state/BlockEntityRenderState;",
			at = @At("HEAD"),
			cancellable = true)
	private <E extends BlockEntity, S extends BlockEntityRenderState> void obsidian$distanceCull(E blockEntity,
			float partialTicks, ModelFeatureRenderer.CrumblingOverlay breakProgress, boolean offScreen,
			CallbackInfoReturnable<S> cir) {
		ObsidianConfig cfg = ObsidianConfig.get();
		if (cfg.blockEntityDistance <= 0 || cfg.blockEntityDistance >= VANILLA_VIEW_DISTANCE || cameraPos == null
				|| breakProgress != null) {
			return;
		}
		if (blockEntity.getBlockPos().distToCenterSqr(cameraPos) <= cfg.blockEntityDistanceSq) {
			return;
		}
		BlockEntityRenderer<E, S> renderer = getRenderer(blockEntity);
		// Beacons, end gateways, structure blocks and the like use their own, longer range: leave them alone.
		if (renderer == null || renderer.shouldRenderOffScreen() || renderer.getViewDistance() > VANILLA_VIEW_DISTANCE) {
			return;
		}
		cir.setReturnValue(null);
	}
}
