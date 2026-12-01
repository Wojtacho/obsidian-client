package io.github.wojtacho.obsidian.account;

import io.github.wojtacho.obsidian.ui.Tr;
import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.services.FriendsService;
import com.mojang.authlib.services.MinecraftServicesDiscoveryService;
import com.mojang.authlib.services.ProfileResult;
import com.mojang.realmsclient.client.RealmsClient;
import com.mojang.realmsclient.gui.RealmsDataFetcher;
import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.mixin.MinecraftSessionAccessor;
import io.github.wojtacho.obsidian.mixin.RealmsAvailabilityAccessor;
import io.github.wojtacho.obsidian.mixin.RealmsClientAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportEnvironment;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import net.minecraft.client.telemetry.ClientTelemetryManager;
import net.minecraft.util.Util;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Switches the signed-in account while the game runs (main menu only), the way Minecraft sets it up at
 * start: the user, the account's API service and everything made from it (profile, properties,
 * friends and presence, chat-signing keys, reporting, telemetry) and Realms' cached client.
 * (The approach follows In-Game Account Switcher; this is an independent implementation.)
 */
public final class SessionSwitcher {
	/** Minecraft's services discovery from start-up (set by MinecraftMixin); it doesn't depend on the account. */
	public static volatile MinecraftServicesDiscoveryService discovery;

	private SessionSwitcher() {}

	/** Accounts can only be switched outside a world: servers and worlds hold on to the session. */
	public static boolean canSwitch(Minecraft mc) {
		return discovery != null && outsideWorld(mc);
	}

	private static boolean outsideWorld(Minecraft mc) {
		return mc.level == null && mc.player == null && mc.getConnection() == null && mc.getSingleplayerServer() == null;
	}

	/** Completes on the main thread once the game uses the new account; fails with a message for the player. */
	public static CompletableFuture<Void> switchTo(Minecraft mc, AppBridge.Session s) {
		if (!canSwitch(mc)) {
			return CompletableFuture.failedFuture(new IllegalStateException(Tr.s("Leave the world to switch accounts.")));
		}
		boolean online = s.microsoft();
		UUID uuid = parseUuid(s.uuid());
		User user = new User(s.username(), uuid, s.accessToken(),
				s.xuid().isEmpty() ? Optional.empty() : Optional.of(s.xuid()), Optional.empty());
		MinecraftServicesDiscoveryService services = discovery;

		// Off the main thread: creating the services may contact Mojang.
		return CompletableFuture.supplyAsync(() -> {
			UserApiService api = online ? services.createUserApiService(s.accessToken()) : UserApiService.OFFLINE;
			FriendsService friends = services.createFriendsService(s.accessToken());
			return new Object[] {api, friends};
		}, Util.nonCriticalIoPool()).thenAcceptAsync(made -> {
			if (!canSwitch(mc)) {
				throw new IllegalStateException(Tr.s("Leave the world to switch accounts."));
			}
			apply(mc, user, (UserApiService) made[0], (FriendsService) made[1]);
		}, mc);
	}

	private static void apply(Minecraft mc, User user, UserApiService api, FriendsService friends) {
		MinecraftSessionAccessor acc = (MinecraftSessionAccessor) mc;

		// The old account: go offline for friends, stop its friend list updates and telemetry.
		try {
			mc.getPlayerSocialManager().getPresenceHandler().sendOfflinePresence();
		} catch (RuntimeException e) {
			ObsidianCore.LOG.debug("Offline presence for the old account: {}", e.toString());
		}
		acc.obsidian$getRemoteFriendListUpdateHandler().close();
		mc.getTelemetryManager().close();

		acc.obsidian$setUser(user);
		acc.obsidian$setProfileFuture(CompletableFuture.supplyAsync(
				() -> fetchProfile(mc, user), Util.nonCriticalIoPool()));
		acc.obsidian$setUserApiService(api);
		acc.obsidian$setUserPropertiesFuture(CompletableFuture.supplyAsync(() -> {
			try {
				return api.fetchProperties();
			} catch (Exception e) {
				ObsidianCore.LOG.warn("Failed to fetch user properties: {}", e.toString());
				return UserApiService.OFFLINE_PROPERTIES;
			}
		}, Util.nonCriticalIoPool()));

		RemoteFriendListUpdateHandler friendList = new RemoteFriendListUpdateHandler(friends, mc);
		acc.obsidian$setRemoteFriendListUpdateHandler(friendList);
		PlayerSocialManager social = new PlayerSocialManager(mc, api, friends, friendList);
		acc.obsidian$setPlayerSocialManager(social);
		if (social.isFriendListEnabled()) {
			friendList.start();
		}

		acc.obsidian$setTelemetryManager(new ClientTelemetryManager(mc, api, user));
		acc.obsidian$setProfileKeyPairManager(mc.isOfflineDeveloperMode() ? ProfileKeyPairManager.EMPTY_KEY_MANAGER
				: ProfileKeyPairManager.create(api, user, mc.gameDirectory.toPath()));
		acc.obsidian$setReportingContext(ReportingContext.create(ReportEnvironment.local(), api));

		// Realms: a fresh client (made with the new session) and availability check.
		RealmsClientAccessor.obsidian$setInstance(null);
		RealmsAvailabilityAccessor.obsidian$setFuture(null);
		acc.obsidian$setRealmsDataFetcher(new RealmsDataFetcher(RealmsClient.getOrCreate(mc)));

		AccountProblem.solved();
		mc.updateTitle();
		ObsidianCore.LOG.info("Now playing as {}", user.getName());
	}

	private static ProfileResult fetchProfile(Minecraft mc, User user) {
		try {
			return mc.services().sessionService().fetchProfile(user.getProfileId(), true);
		} catch (RuntimeException e) {
			ObsidianCore.LOG.warn("Could not fetch the profile of {}: {}", user.getName(), e.toString());
			return null;
		}
	}

	/** Accounts store UUIDs without dashes. */
	static UUID parseUuid(String s) {
		String u = s.replace("-", "");
		if (u.length() != 32) {
			throw new IllegalArgumentException("Bad UUID: " + s);
		}
		return UUID.fromString(u.substring(0, 8) + "-" + u.substring(8, 12) + "-" + u.substring(12, 16) + "-"
				+ u.substring(16, 20) + "-" + u.substring(20));
	}
}
