package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.startup.BlockCachePrecompute;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Deferred / precomputed block shape caches (see BlockCachePrecompute). */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateBaseMixin {
	@Shadow
	protected abstract BlockState asState();

	@Redirect(method = "initCache", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/Block;hasDynamicShape()Z"))
	private boolean obsidian$deferCache(Block block) {
		return block.hasDynamicShape() || BlockCachePrecompute.defer(asState());
	}

	@Redirect(method = "initCache", at = @At(value = "NEW",
			target = "(Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockBehaviour$BlockStateBase$Cache;"))
	private BlockBehaviour.BlockStateBase.Cache obsidian$usePrecomputed(BlockState state) {
		return BlockCachePrecompute.provide(state);
	}
}
