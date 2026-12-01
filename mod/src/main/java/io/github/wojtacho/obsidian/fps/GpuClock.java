package io.github.wojtacho.obsidian.fps;

import io.github.wojtacho.obsidian.ObsidianCore;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * The graphics card's current speed (NVIDIA's management library; nothing on other cards). With VSync the
 * card slows down to save power, so frames take longer than they would at full speed.
 */
final class GpuClock {
	private static final int SM = 1;
	private static volatile long sum;
	private static volatile int samples;
	private static volatile int max;
	private static boolean started;
	private static volatile boolean wanted;

	private GpuClock() {}

	/** The clock is only asked for while something uses it. */
	static void want(boolean on) {
		if (on && !wanted) {
			average(); // what was measured before is too old
			start();
		}
		wanted = on;
	}

	private static synchronized void start() {
		if (started) {
			return;
		}
		started = true;
		Thread t = new Thread(GpuClock::run, "Obsidian GPU clock");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		t.start();
	}

	/** Average MHz since the last call, 0 when unknown. */
	static synchronized int average() {
		int n = samples;
		int avg = n == 0 ? 0 : (int) (sum / n);
		sum = 0;
		samples = 0;
		return avg;
	}

	/** The card's highest clock, 0 when unknown. */
	static int max() {
		return max;
	}

	private static synchronized void add(int mhz) {
		sum += mhz;
		samples++;
	}

	private static void run() {
		try {
			SymbolLookup lib = SymbolLookup.libraryLookup("libnvidia-ml.so.1", Arena.global());
			Linker l = Linker.nativeLinker();
			var I = ValueLayout.JAVA_INT;
			var A = ValueLayout.ADDRESS;
			MethodHandle init = l.downcallHandle(lib.find("nvmlInit_v2").orElseThrow(), FunctionDescriptor.of(I));
			MethodHandle device = l.downcallHandle(lib.find("nvmlDeviceGetHandleByIndex_v2").orElseThrow(), FunctionDescriptor.of(I, I, A));
			MethodHandle clock = l.downcallHandle(lib.find("nvmlDeviceGetClockInfo").orElseThrow(), FunctionDescriptor.of(I, A, I, A));
			MethodHandle most = l.downcallHandle(lib.find("nvmlDeviceGetMaxClockInfo").orElseThrow(), FunctionDescriptor.of(I, A, I, A));
			MemorySegment out = Arena.global().allocate(8, 8);
			if ((int) init.invokeExact() != 0 || (int) device.invokeExact(0, out) != 0) {
				return;
			}
			MemorySegment card = out.get(A, 0);
			if ((int) most.invokeExact(card, SM, out) == 0) {
				max = out.get(I, 0);
			}
			while (true) {
				if (wanted && (int) clock.invokeExact(card, SM, out) == 0) {
					add(out.get(I, 0));
				}
				Thread.sleep(wanted ? 100 : 500);
			}
		} catch (InterruptedException ignored) {
			// exiting
		} catch (Throwable t) {
			ObsidianCore.LOG.debug("No GPU clock: {}", t.toString());
		}
	}
}
