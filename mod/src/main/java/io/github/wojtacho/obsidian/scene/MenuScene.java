package io.github.wojtacho.obsidian.scene;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.ui.Heads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.joml.Vector3f;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

/**
 * The main menu's background: a small 3D village that only exists here. One shader ray-traces it (shadows,
 * lamp light, ice reflections, aurora, snow), a second smooths edges and adds glow. It reacts to the mouse:
 * drag to look around, scroll to zoom, click the ground to walk there, lamps and windows to switch them,
 * villagers and yourself to jump, the crystal to set it off.
 */
public final class MenuScene {
	private static final int LIGHTS = 16, PARTS = 30, FIGURES = 3;
	private static final int FLOATS = (7 + LIGHTS + FIGURES + PARTS * 6) * 4;
	private static final float TAN = (float) Math.tan(Math.toRadians(24));

	private enum State { NEW, COMPILING, READY, FAILED }

	private static State state = State.NEW;
	private static Village village;
	private static DynamicTexture voxels, tiles, villagerSkin;
	private static String packs = "";
	private static MappableRingBuffer uniforms;
	private static TextureTarget raw, done;
	private static CompletableFuture<CompiledRenderPipeline.Pending> pendingScene, pendingFinish;
	private static CompiledRenderPipeline scenePipeline, finishPipeline;
	private static long startedAt, lastFrame, readyAt;

	// camera
	private static final float HOME = -0.10f;
	private static float yaw = HOME, pitch = 0.13f, distance = 15.5f, wantYaw = HOME, wantPitch = 0.13f, wantDistance = 15.5f, swayX, swayY, idle;
	private static final Vector3f target = new Vector3f(33.2f, 8.1f, 31f), eye = new Vector3f(), right = new Vector3f(), up = new Vector3f(), forward = new Vector3f();
	/** Moves the picture aside (share of the half width) so the card on the right doesn't cover its middle. */
	private static float shift, wantShift;
	private static float aspect = 1.78f, time, pulseAge = 100;

	private static Figure player;
	private static final Figure[] figures = new Figure[FIGURES];
	private static final Random random = new Random();
	private static Hit hover;
	private static final float[] parts = new float[PARTS * 24];
	private static float quality = 1;
	private static int slow, fast;

	private record Hit(int x, int y, int z, int figure, Village.Lamp lamp, boolean crystal, boolean ground, double t) {
		boolean clickable() {
			return figure >= 0 || lamp != null || crystal;
		}
	}

	private MenuScene() {}

	public static boolean enabled() {
		ObsidianConfig c = ObsidianConfig.get();
		return c.customMainMenu && c.menuScene && state != State.FAILED;
	}

	/** The scene can be drawn (its shaders are compiled). */
	public static boolean ready() {
		return state == State.READY && enabled();
	}

	/** Starts preparing (in the background) when needed. */
	public static void prepare() {
		if (!enabled()) {
			return;
		}
		try {
			if (state == State.NEW) {
				start();
			} else if (state == State.COMPILING && pendingScene.isDone() && pendingFinish.isDone()) {
				scenePipeline = pendingScene.join().finishCompile();
				finishPipeline = pendingFinish.join().finishCompile();
				if (scenePipeline == null || finishPipeline == null) {
					throw new IllegalStateException("the shaders did not compile");
				}
				state = State.READY;
				readyAt = Util.getMillis();
				ObsidianCore.LOG.info("[obsidian] menu scene ready after {} ms", Util.getMillis() - startedAt);
			}
		} catch (Throwable t) {
			fail(t);
		}
	}

	private static void fail(Throwable t) {
		ObsidianCore.LOG.warn("The menu scene is off for this session", t);
		state = State.FAILED;
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath("obsidiancore", path);
	}

	private static void start() throws Exception {
		state = State.COMPILING;
		startedAt = Util.getMillis();
		Minecraft mc = Minecraft.getInstance();
		Map<Identifier, String> code = new HashMap<>();
		for (String f : new String[] {"screen.vsh", "village.fsh", "finish.fsh"}) {
			try (var in = mc.getResourceManager().open(id("shaders/menu/" + f))) {
				code.put(id("menu/" + f.substring(0, f.indexOf('.'))), new String(in.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
		ShaderSource source = new ShaderSource() {
			@Override
			public String getShader(Identifier shader, ShaderType type) {
				return code.get(shader);
			}

			@Override
			public CachedIncludeSource getInclude(Identifier include) {
				return null;
			}

			@Override
			public void close() {
			}
		};
		RenderPipeline scene = pipeline("village", BindGroupLayout.builder().withUniform("Voxels", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("Tiles", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("Skin", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("Villager", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("Scene", UniformType.UNIFORM_BUFFER).build());
		RenderPipeline finish = pipeline("finish", BindGroupLayout.builder().withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER).build());
		pendingScene = RenderSystem.getDevice().compilePipeline(scene, source, Util.backgroundExecutor());
		pendingFinish = RenderSystem.getDevice().compilePipeline(finish, source, Util.backgroundExecutor());

		village = new Village();
		voxels = new DynamicTexture(() -> "Obsidian menu village", village.voxelImage());
		pictures(mc);
		uniforms = new MappableRingBuffer(() -> "Obsidian menu scene", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, FLOATS * 4);
		figures[0] = player = new Figure(false, 31.5, 26.5, (float) Math.PI + 0.35f);
		figures[1] = new Figure(true, 37.5, 29.5, 1);
		figures[2] = new Figure(true, 27.5, 41.5, 2);
		for (Figure f : figures) {
			f.y = village.floorAt(f.x, f.z);
		}
	}

	private static RenderPipeline pipeline(String fragment, BindGroupLayout layout) {
		return RenderPipeline.builder().withLocation(id("pipeline/menu_" + fragment)).withVertexShader(id("menu/screen")).withFragmentShader(id("menu/" + fragment))
				.withBindGroupLayout(layout).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withCull(false)
				.withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, 15)).build();
	}

	/** Block and villager pictures from the active resource packs. */
	private static void pictures(Minecraft mc) {
		String now = String.join(",", mc.getResourcePackRepository().getSelectedIds());
		if (now.equals(packs)) {
			return;
		}
		packs = now;
		if (tiles != null) {
			tiles.close();
			villagerSkin.close();
		}
		tiles = new DynamicTexture(() -> "Obsidian menu tiles", village.tileImage(mc.getResourceManager()));
		villagerSkin = new DynamicTexture(() -> "Obsidian menu villager", village.villagerImage(mc.getResourceManager()));
	}

	/** The menu was opened. */
	public static void opened() {
		idle = 0;
		if (village != null && state == State.READY) {
			pictures(Minecraft.getInstance());
		}
	}

	// ------------------------------------------------------------------ drawing

	/** Renders a frame and draws it over the whole screen. */
	public static void draw(GuiGraphicsExtractor g, int w, int h) {
		try {
			Minecraft mc = Minecraft.getInstance();
			long now = System.nanoTime();
			float dt = lastFrame == 0 ? 0 : Math.min(0.1f, (now - lastFrame) / 1e9f);
			lastFrame = now;
			adapt(mc);
			int pw = Math.max(64, Math.round(mc.getWindow().getWidth() * quality)), ph = Math.max(64, Math.round(mc.getWindow().getHeight() * quality));
			if (raw == null || raw.width != pw || raw.height != ph) {
				if (raw == null) {
					raw = new TextureTarget("Obsidian menu scene", pw, ph, GpuFormat.RGBA8_UNORM, null);
					done = new TextureTarget("Obsidian menu scene smoothed", pw, ph, GpuFormat.RGBA8_UNORM, null);
				} else {
					raw.resize(pw, ph);
					done.resize(pw, ph);
				}
			}
			aspect = pw / (float) ph;
			update(mc, dt);
			render(mc);
			GpuSampler linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
			g.blit(done.getColorTextureView(), linear, 0, 0, w, h, 0, 1, 1, 0);
			float fade = 1 - (Util.getMillis() - readyAt) / 900f;
			if (fade > 0) {
				g.fill(0, 0, w, h, (int) (fade * 255) << 24);
			}
		} catch (Throwable t) {
			fail(t);
		}
	}

	/** Keeps it smooth on slower graphics cards by rendering at a lower resolution. */
	private static void adapt(Minecraft mc) {
		int fps = mc.getFps();
		if (!mc.isWindowActive() || fps < 5 || Util.getMillis() - readyAt < 3000) {
			return;
		}
		slow = fps < 48 ? slow + 1 : 0;
		fast = fps > 57 ? fast + 1 : 0;
		if (slow > 90 && quality > 0.5f) {
			quality = quality > 0.8f ? 0.75f : 0.5f;
			slow = 0;
		}
	}

	private static void render(Minecraft mc) {
		User user = mc.getUser();
		PlayerSkin skin = Heads.skin(user.getProfileId(), user.getName(), user.getAccessToken().startsWith("eyJ"));
		GpuTextureView skinView = mc.getTextureManager().getTexture(skin.body().texturePath()).getTextureView();

		try (GpuBufferSlice.MappedView view = uniforms.currentBuffer().map(false, true)) {
			Std140Builder b = Std140Builder.intoBuffer(view.data());
			b.putVec4(eye.x, eye.y, eye.z, TAN);
			b.putVec4(right.x, right.y, right.z, aspect);
			b.putVec4(up.x, up.y, up.z, time);
			b.putVec4(forward.x, forward.y, forward.z, pulseAge);
			boolean mark = hover != null && hover.figure < 0 && (hover.clickable() || hover.ground);
			b.putVec4(mark ? hover.x : 0, mark ? hover.y : 0, mark ? hover.z : 0, mark ? 1 : 0);
			b.putVec4(village.monumentX + 0.5f, Village.GROUND + 4, village.monumentZ + 0.5f, hover == null ? 0 : hover.figure + 1);
			b.putVec4(Math.min(LIGHTS, village.lamps.size()), shift, quality > 0.6f ? 1 : 0, Village.GROUND);
			for (int i = 0; i < LIGHTS; i++) {
				if (i < village.lamps.size()) {
					Village.Lamp l = village.lamps.get(i);
					float flicker = 1 + 0.04f * (float) Math.sin(time * (5 + i % 3) + i * 2.1);
					b.putVec4(l.x + 0.5f, l.y + 0.35f, l.z + 0.5f, l.level * l.strength * flicker);
				} else {
					b.putVec4(0, -50, 0, 0);
				}
			}
			for (Figure f : figures) {
				b.putVec4((float) f.x, (float) f.y + 0.95f, (float) f.z, 1.35f);
			}
			int at = 0;
			for (Figure f : figures) {
				at = f.write(parts, at, skin.model() == PlayerModelType.SLIM, time);
			}
			for (int i = 0; i < parts.length; i += 4) {
				b.putVec4(parts[i], parts[i + 1], parts[i + 2], parts[i + 3]);
			}
		}
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		GpuSampler linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		var encoder = RenderSystem.getDevice().createCommandEncoder();
		try (RenderPass p = encoder.createRenderPass(() -> "Obsidian menu scene", raw.getColorTextureView(), Optional.empty())) {
			p.setPipeline(scenePipeline);
			p.setUniform("Scene", uniforms.currentBuffer());
			p.setUniform("Voxels", voxels.getTextureView(), nearest);
			p.setUniform("Tiles", tiles.getTextureView(), nearest);
			p.setUniform("Skin", skinView, nearest);
			p.setUniform("Villager", villagerSkin.getTextureView(), nearest);
			p.draw(3, 1, 0, 0);
		}
		try (RenderPass p = encoder.createRenderPass(() -> "Obsidian menu scene finish", done.getColorTextureView(), Optional.empty())) {
			p.setPipeline(finishPipeline);
			p.setUniform("InSampler", raw.getColorTextureView(), linear);
			p.draw(3, 1, 0, 0);
		}
		uniforms.rotate();
	}

	// ------------------------------------------------------------------ simulation

	private static void update(Minecraft mc, float dt) {
		time += dt;
		shift += (wantShift - shift) * Math.min(1, dt * 5);
		pulseAge += dt;
		idle += dt;
		for (Village.Lamp l : village.lamps) {
			l.level += ((l.on ? 1 : 0) - l.level) * Math.min(1, dt * 9);
		}
		// A slow drift while nobody touches it, and a little parallax with the mouse.
		if (idle > 12) {
			wantYaw = HOME + (wantYaw - HOME) * (1 - Math.min(1, dt * 0.15f));
		}
		float drift = (float) Math.sin(time * 0.12) * 0.07f;
		float e = Math.min(1, dt * 6);
		yaw += (wantYaw - yaw) * e;
		pitch += (wantPitch - pitch) * e;
		distance += (wantDistance - distance) * e;
		float a = yaw + drift + swayX, p = pitch + swayY;
		Vector3f out = new Vector3f((float) (Math.sin(a) * Math.cos(p)), (float) Math.sin(p), (float) (-Math.cos(a) * Math.cos(p)));
		float d = distance;
		Hit wall = cast(target, out, distance + 0.6, false);
		if (wall != null) {
			d = Math.max(3.5f, (float) wall.t - 0.6f);
		}
		eye.set(out).mul(d).add(target);
		forward.set(out).negate();
		forward.cross(0, 1, 0, right).normalize();
		right.cross(forward, up).normalize();

		for (int i = 0; i < FIGURES; i++) {
			Figure f = figures[i];
			float ly = f.yaw, lp = 0;
			if (f == player && !f.walking()) { // you look at the camera
				ly = (float) Math.atan2(eye.x - f.x, eye.z - f.z);
				lp = -(float) Math.atan2(eye.y - f.y - 1.6, Math.hypot(eye.x - f.x, eye.z - f.z)) * 0.6f;
				if (Math.abs(Figure.wrap(ly - f.yaw)) > 1.0f) {
					f.yaw += Figure.wrap(ly - f.yaw) * Math.min(1, dt * 2.5f);
				}
			} else if (f != player && !f.walking()) {
				if (Math.hypot(player.x - f.x, player.z - f.z) < 5) { // villagers look at you when you are near
					ly = (float) Math.atan2(player.x - f.x, player.z - f.z);
					if (Math.abs(Figure.wrap(ly - f.yaw)) > 0.7f) { // turn around rather than twist the neck
						f.yaw += Figure.wrap(ly - f.yaw) * Math.min(1, dt * 2);
					}
				}
				f.wait -= dt;
				if (f.wait <= 0) {
					f.wait = 3 + random.nextFloat() * 6;
					f.go(village.route(f.x, f.z, 20 + random.nextInt(25), 22 + random.nextInt(25)));
				}
			}
			// Villagers let others pass, and choose another way when nobody moves.
			boolean stop = false;
			if (f != player && f.walking()) {
				for (Figure o : figures) {
					double ox = o.x - f.x, oz = o.z - f.z;
					if (o != f && Math.hypot(ox, oz) < 1.0 && ox * Math.sin(f.yaw) + oz * Math.cos(f.yaw) > 0.2) {
						stop = true;
					}
				}
				f.blocked = stop ? f.blocked + dt : 0;
				if (f.blocked > 1.5f) {
					f.blocked = 0;
					f.wait = 0.5f;
					f.go(List.of());
				}
			}
			f.update(village, dt, ly, lp, stop);
		}
	}

	// ------------------------------------------------------------------ mouse

	private static Vector3f ray(double mx, double my, int w, int h) {
		float sx = (float) (mx / w * 2 - 1 + shift) * TAN * aspect, sy = (float) (1 - my / h * 2) * TAN;
		return new Vector3f(forward).add(new Vector3f(right).mul(sx)).add(new Vector3f(up).mul(sy)).normalize();
	}

	/** First block (and, for the mouse, lamp, figure or crystal) along a ray. */
	private static Hit cast(Vector3f o, Vector3f d, double max, boolean mouse) {
		int x = (int) Math.floor(o.x), y = (int) Math.floor(o.y), z = (int) Math.floor(o.z);
		int sx = d.x > 0 ? 1 : -1, sy = d.y > 0 ? 1 : -1, sz = d.z > 0 ? 1 : -1;
		double ix = Math.abs(1 / d.x), iy = Math.abs(1 / d.y), iz = Math.abs(1 / d.z);
		double tx = (d.x > 0 ? x + 1 - o.x : o.x - x) * ix, ty = (d.y > 0 ? y + 1 - o.y : o.y - y) * iy, tz = (d.z > 0 ? z + 1 - o.z : o.z - z) * iz, t = 0;
		Hit block = null;
		int face = 1;
		for (int i = 0; i < 220 && t < max; i++) {
			int id = village.get(x, y, z);
			if (id != 0 && !village.seeThrough(id)) {
				Village.Lamp l = village.isLampBlock(id) ? village.lampNear(x, y, z) : null;
				block = new Hit(x, y, z, -1, l, village.isCrystal(x, y, z), face == 1 && sy < 0 && village.walkable(x, z) && y == village.groundAt(x, z) - 1, t);
				break;
			}
			if (tx < ty && tx < tz) {
				t = tx;
				tx += ix;
				x += sx;
				face = 0;
			} else if (ty < tz) {
				t = ty;
				ty += iy;
				y += sy;
				face = 1;
			} else {
				t = tz;
				tz += iz;
				z += sz;
				face = 2;
			}
		}
		if (mouse) {
			for (int i = 0; i < FIGURES; i++) {
				Figure f = figures[i];
				double near = 0, far = block == null ? max : block.t;
				double[] lo = {f.x - 0.35, f.y, f.z - 0.35}, hi = {f.x + 0.35, f.y + 1.9, f.z + 0.35}, oo = {o.x, o.y, o.z}, dd = {d.x, d.y, d.z};
				for (int k = 0; k < 3; k++) {
					double a = (lo[k] - oo[k]) / dd[k], b = (hi[k] - oo[k]) / dd[k];
					near = Math.max(near, Math.min(a, b));
					far = Math.min(far, Math.max(a, b));
				}
				if (near < far) {
					block = new Hit(0, 0, 0, i, null, false, false, near);
				}
			}
		}
		return block;
	}

	/** Where the mouse is; over: nothing of the menu is under it. Returns whether what's under it can be clicked. */
	public static boolean mouse(double mx, double my, int w, int h, boolean over) {
		if (!ready() || village == null || raw == null) {
			return false;
		}
		swayX += ((float) (mx / w - 0.5) * 0.05f - swayX) * 0.06f;
		swayY += ((float) (my / h - 0.5) * 0.03f - swayY) * 0.06f;
		hover = over ? cast(eye, ray(mx, my, w, h), 90, true) : null;
		return hover != null && hover.clickable();
	}

	/** How much of the screen's width the menu covers on the right. */
	public static void covered(float share) {
		wantShift = share;
		if (Util.getMillis() - readyAt < 300) {
			shift = share;
		}
	}

	public static void drag(double dx, double dy) {
		idle = 0;
		wantYaw += (float) dx * 0.0075f;
		wantPitch = Math.max(0.06f, Math.min(1.05f, wantPitch + (float) dy * 0.006f));
	}

	public static void zoom(double amount) {
		idle = 0;
		wantDistance = Math.max(6, Math.min(24, wantDistance * (float) Math.pow(0.9, amount)));
	}

	public static void click(double mx, double my, int w, int h) {
		if (!ready() || raw == null) {
			return;
		}
		idle = 0;
		Hit hit = cast(eye, ray(mx, my, w, h), 90, true);
		if (hit == null) {
			return;
		}
		if (hit.figure >= 0) {
			figures[hit.figure].jump();
			if (hit.figure > 0) {
				figures[hit.figure].go(List.of());
				figures[hit.figure].wait = 3;
				sound(SoundEvents.VILLAGER_YES, 1);
			}
		} else if (hit.lamp != null) {
			hit.lamp.on = !hit.lamp.on;
			sound(SoundEvents.LANTERN_PLACE, hit.lamp.on ? 1.2f : 0.8f);
		} else if (hit.crystal) {
			pulseAge = 0;
			sound(SoundEvents.AMETHYST_BLOCK_CHIME, 0.7f);
		} else if (hit.ground) {
			player.go(village.route(player.x, player.z, hit.x, hit.z));
		}
	}

	private static void sound(net.minecraft.sounds.SoundEvent s, float pitch) {
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(s, pitch));
	}

	/** Screen position above the player's head (0..1, downwards), or null when off screen. */
	public static float[] tag() {
		if (!ready() || raw == null) {
			return null;
		}
		Vector3f v = new Vector3f((float) player.x, (float) player.y + 2.25f, (float) player.z).sub(eye);
		float z = v.dot(forward);
		if (z < 0.5f) {
			return null;
		}
		return new float[] {0.5f + (v.dot(right) / (z * TAN * aspect) - shift) / 2, 0.5f - v.dot(up) / (z * TAN) / 2};
	}

	/** For tests: pulse age, camera yaw, zoom, whether the player walks, lamps that are on, villagers jumping. */
	public static float[] probe() {
		return new float[] {pulseAge, wantYaw, wantDistance, player.walking() ? 1 : 0, village.lamps.stream().filter(l -> l.on).count(),
				player.airborne ? 1 : 0, quality};
	}

	/** For tests: where (0..1) a point of the village is on screen. */
	public static float[] project(float x, float y, float z) {
		Vector3f v = new Vector3f(x, y, z).sub(eye);
		float d = v.dot(forward);
		return new float[] {0.5f + (v.dot(right) / (d * TAN * aspect) - shift) / 2, 0.5f - v.dot(up) / (d * TAN) / 2};
	}

	/** For tests: a villager walks past the camera. Returns whether it still walks. */
	public static boolean parade(boolean start) {
		Figure f = figures[1];
		if (start) {
			f.x = 33.5;
			f.z = 26.5;
			f.y = village.floorAt(f.x, f.z);
			f.wait = figures[2].wait = 99;
			f.go(village.route(f.x, f.z, 31, 20));
		}
		return f.walking();
	}

	/** For development screenshots: something is happening everywhere. */
	public static void demo() {
		pulseAge = 0.45f;
		player.go(village.route(player.x, player.z, 35, 34));
		village.lamps.getLast().on = false;
		wantYaw = 2.2f;
		wantPitch = 0.4f;
	}
}
