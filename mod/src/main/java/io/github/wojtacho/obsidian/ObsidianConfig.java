package io.github.wojtacho.obsidian;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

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
	/** Keeps terrain threads away from the render thread (Linux). 0 off, 1 lower priority, 2 spare a core, 3 both. */
	public int threadPacing = 3;
	/** In-game FPS counter: the FPS that would be drawn without VSync (F3 shows what is really drawn). */
	public boolean fpsCounter = true;
	/** Everything bright (toggle key in Controls, B by default). */
	public boolean fullbright;
	/** How much the zoom key magnifies. */
	public float zoom = 4;
	/** The mouse wheel changes the magnification while zooming. */
	public boolean zoomScroll = true;
	/** Zoom in and out gradually. */
	public boolean zoomSmooth = true;
	/** VSync has been switched on once. */
	public boolean vsyncTurnedOn;
	/** Always use Vulkan: no OpenGL fallback, and no reset of the setting after an unclean shutdown. */
	public boolean alwaysVulkan = true;
	/** Show "Obsidian Client" in the window title. */
	public boolean brandWindowTitle = true;
	/** Obsidian Client's main menu (side panel, account card). False: Minecraft's menu with an account button. */
	public boolean customMainMenu = true;
	/** The centred game (pause) menu with Obsidian's buttons. False: exactly Minecraft's. */
	public boolean customPauseMenu = true;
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
		Path file = file();
		ObsidianConfig c = null;
		if (Files.exists(file)) {
			try (Reader r = Files.newBufferedReader(file)) {
				c = GSON.fromJson(r, ObsidianConfig.class);
			} catch (Exception e) {
				ObsidianCore.LOG.warn("Could not read {}, using defaults: {}", file, e.toString());
				try { // the file is kept: one typo must not cost all settings
					Files.move(file, file.resolveSibling(file.getFileName().toString().replace(".json", "") + "-unreadable.json"),
							StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException kept) {
					ObsidianCore.LOG.warn("Could not keep {}: {}", file, kept.toString());
					c = new ObsidianConfig();
					c.apply();
					return c; // and it is not overwritten now
				}
			}
		}
		if (c == null) {
			c = new ObsidianConfig();
		}
		c.apply();
		c.save(); // so new options show up in the file
		return c;
	}

	/** Call after changing distances. */
	public void apply() {
		signTextDistance = Math.max(0, signTextDistance);
		blockEntityDistance = Math.max(0, blockEntityDistance);
		signTextDistanceSq = (double) signTextDistance * signTextDistance;
		blockEntityDistanceSq = (double) blockEntityDistance * blockEntityDistance;
		zoom = zoom >= 1.5f && zoom <= 30 ? zoom : 4; // also NaN
	}

	public void save() {
		Path file = file();
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp"); // a crash while writing leaves the old file
			try (Writer w = Files.newBufferedWriter(tmp)) {
				GSON.toJson(this, w);
			}
			Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			ObsidianCore.LOG.warn("Could not write {}: {}", file, e.toString());
		}
	}

	private static Path file() {
		String other = System.getProperty("obsidian.config"); // for tests
		return other != null ? Path.of(other) : FabricLoader.getInstance().getConfigDir().resolve(ObsidianCore.MOD_ID + ".json");
	}
}
