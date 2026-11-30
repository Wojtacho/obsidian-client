package io.github.wojtacho.obsidian.startup;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.early.EarlyWindowCore;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import org.lwjgl.opengl.GL;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;

import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Early game window. Normally Obsidian Client's Java agent opens it before Fabric starts; if the game
 * was started some other way, it is opened here in Fabric's preLaunch instead (about 2 s later). When
 * Minecraft creates its window it takes over this one (WindowHandoffMixin), so it never closes or moves.
 */
public final class EarlyWindow implements PreLaunchEntrypoint {
	@Override
	public void onPreLaunch() {
		String report = System.getProperty("obsidian.early.report");
		if (report != null) {
			ObsidianCore.LOG.info("[obsidian] early window: {}{}", report, shownAfter());
			return;
		}
		if (!ObsidianConfig.get().earlyWindow) {
			return;
		}
		try {
			String version = FabricLoader.getInstance().getModContainer("minecraft")
					.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
			String title = (ObsidianConfig.get().brandWindowTitle ? "Obsidian Client " : "Minecraft* ") + version;
			String kind = EarlyWindowCore.open(FabricLoader.getInstance().getGameDir(), version, title, findIcon());
			ObsidianCore.LOG.info("[obsidian] early window: preLaunch {}{}", kind, shownAfter());
			startEventThread();
		} catch (Throwable t) {
			ObsidianCore.LOG.warn("Early window unavailable, Minecraft opens its window as usual: {}", t.toString());
			destroy();
		}
	}

	private static String shownAfter() {
		String shown = System.getProperty(EarlyWindowCore.P_SHOWN_MS, System.getProperty("obsidian.early.window.ms"));
		if (shown == null) {
			return "";
		}
		long start = ProcessHandle.current().info().startInstant().map(i -> i.toEpochMilli()).orElse(0L);
		return start > 0 ? ", visible " + (Long.parseLong(shown) - start) + " ms after the JVM started" : "";
	}

	/** Minecraft's 256 px icon from the asset store (--assetsDir / --assetIndex). */
	private static Path findIcon() {
		try {
			String[] args = FabricLoader.getInstance().getLaunchArguments(false);
			String dir = null, index = null;
			for (int i = 0; i + 1 < args.length; i++) {
				if (args[i].equals("--assetsDir")) {
					dir = args[i + 1];
				} else if (args[i].equals("--assetIndex")) {
					index = args[i + 1];
				}
			}
			if (dir == null || index == null) {
				return null;
			}
			JsonObject objects = JsonParser.parseString(Files.readString(Path.of(dir, "indexes", index + ".json")))
					.getAsJsonObject().getAsJsonObject("objects");
			String hash = objects.getAsJsonObject("icons/icon_256x256.png").get("hash").getAsString();
			return Path.of(dir, "objects", hash.substring(0, 2), hash);
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * The early window's event thread (it keeps the window responsive while Minecraft loads) must stop
	 * before Minecraft touches SDL itself. Called right before RenderSystem.initBackendSystem().
	 */
	public static void stopEventThread() {
		if (!Boolean.getBoolean("obsidian.early.eventThread") || Boolean.getBoolean("obsidian.early.stopped")) {
			return;
		}
		System.setProperty("obsidian.early.stop", "true");
		long start = System.nanoTime(), deadline = start + 2_000_000_000L;
		while (!Boolean.getBoolean("obsidian.early.stopped") && System.nanoTime() < deadline) {
			Thread.onSpinWait();
		}
		ObsidianCore.LOG.info("[obsidian] early window event thread {} after {} ms",
				Boolean.getBoolean("obsidian.early.stopped") ? "stopped" : "did NOT stop", (System.nanoTime() - start) / 1_000_000);
	}

	/** Same job for the preLaunch window: answer the window's events until Minecraft takes over. */
	private static void startEventThread() {
		Thread t = new Thread(() -> {
			try (org.lwjgl.sdl.SDL_Event event = org.lwjgl.sdl.SDL_Event.malloc()) {
				while (System.getProperty("obsidian.early.stop") == null) {
					while (org.lwjgl.sdl.SDLEvents.SDL_PollEvent(event)) {
						int type = event.type();
						if (type == org.lwjgl.sdl.SDLEvents.SDL_EVENT_QUIT
								|| type == org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_CLOSE_REQUESTED) {
							System.exit(0);
						}
					}
					Thread.sleep(10);
				}
			} catch (Throwable e) {
				ObsidianCore.LOG.debug("early window events: {}", e.toString());
			} finally {
				System.setProperty("obsidian.early.stopped", "true");
			}
		}, "Obsidian early window");
		t.setDaemon(true);
		System.setProperty("obsidian.early.eventThread", "true");
		t.start();
	}

	public static boolean glLibraryLoaded() {
		return Boolean.getBoolean(EarlyWindowCore.P_GL_LOADED);
	}

	public static boolean vulkanLibraryLoaded() {
		return Boolean.getBoolean(EarlyWindowCore.P_VK_LOADED);
	}

	public static boolean vulkanCreated() {
		return Boolean.getBoolean(EarlyWindowCore.P_VK_CREATED);
	}

	/** Called where Minecraft creates its window: the early window, or 0 to create one normally. */
	public static long takeOver(String wantedKind, String title, int width, int height, long flags) {
		String w = System.getProperty(EarlyWindowCore.P_WINDOW);
		if (w == null) {
			return 0;
		}
		String kind = System.getProperty(EarlyWindowCore.P_KIND);
		if (!kind.equals(wantedKind) || flags != EarlyWindowCore.MINECRAFT_FLAGS) {
			ObsidianCore.LOG.info("Early window not used (made for {}, Minecraft wants {}, flags {})", kind, wantedKind, flags);
			destroy();
			return 0;
		}
		long handle = Long.parseLong(w);
		releaseGlContext(handle);
		System.clearProperty(EarlyWindowCore.P_WINDOW);
		if (kind.equals("OPENGL")) {
			EarlyWindowCore.setMinecraftGlAttributes();
		}
		SDLVideo.SDL_SetWindowTitle(handle, title);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer cw = stack.mallocInt(1), ch = stack.mallocInt(1);
			SDLVideo.SDL_GetWindowSize(handle, cw, ch);
			if (cw.get(0) != width || ch.get(0) != height) {
				SDLVideo.SDL_SetWindowSize(handle, width, height);
			}
		}
		ObsidianCore.LOG.info("[obsidian] early window handed over to Minecraft ({})", kind);
		return handle;
	}

	/**
	 * Delete the early window's own OpenGL context. By the time Minecraft creates its window it has
	 * already created and made current its own context (GlDevice, on a helper window), so that one must
	 * be left alone: only if ours is still current is it unbound first.
	 */
	private static void releaseGlContext(long window) {
		String c = System.getProperty(EarlyWindowCore.P_CONTEXT);
		if (c != null) {
			long ours = Long.parseLong(c);
			if (SDLVideo.SDL_GL_GetCurrentContext() == ours) {
				SDLVideo.SDL_GL_MakeCurrent(window, 0);
				GL.setCapabilities(null);
			}
			SDLVideo.SDL_GL_DestroyContext(ours);
			System.clearProperty(EarlyWindowCore.P_CONTEXT);
		}
	}

	private static void destroy() {
		try {
			String w = System.getProperty(EarlyWindowCore.P_WINDOW);
			if (w != null) {
				releaseGlContext(Long.parseLong(w));
				SDLVideo.SDL_DestroyWindow(Long.parseLong(w));
			}
		} catch (Throwable ignored) {
			// best effort
		}
		System.clearProperty(EarlyWindowCore.P_WINDOW);
	}
}
