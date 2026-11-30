package io.github.wojtacho.obsidian.ui;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.services.ProfileResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Player heads for the account menus. Skins load in the background; until then the default skin is shown. */
public final class Heads {
	private static final Map<UUID, CompletableFuture<Optional<PlayerSkin>>> SKINS = new ConcurrentHashMap<>();

	private Heads() {}

	public static void draw(GuiGraphicsExtractor g, UUID id, String name, boolean online, int x, int y, int size) {
		PlayerFaceExtractor.extractRenderState(g, skin(id, name, online), x, y, size);
	}

	/** The account's skin if it has loaded, otherwise the default one for its UUID. Offline accounts use the default. */
	public static PlayerSkin skin(UUID id, String name, boolean online) {
		if (!online) {
			return DefaultPlayerSkin.get(id);
		}
		Optional<PlayerSkin> s = SKINS.computeIfAbsent(id, k -> load(k, name)).getNow(Optional.empty());
		return s.orElseGet(() -> DefaultPlayerSkin.get(id));
	}

	private static CompletableFuture<Optional<PlayerSkin>> load(UUID id, String name) {
		Minecraft mc = Minecraft.getInstance();
		return CompletableFuture.supplyAsync(() -> {
			ProfileResult r = mc.services().sessionService().fetchProfile(id, false);
			return r != null ? r.profile() : new GameProfile(id, name);
		}, Util.nonCriticalIoPool())
				.thenCompose(profile -> mc.getSkinManager().get(profile))
				.exceptionally(t -> Optional.empty());
	}

	/** Uses a freshly switched-to account's skin next time (and retries failed lookups). */
	public static void forget(UUID id) {
		SKINS.remove(id);
	}
}
