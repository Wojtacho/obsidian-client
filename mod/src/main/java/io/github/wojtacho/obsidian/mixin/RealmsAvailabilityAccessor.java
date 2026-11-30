package io.github.wojtacho.obsidian.mixin;

import com.mojang.realmsclient.RealmsAvailability;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.CompletableFuture;

/** Whether Realms is available is checked once per account; cleared when switching accounts. */
@Mixin(RealmsAvailability.class)
public interface RealmsAvailabilityAccessor {
	@Accessor("future")
	static void obsidian$setFuture(CompletableFuture<RealmsAvailability.Result> future) {
		throw new AssertionError();
	}
}
