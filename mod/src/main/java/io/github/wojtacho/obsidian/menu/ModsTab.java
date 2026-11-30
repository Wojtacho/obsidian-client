package io.github.wojtacho.obsidian.menu;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Mods from Modrinth: search, install (live when possible), and what is installed. State survives rebuilding the screen. */
final class ModsTab {
	private record Mod(String id, String title, String author, String text, String icon, long downloads, String file, boolean enabled, boolean own) {}

	private static final int ROW = 36;
	private static final List<Mod> results = new ArrayList<>();
	private static final List<Mod> installed = new ArrayList<>();
	private static final Set<String> installedIds = new HashSet<>();
	private static final Map<String, Identifier> icons = new HashMap<>();
	private static final Set<String> working = new HashSet<>();
	private static boolean browse = true, loading, searched, typing;
	private static String query = "", shown = "", status = "";
	private static int statusColor = Theme.MUTED, total, scroll, request;

	private final Minecraft mc;
	private final int x, y, w, h;
	private final Consumer<AbstractWidget> add;
	private final Runnable rebuild;
	private EditBox box;

	ModsTab(Minecraft mc, int x, int y, int w, int h, Consumer<AbstractWidget> add, Runnable rebuild) {
		this.mc = mc;
		this.w = Math.min(560, w);
		this.x = x + (w - this.w) / 2;
		this.y = y;
		this.h = h;
		this.add = add;
		this.rebuild = rebuild;
	}

	private List<Mod> list() {
		return browse ? results : installed;
	}

	private int listTop() {
		return y + 54;
	}

	private int rows() {
		return Math.max(1, (y + h - 22 - listTop()) / ROW);
	}

	void build() {
		int half = 70;
		for (int i = 0; i < 2; i++) {
			boolean b = i == 0;
			add.accept(new Spot(x + 10 + i * half, y + 8, half, 16, b ? "Browse" : "Installed", () -> {
				browse = b;
				scroll = 0;
				status = "";
				refresh();
			}, (g, s, hot) -> {
				boolean on = browse == b;
				if (on) {
					Ui.round(g, s.getX(), s.getY(), half, 16, 4, 0xFF7548F5);
				}
				Ui.centered(g, s.getMessage().getString(), s.getX() + half / 2, s.getY() + 8, Ui.SMALL, false, on ? 0xFFFFFFFF : hot ? Theme.TEXT : 0xFF8D86A0);
			}));
		}
		if (browse) {
			box = new EditBox(mc.font, x + 17, y + 35, w - 34 - 64, 10, Component.literal("Search Modrinth"));
			box.setBordered(false);
			box.setMaxLength(60);
			box.setHint(Component.literal("Search mods on Modrinth"));
			box.setValue(query);
			box.setResponder(s -> {
				query = s;
				typing = true;
			});
			add.accept(box);
			if (typing) {
				box.setFocused(true);
			}
			add.accept(Spot.button(x + w - 10 - 60, y + 30, 60, 18, "Search", "search", true, Ui.SMALL, () -> search(true)));
		}
		if (!LiveMods.waiting().isEmpty()) {
			add.accept(Spot.button(x + w - 10 - 84, y + 8, 84, 16, "Restart now", "refresh-cw", true, Ui.SMALL, this::restart));
		}
		List<Mod> l = list();
		scroll = Math.max(0, Math.min(scroll, l.size() - rows()));
		for (int i = 0; i < Math.min(rows(), l.size() - scroll); i++) {
			row(l.get(scroll + i), listTop() + i * ROW);
		}
		if (!searched) {
			searched = true;
			refresh();
		}
	}

	private void row(Mod m, int ry) {
		int bx = x + w - 10 - 66, by = ry + 8;
		if (browse) {
			boolean busy = working.contains(m.id);
			boolean have = installedIds.contains(m.id);
			add.accept(Spot.button(bx, by, 60, 17, busy ? "Installing…" : have ? "Installed" : "Install", have || busy ? null : "download", !have && !busy,
					Ui.SMALL, () -> install(m)).enabled(!busy && !have && AppBridge.available()));
		} else if (!m.own) {
			add.accept(Spot.icon(bx + 46, by + 1, 15, "trash-2", "Remove", () -> change(m, "remove", "Removed " + m.title)).enabled(AppBridge.available()));
			add.accept(Spot.button(bx - 10, by, 50, 17, m.enabled ? "Disable" : "Enable", null, false, Ui.SMALL,
					() -> change(m, m.enabled ? "disable" : "enable", m.title + (m.enabled ? " is off" : " is on"))));
		}
	}

	private void later(Runnable r) {
		mc.execute(() -> {
			r.run();
			if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen && MainMenu.tab() == MainMenu.Tab.MODS) {
				mc.gui.screen().resize(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
			}
		});
	}

	private void refresh() {
		if (!AppBridge.available()) {
			status("The Mods tab needs the game to be started by Obsidian Client.", Theme.ERROR);
			return;
		}
		AppBridge.mods("installed").thenAccept(o -> later(() -> {
			installed.clear();
			if (o.has("mods")) {
				for (JsonElement e : o.getAsJsonArray("mods")) {
					JsonObject m = e.getAsJsonObject();
					installed.add(new Mod(str(m, "id"), str(m, "title"), str(m, "version"), str(m, "description"), "", 0, str(m, "file"),
							m.get("enabled").getAsBoolean(), m.get("managed").getAsBoolean()));
				}
				installed.sort(java.util.Comparator.comparing(Mod::own));
			}
		}));
		if (browse && results.isEmpty()) {
			search(true);
		} else {
			rebuild.run();
		}
	}

	private void search(boolean fresh) {
		int id = ++request;
		loading = true;
		typing = false;
		if (fresh) {
			shown = query;
			scroll = 0;
		}
		int offset = fresh ? 0 : results.size();
		AppBridge.mods("search", shown, Integer.toString(offset)).thenAccept(o -> later(() -> {
			if (id != request) {
				return;
			}
			loading = false;
			if (!o.has("mods")) {
				status(str(o, "error"), Theme.ERROR);
				return;
			}
			status = "";
			total = o.get("total").getAsInt();
			if (fresh) {
				results.clear();
			}
			List<String> wanted = new ArrayList<>();
			for (JsonElement e : o.getAsJsonArray("mods")) {
				JsonObject m = e.getAsJsonObject();
				Mod mod = new Mod(str(m, "id"), str(m, "title"), str(m, "author"), str(m, "description"), str(m, "icon"),
						m.get("downloads").getAsLong(), "", true, false);
				results.add(mod);
				if (m.get("installed").getAsBoolean()) {
					installedIds.add(mod.id);
				}
				if (!mod.icon.isEmpty() && !icons.containsKey(mod.icon)) {
					wanted.add(mod.icon);
				}
			}
			loadIcons(wanted);
		}));
		rebuild.run();
	}

	private void loadIcons(List<String> urls) {
		if (urls.isEmpty()) {
			return;
		}
		List<String> args = new ArrayList<>(List.of("icons"));
		args.addAll(urls);
		AppBridge.mods(args.toArray(String[]::new)).thenAccept(o -> {
			if (!o.has("icons")) {
				return;
			}
			for (var e : o.getAsJsonObject("icons").entrySet()) {
				try (InputStream in = Files.newInputStream(Path.of(e.getValue().getAsString()))) {
					NativeImage img = NativeImage.read(in);
					mc.execute(() -> {
						Identifier id = Identifier.fromNamespaceAndPath("obsidiancore", "mod_icon/" + Integer.toHexString(e.getKey().hashCode()));
						mc.getTextureManager().register(id, new DynamicTexture(() -> "mod icon", img));
						icons.put(e.getKey(), id);
					});
				} catch (Exception ex) {
					ObsidianCore.LOG.debug("Mod icon {}: {}", e.getKey(), ex.toString());
				}
			}
		});
	}

	private void install(Mod m) {
		working.add(m.id);
		status("Installing " + m.title + "…", Theme.MUTED);
		rebuild.run();
		AppBridge.mods("install", m.id).thenAccept(o -> later(() -> {
			working.remove(m.id);
			if (!o.has("files")) {
				status(m.title + ": " + str(o, "error"), Theme.ERROR);
				return;
			}
			installedIds.add(m.id);
			List<String> files = new ArrayList<>();
			o.getAsJsonArray("files").forEach(f -> files.add(f.getAsString()));
			String why = LiveMods.load(mc, Path.of(System.getProperty("obsidian.instanceDir"), "mods"), files);
			if (why == null) {
				status(m.title + " is installed and running.", Theme.SUCCESS);
			} else {
				status(m.title + " is installed. Restart to use it: " + why + ".", 0xFFFFD08A);
			}
		}));
	}

	private void change(Mod m, String cmd, String done) {
		AppBridge.mods(cmd, m.file).thenAccept(o -> later(() -> {
			if (o.has("ok") && o.get("ok").getAsBoolean()) {
				LiveMods.needsRestart(m.file, done);
				if (cmd.equals("remove")) {
					installedIds.clear(); // the next search tells again
					results.clear();
				}
				status(done + " after a restart.", Theme.MUTED);
				refresh();
			} else {
				status(str(o, "error"), Theme.ERROR);
			}
		}));
	}

	private void restart() {
		try {
			AppBridge.requestRestart();
			mc.stop();
		} catch (java.io.IOException e) {
			status("Could not restart: " + e.getMessage(), Theme.ERROR);
		}
	}

	private static void status(String s, int color) {
		status = s;
		statusColor = color;
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
	}

	boolean scrolled(double dy) {
		int before = scroll;
		scroll = Math.max(0, Math.min(scroll + (dy > 0 ? -1 : 1), Math.max(0, list().size() - rows())));
		if (browse && !loading && results.size() < total && scroll + rows() >= results.size()) {
			search(false);
		} else if (scroll != before) {
			rebuild.run();
		}
		return true;
	}

	boolean enter() {
		if (box != null && box.isFocused()) {
			search(true);
			return true;
		}
		return false;
	}

	void draw(GuiGraphicsExtractor g) {
		Ui.round(g, x, y, w, h, 8, Ui.PANEL, Ui.PANEL_BORDER);
		Ui.round(g, x + 10, y + 8, 140, 16, 4, 0x66000000);
		if (browse) {
			Ui.round(g, x + 10, y + 30, w - 20 - 66, 18, 5, 0x66000000, box != null && box.isFocused() ? Theme.ACCENT : 0x24FFFFFF);
		}
		List<Mod> l = list();
		for (int i = 0; i < Math.min(rows(), l.size() - scroll); i++) {
			Mod m = l.get(scroll + i);
			int ry = listTop() + i * ROW;
			Ui.round(g, x + 8, ry, w - 16, ROW - 4, 5, 0x14FFFFFF);
			Identifier icon = icons.get(m.icon);
			if (icon != null) {
				g.blit(RenderPipelines.GUI_TEXTURED, icon, x + 13, ry + 4, 0, 0, 24, 24, 64, 64, 64, 64);
			} else {
				Ui.round(g, x + 13, ry + 4, 24, 24, 4, 0x59000000);
				Ui.icon(g, "puzzle", x + 18, ry + 9, 14, Theme.MUTED);
			}
			int tx = x + 44, max = w - 44 - 100;
			String title = Ui.fit(m.title, max * 2 / 3, Ui.NORMAL, true);
			Ui.text(g, title, tx, ry + 10, Ui.NORMAL, true, m.enabled ? 0xFFFFFFFF : Theme.DIM);
			String by = browse ? "by " + m.author + " · " + count(m.downloads) + " downloads" : m.author;
			int ax = tx + Ui.width(title, Ui.NORMAL, true) + 6;
			Ui.text(g, Ui.fit(by, Math.max(10, tx + max - ax), Ui.SMALL, false), ax, ry + 10, Ui.SMALL, false, Theme.DIM);
			Ui.text(g, Ui.fit(m.text.replace('\n', ' '), max, Ui.SMALL, false), tx, ry + 23, Ui.SMALL, false, Theme.MUTED);
			if (!browse) {
				String tag = LiveMods.isLive(m.file) ? "Started live" : m.own ? "Obsidian Client" : "";
				if (!tag.isEmpty() && m.own) {
					Ui.right(g, tag, x + w - 16, ry + 16, Ui.SMALL, false, Theme.ACCENT_TEXT);
				}
			}
		}
		int cy = y + h - 11;
		if (loading && l.isEmpty()) {
			Ui.centered(g, "Loading…", x + w / 2, listTop() + 30, Ui.NORMAL, false, Theme.MUTED);
		} else if (l.isEmpty()) {
			Ui.centered(g, browse ? "No mods found" : "No mods installed", x + w / 2, listTop() + 30, Ui.NORMAL, false, Theme.MUTED);
		}
		String range = l.isEmpty() ? "" : (scroll + 1) + "–" + Math.min(l.size(), scroll + rows()) + " of " + (browse ? String.format(Locale.ROOT, "%,d", total) : l.size());
		Ui.right(g, range, x + w - 12, cy, Ui.SMALL, false, Theme.DIM);
		Ui.text(g, Ui.fit(status, w - 30 - Ui.width(range, Ui.SMALL, false), Ui.SMALL, false), x + 12, cy, Ui.SMALL, false, statusColor);
	}

	private static String count(long n) {
		return n >= 1_000_000 ? String.format(Locale.ROOT, "%.1fM", n / 1e6) : n >= 1000 ? n / 1000 + "K" : Long.toString(n);
	}
}
