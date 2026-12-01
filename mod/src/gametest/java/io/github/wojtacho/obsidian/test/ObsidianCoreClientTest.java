package io.github.wojtacho.obsidian.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;

/** Runs inside a real client: ./gradlew runClientGameTest */
@SuppressWarnings({"rawtypes", "unchecked"})
public class ObsidianCoreClientTest implements FabricClientGameTest {
	private static final BlockPos SIGN = new BlockPos(0, -60, 5);
	private static final BlockPos CHEST = new BlockPos(4, -60, 5);

	@Override
	public void runTest(ClientGameTestContext context) {
		testAccountMenu(context);
		testTools(context);
		testRobustness(context);
		testPanorama(context);
		context.setScreen(() -> null);
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getServer().runCommand("setblock 0 -60 5 oak_sign[rotation=0]{front_text:{messages:[\"FRONT\",\"\",\"\",\"\"]},back_text:{messages:[\"BACK\",\"\",\"\",\"\"]}}");
			world.getServer().runCommand("setblock 4 -60 5 chest");
			world.getServer().runCommand("gamerule advance_time false"); // as on servers: nothing else updates the lightmap
			world.getServer().runCommand("time set midnight");
			world.getConnection().waitForChunksRender();
			context.waitTicks(60);
			double night = brightness(context.takeScreenshot("obsidian-night"));
			context.getInput().pressKey(io.github.wojtacho.obsidian.light.Fullbright.KEY);
			context.waitTicks(20);
			check(io.github.wojtacho.obsidian.light.Fullbright.amount() == 1, "the key turns fullbright on");
			double bright = brightness(context.takeScreenshot("obsidian-fullbright"));
			check(bright > night * 2, "and the picture becomes brighter: " + night + " -> " + bright);
			context.getInput().pressKey(io.github.wojtacho.obsidian.light.Fullbright.KEY);
			context.waitTicks(20);
			check(io.github.wojtacho.obsidian.light.Fullbright.amount() == 0, "and off again");
			double off = brightness(context.takeScreenshot("obsidian-fullbright-off"));
			check(off < (night + bright) / 2, "and dark again: " + off);
			testZoom(context);
			world.getServer().runCommand("time set noon");
			world.getServer().runCommand("tp @p 0.5 -60 8 180 10");
			world.getConnection().waitForChunksRender();
			context.waitTicks(20);
			context.takeScreenshot("obsidian-sign-front");
			world.getServer().runCommand("tp @p 0.5 -60 2 0 10");
			context.waitTicks(20);
			context.takeScreenshot("obsidian-sign-back");

			context.runOnClient(mc -> {
				// Rotation 0 = the front text faces south (+z).
				expectSign(mc, new Vec3(0.5, -58.4, 8.5), true, false, "camera south of the sign (front)");
				expectSign(mc, new Vec3(0.5, -58.4, 1.5), false, true, "camera north of the sign (back)");
				expectSign(mc, new Vec3(4.5, -58.4, 5.5), true, true, "camera edge-on (east)");
				expectSign(mc, new Vec3(0.5, -58.4, 45.5), false, false, "camera 40 blocks away");
				expectSign(mc, new Vec3(0.5, -58.4, 30.5), true, false, "camera 25 blocks away");

				expectBlockEntity(mc, CHEST, new Vec3(4.5, -58.4, 25.5), true, "chest at 20 blocks");
				expectBlockEntity(mc, CHEST, new Vec3(4.5, -58.4, 60.5), false, "chest at 55 blocks");

				String title;
				try {
					Method createTitle = Minecraft.class.getDeclaredMethod("createTitle");
					createTitle.setAccessible(true);
					title = (String) createTitle.invoke(mc);
				} catch (ReflectiveOperationException e) {
					throw new AssertionError(e);
				}
				check(title.startsWith("Obsidian Client "), "window title is branded: \"" + title + "\"");
			});
			testInWorld(context);
		}
		testStats(context);
		testPolish(context);
	}

	/** Black while the village loads, Minecraft's panorama when it is off. */
	private static void testPanorama(ClientGameTestContext context) {
		java.lang.reflect.Field state;
		Object ready;
		try {
			state = io.github.wojtacho.obsidian.scene.MenuScene.class.getDeclaredField("state");
			state.setAccessible(true);
			ready = state.get(null);
			Object fresh = java.util.Arrays.stream(state.getType().getEnumConstants()).filter(e -> e.toString().equals("COMPILING")).findFirst().orElseThrow();
			// As at the start: compiling, with shaders that are not done.
			var pending = io.github.wojtacho.obsidian.scene.MenuScene.class.getDeclaredField("pendingScene");
			pending.setAccessible(true);
			Object done = pending.get(null);
			context.runOnClient(mc -> {
				try {
					pending.set(null, new java.util.concurrent.CompletableFuture<>());
					state.set(null, fresh);
				} catch (IllegalAccessException e) {
					throw new AssertionError(e);
				}
			});
			context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
			context.waitTicks(20);
			int loading = background(context, "obsidian-panorama-loading");
			context.runOnClient(mc -> {
				try {
					pending.set(null, done);
					state.set(null, ready);
				} catch (IllegalAccessException e) {
					throw new AssertionError(e);
				}
			});
			check(loading < 20, "black while the village loads: " + loading);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
		for (boolean custom : new boolean[] {true, false}) {
			context.runOnClient(mc -> {
				io.github.wojtacho.obsidian.ObsidianConfig.get().menuScene = false;
				io.github.wojtacho.obsidian.ObsidianConfig.get().customMainMenu = custom;
			});
			context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
			context.waitTicks(20);
			int c = background(context, "obsidian-panorama-" + custom);
			check(c > 40, "Minecraft's panorama without the village: " + c);
		}
		context.runOnClient(mc -> {
			io.github.wojtacho.obsidian.ObsidianConfig.get().menuScene = true;
			io.github.wojtacho.obsidian.ObsidianConfig.get().customMainMenu = true;
		});
		context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		context.waitTicks(20);
		int village = background(context, "obsidian-panorama-village");
		check(village > 40, "and the village again: " + village);
	}

	/** Brightest colour along the middle of the left half. */
	private static int background(ClientGameTestContext context, String name) {
		try {
			var img = javax.imageio.ImageIO.read(context.takeScreenshot(name).toFile());
			int most = 0;
			for (int x = img.getWidth() / 16; x < img.getWidth() / 5; x++) {
				int c = img.getRGB(x, img.getHeight() * 2 / 5);
				most = Math.max(most, Math.max(c >> 16 & 255, Math.max(c >> 8 & 255, c & 255)));
			}
			return most;
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
	}

	/** A damaged settings file is kept, and an app that does not answer is given up on. */
	private static void testRobustness(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			try {
				var file = java.nio.file.Path.of(System.getProperty("obsidian.config"));
				String good = java.nio.file.Files.readString(file);
				java.nio.file.Files.writeString(file, "{ \"zoom\": 7.0, oops");
				Method load = io.github.wojtacho.obsidian.ObsidianConfig.class.getDeclaredMethod("load");
				load.setAccessible(true);
				var c = (io.github.wojtacho.obsidian.ObsidianConfig) load.invoke(null);
				check(c.zoom == 4, "a damaged file gives the defaults");
				var kept = file.resolveSibling(file.getFileName().toString().replace(".json", "") + "-unreadable.json");
				check(java.nio.file.Files.readString(kept).contains("oops"), "and is kept aside");
				java.nio.file.Files.writeString(file, good);

				var ok = io.github.wojtacho.obsidian.account.AppBridge.answer(new ProcessBuilder("sh", "-c", "echo '{\"ok\":true}'; echo warning >&2").start(), 10);
				check(ok.get("ok").getAsBoolean(), "warnings don't disturb the answer");
				long t = System.nanoTime();
				try {
					io.github.wojtacho.obsidian.account.AppBridge.answer(new ProcessBuilder("sleep", "30").start(), 1);
					check(false, "a silent app is given up on");
				} catch (java.io.IOException e) {
					check(System.nanoTime() - t < 5_000_000_000L, "a silent app is given up on: " + e.getMessage());
				}
			} catch (Exception e) {
				throw new AssertionError(e);
			}
		});
	}

	private static void language(ClientGameTestContext context, String code) {
		context.runOnClient(mc -> {
			mc.getLanguageManager().setSelected(code);
			mc.options.languageCode = code;
			mc.reloadResourcePacks();
		});
		context.waitTicks(5);
		context.waitFor(mc -> mc.gui.overlay() == null, 1200);
	}

	private static void testPolish(ClientGameTestContext context) {
		language(context, "pl_pl");
		context.runOnClient(mc -> {
			check(io.github.wojtacho.obsidian.ui.Tr.s("Search").equals("Szukaj"), "the menus are in Polish");
			String n = io.github.wojtacho.obsidian.ui.Tr.n(1, "%s session", "%s sessions") + io.github.wojtacho.obsidian.ui.Tr.n(3, "%s session", "%s sessions")
					+ io.github.wojtacho.obsidian.ui.Tr.n(12, "%s session", "%s sessions") + io.github.wojtacho.obsidian.ui.Tr.n(22, "%s session", "%s sessions");
			check(n.equals("1 sesja3 sesje12 sesji22 sesje"), "with the right plurals: " + n);
		});
		context.getInput().resizeWindow(1280, 720);
		for (var tab : io.github.wojtacho.obsidian.menu.MainMenu.Tab.values()) {
			context.runOnClient(mc -> io.github.wojtacho.obsidian.menu.MainMenu.show(tab));
			context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
			context.waitTicks(30);
			context.takeScreenshot("obsidian-pl-" + tab.name().toLowerCase(java.util.Locale.ROOT));
		}
		context.setScreen(() -> new io.github.wojtacho.obsidian.settings.SettingsScreen(new net.minecraft.client.gui.screens.TitleScreen()));
		context.waitTicks(20);
		for (String page : new String[] {"Wygląd", "Wydajność", "Aktualizacje i kopie"}) {
			context.clickScreenButton(page);
			context.waitTicks(10);
			context.takeScreenshot("obsidian-pl-settings-" + page.charAt(1));
		}
		context.setScreen(() -> new io.github.wojtacho.obsidian.account.AccountScreen(new net.minecraft.client.gui.screens.TitleScreen()));
		context.waitTicks(30);
		context.takeScreenshot("obsidian-pl-accounts");
		language(context, "en_us");
		context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		context.waitTicks(5);
	}

	/** Average brightness of the ground, without the HUD and the hand. */
	private static double brightness(java.nio.file.Path shot) {
		try {
			var img = javax.imageio.ImageIO.read(shot.toFile());
			double sum = 0;
			int n = 0;
			for (int y = img.getHeight() * 60 / 100; y < img.getHeight() * 75 / 100; y++) {
				for (int x = img.getWidth() / 10; x < img.getWidth() * 6 / 10; x++, n++) {
					int c = img.getRGB(x, y);
					sum += (c >> 16 & 255) + (c >> 8 & 255) + (c & 255);
				}
			}
			return sum / n / 3;
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
	}

	/** The settings, the texture packs, the screenshots and the backups, from the main menu. */
	private static void testTools(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			try {
				var dir = mc.gameDirectory.toPath();
				var shots = java.nio.file.Files.createDirectories(dir.resolve("screenshots"));
				for (int i = 0; i < 9; i++) {
					var img = new java.awt.image.BufferedImage(i == 3 ? 600 : 1280, i == 3 ? 900 : 720, java.awt.image.BufferedImage.TYPE_INT_RGB);
					var g = img.createGraphics();
					g.setPaint(new java.awt.GradientPaint(0, 0, java.awt.Color.getHSBColor(i / 9f, 0.6f, 0.9f), 1280, 720, java.awt.Color.getHSBColor(i / 9f + 0.2f, 0.8f, 0.3f)));
					g.fillRect(0, 0, 1280, 900);
					g.dispose();
					javax.imageio.ImageIO.write(img, "png", shots.resolve("test-" + i + ".png").toFile());
				}
				java.nio.file.Files.writeString(shots.resolve("broken.png"), "no image");
				var pack = java.nio.file.Files.createDirectories(dir.resolve("resourcepacks/test-pack"));
				java.nio.file.Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"A test pack\",\"min_format\":1,\"max_format\":9999,\"pack_format\":1,\"supported_formats\":[1,9999]}}");
				// A backup is restored, and what was there becomes a backup.
				var world = java.nio.file.Files.createDirectories(dir.resolve("saves/Backup test"));
				java.nio.file.Files.writeString(world.resolve("level.dat"), "new");
				var backups = dir.resolve("world-backups/Backup test");
				var old = java.nio.file.Files.createDirectories(backups.resolve("2026-01-02_03-04-05/region"));
				java.nio.file.Files.writeString(old.resolve("r.mca"), "r");
				java.nio.file.Files.writeString(old.getParent().resolve("level.dat"), "old");
				io.github.wojtacho.obsidian.settings.BackupsScreen.swap(old.getParent(), world, backups);
				check(java.nio.file.Files.readString(world.resolve("level.dat")).equals("old") && java.nio.file.Files.exists(world.resolve("region/r.mca")),
						"the backup is the world now");
				try (var l = java.nio.file.Files.list(backups)) {
					var names = l.sorted().toList();
					check(names.size() == 2 && java.nio.file.Files.readString(names.get(1).resolve("level.dat")).equals("new"), "the world before is kept: " + names);
				}
				java.nio.file.Files.delete(world.resolve("level.dat")); // not listed as a world
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}
		});
		context.getInput().resizeWindow(1280, 720);
		context.setScreen(() -> new io.github.wojtacho.obsidian.gallery.GalleryScreen(new net.minecraft.client.gui.screens.TitleScreen()));
		context.waitTicks(60);
		context.takeScreenshot("obsidian-gallery");
		context.clickScreenButton("test-8.png");
		context.waitTicks(20);
		context.takeScreenshot("obsidian-gallery-large");
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT);
		context.waitTicks(10);
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
		context.waitTicks(5);
		check(context.computeOnClient(mc -> mc.gui.screen()) instanceof io.github.wojtacho.obsidian.gallery.GalleryScreen, "Escape goes back to the grid");

		context.setScreen(() -> new io.github.wojtacho.obsidian.settings.SettingsScreen(new net.minecraft.client.gui.screens.TitleScreen()));
		context.waitTicks(30);
		context.takeScreenshot("obsidian-settings");
		boolean fps = context.computeOnClient(mc -> io.github.wojtacho.obsidian.ObsidianConfig.get().fpsCounter);
		context.clickScreenButton("FPS counter");
		check(context.computeOnClient(mc -> io.github.wojtacho.obsidian.ObsidianConfig.get().fpsCounter) != fps, "a toggle changes the setting");
		context.clickScreenButton("FPS counter");
		for (String page : new String[] {"Zoom", "Performance", "Updates & backups"}) {
			context.clickScreenButton(page);
			context.waitTicks(10);
			context.takeScreenshot("obsidian-settings-" + page.split(" ")[0].toLowerCase(java.util.Locale.ROOT));
		}
		context.clickScreenButton("Update mods");
		context.waitTicks(40);
		var app = io.github.wojtacho.obsidian.account.AppBridge.app("--settings", "get").join();
		check(!app.get("autoUpdate").getAsBoolean(), "the app saved the setting: " + app);
		io.github.wojtacho.obsidian.account.AppBridge.app("--settings", "set", "autoUpdate", "1").join();
		context.clickScreenButton("Backups…");
		context.waitTicks(10);
		context.takeScreenshot("obsidian-backups");

		context.runOnClient(mc -> io.github.wojtacho.obsidian.menu.MainMenu.show(io.github.wojtacho.obsidian.menu.MainMenu.Tab.TEXTURES));
		context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		context.waitTicks(100);
		context.takeScreenshot("obsidian-textures");
		context.clickScreenButton("Installed");
		context.waitTicks(10);
		context.takeScreenshot("obsidian-textures-installed");
		context.clickScreenButton("Use");
		context.waitFor(mc -> mc.gui.overlay() == null && mc.getResourcePackRepository().getSelectedIds().contains("file/test-pack"), 600);
		check(context.computeOnClient(mc -> mc.options.resourcePacks.contains("file/test-pack")), "the pack is in use and saved");
		context.waitTicks(10);
		context.clickScreenButton("Stop using");
		context.waitTicks(5);
		context.waitFor(mc -> mc.gui.overlay() == null, 600);
		check(!context.computeOnClient(mc -> mc.options.resourcePacks.contains("file/test-pack")), "and no longer");
		context.runOnClient(mc -> io.github.wojtacho.obsidian.menu.MainMenu.show(io.github.wojtacho.obsidian.menu.MainMenu.Tab.PLAY));
		context.runOnClient(mc -> io.github.wojtacho.obsidian.account.AccountProblem.changed("Microsoft could not be reached (Host not found)."));
		context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		context.waitTicks(20);
		context.takeScreenshot("obsidian-account-problem");
		context.runOnClient(mc -> io.github.wojtacho.obsidian.account.AccountProblem.changed(""));
	}

	private static void testZoom(ClientGameTestContext context) {
		float before = context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFov());
		int slot = context.computeOnClient(mc -> mc.player.getInventory().getSelectedSlot());
		context.getInput().holdKey(io.github.wojtacho.obsidian.zoom.Zoom.KEY);
		context.waitTicks(40);
		float zoomed = context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFov());
		double times = Math.tan(Math.toRadians(before / 2)) / Math.tan(Math.toRadians(zoomed / 2));
		check(Math.abs(times - 4) < 0.1, "zoom magnifies 4 times: " + times + " (" + before + " -> " + zoomed + ")");
		context.takeScreenshot("obsidian-zoom");
		context.getInput().scroll(1);
		context.waitTicks(40);
		float more = context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFov());
		check(more < zoomed - 1, "the wheel zooms further: " + more);
		check(context.computeOnClient(mc -> mc.player.getInventory().getSelectedSlot()) == slot, "and leaves the hotbar alone");
		context.getInput().moveCursor(10, 0); // the first movement after the cursor was grabbed is dropped
		context.waitTicks(3);
		float yaw = context.computeOnClient(mc -> mc.player.getYRot());
		context.getInput().moveCursor(100, 0);
		context.waitTicks(3);
		float slow = Math.abs(context.computeOnClient(mc -> mc.player.getYRot()) - yaw);
		context.getInput().releaseKey(io.github.wojtacho.obsidian.zoom.Zoom.KEY);
		context.waitTicks(40);
		float after = context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFov());
		check(Math.abs(after - before) < 0.01, "letting go ends it: " + after);
		yaw = context.computeOnClient(mc -> mc.player.getYRot());
		context.getInput().moveCursor(100, 0);
		context.waitTicks(3);
		float fast = Math.abs(context.computeOnClient(mc -> mc.player.getYRot()) - yaw);
		check(slow > 0 && fast / slow > 4 && fast / slow < 5.5, "the mouse is as much slower: " + fast + " / " + slow);
	}

	private static void testInWorld(ClientGameTestContext context) {
		context.getInput().pressKey(io.github.wojtacho.obsidian.settings.SettingsScreen.KEY);
		context.waitForScreen(io.github.wojtacho.obsidian.settings.SettingsScreen.class);
		context.waitTicks(10);
		context.takeScreenshot("obsidian-settings-inworld");
		context.clickScreenButton("Done");
		context.waitTicks(5);
		context.setScreen(() -> new net.minecraft.client.gui.screens.PauseScreen(true));
		context.waitTicks(10);
		context.takeScreenshot("obsidian-pause");
		context.clickScreenButton("Screenshots");
		context.waitTicks(20);
		context.takeScreenshot("obsidian-gallery-inworld");
		context.clickScreenButton("Back");
		context.waitTicks(5);
		check(context.computeOnClient(mc -> mc.gui.screen()) instanceof net.minecraft.client.gui.screens.PauseScreen, "back to the pause menu");
		// Switched to Minecraft's own from the settings: the pause menu behind them is rebuilt.
		context.clickScreenButton("Obsidian settings");
		context.waitTicks(5);
		context.clickScreenButton("Display");
		context.waitTicks(2);
		context.clickScreenButton("Obsidian game menu");
		context.takeScreenshot("obsidian-settings-game-menu");
		context.clickScreenButton("Done");
		context.waitTicks(5);
		context.takeScreenshot("obsidian-pause-vanilla");
		check(!context.computeOnClient(mc -> mc.gui.screen().children().stream().anyMatch(w -> w instanceof io.github.wojtacho.obsidian.ui.Spot)),
				"the game menu is Minecraft's own");
		context.runOnClient(mc -> {
			io.github.wojtacho.obsidian.ObsidianConfig.get().customPauseMenu = true;
			io.github.wojtacho.obsidian.ObsidianConfig.get().save();
		});
		context.setScreen(() -> null);
	}

	private static void testStats(ClientGameTestContext context) {
		var places = context.computeOnClient(mc -> io.github.wojtacho.obsidian.menu.PlayTime.places());
		check(places.keySet().stream().anyMatch(k -> k.startsWith("world:")), "the world has stats: " + places.keySet());
		String key = places.keySet().stream().filter(k -> k.startsWith("world:")).findFirst().orElseThrow();
		check(places.get(key).total() > 1000, "with its play time: " + places.get(key).total());
		long total = context.computeOnClient(mc -> io.github.wojtacho.obsidian.menu.PlayTime.allTime());
		context.runOnClient(mc -> io.github.wojtacho.obsidian.menu.MainMenu.show(io.github.wojtacho.obsidian.menu.MainMenu.Tab.STATS));
		context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		context.waitTicks(20);
		context.takeScreenshot("obsidian-stats");
		context.clickScreenButton("Worlds");
		context.waitTicks(10);
		context.takeScreenshot("obsidian-stats-worlds");
		context.clickScreenButton(places.get(key).name());
		context.waitTicks(10);
		context.takeScreenshot("obsidian-stats-world");
		context.clickScreenButton("Delete");
		context.waitTicks(5);
		context.takeScreenshot("obsidian-stats-delete");
		context.clickScreenButton("gui.yes");
		context.waitTicks(10);
		check(!context.computeOnClient(mc -> io.github.wojtacho.obsidian.menu.PlayTime.places().containsKey(key)), "the world's stats are deleted");
		check(context.computeOnClient(mc -> io.github.wojtacho.obsidian.menu.PlayTime.allTime()) == total, "the total stays");
		context.clickScreenButton("Servers");
		context.waitTicks(10);
		context.takeScreenshot("obsidian-stats-servers");
		context.clickScreenButton("Overview");
		context.clickScreenButton("Reset all…");
		context.waitTicks(5);
		context.clickScreenButton("gui.yes");
		context.waitTicks(10);
		check(context.computeOnClient(mc -> io.github.wojtacho.obsidian.menu.PlayTime.allTime()) == 0, "everything is reset");
	}

	private static void testAccountMenu(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			try {
				java.nio.file.Files.createDirectories(java.nio.file.Path.of(System.getProperty("obsidian.instanceDir")));
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}
		});
		context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		context.getInput().resizeWindow(1600, 900);
		context.waitFor(mc -> io.github.wojtacho.obsidian.scene.MenuScene.ready(), 400); // shaders compile in the background
		context.waitTicks(30);
		context.takeScreenshot("obsidian-title-screen");
		context.runOnClient(mc -> io.github.wojtacho.obsidian.scene.MenuScene.parade(true));
		for (int i = 0; i < 4; i++) {
			context.waitTicks(i == 0 ? 20 : 12);
			context.takeScreenshot("obsidian-villager-" + i);
		}
		context.waitTicks(80);
		check(!context.computeOnClient(mc -> io.github.wojtacho.obsidian.scene.MenuScene.parade(false)), "the villager arrives");
		testScene(context);
		context.runOnClient(mc -> io.github.wojtacho.obsidian.scene.MenuScene.demo());
		context.waitTicks(16);
		context.takeScreenshot("obsidian-scene-demo");
		context.waitTicks(60);
		context.takeScreenshot("obsidian-scene-demo-2");
		context.getInput().resizeWindow(854, 480);
		String before = context.computeOnClient(mc -> mc.getUser().getName());
		context.clickScreenButton("Account " + before);
		context.waitForScreen(io.github.wojtacho.obsidian.account.AccountScreen.class);
		context.waitTicks(40); // the account list loads from the app
		context.takeScreenshot("obsidian-account-screen");

		var list = io.github.wojtacho.obsidian.account.AppBridge.command("add-offline", "TestPlayer").join();
		check(list == null, "app added an offline account (" + list + ")");
		check(io.github.wojtacho.obsidian.account.AppBridge.command("add-offline", "SecondAlt").join() == null, "second account added");
		var accounts = io.github.wojtacho.obsidian.account.AppBridge.list().join();
		check(accounts.accounts().stream().anyMatch(a -> a.username().equals("TestPlayer")),
				"account list from the app contains TestPlayer");
		String bad = io.github.wojtacho.obsidian.account.AppBridge.command("add-offline", "no spaces!").join();
		check(bad != null, "invalid names are rejected: " + bad);
		String testUuid = accounts.accounts().stream().filter(a -> a.username().equals("TestPlayer")).findFirst().orElseThrow().uuid();
		var session = io.github.wojtacho.obsidian.account.AppBridge.session(testUuid).join();
		check(session.username().equals("TestPlayer") && session.accessToken().equals("0") && !session.microsoft(),
				"session of an offline account: " + session);

		String badId = io.github.wojtacho.obsidian.account.AppBridge.command("set-client-id", "not-an-id").join();
		check(badId != null, "invalid app IDs are rejected: " + badId);
		String okId = io.github.wojtacho.obsidian.account.AppBridge.command("set-client-id", "12345678-ABCD-1234-abcd-1234567890ab").join();
		check(okId == null, "a valid app ID is saved (" + okId + ")");
		String stored = io.github.wojtacho.obsidian.account.AppBridge.clientId().join();
		check(stored.equals("12345678-abcd-1234-abcd-1234567890ab"), "app ID reads back: " + stored);
		check(io.github.wojtacho.obsidian.account.AppBridge.command("set-client-id", "").join() == null, "app ID can be cleared");
		context.setScreen(() -> new io.github.wojtacho.obsidian.account.MicrosoftSetupScreen(null, true));
		context.waitTicks(30);
		context.takeScreenshot("obsidian-microsoft-setup");

		// Switch accounts in game: click the account, no restart.
		context.setScreen(() -> new io.github.wojtacho.obsidian.account.AccountScreen(new net.minecraft.client.gui.screens.TitleScreen()));
		context.waitTicks(40);
		context.takeScreenshot("obsidian-account-screen-2");
		var oldApi = context.computeOnClient(mc -> mc.getProfileKeyPairManager());
		context.clickScreenButton("TestPlayer");
		context.waitFor(mc -> mc.getUser().getName().equals("TestPlayer"), 200);
		context.waitTicks(20);
		context.takeScreenshot("obsidian-account-switched");
		context.runOnClient(mc -> {
			check(mc.getUser().getName().equals("TestPlayer"), "playing as TestPlayer after switching: " + mc.getUser().getName());
			check(mc.getUser().getProfileId().toString().replace("-", "").equals(testUuid), "the switched user has the account's UUID");
			check(mc.getProfileKeyPairManager() != oldApi, "account services were replaced");
			check(mc.getPlayerSocialManager() != null && mc.getTelemetryManager() != null && mc.getReportingContext() != null,
					"social, telemetry and reporting exist for the new account");
			check(mc.getWindow() != null && com.mojang.realmsclient.client.RealmsClient.getOrCreate(mc) != null, "Realms client recreated");
		});
		var selected = io.github.wojtacho.obsidian.account.AppBridge.list().join().selected();
		check(selected.equals(testUuid), "the app remembers the switched account for next start");
		context.clickScreenButton("Done");
		context.waitForScreen(net.minecraft.client.gui.screens.TitleScreen.class);
		context.waitTicks(10);
		context.takeScreenshot("obsidian-title-screen-switched");
		context.setScreen(() -> null);
	}

	/** The village reacts to the real mouse. */
	private static void testScene(ClientGameTestContext context) {
		var in = context.getInput();
		float[] a = probe(context);
		click(context, 32.5f, 10.5f, 38.5f); // the crystal
		check(probe(context)[0] < 2 && a[0] > 2, "clicking the crystal sets it off");
		float lampsBefore = probe(context)[4];
		click(context, 30.5f, 8.35f, 24.5f); // the lantern by the path
		check(probe(context)[4] == lampsBefore - 1, "clicking a lantern switches it off");
		click(context, 30.5f, 8.35f, 24.5f);
		check(probe(context)[4] == lampsBefore, "and on again");
		click(context, 31.5f, 5.6f, 26.5f); // the player
		check(probe(context)[5] == 1, "clicking the player makes it jump");
		context.waitTicks(30);
		float[] at = context.computeOnClient(mc -> io.github.wojtacho.obsidian.scene.MenuScene.project(29.5f, 5f, 27.5f));
		click(context, 29.5f, 5f, 27.5f);
		check(probe(context)[3] == 1, "clicking the ground makes the player walk (at " + at[0] + " " + at[1] + ")");
		context.waitTicks(60);
		check(probe(context)[3] == 0, "the player arrives");
		float yaw = probe(context)[1];
		in.setCursorPos(800, 250);
		context.waitTick();
		in.holdMouse(1);
		for (int i = 1; i <= 8; i++) {
			in.setCursorPos(800 + i * 20, 250);
			context.waitTick();
		}
		in.releaseMouse(1);
		context.waitTick();
		float[] b = probe(context);
		check(Math.abs(b[1] - yaw) > 0.2, "dragging turns the camera: " + yaw + " -> " + b[1]);
		in.scroll(2);
		context.waitTick();
		check(probe(context)[2] < b[2], "scrolling zooms");
		context.takeScreenshot("obsidian-scene-turned");
	}

	private static float[] probe(ClientGameTestContext context) {
		return context.computeOnClient(mc -> io.github.wojtacho.obsidian.scene.MenuScene.probe());
	}

	private static void click(ClientGameTestContext context, float x, float y, float z) {
		float[] p = context.computeOnClient(mc -> io.github.wojtacho.obsidian.scene.MenuScene.project(x, y, z));
		context.getInput().setCursorPos(p[0] * 1600, p[1] * 900);
		context.waitTicks(2);
		context.getInput().pressMouse(1);
		context.waitTicks(2);
	}

	private static void expectSign(Minecraft mc, Vec3 camera, boolean front, boolean back, String what) {
		BlockEntity be = mc.level.getBlockEntity(SIGN);
		check(be != null, "sign block entity exists");
		BlockEntityRenderer renderer = mc.getBlockEntityRenderDispatcher().getRenderer(be);
		SignRenderState state = (SignRenderState) renderer.createRenderState();
		renderer.extractRenderState(be, state, 0f, camera, null);
		check((state.frontText != null) == front && (state.backText != null) == back,
				what + ": front " + (state.frontText != null) + ", back " + (state.backText != null));
	}

	private static void expectBlockEntity(Minecraft mc, BlockPos pos, Vec3 camera, boolean drawn, String what) {
		BlockEntityRenderDispatcher dispatcher = mc.getBlockEntityRenderDispatcher();
		BlockEntity be = mc.level.getBlockEntity(pos);
		check(be != null, "block entity exists at " + pos);
		dispatcher.prepare(camera);
		BlockEntityRenderState state = dispatcher.tryExtractRenderState(be, 0f, null, false);
		check((state != null) == drawn, what + ": drawn " + (state != null));
	}

	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError("FAILED: " + what);
		}
		System.out.println("[obsidian-test] OK: " + what);
	}
}
