package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sign text is rebuilt and submitted every frame for every sign within 64 blocks, both sides.
 * Dropping the text from the render state makes the renderer skip it:
 * <ul>
 *   <li>beyond {@code signTextDistance}, where the letters are only a few pixels tall;</li>
 *   <li>on the side of the sign that faces away from the camera, which the board hides anyway.</li>
 * </ul>
 * The sign board itself is still drawn.
 */
@Mixin(AbstractSignRenderer.class)
public abstract class AbstractSignRendererMixin {
	// Keep both sides when the camera is close to edge-on, so nothing pops at the boundary.
	private static final float EDGE_MARGIN_DEGREES = 12f;

	@Inject(
			method = "extractRenderState(Lnet/minecraft/world/level/block/entity/SignBlockEntity;Lnet/minecraft/client/renderer/blockentity/state/SignRenderState;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V",
			at = @At("TAIL"))
	private void obsidian$cullText(SignBlockEntity sign, SignRenderState state, float partialTicks, Vec3 camera,
			ModelFeatureRenderer.CrumblingOverlay breakProgress, CallbackInfo ci) {
		ObsidianConfig cfg = ObsidianConfig.get();
		BlockPos pos = sign.getBlockPos();

		if (cfg.signTextDistance > 0 && pos.distToCenterSqr(camera) > cfg.signTextDistanceSq) {
			state.frontText = null;
			state.backText = null;
			return;
		}

		if (cfg.cullHiddenSignSide) {
			BlockState blockState = sign.getBlockState();
			if (blockState.getBlock() instanceof SignBlock block) {
				// Same test vanilla uses to decide which side a player is editing.
				Vec3 centre = block.getSignHitboxCenterPosition(blockState);
				double dx = camera.x - (pos.getX() + centre.x);
				double dz = camera.z - (pos.getZ() + centre.z);
				if (dx * dx + dz * dz < 0.01) {
					return; // camera right above or inside the sign
				}
				float toCamera = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f;
				float diff = Mth.degreesDifferenceAbs(block.getYRotationDegrees(blockState), toCamera);
				if (diff < 90f - EDGE_MARGIN_DEGREES) {
					state.backText = null; // looking at the front
				} else if (diff > 90f + EDGE_MARGIN_DEGREES) {
					state.frontText = null; // looking at the back
				}
			}
		}
	}
}
