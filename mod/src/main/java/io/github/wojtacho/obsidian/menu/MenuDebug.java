package io.github.wojtacho.obsidian.menu;

import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.account.SessionSwitcher;
import io.github.wojtacho.obsidian.scene.MenuScene;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Development only. -Dobsidian.menuShots=tabs saves a screenshot of each tab and quits; =flow also switches
 * to an offline test session, opens the world "ObsidianFlowTest", returns to the menu and starts the mod
 * jar in -Dobsidian.menuShots.mod. Results: "[obsidian] flow" lines in the log, screenshots/obsidian-menu-*.png.
 */
public final class MenuDebug {
	private static final String MODE = System.getProperty("obsidian.menuShots", "");
	private static int ticks, step, waited;

	private MenuDebug() {}

	private static void shot(Minecraft mc, String name) {
		Screenshot.grab(mc.gameDirectory, "obsidian-menu-" + name + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> { });
	}

	private static void log(String s) {
		ObsidianCore.LOG.info("[obsidian] flow: {}", s);
	}

	private static boolean menuReady(Minecraft mc) {
		return mc.gui.screen() instanceof TitleScreen && mc.gui.overlay() == null && MenuScene.ready();
	}

	public static void tick(Minecraft mc) {
		if (MODE.isEmpty()) {
			return;
		}
		boolean inWorld = step == 6;
		if (++waited > 1400) {
			log("TIMEOUT at step " + step);
			mc.stop();
			return;
		}
		if (inWorld ? !(mc.level != null && mc.player != null) : !menuReady(mc)) {
			ticks = 0;
			return;
		}
		if (++ticks < 80) {
			return;
		}
		ticks = 0;
		waited = 0;
		switch (step++) {
			case 0, 1, 2, 3 -> {
				shot(mc, MainMenu.tab().name().toLowerCase(Locale.ROOT));
				if (step == 4) {
					MenuScene.demo();
				}
				{
					MainMenu.Tab next = MainMenu.Tab.values()[step % 4];
					mc.execute(() -> {
						MainMenu.show(next);
						mc.gui.setScreen(new TitleScreen());
					});
				}
			}
			case 4 -> {
				if (MODE.equals("tabs")) {
					shot(mc, "demo");
					mc.stop();
					return;
				}
				SessionSwitcher.switchTo(mc, new AppBridge.Session("offline", "MenuTester", "00000000000040008000000000000002", "0", ""))
						.whenComplete((v, e) -> log(e == null ? "switched to " + mc.getUser().getName() : "SWITCH FAILED " + e));
			}
			case 5 -> {
				log("menu again, player " + mc.getUser().getName());
				shot(mc, "switched");
				mc.createWorldOpenFlows().openWorld("ObsidianFlowTest", () -> log("OPEN CANCELLED"));
			}
			case 6 -> {
				log("in " + mc.getSingleplayerServer().getWorldData().getLevelName() + ", camera " + mc.options.getCameraType()
						+ ", screen " + mc.gui.screen() + ", today " + PlayTime.today() + " ms");
				shot(mc, "inworld");
				mc.disconnectFromWorld(Component.literal("test"));
			}
			case 7 -> {
				log("back in the menu");
				Path jar = Path.of(System.getProperty("obsidian.menuShots.mod"));
				log("live mod: " + LiveMods.load(mc, jar.getParent(), List.of(jar.getFileName().toString())));
			}
			default -> {
				log("translation " + Component.translatable("obsidianlivetest.hello").getString());
				mc.stop();
			}
		}
	}
}
