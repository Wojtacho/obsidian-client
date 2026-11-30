package io.github.wojtacho.obsidian.mixin;

import com.mojang.realmsclient.client.RealmsClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Realms keeps one client made with the signed-in account's session; cleared when switching accounts. */
@Mixin(RealmsClient.class)
public interface RealmsClientAccessor {
	@Accessor("realmsClientInstance")
	static void obsidian$setInstance(RealmsClient client) {
		throw new AssertionError();
	}
}
