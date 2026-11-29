package io.github.wojtacho.obsidian.startup;

import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.ObsidianCore;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

/**
 * Faster start-up: Minecraft builds a shape cache (collision shape, which faces are sturdy, ...) for
 * every block state one after another on the main thread. That is pure geometry, so it is done on all
 * CPU cores instead:
 *
 * 1. While Minecraft registers block states, vanilla states get no cache yet. That is a normal state
 *    for a block (blocks with dynamic shapes never have one); lookups simply compute the answer.
 * 2. Right after bootstrap (Blocks and Items fully set up, so no class-initialisation deadlocks) the
 *    cache objects are built in parallel, after one warm-up state per block class on the main thread.
 * 3. Minecraft's own initCache then runs again for those states, one at a time, and picks up the
 *    finished objects, so other mods' hooks (FerriteCore, Lithium) run exactly as they normally do.
 */
public final class BlockCachePrecompute {
	private static final Map<BlockState, BlockBehaviour.BlockStateBase.Cache> READY = new ConcurrentHashMap<>();
	private static final List<BlockState> DEFERRED = new ArrayList<>();
	private static boolean deferring;
	private static boolean done;

	private BlockCachePrecompute() {}

	private static boolean eligible(BlockState state) {
		Block block = state.getBlock();
		// Vanilla blocks only: their shape code has no shared mutable state.
		return block.getClass().getName().startsWith("net.minecraft.") && !block.hasDynamicShape();
	}

	/** Start of Minecraft's block registration loop. */
	public static void beginRegistration() {
		deferring = ObsidianConfig.get().parallelBlockCaches;
	}

	/** End of Minecraft's block registration loop. */
	public static void endRegistration() {
		deferring = false;
	}

	/** Step 1: initCache asks whether the block has a dynamic shape; "yes" means "no cache for now". */
	public static boolean defer(BlockState state) {
		if (deferring && eligible(state)) {
			DEFERRED.add(state);
			return true;
		}
		return false;
	}

	/** Step 3: where initCache builds a Cache, hand out the precomputed one if there is one. */
	public static BlockBehaviour.BlockStateBase.Cache provide(BlockState state) {
		BlockBehaviour.BlockStateBase.Cache ready = READY.isEmpty() ? null : READY.remove(state);
		return ready != null ? ready : new BlockBehaviour.BlockStateBase.Cache(state);
	}

	/** Step 2 and 3, at the end of Bootstrap. */
	public static void buildDeferred() {
		if (done || DEFERRED.isEmpty()) {
			return;
		}
		done = true;
		long t0 = System.nanoTime();

		List<BlockState> parallel = new ArrayList<>(DEFERRED.size());
		Set<Class<?>> warmed = new HashSet<>();
		for (BlockState state : DEFERRED) {
			if (warmed.add(state.getBlock().getClass())) {
				READY.put(state, new BlockBehaviour.BlockStateBase.Cache(state)); // warm-up on this thread
			} else {
				parallel.add(state);
			}
		}
		long t1 = System.nanoTime();
		try {
			ForkJoinPool.commonPool().submit(() -> parallel.parallelStream().forEach(state -> {
				try {
					READY.put(state, new BlockBehaviour.BlockStateBase.Cache(state));
				} catch (RuntimeException ignored) {
					// built normally in step 3
				}
			})).get(30, TimeUnit.SECONDS);
		} catch (Exception e) {
			ObsidianCore.LOG.warn("Parallel block cache build did not finish ({}); finishing on the main thread", e.toString());
		}
		long t2 = System.nanoTime();
		for (BlockState state : DEFERRED) {
			state.initCache();
		}
		READY.clear();
		long t3 = System.nanoTime();
		ObsidianCore.LOG.info("Block state caches: {} states ({} warm-up {} ms, parallel {} ms on {} cores, finish {} ms)",
				DEFERRED.size(), warmed.size(), (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000,
				ForkJoinPool.getCommonPoolParallelism() + 1, (t3 - t2) / 1_000_000);
		DEFERRED.clear();
		verify();
	}

	/**
	 * Debug check (-Dobsidian.verifyBlockCaches=true): rebuild every vanilla state's cache the normal,
	 * single-threaded way and compare it with the one in use.
	 */
	private static void verify() {
		if (!Boolean.getBoolean("obsidian.verifyBlockCaches")) {
			return;
		}
		int checked = 0, mismatches = 0;
		for (Block block : BuiltInRegistries.BLOCK) {
			for (BlockState state : block.getStateDefinition().getPossibleStates()) {
				if (!eligible(state)) {
					continue;
				}
				BlockBehaviour.BlockStateBase.Cache used = state.cache;
				BlockBehaviour.BlockStateBase.Cache fresh = new BlockBehaviour.BlockStateBase.Cache(state);
				checked++;
				boolean same = used != null
						&& used.largeCollisionShape == fresh.largeCollisionShape
						&& used.isCollisionShapeFullBlock == fresh.isCollisionShapeFullBlock
						&& Arrays.equals(used.faceSturdy, fresh.faceSturdy)
						&& !Shapes.joinIsNotEmpty(used.collisionShape, fresh.collisionShape, BooleanOp.NOT_SAME);
				if (!same && ++mismatches <= 10) {
					ObsidianCore.LOG.error("Block cache mismatch: {}", state);
				}
			}
		}
		ObsidianCore.LOG.info("[obsidian] verified {} block state caches: {} mismatches", checked, mismatches);
	}
}
