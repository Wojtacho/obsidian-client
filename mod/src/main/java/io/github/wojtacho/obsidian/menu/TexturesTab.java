package io.github.wojtacho.obsidian.menu;

import io.github.wojtacho.obsidian.ui.Tr;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Resource packs: search and install them from Modrinth, use them, remove them. State survives rebuilding the screen. */
final class TexturesTab {
	private record Found(String id, String title, String author, String text, String icon, long downloads) {}

	private static final int ROW = 36;
	private static final String FILE = "file/"; // ids of packs in the resourcepacks folder
	private static final List<Found> results = new ArrayList<>();
	private static final Map<String, String> files = new HashMap<>(); // project -> file name
	private static final Set<String> working = new HashSet<>();
	private static boolean browse = true, loading, searched, typing, listed;
	private static String query = "", shown = "", status = "";
	private static int statusColor = Theme.MUTED, total, scroll, request;

	private final Minecraft mc;
	private final Screen screen;
	private final int x, y, w, h;
	private final Consumer<AbstractWidget> add;
	private final Runnable rebuild;
	private EditBox box;
	private List<Pack> packs = List.of();

	TexturesTab(Minecraft mc, Screen screen, int x, int y, int w, int h, Consumer<AbstractWidget> add, Runnable rebuild) {
		this.mc = mc;
		this.screen = screen;
		this.w = Math.min(560, w);
		this.x = x + (w - this.w) / 2;
		this.y = y;
		this.h = h;
		this.add = add;
		this.rebuild = rebuild;
	}

	private PackRepository repo() {
		return mc.getResourcePackRepository();
	}

	/** Packs in the folder: those in use first, the topmost one first. */
	private List<Pack> installed() {
		List<Pack> l = new ArrayList<>();
		for (Pack p : repo().getSelectedPacks()) {
			if (p.getId().startsWith(FILE)) {
				l.addFirst(p);
			}
		}
		for (Pack p : repo().getAvailablePacks()) {
			if (p.getId().startsWith(FILE) && !l.contains(p)) {
				l.add(p);
			}
		}
		return l;
	}

	private boolean used(String id) {
		return repo().getSelectedIds().contains(id);
	}

	private int count() {
		return browse ? results.size() : packs.size();
	}

	private int listTop() {
		return y + (browse ? 54 : 32);
	}

	private int rows() {
		return Math.max(1, (y + h - 22 - listTop()) / ROW);
	}

	void build() {
		if (!listed) { // packs may have been added to the folder by hand
			listed = true;
			repo().reload();
		}
		packs = installed();
		int half = 70;
		for (int i = 0; i < 2; i++) {
			boolean b = i == 0;
			add.accept(new Spot(x + 10 + i * half, y + 8, half, 16, b ? Tr.s("Browse") : Tr.s("Installed"), () -> {
				browse = b;
				scroll = 0;
				status = "";
				listed = false;
				rebuild.run();
			}, (g, s, hot) -> {
				boolean on = browse == b;
				if (on) {
					Ui.round(g, s.getX(), s.getY(), half, 16, 4, 0xFF7548F5);
				}
				Ui.centered(g, s.getMessage().getString(), s.getX() + half / 2, s.getY() + 8, Ui.SMALL, false, on ? 0xFFFFFFFF : hot ? Theme.TEXT : 0xFF8D86A0);
			}));
		}
		add.accept(Spot.button(x + w - 10 - 60, y + 8, 60, 16, Tr.s("Folder"), "folder-open", false, Ui.SMALL, () -> {
			mc.getResourcePackDirectory().toFile().mkdirs();
			com.mojang.blaze3d.Blaze3D.openPath(mc.getResourcePackDirectory());
			listed = false;
		}).tip(Tr.s("Open the resource packs folder")));
		add.accept(Spot.button(x + w - 10 - 60 - 60, y + 8, 56, 16, Tr.s("Order"), "arrow-up-down", false, Ui.SMALL, () -> {
			listed = false;
			mc.gui.setScreen(new PackSelectionScreen(repo(), r -> {
				mc.options.updateResourcePacks(r);
				mc.gui.setScreen(screen);
			}, mc.getResourcePackDirectory(), Component.translatable("resourcePack.title")));
		}).tip(Tr.s("Minecraft's own screen, to change which pack is on top")));
		if (browse) {
			box = new EditBox(mc.font, x + 17, y + 35, w - 34 - 64, 10, Component.literal(Tr.s("Search textures")));
			box.setBordered(false);
			box.setMaxLength(60);
			box.setHint(Component.literal(Tr.s("Search resource packs on Modrinth")));
			box.setValue(query);
			box.setResponder(s -> {
				query = s;
				typing = true;
			});
			add.accept(box);
			if (typing) {
				box.setFocused(true);
			}
			add.accept(Spot.button(x + w - 10 - 60, y + 30, 60, 18, Tr.s("Search"), "search", true, Ui.SMALL, () -> search(true)));
		}
		scroll = Math.max(0, Math.min(scroll, count() - rows()));
		for (int i = 0; i < Math.min(rows(), count() - scroll); i++) {
			int ry = listTop() + i * ROW;
			if (browse) {
				row(results.get(scroll + i), ry);
			} else {
				row(packs.get(scroll + i), ry);
			}
		}
		if (!searched && browse) {
			searched = true;
			if (AppBridge.available()) {
				search(true);
			} else {
				status(Tr.s("The Textures tab needs the game to be started by Obsidian Client."), Theme.ERROR);
			}
		}
	}

	private void row(Found f, int ry) {
		int bx = x + w - 10 - 66, by = ry + 8;
		String file = files.get(f.id);
		Pack pack = file == null ? null : repo().getPack(FILE + file);
		if (pack != null) {
			use(pack, bx, by, 60);
			return;
		}
		boolean busy = working.contains(f.id);
		add.accept(Spot.button(bx, by, 60, 17, busy ? Tr.s("Installing…") : Tr.s("Install"), busy ? null : "download", !busy, Ui.SMALL, () -> install(f))
				.enabled(!busy && AppBridge.available()));
	}

	private void row(Pack p, int ry) {
		int bx = x + w - 10 - 66, by = ry + 8;
		use(p, bx - 20, by, 60);
		String name = p.getTitle().getString();
		add.accept(Spot.icon(bx + 46, by + 1, 15, "trash-2", Tr.s("Remove %s", name), () -> mc.gui.setScreen(new ConfirmScreen(yes -> {
			mc.gui.setScreen(screen);
			if (yes) {
				remove(p);
			}
		}, Component.literal(Tr.s("Remove %s?", name)), Component.literal(Tr.s("It is moved to the trash."))))).enabled(AppBridge.available()));
	}

	private void use(Pack p, int bx, int by, int bw) {
		boolean on = used(p.getId());
		add.accept(Spot.button(bx, by, bw, 17, on ? Tr.s("Stop using") : Tr.s("Use"), null, !on, Ui.SMALL, () -> {
			boolean changed = on ? repo().removePack(p.getId()) : repo().addPack(p.getId());
			if (changed) {
				status(Tr.s(on ? "No longer using %s" : "Using %s", p.getTitle().getString()), Theme.MUTED);
				mc.options.updateResourcePacks(repo()); // saves and reloads
			}
			rebuild.run();
		}));
	}

	private void later(Runnable r) {
		mc.execute(() -> {
			r.run();
			if (mc.gui.screen() instanceof TitleScreen && MainMenu.tab() == MainMenu.Tab.TEXTURES) {
				mc.gui.screen().resize(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
			}
		});
	}

	private void search(boolean fresh) {
		int id = ++request;
		loading = true;
		typing = false;
		if (fresh) {
			shown = query;
			scroll = 0;
		}
		AppBridge.app("--textures", "search", shown, Integer.toString(fresh ? 0 : results.size())).thenAccept(o -> later(() -> {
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
				results.add(new Found(str(m, "id"), str(m, "title"), str(m, "author"), str(m, "description"), str(m, "icon"), m.get("downloads").getAsLong()));
				if (!str(m, "file").isEmpty()) {
					files.put(str(m, "id"), str(m, "file"));
				}
				wanted.add(str(m, "icon"));
			}
			ProjectIcons.load(mc, wanted);
		}));
		rebuild.run();
	}

	private void install(Found f) {
		working.add(f.id);
		status(Tr.s("Installing %s…", f.title), Theme.MUTED);
		rebuild.run();
		AppBridge.app("--textures", "install", f.id).thenAccept(o -> later(() -> {
			working.remove(f.id);
			String error = AppBridge.error(o);
			if (!error.isEmpty()) {
				status(f.title + ": " + error, Theme.ERROR);
				return;
			}
			files.put(f.id, str(o, "file"));
			repo().reload();
			if (repo().getPack(FILE + str(o, "file")) == null) {
				status(Tr.s("%s was downloaded, but Minecraft can't read it.", f.title), Theme.ERROR);
			} else {
				status(Tr.s("%s is installed. Click Use to see it.", f.title), Theme.SUCCESS);
			}
		}));
	}

	private void remove(Pack p) {
		String name = p.getTitle().getString();
		if (repo().removePack(p.getId())) {
			mc.options.updateResourcePacks(repo());
		}
		AppBridge.app("--textures", "remove", p.getId().substring(FILE.length())).thenAccept(o -> later(() -> {
			String error = AppBridge.error(o);
			status(error.isEmpty() ? Tr.s("%s is in the trash.", name) : error, error.isEmpty() ? Theme.MUTED : Theme.ERROR);
			files.values().remove(p.getId().substring(FILE.length()));
			repo().reload();
		}));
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
		scroll = Math.max(0, Math.min(scroll + (dy > 0 ? -1 : 1), Math.max(0, count() - rows())));
		if (browse && !loading && !results.isEmpty() && results.size() < total && scroll + rows() >= results.size()) {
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
		int n = count();
		for (int i = 0; i < Math.min(rows(), n - scroll); i++) {
			int ry = listTop() + i * ROW;
			Ui.round(g, x + 8, ry, w - 16, ROW - 4, 5, 0x14FFFFFF);
			if (browse) {
				Found f = results.get(scroll + i);
				draw(g, ry, ProjectIcons.get(f.icon), f.title, Tr.s("by %s · %s downloads", f.author, downloads(f.downloads)), f.text, Theme.DIM);
			} else {
				Pack p = packs.get(scroll + i);
				boolean fits = p.getCompatibility().isCompatible();
				draw(g, ry, null, p.getTitle().getString(), fits ? used(p.getId()) ? Tr.s("In use") : "" : Tr.s("Made for another version"),
						p.getDescription().getString(), fits ? Theme.ACCENT_TEXT : 0xFFFFD08A);
			}
		}
		int cy = y + h - 11;
		if (n == 0) {
			Ui.centered(g, browse ? loading ? Tr.s("Loading…") : Tr.s("No resource packs found") : Tr.s("No resource packs installed"), x + w / 2, listTop() + 30, Ui.NORMAL, false, Theme.MUTED);
		}
		String range = n == 0 ? "" : (scroll + 1) + "–" + Math.min(n, scroll + rows()) + Tr.s(" of ") + (browse ? String.format(Locale.ROOT, "%,d", total) : n);
		Ui.right(g, range, x + w - 12, cy, Ui.SMALL, false, Theme.DIM);
		Ui.text(g, Ui.fit(status, w - 30 - Ui.width(range, Ui.SMALL, false), Ui.SMALL, false), x + 12, cy, Ui.SMALL, false, statusColor);
	}

	private void draw(GuiGraphicsExtractor g, int ry, Identifier icon, String title, String by, String text, int byColor) {
		if (icon != null) {
			g.blit(RenderPipelines.GUI_TEXTURED, icon, x + 13, ry + 4, 0, 0, 24, 24, 64, 64, 64, 64);
		} else {
			Ui.round(g, x + 13, ry + 4, 24, 24, 4, 0x59000000);
			Ui.icon(g, "palette", x + 18, ry + 9, 14, Theme.MUTED);
		}
		int tx = x + 44, max = w - 44 - 104;
		String t = Ui.fit(title.replace('\n', ' '), max * 2 / 3, Ui.NORMAL, true);
		Ui.text(g, t, tx, ry + 10, Ui.NORMAL, true, 0xFFFFFFFF);
		int ax = tx + Ui.width(t, Ui.NORMAL, true) + 6;
		Ui.text(g, Ui.fit(by, Math.max(10, tx + max - ax), Ui.SMALL, false), ax, ry + 10, Ui.SMALL, false, byColor);
		Ui.text(g, Ui.fit(text.replace('\n', ' '), max, Ui.SMALL, false), tx, ry + 23, Ui.SMALL, false, Theme.MUTED);
	}

	private static String downloads(long n) {
		return n >= 1_000_000 ? String.format(Locale.ROOT, "%.1fM", n / 1e6) : n >= 1000 ? n / 1000 + "K" : Long.toString(n);
	}
}
