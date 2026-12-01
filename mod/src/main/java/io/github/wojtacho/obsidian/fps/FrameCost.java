package io.github.wojtacho.obsidian.fps;

import com.mojang.blaze3d.systems.TimerQuery;
import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.Minecraft;

/**
 * How many frames per second the computer could draw right now without VSync or a frame limit. Nothing is
 * invented: each frame's processor time is measured without the time spent waiting (for the screen, the
 * graphics card, the frame limit), and the graphics card's time with its own clock; the slower of the two
 * decides. Corrected for what VSync itself changes:
 * <ul>
 * <li>the graphics card clocks down: its time is converted to full speed (the cycles stay the same),</li>
 * <li>the 20 game ticks per second cost the same at any frame rate, so they are counted per second,</li>
 * <li>handing a frame to the screen takes a little time of its own.</li>
 * </ul>
 * Without a limit it is simply the FPS that were drawn.
 */
public final class FrameCost {
	private static final double PRESENT_NS = 70_000;
	/** Cards usually reach about this share of their highest clock under load. */
	private static final double BOOST = 0.88;

	private static long frameStart, waitStart, waited, tickStart, ticked;
	private static long sumCpu, sumGpu, sumFrame, sumTick, frames, gpuFrames, since;
	private static int shown, drawn;
	private static double smooth;
	private static float cpuMs, gpuMs;
	private static TimerQuery gpu;
	private static boolean recording;

	private FrameCost() {}

	public static void frame() {
		long now = System.nanoTime();
		if (frameStart != 0) {
			long frame = now - frameStart;
			if (frame < 1_000_000_000L) { // not a load or a suspended computer
				sumFrame += frame;
				sumTick += ticked;
				sumCpu += Math.max(0, frame - waited - ticked);
				frames++;
			}
			if (now - since > 500_000_000L && frames > 0) {
				update(now);
			}
		}
		frameStart = now;
		waited = 0;
		ticked = 0;
	}

	private static void update(long now) {
		double cpu = sumCpu / (double) frames + PRESENT_NS, real = sumFrame / (double) frames;
		double g = gpuFrames > 0 ? sumGpu / (double) gpuFrames : 0;
		Minecraft mc = Minecraft.getInstance();
		// Without a limit the drawn FPS are shown, and in menus nothing is.
		GpuClock.want(ObsidianConfig.get().fpsCounter && mc.level != null && limited());
		int clock = GpuClock.average();
		double full = GpuClock.max() * BOOST;
		if (clock > 0 && full > clock) {
			g *= clock / full;
		}
		g += PRESENT_NS;
		cpuMs = (float) (cpu / 1e6);
		gpuMs = (float) (g / 1e6);
		drawn = (int) Math.round(1e9 / real);
		double ticks = Math.min(0.9, sumTick / (double) sumFrame);
		double possible = Math.min((1 - ticks) * 1e9 / cpu, 1e9 / g);
		if (limited()) {
			smooth = smooth <= 0 || possible < smooth * 0.6 || possible > smooth * 1.7 ? possible : smooth * 0.7 + possible * 0.3;
			shown = Math.max(drawn, (int) Math.round(smooth));
		} else {
			smooth = 0;
			shown = drawn;
		}
		sumCpu = sumGpu = sumFrame = sumTick = frames = gpuFrames = 0;
		since = now;
	}

	public static void tickBegins() {
		tickStart = System.nanoTime();
	}

	public static void tickEnds() {
		if (tickStart != 0) {
			ticked += System.nanoTime() - tickStart;
			tickStart = 0;
		}
	}

	/** Something holds the frame rate back on purpose. */
	public static boolean limited() {
		Minecraft mc = Minecraft.getInstance();
		return mc.options.enableVsync().get() || mc.getFramerateLimitTracker().getFramerateLimit() < 260;
	}

	public static void waitBegins() {
		waitStart = System.nanoTime();
	}

	public static void waitEnds() {
		if (waitStart != 0) {
			waited += System.nanoTime() - waitStart;
			waitStart = 0;
		}
	}

	public static void gpuBegins() {
		try {
			if (gpu == null) {
				gpu = new TimerQuery();
			}
			boolean was = gpu.getStatus() == TimerQuery.Status.NOT_RECORDING;
			if (was) {
				long t = gpu.get();
				if (t > 0) {
					sumGpu += t;
					gpuFrames++;
				}
				gpu.beginProfile();
				recording = true;
			}
		} catch (RuntimeException e) {
			recording = false;
		}
	}

	public static void gpuEnds() {
		if (recording) {
			recording = false;
			gpu.endProfile();
		}
	}

	/** Without VSync and limits. */
	public static int fps() {
		return shown;
	}

	/** Really drawn. */
	public static int drawnFps() {
		return drawn;
	}

	public static float cpuMs() {
		return cpuMs;
	}

	public static float gpuMs() {
		return gpuMs;
	}
}
