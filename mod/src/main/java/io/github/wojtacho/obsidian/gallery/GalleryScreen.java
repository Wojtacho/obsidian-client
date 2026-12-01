package io.github.wojtacho.obsidian.gallery;

import io.github.wojtacho.obsidian.ui.Tr;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/** Screenshots, newest first: a grid, and one of them in large. Images are decoded off the main thread. */
public class GalleryScreen extends Screen {
	private record Shot(Path file, long time) {
		String name() {
			return file.getFileName().toString();
		}
	}

	/** A texture scaled for what it is drawn as, filtered smoothly. */
	private static final class Picture extends DynamicTexture {
		final int w, h;

		Picture(NativeImage img) {
			super(() -> "screenshot", img);
			w = img.getWidth();
			h = img.getHeight();
			sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		}
	}

	private static int ids;

	private final Screen parent;
	private final List<Shot> shots = new ArrayList<>();
	private final Map<Path, Identifier> thumbs = new HashMap<>(); // null value: could not be read
	private final Map<Identifier, Picture> pictures = new HashMap<>();
	private final Set<Path> loading = new HashSet<>();
	private ExecutorService worker;
	private int generation; // bumped when the screen is left: late results are dropped
	private int scroll; // rows
	private int viewing = -1;
	private Path largeOf;
	private Identifier large;
	private String status = "";
	private int statusColor = Theme.MUTED;

	public GalleryScreen(Screen parent) {
		super(Component.literal(Tr.s("Screenshots")));
		this.parent = parent;
	}

	private Path dir() {
		return minecraft.gameDirectory.toPath().resolve("screenshots");
	}

	private int cols() {
		return Math.max(2, Math.min(6, (width - 28 + 8) / 118));
	}

	private int cellW() {
		return (width - 28 - 8 * (cols() - 1)) / cols();
	}

	private int thumbH() {
		return cellW() * 9 / 16;
	}

	private int cellH() {
		return thumbH() + 14;
	}

	private int gridTop() {
		return 34;
	}

	private int rows() {
		return Math.max(1, (height - gridTop() - 18) / cellH());
	}

	private int totalRows() {
		return (shots.size() + cols() - 1) / cols();
	}

	@Override
	public void added() {
		super.added();
		worker = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "Obsidian screenshots");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
		list();
	}

	@Override
	public void removed() {
		super.removed();
		generation++;
		worker.shutdownNow();
		pictures.keySet().forEach(minecraft.getTextureManager()::release);
		pictures.clear();
		thumbs.clear();
		loading.clear();
		large = null;
		largeOf = null;
	}

	private void list() {
		shots.clear();
		if (Files.isDirectory(dir())) {
			try (Stream<Path> files = Files.list(dir())) {
				for (Path p : files.filter(f -> f.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".png") && Files.isRegularFile(f)).toList()) {
					shots.add(new Shot(p, Files.getLastModifiedTime(p).toMillis()));
				}
			} catch (IOException e) {
				ObsidianCore.LOG.warn("Screenshots: {}", e.toString());
			}
		}
		shots.sort(Comparator.comparingLong(Shot::time).reversed());
		if (viewing >= shots.size()) {
			viewing = shots.size() - 1;
		}
	}

	@Override
	protected void init() {
		scroll = Math.max(0, Math.min(scroll, totalRows() - rows()));
		if (viewing >= 0) {
			initLarge();
			return;
		}
		addRenderableWidget(Spot.button(14, 8, 54, 18, Tr.s("Back"), "arrow-left", false, Ui.SMALL, this::onClose));
		addRenderableWidget(Spot.button(width - 14 - 64, 8, 64, 18, Tr.s("Folder"), "folder-open", false, Ui.SMALL, () -> {
			dir().toFile().mkdirs();
			com.mojang.blaze3d.Blaze3D.openPath(dir());
		}));
		for (int i = scroll * cols(); i < Math.min(shots.size(), (scroll + rows()) * cols()); i++) {
			int n = i, cx = 14 + i % cols() * (cellW() + 8), cy = gridTop() + (i / cols() - scroll) * cellH();
			addRenderableWidget(new Spot(cx, cy, cellW(), thumbH(), shots.get(i).name(), () -> view(n), (g, s, hot) -> {
				if (hot) {
					g.outline(s.getX() - 1, s.getY() - 1, s.getWidth() + 2, s.getHeight() + 2, Theme.ACCENT);
				}
			}));
		}
	}

	private void initLarge() {
		Shot shot = shots.get(viewing);
		int y = height - 26, x = 14;
		addRenderableWidget(Spot.button(x, y, 54, 18, Tr.s("Back"), "arrow-left", false, Ui.SMALL, () -> view(-1)));
		x = width - 14;
		x -= 60;
		addRenderableWidget(Spot.button(x, y, 60, 18, Tr.s("Delete"), "trash-2", false, Ui.SMALL, () -> delete(shot))).enabled(AppBridge.available());
		x -= 56;
		addRenderableWidget(Spot.button(x, y, 52, 18, Tr.s("Open"), "image", false, Ui.SMALL, () -> com.mojang.blaze3d.Blaze3D.openPath(shot.file)));
		x -= 56;
		addRenderableWidget(Spot.button(x, y, 52, 18, Tr.s("Copy"), "copy", true, Ui.SMALL, () -> copy(shot)));
		addRenderableWidget(Spot.icon(4, height / 2 - 24, 20, "chevron-left", Tr.s("Newer"), () -> view(viewing - 1))).enabled(viewing > 0);
		addRenderableWidget(Spot.icon(width - 24, height / 2 - 24, 20, "chevron-right", Tr.s("Older"), () -> view(viewing + 1))).enabled(viewing < shots.size() - 1);
	}

	private void view(int i) {
		if (i >= shots.size()) {
			return;
		}
		viewing = Math.max(-1, i);
		status = "";
		dropLarge();
		rebuildWidgets();
	}

	private void dropLarge() {
		if (large != null) {
			minecraft.getTextureManager().release(large);
			pictures.remove(large);
		}
		large = null;
		largeOf = null;
	}

	/** Decodes and scales an image on the worker, makes it a texture on the main thread. */
	private void load(Path file, int maxW, int maxH, boolean big) {
		int gen = generation;
		worker.execute(() -> {
			NativeImage img = null;
			try (InputStream in = Files.newInputStream(file); NativeImage full = NativeImage.read(in)) {
				double s = Math.min(1, Math.min((double) maxW / full.getWidth(), (double) maxH / full.getHeight()));
				img = new NativeImage(Math.max(1, (int) Math.round(full.getWidth() * s)), Math.max(1, (int) Math.round(full.getHeight() * s)), false);
				full.resizeSubRectTo(0, 0, full.getWidth(), full.getHeight(), img);
			} catch (Exception e) {
				ObsidianCore.LOG.debug("Screenshot {}: {}", file, e.toString());
				if (img != null) {
					img.close();
					img = null;
				}
			}
			NativeImage done = img;
			minecraft.execute(() -> {
				boolean wanted = gen == generation && (!big || file.equals(largeOf));
				if (done == null || !wanted) {
					if (done != null) {
						done.close();
					} else if (wanted && !big) {
						thumbs.put(file, null);
					}
					return;
				}
				Identifier id = Identifier.fromNamespaceAndPath("obsidiancore", "screenshot/" + ids++);
				Picture p = new Picture(done);
				minecraft.getTextureManager().register(id, p);
				pictures.put(id, p);
				if (big) {
					large = id;
				} else {
					thumbs.put(file, id);
				}
			});
		});
	}

	private void copy(Shot shot) {
		Util.nonCriticalIoPool().execute(() -> {
			String message = null;
			for (String[] cmd : new String[][] {{"wl-copy", "--type", "image/png"}, {"xclip", "-selection", "clipboard", "-t", "image/png"}}) {
				try {
					Process p = new ProcessBuilder(cmd).redirectInput(shot.file.toFile())
							.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
					message = p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0 ? "" : Tr.s("Could not copy the image.");
				} catch (IOException e) {
					continue; // not installed
				} catch (InterruptedException e) {
					return;
				}
				break;
			}
			String m = message == null ? Tr.s("Copying images needs wl-copy or xclip.") : message;
			minecraft.execute(() -> {
				status = m.isEmpty() ? Tr.s("Copied") : m;
				statusColor = m.isEmpty() ? Theme.SUCCESS : Theme.ERROR;
			});
		});
	}

	private void delete(Shot shot) {
		minecraft.gui.setScreen(new ConfirmScreen(yes -> {
			minecraft.gui.setScreen(this);
			if (!yes) {
				return;
			}
			AppBridge.app("--trash", "screenshot", shot.name()).thenAccept(o -> minecraft.execute(() -> {
				status = AppBridge.error(o);
				statusColor = Theme.ERROR;
				dropLarge();
				list();
				if (minecraft.gui.screen() == this) {
					rebuildWidgets();
				}
			}));
		}, Component.literal(Tr.s("Delete this screenshot?")), Component.literal(Tr.s("%s is moved to the trash.", shot.name()))));
	}

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		if (dy == 0) {
			return super.mouseScrolled(x, y, dx, dy);
		}
		int step = dy > 0 ? -1 : 1;
		if (viewing >= 0) {
			if (viewing + step >= 0) {
				view(viewing + step);
			}
		} else {
			int before = scroll;
			scroll = Math.max(0, Math.min(scroll + step, totalRows() - rows()));
			if (scroll != before) {
				rebuildWidgets();
			}
		}
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (viewing >= 0) {
			if (event.isLeft() || event.isRight()) {
				int to = viewing + (event.isLeft() ? -1 : 1);
				if (to >= 0) {
					view(to);
				}
				return true;
			}
			if (event.isEscape()) {
				view(-1);
				return true;
			}
		}
		return super.keyPressed(event);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		g.fill(0, 0, width, height, viewing >= 0 ? 0xE60A0810 : 0xB30A0810);
		if (viewing >= 0) {
			drawLarge(g);
		} else {
			drawGrid(g);
		}
		super.extractRenderState(g, mouseX, mouseY, a);
	}

	private void drawGrid(GuiGraphicsExtractor g) {
		Ui.centered(g, Tr.s("Screenshots"), width / 2, 17, Ui.BIG, true, 0xFFFFFFFF);
		if (shots.isEmpty()) {
			Ui.centered(g, Tr.s("No screenshots yet. F2 takes one."), width / 2, height / 2, Ui.NORMAL, false, Theme.MUTED);
			return;
		}
		int scale = Math.max(1, (int) Math.round(minecraft.getWindow().getGuiScale()));
		for (int i = scroll * cols(); i < Math.min(shots.size(), (scroll + rows()) * cols()); i++) {
			Shot s = shots.get(i);
			int cw = cellW(), th = thumbH(), cx = 14 + i % cols() * (cw + 8), cy = gridTop() + (i / cols() - scroll) * cellH();
			g.fill(cx, cy, cx + cw, cy + th, 0x66000000);
			if (!thumbs.containsKey(s.file)) {
				if (loading.add(s.file)) {
					load(s.file, cw * scale, th * scale, false);
				}
			} else if (thumbs.get(s.file) == null) {
				Ui.centered(g, Tr.s("Not readable"), cx + cw / 2, cy + th / 2, Ui.SMALL, false, Theme.DIM);
			} else {
				draw(g, thumbs.get(s.file), cx, cy, cw, th);
			}
			Ui.text(g, Ui.fit(date(s), cw, Ui.SMALL, false), cx, cy + th + 6, Ui.SMALL, false, Theme.MUTED);
		}
		Ui.centered(g, Tr.n(shots.size(), "%s screenshot", "%s screenshots"), width / 2, height - 9, Ui.SMALL, false, Theme.DIM);
		if (!status.isEmpty()) {
			Ui.text(g, status, 14, height - 9, Ui.SMALL, false, statusColor);
		}
	}

	private void drawLarge(GuiGraphicsExtractor g) {
		Shot s = shots.get(viewing);
		int x = 28, y = 10, w = width - 56, h = height - 44;
		if (!s.file.equals(largeOf)) {
			dropLarge();
			largeOf = s.file;
			int scale = Math.max(1, (int) Math.round(minecraft.getWindow().getGuiScale()));
			load(s.file, w * scale, h * scale, true);
		}
		if (large != null) {
			draw(g, large, x, y, w, h);
		} else if (thumbs.get(s.file) != null) {
			draw(g, thumbs.get(s.file), x, y, w, h); // until it has loaded
		}
		String text = status.isEmpty() ? date(s) + "  ·  " + s.name() + "  ·  " + (viewing + 1) + Tr.s(" of ") + shots.size() : status;
		int room = width - 14 - 172 - 8 - 76;
		Ui.centered(g, Ui.fit(text, room, Ui.SMALL, false), 76 + room / 2, height - 17, Ui.SMALL, false, status.isEmpty() ? Theme.MUTED : statusColor);
	}

	/** As large as fits, centred. */
	private void draw(GuiGraphicsExtractor g, Identifier id, int x, int y, int w, int h) {
		Picture p = pictures.get(id);
		if (p == null) {
			return;
		}
		double s = Math.min((double) w / p.w, (double) h / p.h);
		int dw = Math.max(1, (int) Math.round(p.w * s)), dh = Math.max(1, (int) Math.round(p.h * s));
		g.blit(RenderPipelines.GUI_TEXTURED, id, x + (w - dw) / 2, y + (h - dh) / 2, 0, 0, dw, dh, p.w, p.h, p.w, p.h);
	}

	private static String date(Shot s) {
		return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(s.time));
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
