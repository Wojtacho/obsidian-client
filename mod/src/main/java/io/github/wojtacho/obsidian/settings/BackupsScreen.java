package io.github.wojtacho.obsidian.settings;

import io.github.wojtacho.obsidian.ui.Tr;
import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.menu.MainMenu;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * The world backups the app makes (world-backups/&lt;world&gt;/&lt;time&gt;). Restoring swaps folders: the world as it
 * is now becomes a backup itself, so nothing is lost.
 */
public class BackupsScreen extends Screen {
	private record Backup(String world, Path dir, LocalDateTime time) {}

	private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
	private static final int ROW = 24;

	private final Screen parent;
	private final List<Backup> backups = new ArrayList<>();
	private int scroll;
	private boolean busy;
	private String status = "";
	private int statusColor = Theme.MUTED;

	public BackupsScreen(Screen parent) {
		super(Component.literal(Tr.s("World backups")));
		this.parent = parent;
	}

	private Path root() {
		return minecraft.gameDirectory.toPath().resolve("world-backups");
	}

	private Path saves() {
		return minecraft.gameDirectory.toPath().resolve("saves");
	}

	private int w() {
		return Math.min(420, width - 24);
	}

	private int x() {
		return (width - w()) / 2;
	}

	private int rows() {
		return Math.max(1, (height - 38 - 50) / ROW);
	}

	@Override
	public void added() {
		super.added();
		list();
	}

	private void list() {
		backups.clear();
		if (!Files.isDirectory(root())) {
			return;
		}
		try (Stream<Path> worlds = Files.list(root())) {
			for (Path world : worlds.filter(Files::isDirectory).toList()) {
				try (Stream<Path> times = Files.list(world)) {
					for (Path t : times.filter(Files::isDirectory).toList()) {
						try {
							backups.add(new Backup(world.getFileName().toString(), t, LocalDateTime.parse(t.getFileName().toString(), NAME)));
						} catch (java.time.format.DateTimeParseException ignored) {
							// unfinished, or not a backup
						}
					}
				}
			}
		} catch (IOException e) {
			say("Backups: " + e.getMessage(), Theme.ERROR);
		}
		backups.sort(Comparator.comparing(Backup::time).reversed());
	}

	@Override
	protected void init() {
		boolean outside = minecraft.level == null;
		scroll = Math.max(0, Math.min(scroll, backups.size() - rows()));
		for (int i = 0; i < Math.min(rows(), backups.size() - scroll); i++) {
			Backup b = backups.get(scroll + i);
			int y = 42 + i * ROW, right = x() + w() - 14;
			addRenderableWidget(Spot.icon(right - 16, y + 3, 15, "trash-2", Tr.s("Delete this backup"), () -> delete(b))).enabled(!busy && AppBridge.available());
			addRenderableWidget(Spot.button(right - 82, y + 3, 62, 15, Tr.s("Restore"), "archive-restore", false, Ui.SMALL, () -> restore(b))).enabled(!busy && outside);
		}
		addRenderableWidget(Spot.button(width / 2 - 50, height - 25, 100, 17, Tr.s("Done"), "check", true, Ui.SMALL, this::onClose));
		if (!outside && status.isEmpty()) {
			say(Tr.s("Leave the world to restore a backup."), Theme.MUTED);
		}
	}

	private void restore(Backup b) {
		minecraft.gui.setScreen(new ConfirmScreen(yes -> {
			minecraft.gui.setScreen(this);
			if (!yes || minecraft.level != null) {
				return;
			}
			busy = true;
			say(Tr.s("Restoring %s…", b.world), Theme.MUTED);
			rebuildWidgets();
			CompletableFuture.runAsync(() -> {
				try {
					swap(b.dir, saves().resolve(b.world), root().resolve(b.world));
				} catch (IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			}, Util.nonCriticalIoPool()).whenComplete((v, e) -> minecraft.execute(() -> {
				busy = false;
				if (e != null) {
					ObsidianCore.LOG.warn("Could not restore {}", b.dir, e);
					say(Tr.s("Could not restore %s: %s", b.world, e.getCause() != null ? e.getCause().getMessage() : e.getMessage()), Theme.ERROR);
				} else {
					say(Tr.s("%s is as it was on %s. What it was before is a backup now.", b.world, date(b)), Theme.SUCCESS);
				}
				MainMenu.opened(); // read the worlds again
				list();
				if (minecraft.gui.screen() == this) {
					rebuildWidgets();
				}
			}));
		}, Component.literal(Tr.s("Restore %s?", b.world)),
				Component.literal(Tr.s("It goes back to %s. The world as it is now is kept as a backup.", date(b)))));
	}

	/** Copies the backup next to the world, then swaps the two. Until the very last steps nothing is changed. */
	public static void swap(Path backup, Path world, Path backupsOfWorld) throws IOException {
		Path copy = backupsOfWorld.resolve(".restoring"); // same file system, and not listed as a world
		deleteTree(copy);
		try {
			copyTree(backup, copy);
			if (Files.exists(world)) {
				Path old = backupsOfWorld.resolve(LocalDateTime.now().format(NAME));
				Files.move(world, old);
				try {
					Files.move(copy, world);
				} catch (IOException e) {
					Files.move(old, world); // as it was
					throw e;
				}
			} else {
				Files.move(copy, world);
			}
		} catch (IOException e) {
			deleteTree(copy);
			throw e;
		}
	}

	private static void copyTree(Path from, Path to) throws IOException {
		Files.walkFileTree(from, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
				Files.createDirectories(to.resolve(from.relativize(d).toString()));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
				Files.copy(f, to.resolve(from.relativize(f).toString()));
				return FileVisitResult.CONTINUE;
			}
		});
	}

	private static void deleteTree(Path p) throws IOException {
		if (!Files.exists(p)) {
			return;
		}
		Files.walkFileTree(p, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
				Files.delete(f);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
				Files.delete(d);
				return FileVisitResult.CONTINUE;
			}
		});
	}

	private void delete(Backup b) {
		minecraft.gui.setScreen(new ConfirmScreen(yes -> {
			minecraft.gui.setScreen(this);
			if (yes) {
				AppBridge.app("--trash", "backup", b.world, b.dir.getFileName().toString()).thenAccept(o -> minecraft.execute(() -> {
					String error = AppBridge.error(o);
					say(error.isEmpty() ? Tr.s("The backup is in the trash.") : error, error.isEmpty() ? Theme.MUTED : Theme.ERROR);
					list();
					if (minecraft.gui.screen() == this) {
						rebuildWidgets();
					}
				}));
			}
		}, Component.literal(Tr.s("Delete this backup of %s?", b.world)), Component.literal(Tr.s("%s. It is moved to the trash; the world is not touched.", date(b)))));
	}

	private void say(String s, int color) {
		status = s;
		statusColor = color;
	}

	private static String date(Backup b) {
		return b.time.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT));
	}

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		int before = scroll;
		scroll = Math.max(0, Math.min(scroll + (dy > 0 ? -1 : 1), backups.size() - rows()));
		if (scroll != before) {
			rebuildWidgets();
		}
		return true;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		int x = x(), w = w();
		Ui.round(g, x, 6, w, height - 12, 8, 0xEE0F0D16, Ui.PANEL_BORDER);
		Ui.text(g, Tr.s("World backups"), x + 14, 22, Ui.BIG, true, 0xFFFFFFFF);
		Ui.right(g, Tr.n(backups.size(), "%s backup", "%s backups"), x + w - 14, 22, Ui.SMALL, false, Theme.DIM);
		for (int i = 0; i < Math.min(rows(), backups.size() - scroll); i++) {
			Backup b = backups.get(scroll + i);
			int y = 42 + i * ROW;
			Ui.round(g, x + 8, y, w - 16, ROW - 3, 5, 0x14FFFFFF);
			Ui.text(g, Ui.fit(b.world, (w - 120) / 2, Ui.SMALL, true), x + 16, y + 10, Ui.SMALL, true, Theme.TEXT);
			Ui.text(g, date(b), x + 20 + (w - 120) / 2, y + 10, Ui.SMALL, false, Theme.MUTED);
		}
		if (backups.isEmpty()) {
			Ui.centered(g, Tr.s("No backups yet. They are made after the game closes."), width / 2, 60, Ui.NORMAL, false, Theme.MUTED);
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
