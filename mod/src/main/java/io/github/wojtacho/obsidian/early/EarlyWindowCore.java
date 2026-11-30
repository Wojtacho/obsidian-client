package io.github.wojtacho.obsidian.early;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLRender;
import org.lwjgl.sdl.SDLSurface;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDLVulkan;
import org.lwjgl.sdl.SDL_FRect;
import org.lwjgl.sdl.SDL_Surface;
import org.lwjgl.sdl.SDL_Texture;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.Configuration;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.vulkan.VK;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Opens Minecraft's window early, showing Minecraft's own loading screen (Mojang Studios logo from the
 * game's texture), created exactly as Minecraft's graphics backend would create it. Has no Minecraft or
 * Fabric dependencies, so it can run from a Java agent before Fabric starts (Agent) or from Fabric's
 * preLaunch (fallback). The result is published as system properties for the hand-over in Obsidian Core.
 */
public final class EarlyWindowCore {
	public static final long MINECRAFT_FLAGS = 8224L; // Window.createWindow
	private static final long SDL_WINDOW_OPENGL = 0x2L;
	private static final long SDL_WINDOW_VULKAN = 0x10000000L;
	private static final int SDL_INIT_VIDEO = 0x20;
	private static final int SDL_PIXELFORMAT_RGBA32 = 0x16762004;

	public static final String P_WINDOW = "obsidian.early.window";
	public static final String P_KIND = "obsidian.early.kind"; // VULKAN or OPENGL
	public static final String P_CONTEXT = "obsidian.early.glContext";
	public static final String P_GL_LOADED = "obsidian.early.glLibraryLoaded";
	public static final String P_VK_LOADED = "obsidian.early.vulkanLibraryLoaded";
	public static final String P_VK_CREATED = "obsidian.early.vulkanCreated";
	public static final String P_SHOWN_MS = "obsidian.early.shownAtMs";

	private EarlyWindowCore() {}

	public static boolean isOpen() {
		return System.getProperty(P_WINDOW) != null;
	}

	/** @return a short description of what happened, for logging */
	public static String open(Path gameDir, String version, String title, Path icon) throws Exception {
		if (isOpen()) {
			return "already open";
		}
		long t0 = System.nanoTime();
		StringBuilder timing = new StringBuilder();
		List<String> options = Files.exists(gameDir.resolve("options.txt"))
				? Files.readAllLines(gameDir.resolve("options.txt")) : List.of();
		// Otherwise Vulkan is tried first only when the setting is "vulkan" ("default" and "opengl" start with OpenGL).
		boolean vulkan = io.github.wojtacho.obsidian.ObsidianConfig.get().alwaysVulkan || options.contains("preferredGraphicsBackend:\"vulkan\"");
		boolean dark = options.contains("darkMojangStudiosBackground:true");

		useMinecraftsSdl();
		Library.initialize(); // as NativeLibrariesBootstrap.loadLWJGLSystem()
		// Same app metadata and hints as RenderSystem.initBackendSystem(), before SDL starts.
		SDLInit.SDL_SetAppMetadataProperty("SDL.app.metadata.name", "Minecraft");
		SDLInit.SDL_SetAppMetadataProperty("SDL.app.metadata.version", version);
		SDLInit.SDL_SetAppMetadataProperty("SDL.app.metadata.identifier", "com.mojang.minecraft");
		SDLInit.SDL_SetAppMetadataProperty("SDL.app.metadata.creator", "Mojang Studios");
		SDLInit.SDL_SetAppMetadataProperty("SDL.app.metadata.copyright", "Copyright Mojang AB.");
		SDLInit.SDL_SetAppMetadataProperty("SDL.app.metadata.url", "https://www.minecraft.net");
		SDLInit.SDL_SetAppMetadataProperty("SDL.app.metadata.type", "game");
		SDLHints.SDL_SetHint("SDL_NO_SIGNAL_HANDLERS", "1");
		SDLHints.SDL_SetHint("SDL_VIDEO_MINIMIZE_ON_FOCUS_LOSS", "0");
		SDLHints.SDL_SetHint("SDL_QUIT_ON_LAST_WINDOW_CLOSE", "0");
		SDLHints.SDL_SetHint("SDL_MOUSE_FOCUS_CLICKTHROUGH", "1");
		SDLHints.SDL_SetHint("SDL_ENABLE_SCREEN_KEYBOARD", "0");
		SDLHints.SDL_SetHint("SDL_IME_IMPLEMENTED_UI", "composition");
		lap(timing, "lwjgl", t0);
		if (!SDLInit.SDL_Init(SDL_INIT_VIDEO)) {
			throw new IllegalStateException("SDL_Init failed");
		}
		lap(timing, "sdl", t0);
		byte[] logo = resource("assets/minecraft/textures/gui/title/mojangstudios.png");
		int bgR = dark ? 0 : 239, bgG = dark ? 0 : 50, bgB = dark ? 0 : 61;

		long window;
		String kind;
		if (vulkan && createVulkan()) {
			window = SDLVideo.SDL_CreateWindow(title, 854, 480, MINECRAFT_FLAGS | SDL_WINDOW_VULKAN);
			kind = "VULKAN";
		} else {
			// As GlBackend.loadLibrary() + createWindow().
			if (!SDLVideo.SDL_GL_LoadLibrary(((SharedLibrary) GL.getFunctionProvider()).getPath())) {
				throw new IllegalStateException("SDL_GL_LoadLibrary failed");
			}
			System.setProperty(P_GL_LOADED, "true");
			setMinecraftGlAttributes();
			window = SDLVideo.SDL_CreateWindow(title, 854, 480, MINECRAFT_FLAGS | SDL_WINDOW_OPENGL);
			kind = "OPENGL";
		}
		if (window == 0) {
			throw new IllegalStateException("SDL_CreateWindow failed");
		}
		lap(timing, "window", t0);
		System.setProperty(P_WINDOW, Long.toString(window));
		System.setProperty(P_KIND, kind);
		SDLVideo.SDL_SetWindowMinimumSize(window, 320, 240);
		if (icon != null && Files.exists(icon)) {
			setIcon(window, Files.readAllBytes(icon));
		}
		lap(timing, "icon", t0);
		Object[] pixels = logoPixels(logo, bgR, bgG, bgB);
		if (kind.equals("VULKAN")) {
			drawWithSdlRenderer(window, pixels, bgR, bgG, bgB);
		} else {
			long context = SDLVideo.SDL_GL_CreateContext(window);
			if (context == 0) {
				throw new IllegalStateException("SDL_GL_CreateContext failed");
			}
			System.setProperty(P_CONTEXT, Long.toString(context));
			SDLVideo.SDL_GL_MakeCurrent(window, context);
			GL.createCapabilities();
			drawWithGl(window, pixels, bgR, bgG, bgB);
		}
		SDLEvents.SDL_PumpEvents();
		lap(timing, "drawn", t0);
		System.setProperty(P_SHOWN_MS, Long.toString(System.currentTimeMillis()));
		return kind + " [" + timing + "]";
	}

	/**
	 * Load the very same SDL file Minecraft will load, so both share one SDL (and the window handle means
	 * the same thing to both). Minecraft extracts LWJGL's natives to <extract path>/<LWJGL version>/<arch>
	 * (NativeLibrariesBootstrap.configureLWJGLLibraryPath). Only SDL is pointed there: LWJGL's own core
	 * library must not be loaded twice from one file.
	 */
	private static void useMinecraftsSdl() {
		String extract = Configuration.SHARED_LIBRARY_EXTRACT_PATH.get();
		if (extract == null || Configuration.SDL_LIBRARY_NAME.get() != null) {
			return;
		}
		Path dir = Path.of(extract, org.lwjgl.Version.getVersion().replace(' ', '-'),
				org.lwjgl.system.Platform.getArchitecture().name().toLowerCase(java.util.Locale.ROOT));
		Path sdl = dir.resolve(System.mapLibraryName("SDL3"));
		if (!Files.exists(sdl)) {
			throw new IllegalStateException("Minecraft has not extracted SDL yet (first start)");
		}
		Configuration.SDL_LIBRARY_NAME.set(sdl.toString());
	}

	private static void lap(StringBuilder sb, String what, long t0) {
		sb.append(sb.length() > 0 ? " " : "").append(what).append(' ').append((System.nanoTime() - t0) / 1_000_000);
	}

	/** As NativeLibrariesBootstrap.tryLoadingVulkan() + VulkanBackend.loadLibrary(). */
	private static boolean createVulkan() {
		try {
			if (Configuration.VULKAN_EXPLICIT_INIT.get() == null) {
				Configuration.VULKAN_EXPLICIT_INIT.set(true);
			}
			VK.create();
			System.setProperty(P_VK_CREATED, "true");
		} catch (Throwable t) {
			return false; // no Vulkan loader: Minecraft will use OpenGL
		}
		if (!SDLVulkan.SDL_Vulkan_LoadLibrary(((SharedLibrary) VK.getFunctionProvider()).getPath())) {
			return false;
		}
		System.setProperty(P_VK_LOADED, "true");
		return true;
	}

	/** Exactly what GlBackend.createWindow sets before it creates the window. */
	public static void setMinecraftGlAttributes() {
		SDLVideo.SDL_GL_SetAttribute(17, 3);
		SDLVideo.SDL_GL_SetAttribute(18, 3);
		SDLVideo.SDL_GL_SetAttribute(20, 1);
		SDLVideo.SDL_GL_SetAttribute(19, 2);
		SDLVideo.SDL_GL_SetAttribute(22, 1);
	}

	private static byte[] resource(String path) throws Exception {
		try (InputStream in = ClassLoader.getSystemClassLoader().getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException(path + " not found");
			}
			return in.readAllBytes();
		}
	}

	private static Object[] decode(byte[] png) {
		ByteBuffer file = MemoryUtil.memAlloc(png.length).put(png).flip();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer x = stack.mallocInt(1), y = stack.mallocInt(1), c = stack.mallocInt(1);
			ByteBuffer pixels = STBImage.stbi_load_from_memory(file, x, y, c, 4);
			if (pixels == null) {
				throw new IllegalStateException("could not decode image");
			}
			return new Object[] {pixels, x.get(0), y.get(0)};
		} finally {
			MemoryUtil.memFree(file);
		}
	}

	private static void setIcon(long window, byte[] png) {
		Object[] img = decode(png);
		ByteBuffer pixels = (ByteBuffer) img[0];
		int w = (int) img[1], h = (int) img[2];
		SDL_Surface surface = SDLSurface.SDL_CreateSurfaceFrom(w, h, SDL_PIXELFORMAT_RGBA32, pixels, w * 4);
		if (surface != null) {
			SDLVideo.SDL_SetWindowIcon(window, surface);
			SDLSurface.SDL_DestroySurface(surface);
		}
		STBImage.stbi_image_free(pixels);
	}

	/** The logo blended onto the background colour (so drawing it is a plain copy). */
	private static Object[] logoPixels(byte[] png, int bgR, int bgG, int bgB) {
		Object[] img = decode(png);
		ByteBuffer pixels = (ByteBuffer) img[0];
		int n = (int) img[1] * (int) img[2];
		for (int i = 0; i < n; i++) {
			int a = pixels.get(i * 4 + 3) & 0xFF;
			pixels.put(i * 4, (byte) ((bgR * (255 - a) + 255 * a) / 255));
			pixels.put(i * 4 + 1, (byte) ((bgG * (255 - a) + 255 * a) / 255));
			pixels.put(i * 4 + 2, (byte) ((bgB * (255 - a) + 255 * a) / 255));
			pixels.put(i * 4 + 3, (byte) 255);
		}
		return img;
	}

	/** LoadingOverlay layout: d = min(w * 0.75, h) * 0.25; each logo half is 2d x d around the centre. */
	private static float[][] logoRects(int width, int height) {
		double d = Math.min(width * 0.75, height) * 0.25;
		float halfH = (int) d, halfW = (int) (d * 2);
		float cx = width / 2f, top = height / 2f - (int) (d * 0.5);
		return new float[][] {{cx - halfW, top, halfW, halfH}, {cx, top, halfW, halfH}};
	}

	/**
	 * Vulkan windows: SDL's own 2D renderer, removed right after the first frame. The compositor keeps
	 * showing that frame, and the driver has seconds to clean up before Minecraft sets up its own Vulkan
	 * surface here (removing it just before that crashed the NVIDIA driver).
	 */
	private static void drawWithSdlRenderer(long window, Object[] img, int bgR, int bgG, int bgB) {
		long renderer = SDLRender.SDL_CreateRenderer(window, "vulkan");
		if (renderer == 0) {
			throw new IllegalStateException("SDL_CreateRenderer failed");
		}
		ByteBuffer pixels = (ByteBuffer) img[0];
		int tw = (int) img[1], th = (int) img[2];
		SDL_Texture texture = SDLRender.SDL_CreateTexture(renderer, SDL_PIXELFORMAT_RGBA32, 0, tw, th);
		SDLRender.SDL_UpdateTexture(texture, null, pixels, tw * 4);
		STBImage.stbi_image_free(pixels);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer pw = stack.mallocInt(1), ph = stack.mallocInt(1);
			SDLRender.SDL_GetRenderOutputSize(renderer, pw, ph);
			float[][] r = logoRects(pw.get(0), ph.get(0));
			SDLRender.SDL_SetRenderDrawColor(renderer, (byte) bgR, (byte) bgG, (byte) bgB, (byte) 255);
			SDLRender.SDL_RenderClear(renderer);
			SDLRender.SDL_RenderTexture(renderer, texture, SDL_FRect.malloc(stack).set(0, 0, tw, th / 2f),
					SDL_FRect.malloc(stack).set(r[0][0], r[0][1], r[0][2], r[0][3]));
			SDLRender.SDL_RenderTexture(renderer, texture, SDL_FRect.malloc(stack).set(0, th / 2f, tw, th / 2f),
					SDL_FRect.malloc(stack).set(r[1][0], r[1][1], r[1][2], r[1][3]));
		}
		SDLRender.SDL_RenderPresent(renderer);
		SDLRender.SDL_DestroyTexture(texture);
		SDLRender.SDL_DestroyRenderer(renderer);
	}

	/** OpenGL windows: our own context (removed at hand-over), logo copied with glBlitFramebuffer. */
	private static void drawWithGl(long window, Object[] img, int bgR, int bgG, int bgB) {
		int width, height;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer pw = stack.mallocInt(1), ph = stack.mallocInt(1);
			SDLVideo.SDL_GetWindowSizeInPixels(window, pw, ph);
			width = pw.get(0);
			height = ph.get(0);
		}
		GL33C.glViewport(0, 0, width, height);
		GL33C.glClearColor(bgR / 255f, bgG / 255f, bgB / 255f, 1f);
		GL33C.glClear(GL33C.GL_COLOR_BUFFER_BIT);
		ByteBuffer pixels = (ByteBuffer) img[0];
		int tw = (int) img[1], th = (int) img[2];
		int texture = GL33C.glGenTextures();
		GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, texture);
		GL33C.glPixelStorei(GL33C.GL_UNPACK_ALIGNMENT, 1);
		GL33C.glTexImage2D(GL33C.GL_TEXTURE_2D, 0, GL33C.GL_RGBA8, tw, th, 0, GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, pixels);
		STBImage.stbi_image_free(pixels);
		int fbo = GL33C.glGenFramebuffers();
		GL33C.glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, fbo);
		GL33C.glFramebufferTexture2D(GL33C.GL_READ_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0, GL33C.GL_TEXTURE_2D, texture, 0);
		GL33C.glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, 0);
		float[][] r = logoRects(width, height);
		int half = th / 2;
		// Image rows run top-down, GL's y axis runs up: map the image top to the destination top.
		for (int i = 0; i < 2; i++) {
			int dx = (int) r[i][0], dTop = (int) r[i][1], dw = (int) r[i][2], dh = (int) r[i][3];
			GL33C.glBlitFramebuffer(0, i * half, tw, i * half + half, dx, height - dTop, dx + dw, height - (dTop + dh),
					GL33C.GL_COLOR_BUFFER_BIT, GL33C.GL_LINEAR);
		}
		GL33C.glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, 0);
		GL33C.glDeleteFramebuffers(fbo);
		GL33C.glDeleteTextures(texture);
		SDLVideo.SDL_GL_SwapWindow(window);
	}
}
