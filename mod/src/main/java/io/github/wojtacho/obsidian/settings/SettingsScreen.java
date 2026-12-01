package io.github.wojtacho.obsidian.settings;

import io.github.wojtacho.obsidian.ui.Tr;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.ui.Slider;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Everything in config/obsidiancore.json plus the app's own settings. Changes are saved right away. */
public class SettingsScreen extends Screen {
	public static final KeyMapping KEY = new KeyMapping("key.obsidian.settings",
			InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_RSHIFT).getValue(), KeyMapping.Category.MISC);

	private enum Page {
		DISPLAY("Display"), ZOOM("Zoom"), PERFORMANCE("Performance"), UPDATES("Updates & backups");

		final String label;

		Page(String label) {
			this.label = label;
		}
	}

	private interface Control {
		AbstractWidget at(int right, int y);
	}

	private record Row(String title, String text, boolean restart, Control control) {}

	private static final int ROW = 28;
	private static Page page = Page.DISPLAY;

	private final Screen parent;
	private final List<Row> list = new ArrayList<>();
	private int scroll;
	private JsonObject app; // the app's settings; null while loading
	private String status = "";
	private int statusColor = Theme.MUTED;

	public SettingsScreen(Screen parent) {
		super(Component.literal(Tr.s("Obsidian settings")));
		this.parent = parent;
	}

	/** The key opens the settings from a world. */
	public static void tick(Minecraft mc) {
		while (KEY.consumeClick()) {
			if (mc.gui.screen() == null && mc.player != null) {
				mc.gui.setScreen(new SettingsScreen(null));
			}
		}
	}

	private int w() {
		return Math.min(460, width - 24);
	}

	private int x() {
		return (width - w()) / 2;
	}

	private int top() {
		return 58;
	}

	private int rows() {
		return Math.max(1, (height - 34 - top()) / ROW);
	}

	// ------------------------------------------------------------------ rows

	private void toggle(String title, String text, boolean restart, BooleanSupplier on, Runnable flip) {
		list.add(new Row(Tr.s(title), Tr.s(text), restart, (right, y) -> new Spot(right - 26, y + 5, 26, 14, Tr.s(title), () -> {
			flip.run();
			rebuildWidgets();
		}, (g, s, hot) -> {
			boolean v = on.getAsBoolean();
			Ui.round(g, s.getX(), s.getY(), 26, 14, 7, !s.active ? 0x33FFFFFF : v ? hot ? 0xFF8F6BFF : 0xFF7548F5 : hot ? 0x59FFFFFF : 0x33FFFFFF);
			Ui.round(g, s.getX() + (v ? 14 : 2), s.getY() + 2, 10, 10, 5, s.active ? 0xFFFFFFFF : Theme.DIM);
		})));
	}

	private void config(String title, String text, boolean restart, BooleanSupplier on, Consumer<ObsidianConfig> flip) {
		toggle(title, text, restart, on, () -> {
			flip.accept(ObsidianConfig.get());
			ObsidianConfig.get().save();
		});
	}

	private void slider(String title, String text, boolean restart, int min, int max, int step, int value,
			java.util.function.IntFunction<String> label, java.util.function.IntConsumer live, java.util.function.IntConsumer done) {
		list.add(new Row(Tr.s(title), Tr.s(text), restart, (right, y) -> new Slider(right - 164, y + 4, 164, 16, Tr.s(title), min, max, step, value, label, live, done)));
	}

	private void button(String title, String text, String label, String icon, boolean enabled, Runnable action) {
		list.add(new Row(Tr.s(title), Tr.s(text), false, (right, y) -> Spot.button(right - 104, y + 4, 104, 16, Tr.s(label), icon, false, Ui.SMALL, action).enabled(enabled)));
	}

	private void fill() {
		list.clear();
		ObsidianConfig c = ObsidianConfig.get();
		switch (page) {
			case DISPLAY -> {
				config("FPS counter", "The FPS the computer could draw without VSync", false, () -> c.fpsCounter, k -> k.fpsCounter ^= true);
				config("Fullbright", Tr.s("Everything bright (%s). Some servers forbid it", key("key.obsidian.fullbright")), false, () -> c.fullbright, k -> k.fullbright ^= true);
				config("Obsidian main menu", "Off: Minecraft's own menu", false, () -> c.customMainMenu, k -> k.customMainMenu ^= true);
				config("Obsidian game menu", Tr.s("Off: Minecraft's own. %s still opens this", key("key.obsidian.settings")), false, () -> c.customPauseMenu, k -> k.customPauseMenu ^= true);
				config("3D village", "Behind the menus. Off: Minecraft's panorama", false, () -> c.menuScene, k -> k.menuScene ^= true);
				config("Window title", "\"Obsidian Client\" instead of \"Minecraft\"", false, () -> c.brandWindowTitle, k -> {
					k.brandWindowTitle ^= true;
					minecraft.updateTitle();
				});
				button("Keys", "Zoom, fullbright and these settings", "Controls", "settings", true,
						() -> minecraft.gui.setScreen(new KeyBindsScreen(this, minecraft.options)));
			}
			case ZOOM -> {
				slider("Magnification", Tr.s("While %s is held", key("key.obsidian.zoom")), false, 15, 200, 5, Math.round(c.zoom * 10),
						v -> String.format(Locale.ROOT, "%.1fx", v / 10f), v -> c.zoom = v / 10f, v -> c.save());
				config("Wheel zooms", "The mouse wheel changes it while zooming", false, () -> c.zoomScroll, k -> k.zoomScroll ^= true);
				config("Smooth", "Zoom in and out gradually", false, () -> c.zoomSmooth, k -> k.zoomSmooth ^= true);
				button("Key", Tr.s("Now %s", key("key.obsidian.zoom")), "Controls", "settings", true,
						() -> minecraft.gui.setScreen(new KeyBindsScreen(this, minecraft.options)));
			}
			case PERFORMANCE -> {
				int memory = app == null ? 0 : app.get("memory").getAsInt();
				if (app != null) {
					int auto = app.get("memoryAuto").getAsInt(), most = Math.max(4096, Math.min(16384, app.get("memoryTotal").getAsInt() * 3 / 4 / 1024 * 1024));
					slider("Memory", Tr.s("Automatic is %s GB on this computer", auto / 1024), true, 1024, most, 1024, memory == 0 ? 1024 : memory,
							v -> v == 1024 ? Tr.s("Automatic") : v / 1024 + " GB", v -> { }, v -> set("memory", v == 1024 ? 0 : v));
				}
				slider("Sign text", "Not drawn further away than this", false, 0, 96, 8, c.signTextDistance,
						v -> v == 0 ? Tr.s("No limit") : Tr.n(v, "%s block", "%s blocks"), v -> {
							c.signTextDistance = v;
							c.apply();
						}, v -> c.save());
				slider("Chests, banners, heads…", "Not drawn further away than this", false, 0, 64, 8, c.blockEntityDistance,
						v -> v == 0 ? Tr.s("No limit") : Tr.n(v, "%s block", "%s blocks"), v -> {
							c.blockEntityDistance = v;
							c.apply();
						}, v -> c.save());
				config("Skip hidden sign sides", "The side facing away from you", false, () -> c.cullHiddenSignSide, k -> k.cullHiddenSignSide ^= true);
				slider("Thread pacing", "Keeps terrain threads out of the way of drawing", true, 0, 3, 1, c.threadPacing,
						v -> Tr.s(new String[] {"Off", "Priority", "Spare core", "Both"}[v]), v -> c.threadPacing = v, v -> c.save());
				config("Always Vulkan", "Never fall back to OpenGL", true, () -> c.alwaysVulkan, k -> k.alwaysVulkan ^= true);
				config("Early window", "The window opens before the game has loaded", true, () -> c.earlyWindow, k -> k.earlyWindow ^= true);
				config("No loading fades", "Skips the extra seconds of the loading screen", true, () -> c.skipLoadingFade, k -> k.skipLoadingFade ^= true);
				config("Parallel block caches", "Built on all processor cores at start", true, () -> c.parallelBlockCaches, k -> k.parallelBlockCaches ^= true);
			}
			case UPDATES -> {
				if (app == null) {
					return;
				}
				boolean auto = app.get("autoUpdate").getAsBoolean();
				toggle("Update mods", "And Fabric and resource packs, after the game closes", false, () -> auto, () -> set("autoUpdate", auto ? 0 : 1));
				JsonObject up = app.getAsJsonObject("update");
				if (up.has("time")) {
					boolean asked = up.get("requested").getAsBoolean();
					var mods = up.getAsJsonArray("mods");
					StringBuilder names = new StringBuilder(DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(up.get("time").getAsLong() * 1000))).append(": ");
					for (int i = 0; i < mods.size(); i++) {
						names.append(i == 0 ? "" : ", ").append(mods.get(i).getAsString());
					}
					button("Last update", asked ? "Will be undone at the next start" : names.toString(), asked ? "Keep it" : "Undo", asked ? "check" : "undo-2", true,
							() -> run(asked ? "keep-update" : "undo-update"));
				} else {
					button("Last update", "Nothing to undo", "Undo", "undo-2", false, () -> { });
				}
				slider("World backups", "Kept per world. Before updates and daily", false, 0, 20, 1, app.get("worldBackups").getAsInt(),
						v -> v == 0 ? Tr.s("Off") : Integer.toString(v), v -> { }, v -> set("worldBackups", v));
				JsonObject fixed = app.has("repair") ? app.getAsJsonObject("repair") : new JsonObject();
				String last = "Checks all files, downloads damaged ones again";
				if (fixed.has("time")) {
					String failed = fixed.get("error").getAsString();
					last = failed.isEmpty() ? Tr.s("Last time (%s): %s", DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(fixed.get("time").getAsLong() * 1000)),
							Tr.n(fixed.get("files").getAsLong(), "%s file replaced", "%s files replaced")) : Tr.s("Not finished: %s", failed);
				}
				button("Repair game", last, "Repair…", "refresh-cw", minecraft.level == null, this::repair);
				button("Restore a world", "", "Backups…", "archive-restore", true, () -> minecraft.gui.setScreen(new BackupsScreen(this)));
			}
		}
	}

	private static String key(String name) {
		KeyMapping k = KeyMapping.get(name);
		return k == null ? "" : k.getTranslatedKeyMessage().getString();
	}

	// ------------------------------------------------------------------ the app's settings

	private void load() {
		AppBridge.app("--settings", "get").thenAccept(o -> minecraft.execute(() -> {
			String error = AppBridge.error(o);
			if (error.isEmpty()) {
				app = o;
				String failed = o.get("updateError").getAsString();
				if (!failed.isEmpty() && status.isEmpty()) {
					say(Tr.s("Last update check: %s", failed), 0xFFFFD08A);
				}
			} else {
				say(error, Theme.ERROR);
			}
			if (minecraft.gui.screen() == this) {
				rebuildWidgets();
			}
		}));
	}

	private void set(String key, int value) {
		run("set", key, Integer.toString(value));
	}

	private void run(String... args) {
		AppBridge.app("--settings", args).thenAccept(o -> minecraft.execute(() -> {
			String error = AppBridge.error(o);
			if (!error.isEmpty()) {
				say(error, Theme.ERROR);
			}
			load();
		}));
	}

	private void repair() {
		minecraft.gui.setScreen(new ConfirmScreen(yes -> {
			minecraft.gui.setScreen(this);
			if (!yes || minecraft.level != null) {
				return;
			}
			AppBridge.app("--settings", "repair").thenAccept(o -> minecraft.execute(() -> {
				String error = AppBridge.error(o);
				try {
					if (error.isEmpty()) {
						AppBridge.requestRestart();
						minecraft.stop();
					}
				} catch (java.io.IOException e) {
					error = e.getMessage();
				}
				if (!error.isEmpty()) {
					say(error, Theme.ERROR);
				}
			}));
		}, Component.literal(Tr.s("Repair the game?")),
				Component.literal(Tr.s("Minecraft restarts and every file is checked. Worlds and settings are not touched."))));
	}

	private void say(String s, int color) {
		status = s;
		statusColor = color;
	}

	// ------------------------------------------------------------------ screen

	@Override
	protected void init() {
		if (app == null && status.isEmpty()) {
			if (AppBridge.available()) {
				load();
			} else {
				say(Tr.s("Memory, updates and backups need the game to be started by Obsidian Client."), Theme.MUTED);
			}
		}
		int total = 0;
		for (Page p : Page.values()) {
			total += Ui.width(Tr.s(p.label), Ui.SMALL, false) + 16;
		}
		int tx = x() + (w() - total) / 2;
		for (Page p : Page.values()) {
			int tw = Ui.width(Tr.s(p.label), Ui.SMALL, false) + 16;
			addRenderableWidget(new Spot(tx, 32, tw, 16, Tr.s(p.label), () -> {
				page = p;
				scroll = 0;
				rebuildWidgets();
			}, (g, s, hot) -> {
				boolean on = page == p;
				if (on) {
					Ui.round(g, s.getX(), s.getY(), tw, 16, 4, 0xFF7548F5);
				}
				Ui.centered(g, Tr.s(p.label), s.getX() + tw / 2, s.getY() + 8, Ui.SMALL, false, on ? 0xFFFFFFFF : hot ? Theme.TEXT : 0xFF8D86A0);
			}));
			tx += tw;
		}
		fill();
		scroll = Math.max(0, Math.min(scroll, list.size() - rows()));
		for (int i = 0; i < Math.min(rows(), list.size() - scroll); i++) {
			addRenderableWidget(list.get(scroll + i).control.at(x() + w() - 16, top() + i * ROW));
		}
		addRenderableWidget(Spot.button(width / 2 - 50, height - 25, 100, 17, Tr.s("Done"), "check", true, Ui.SMALL, this::onClose));
	}

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		int before = scroll;
		scroll = Math.max(0, Math.min(scroll + (dy > 0 ? -1 : 1), list.size() - rows()));
		if (scroll != before) {
			rebuildWidgets();
		}
		return true;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		int x = x(), w = w();
		Ui.round(g, x, 6, w, height - 12, 8, 0xEE0F0D16, Ui.PANEL_BORDER);
		Ui.text(g, Tr.s("Obsidian settings"), x + 14, 20, Ui.BIG, true, 0xFFFFFFFF);
		int range = list.size() > rows() ? 1 : 0;
		if (range > 0) {
			Ui.right(g, (scroll + 1) + "–" + Math.min(list.size(), scroll + rows()) + Tr.s(" of ") + list.size() + Tr.s(" (scroll)"), x + w - 14, 20, Ui.SMALL, false, Theme.DIM);
		}
		for (int i = 0; i < Math.min(rows(), list.size() - scroll); i++) {
			Row r = list.get(scroll + i);
			int y = top() + i * ROW, max = w - 32 - 172;
			Ui.round(g, x + 8, y, w - 16, ROW - 4, 5, 0x14FFFFFF);
			Ui.text(g, r.title, x + 16, y + (r.text.isEmpty() ? 12 : 8), Ui.SMALL, true, Theme.TEXT);
			if (r.restart) {
				Ui.text(g, Tr.s("after a restart"), x + 22 + Ui.width(r.title, Ui.SMALL, true), y + (r.text.isEmpty() ? 12 : 8), Ui.SMALL, false, Theme.ACCENT_TEXT);
			}
			Ui.text(g, Ui.fit(r.text, max, Ui.SMALL, false), x + 16, y + 17, Ui.SMALL, false, Theme.MUTED);
		}
		if (page == Page.UPDATES && app == null && AppBridge.available()) {
			Ui.centered(g, Tr.s("Loading…"), width / 2, top() + 14, Ui.NORMAL, false, Theme.MUTED);
		}
		if (!status.isEmpty()) {
			Ui.centered(g, Ui.fit(status, w - 24, Ui.SMALL, false), width / 2, height - 32, Ui.SMALL, false, statusColor);
		}
		super.extractRenderState(g, mouseX, mouseY, a);
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
