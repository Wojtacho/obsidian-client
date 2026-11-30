package io.github.wojtacho.obsidian.mixin;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.services.ProfileResult;
import com.mojang.realmsclient.gui.RealmsDataFetcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import net.minecraft.client.telemetry.ClientTelemetryManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.CompletableFuture;

/** Everything in Minecraft that belongs to the signed-in account, so it can be replaced in game (SessionSwitcher). */
@Mixin(Minecraft.class)
public interface MinecraftSessionAccessor {
	@Accessor("user") @Mutable
	void obsidian$setUser(User user);

	@Accessor("profileFuture") @Mutable
	void obsidian$setProfileFuture(CompletableFuture<ProfileResult> future);

	@Accessor("userApiService") @Mutable
	void obsidian$setUserApiService(UserApiService service);

	@Accessor("userPropertiesFuture") @Mutable
	void obsidian$setUserPropertiesFuture(CompletableFuture<UserApiService.UserProperties> future);

	@Accessor("playerSocialManager") @Mutable
	void obsidian$setPlayerSocialManager(PlayerSocialManager manager);

	@Accessor("remoteFriendListUpdateHandler")
	RemoteFriendListUpdateHandler obsidian$getRemoteFriendListUpdateHandler();

	@Accessor("remoteFriendListUpdateHandler") @Mutable
	void obsidian$setRemoteFriendListUpdateHandler(RemoteFriendListUpdateHandler handler);

	@Accessor("telemetryManager") @Mutable
	void obsidian$setTelemetryManager(ClientTelemetryManager manager);

	@Accessor("profileKeyPairManager") @Mutable
	void obsidian$setProfileKeyPairManager(ProfileKeyPairManager manager);

	@Accessor("reportingContext")
	void obsidian$setReportingContext(ReportingContext context);

	@Accessor("realmsDataFetcher") @Mutable
	void obsidian$setRealmsDataFetcher(RealmsDataFetcher fetcher);
}
