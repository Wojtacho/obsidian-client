package io.github.wojtacho.obsidian;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings stored in config/obsidiancore.json. Missing or invalid values fall back to the defaults. */
public final class ObsidianConfig {
	/** Sign text further away than this many blocks is not drawn (it is unreadable anyway). 0 disables. */
	public int signTextDistance = 32;
	/** Skip drawing the side of a sign that faces away from the camera. */
	public boolean cullHiddenSignSide = true;
	/**
	 * Block entities (chests, banners, heads, pots, shelves, ...) further than this many blocks are not drawn.
	 * Vanilla uses 64. Renderers with a longer range of their own, such as beacons, are never affected. 0 disables.
	 */
	public int blockEntityDistance = 48;
	/** Build the block state shape caches on all CPU cores at start-up. */
	public boolean parallelBlockCaches = true;
	/** Skip the loading screen's extra second of logo plus one-second fade, and the menu fade-in. */
	public boolean skipLoadingFade = true;
	/** Open the game window with Minecraft's loading screen right at start, before the game has loaded. */
	public boolean earlyWindow = true;
	/** Show "Obsidian Client" in the window title. */
	public boolean brandWindowTitle = true;
	/** Obsidian Client's main menu (side panel, account card). False: Minecraft's menu with an account button. */
	public boolean customMainMenu = true;
	/** The interactive 3D village behind the menus. False: Minecraft's panorama. */
	public boolean menuScene = true;

	// Squared distances, cached for the render thread.
	public transient double signTextDistanceSq;
	public transient double blockEntityDistanceSq;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static ObsidianConfig instance;

	public static ObsidianConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	private static ObsidianConfig load() {
		Path file = FabricLoader.getInstance().getConfigDir().resolve(ObsidianCore.MOD_ID + ".json");
		ObsidianConfig c = null;
		if (Files.exists(file)) {
			try (Reader r = Files.newBufferedReader(file)) {
				c = GSON.fromJson(r, ObsidianConfig.class);
			} catch (Exception e) {
				ObsidianCore.LOG.warn("Could not read {}, using defaults: {}", file, e.toString());
			}
		}
		if (c == null) {
			c = new ObsidianConfig();
		}
		c.signTextDistance = Math.max(0, c.signTextDistance);
		c.blockEntityDistance = Math.max(0, c.blockEntityDistance);
		c.signTextDistanceSq = (double) c.signTextDistance * c.signTextDistance;
		c.blockEntityDistanceSq = (double) c.blockEntityDistance * c.blockEntityDistance;
		try { // write back so new options show up in the file
			Files.createDirectories(file.getParent());
			try (Writer w = Files.newBufferedWriter(file)) {
				GSON.toJson(c, w);
			}
		} catch (IOException e) {
			ObsidianCore.LOG.warn("Could not write {}: {}", file, e.toString());
		}
		return c;
	}
}
