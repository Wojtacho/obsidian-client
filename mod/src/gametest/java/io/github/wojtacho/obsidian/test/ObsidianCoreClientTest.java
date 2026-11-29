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
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getServer().runCommand("setblock 0 -60 5 oak_sign[rotation=0]{front_text:{messages:[\"FRONT\",\"\",\"\",\"\"]},back_text:{messages:[\"BACK\",\"\",\"\",\"\"]}}");
			world.getServer().runCommand("setblock 4 -60 5 chest");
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
