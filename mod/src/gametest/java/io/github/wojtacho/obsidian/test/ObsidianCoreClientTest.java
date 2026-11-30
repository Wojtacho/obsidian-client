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
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getServer().runCommand("setblock 0 -60 5 oak_sign[rotation=0]{front_text:{messages:[\"FRONT\",\"\",\"\",\"\"]},back_text:{messages:[\"BACK\",\"\",\"\",\"\"]}}");
			world.getServer().runCommand("setblock 4 -60 5 chest");
			world.getServer().runCommand("time set midnight");
			world.getConnection().waitForChunksRender();
			context.waitTicks(20);
			context.takeScreenshot("obsidian-night");
			context.getInput().pressKey(io.github.wojtacho.obsidian.light.Fullbright.KEY);
			context.waitTicks(20);
			check(io.github.wojtacho.obsidian.light.Fullbright.amount() == 1, "the key turns fullbright on");
			context.takeScreenshot("obsidian-fullbright");
			context.getInput().pressKey(io.github.wojtacho.obsidian.light.Fullbright.KEY);
			context.waitTicks(20);
			check(io.github.wojtacho.obsidian.light.Fullbright.amount() == 0, "and off again");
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
		}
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
