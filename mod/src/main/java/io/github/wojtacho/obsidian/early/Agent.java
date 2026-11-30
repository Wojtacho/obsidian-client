package io.github.wojtacho.obsidian.early;

import java.io.Reader;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BOOLEAN;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Java agent (-javaagent:obsidian-early.jar=<settings file>). Runs before Fabric and Minecraft, and
 * opens Minecraft's (Vulkan) window with Minecraft's loading screen within a fraction of a second.
 *
 * It deliberately does not use LWJGL: Minecraft loads its own copy of LWJGL later, and two LWJGL
 * copies sharing one SDL crash. Instead it calls the very same libSDL3.so file Minecraft will load
 * (so both share one SDL and one window) through Java's built-in native-call API. The logo and icon
 * pixels are prepared by Obsidian Client.
 *
 * <p>It also installs the {@link ClassCache} (transformed Minecraft/mod classes saved between starts).
 */
public final class Agent {
	private static final long MINECRAFT_FLAGS = 8224L;          // Window.createWindow
	private static final long SDL_WINDOW_VULKAN = 0x10000000L;
	private static final int SDL_INIT_VIDEO = 0x20;
	private static final int SDL_PIXELFORMAT_RGBA32 = 0x16762004;

	private Agent() {}

	public static void premain(String args, java.lang.instrument.Instrumentation inst) {
		premain(args); // the window first; Fabric (and with it the class cache's target) only starts after this returns
		try {
			ClassCache.install(inst);
		} catch (Throwable t) {
			System.err.println("[obsidian] class cache: " + t);
		}
	}

	public static void premain(String args) {
		long start = System.nanoTime();
		try {
			Properties p = new Properties();
			try (Reader r = Files.newBufferedReader(Path.of(args))) {
				p.load(r);
			}
			// Only Vulkan is opened this early ("default"/"opengl" start with OpenGL; Obsidian Core's
			// preLaunch fallback handles that). The agent is always on the command line, so the JVM
			// options, and with them Java's start-up cache, don't change with the graphics setting.
			String options = Files.exists(Path.of(p.getProperty("options"))) ? Files.readString(Path.of(p.getProperty("options"))) : "";
			if (!alwaysVulkan() && !options.contains("preferredGraphicsBackend:\"vulkan\"")) {
				return;
			}
			open(p);
			System.setProperty("obsidian.early.window.ms", Long.toString(System.currentTimeMillis()));
			System.setProperty("obsidian.early.report", "agent VULKAN in " + (System.nanoTime() - start) / 1_000_000 + " ms");
		} catch (Throwable t) {
			// Never stop the game from starting. Without a report, Obsidian Core tries again in preLaunch.
			System.err.println("[obsidian] early window agent: " + t);
		}
	}

	/** "alwaysVulkan" in config/obsidiancore.json (default: true). */
	private static boolean alwaysVulkan() {
		try {
			Path f = Path.of(System.getProperty("obsidian.instanceDir"), "config", "obsidiancore.json");
			return !Files.exists(f) || !Files.readString(f).replaceAll("\\s", "").contains("\"alwaysVulkan\":false");
		} catch (Exception e) {
			return false;
		}
	}

	private static MethodHandle fn(SymbolLookup sdl, String name, FunctionDescriptor d) {
		return Linker.nativeLinker().downcallHandle(sdl.find(name).orElseThrow(() -> new IllegalStateException(name)), d);
	}

	private static void open(Properties p) throws Throwable {
		Arena arena = Arena.global();
		SymbolLookup sdl = SymbolLookup.libraryLookup(Path.of(p.getProperty("sdl")), arena);
		MethodHandle setMeta = fn(sdl, "SDL_SetAppMetadataProperty", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS));
		MethodHandle setHint = fn(sdl, "SDL_SetHint", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS));
		MethodHandle init = fn(sdl, "SDL_Init", FunctionDescriptor.of(JAVA_BOOLEAN, JAVA_INT));
		MethodHandle vkLoad = fn(sdl, "SDL_Vulkan_LoadLibrary", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS));
		MethodHandle createWindow = fn(sdl, "SDL_CreateWindow", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_LONG));
		MethodHandle minSize = fn(sdl, "SDL_SetWindowMinimumSize", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, JAVA_INT, JAVA_INT));
		MethodHandle surfaceFrom = fn(sdl, "SDL_CreateSurfaceFrom", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
		MethodHandle setIcon = fn(sdl, "SDL_SetWindowIcon", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS));
		MethodHandle destroySurface = fn(sdl, "SDL_DestroySurface", FunctionDescriptor.ofVoid(ADDRESS));
		MethodHandle createRenderer = fn(sdl, "SDL_CreateRenderer", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
		MethodHandle createTexture = fn(sdl, "SDL_CreateTexture", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
		MethodHandle updateTexture = fn(sdl, "SDL_UpdateTexture", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
		MethodHandle outputSize = fn(sdl, "SDL_GetRenderOutputSize", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS, ADDRESS));
		MethodHandle drawColor = fn(sdl, "SDL_SetRenderDrawColor", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, JAVA_BYTE, JAVA_BYTE, JAVA_BYTE, JAVA_BYTE));
		MethodHandle clear = fn(sdl, "SDL_RenderClear", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS));
		MethodHandle renderTexture = fn(sdl, "SDL_RenderTexture", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
		MethodHandle present = fn(sdl, "SDL_RenderPresent", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS));
		MethodHandle destroyTexture = fn(sdl, "SDL_DestroyTexture", FunctionDescriptor.ofVoid(ADDRESS));
		MethodHandle destroyRenderer = fn(sdl, "SDL_DestroyRenderer", FunctionDescriptor.ofVoid(ADDRESS));
		MethodHandle pump = fn(sdl, "SDL_PumpEvents", FunctionDescriptor.ofVoid());

		try (Arena a = Arena.ofConfined()) {
			// Same app metadata and hints as RenderSystem.initBackendSystem(), before SDL starts.
			String[][] meta = {{"SDL.app.metadata.name", "Minecraft"}, {"SDL.app.metadata.version", p.getProperty("version", "")},
					{"SDL.app.metadata.identifier", "com.mojang.minecraft"}, {"SDL.app.metadata.creator", "Mojang Studios"},
					{"SDL.app.metadata.copyright", "Copyright Mojang AB."}, {"SDL.app.metadata.url", "https://www.minecraft.net"},
					{"SDL.app.metadata.type", "game"}};
			for (String[] m : meta) {
				setMeta.invoke(a.allocateFrom(m[0]), a.allocateFrom(m[1]));
			}
			String[][] hints = {{"SDL_NO_SIGNAL_HANDLERS", "1"}, {"SDL_VIDEO_MINIMIZE_ON_FOCUS_LOSS", "0"},
					{"SDL_QUIT_ON_LAST_WINDOW_CLOSE", "0"}, {"SDL_MOUSE_FOCUS_CLICKTHROUGH", "1"},
					{"SDL_ENABLE_SCREEN_KEYBOARD", "0"}, {"SDL_IME_IMPLEMENTED_UI", "composition"}};
			for (String[] h : hints) {
				setHint.invoke(a.allocateFrom(h[0]), a.allocateFrom(h[1]));
			}
			if (!(boolean) init.invoke(SDL_INIT_VIDEO)) {
				throw new IllegalStateException("SDL_Init failed");
			}
			// Default loader (libvulkan.so.1); Minecraft later reuses it (BackendLibraryMixin).
			if (!(boolean) vkLoad.invoke(MemorySegment.NULL)) {
				throw new IllegalStateException("no Vulkan loader");
			}
			System.setProperty("obsidian.early.vulkanLibraryLoaded", "true");
			MemorySegment window = (MemorySegment) createWindow.invoke(a.allocateFrom(p.getProperty("title", "Minecraft")),
					854, 480, MINECRAFT_FLAGS | SDL_WINDOW_VULKAN);
			if (window.address() == 0) {
				throw new IllegalStateException("SDL_CreateWindow failed");
			}
			System.setProperty("obsidian.early.window", Long.toString(window.address()));
			System.setProperty("obsidian.early.kind", "VULKAN");
			minSize.invoke(window, 320, 240);

			MemorySegment icon = raw(a, p.getProperty("icon"));
			if (icon != null) {
				int w = Integer.parseInt(p.getProperty("iconWidth")), h = Integer.parseInt(p.getProperty("iconHeight"));
				MemorySegment surface = (MemorySegment) surfaceFrom.invoke(w, h, SDL_PIXELFORMAT_RGBA32, icon, w * 4);
				if (surface.address() != 0) {
					setIcon.invoke(window, surface);
					destroySurface.invoke(surface);
				}
			}

			// Minecraft's loading screen: brand colour + Mojang Studios logo (LoadingOverlay layout).
			Screen screen = new Screen(window, raw(Arena.global(), p.getProperty("logo")),
					Integer.parseInt(p.getProperty("logoWidth")), Integer.parseInt(p.getProperty("logoHeight")),
					(byte) Integer.parseInt(p.getProperty("bgR")), (byte) Integer.parseInt(p.getProperty("bgG")),
					(byte) Integer.parseInt(p.getProperty("bgB")),
					createRenderer, createTexture, updateTexture, outputSize, drawColor, clear, renderTexture, present,
					destroyTexture, destroyRenderer);
			screen.draw();
			pump.invoke();
			startEventThread(screen, sdl);
		}
	}

	/**
	 * Minecraft's main thread is busy loading for several seconds and doesn't look at the window, so
	 * without this the desktop says "not responding" when the window is clicked, moved or maximized.
	 * This thread answers the window's events (and redraws at the new size) until Obsidian Core asks it
	 * to stop, right before Minecraft makes its first SDL call.
	 */
	private static void startEventThread(Screen screen, SymbolLookup sdl) {
		MethodHandle poll = fn(sdl, "SDL_PollEvent", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS));
		MethodHandle sizeInPixels = fn(sdl, "SDL_GetWindowSizeInPixels", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS, ADDRESS));
		Thread t = new Thread(() -> {
			try (Arena a = Arena.ofConfined()) {
				MemorySegment event = a.allocate(128); // sizeof(SDL_Event)
				MemorySegment w = a.allocate(JAVA_INT), h = a.allocate(JAVA_INT);
				sizeInPixels.invoke(screen.window, w, h);
				int lastW = w.get(JAVA_INT, 0), lastH = h.get(JAVA_INT, 0);
				while (System.getProperty("obsidian.early.stop") == null) {
					boolean resized = false;
					while ((boolean) poll.invoke(event)) {
						int type = event.get(JAVA_INT, 0);
						if (type == SDL_EVENT_QUIT || type == SDL_EVENT_WINDOW_CLOSE_REQUESTED) {
							System.exit(0); // closed while loading
						}
						resized |= type == SDL_EVENT_WINDOW_RESIZED || type == SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED
								|| type == SDL_EVENT_WINDOW_MAXIMIZED || type == SDL_EVENT_WINDOW_RESTORED
								|| type == SDL_EVENT_WINDOW_EXPOSED;
					}
					if (resized) {
						sizeInPixels.invoke(screen.window, w, h);
						if (w.get(JAVA_INT, 0) != lastW || h.get(JAVA_INT, 0) != lastH) {
							lastW = w.get(JAVA_INT, 0);
							lastH = h.get(JAVA_INT, 0);
							screen.draw();
						}
					}
					Thread.sleep(10);
				}
			} catch (Throwable e) {
				System.err.println("[obsidian] early window events: " + e);
			} finally {
				System.setProperty("obsidian.early.stopped", "true");
			}
		}, "Obsidian early window");
		t.setDaemon(true);
		System.setProperty("obsidian.early.eventThread", "true");
		t.start();
	}

	private static final int SDL_EVENT_QUIT = 256;
	private static final int SDL_EVENT_WINDOW_EXPOSED = 516;
	private static final int SDL_EVENT_WINDOW_RESIZED = 518;
	private static final int SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED = 519;
	private static final int SDL_EVENT_WINDOW_MAXIMIZED = 522;
	private static final int SDL_EVENT_WINDOW_RESTORED = 523;
	private static final int SDL_EVENT_WINDOW_CLOSE_REQUESTED = 528;

	/** Draws the loading screen with a short-lived SDL (Vulkan) renderer. */
	private record Screen(MemorySegment window, MemorySegment logo, int tw, int th, byte bgR, byte bgG, byte bgB,
			MethodHandle createRenderer, MethodHandle createTexture, MethodHandle updateTexture, MethodHandle outputSize,
			MethodHandle drawColor, MethodHandle clear, MethodHandle renderTexture, MethodHandle present,
			MethodHandle destroyTexture, MethodHandle destroyRenderer) {
		void draw() throws Throwable {
			try (Arena a = Arena.ofConfined()) {
				MemorySegment renderer = (MemorySegment) createRenderer.invoke(window, a.allocateFrom("vulkan"));
				if (renderer.address() == 0) {
					throw new IllegalStateException("SDL_CreateRenderer failed");
				}
				MemorySegment texture = (MemorySegment) createTexture.invoke(renderer, SDL_PIXELFORMAT_RGBA32, 0, tw, th);
				updateTexture.invoke(texture, MemorySegment.NULL, logo, tw * 4);
				MemorySegment ow = a.allocate(JAVA_INT), oh = a.allocate(JAVA_INT);
				outputSize.invoke(renderer, ow, oh);
				int width = ow.get(JAVA_INT, 0), height = oh.get(JAVA_INT, 0);
				drawColor.invoke(renderer, bgR, bgG, bgB, (byte) 255);
				clear.invoke(renderer);
				double d = Math.min(width * 0.75, height) * 0.25;
				float halfH = (int) d, halfW = (int) (d * 2);
				float cx = width / 2f, top = height / 2f - (int) (d * 0.5);
				renderTexture.invoke(renderer, texture, rect(a, 0, 0, tw, th / 2f), rect(a, cx - halfW, top, halfW, halfH));
				renderTexture.invoke(renderer, texture, rect(a, 0, th / 2f, tw, th / 2f), rect(a, cx, top, halfW, halfH));
				present.invoke(renderer);
				destroyTexture.invoke(texture);
				// Removed right after drawing: the compositor keeps showing the frame, and the driver has
				// time to clean up before Minecraft sets up its own Vulkan surface on this window.
				destroyRenderer.invoke(renderer);
			}
		}
	}

	private static MemorySegment rect(Arena a, float x, float y, float w, float h) {
		MemorySegment r = a.allocate(JAVA_FLOAT, 4);
		r.setAtIndex(JAVA_FLOAT, 0, x);
		r.setAtIndex(JAVA_FLOAT, 1, y);
		r.setAtIndex(JAVA_FLOAT, 2, w);
		r.setAtIndex(JAVA_FLOAT, 3, h);
		return r;
	}

	private static MemorySegment raw(Arena a, String file) throws Exception {
		if (file == null || file.isEmpty() || !Files.exists(Path.of(file))) {
			return null;
		}
		byte[] bytes = Files.readAllBytes(Path.of(file));
		return a.allocate(bytes.length).copyFrom(MemorySegment.ofArray(bytes));
	}
}
