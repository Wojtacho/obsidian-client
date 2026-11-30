package io.github.wojtacho.obsidian.pacing;

import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.ObsidianCore;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Keeps chunk generation and chunk building from disturbing the frame rate, without drawing or loading
 * anything less: their threads get a lower priority than the render thread, and leave one processor core
 * (with its hyper-thread) to the rest of the game. Linux only; nothing here needs special rights.
 */
public final class ThreadPacing {
	/** Beginnings of the names (as Linux shows them, 15 characters) of threads that only prepare terrain. */
	private static final String[] BACKGROUND = {"Chunk Render", "c2me-worker", "Worker-Main"};

	private static MethodHandle setPriority, setAffinity;
	private static MemorySegment mask;
	private static final Set<String> done = new HashSet<>();

	private ThreadPacing() {}

	public static void start() {
		int mode = ObsidianConfig.get().threadPacing;
		if (mode <= 0 || !System.getProperty("os.name", "").equals("Linux") || Runtime.getRuntime().availableProcessors() < 6) {
			return;
		}
		Thread t = new Thread(() -> run(mode), "Obsidian pacing");
		t.setDaemon(true);
		t.start();
	}

	private static void run(int mode) {
		try {
			Linker l = Linker.nativeLinker();
			setPriority = l.downcallHandle(l.defaultLookup().find("setpriority").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
			setAffinity = l.downcallHandle(l.defaultLookup().find("sched_setaffinity").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS));
			mask = (mode & 2) != 0 ? maskWithoutLastCore() : null;
			while (true) { // these threads start at any time
				apply(mode);
				Thread.sleep(2000);
			}
		} catch (InterruptedException ignored) {
			// exiting
		} catch (Throwable t) {
			ObsidianCore.LOG.warn("Thread pacing is off: {}", t.toString());
		}
	}

	private static void apply(int mode) throws Throwable {
		Set<String> alive = new HashSet<>();
		try (DirectoryStream<Path> tasks = Files.newDirectoryStream(Path.of("/proc/self/task"))) {
			for (Path task : tasks) {
				String tid = task.getFileName().toString();
				alive.add(tid);
				if (done.contains(tid)) {
					continue;
				}
				String name;
				try {
					name = Files.readString(task.resolve("comm")).trim();
				} catch (java.io.IOException e) {
					continue; // ended meanwhile
				}
				if (name.startsWith("java") || name.startsWith("Thread-")) {
					continue; // not named yet
				}
				done.add(tid);
				for (String b : BACKGROUND) {
					if (name.startsWith(b)) {
						if ((mode & 1) != 0 && !b.startsWith("c2me")) { // C2ME lowers its own
							int ignored = (int) setPriority.invokeExact(0, Integer.parseInt(tid), b.startsWith("Chunk") ? 4 : 6);
						}
						if (mask != null) {
							int ignored = (int) setAffinity.invokeExact(Integer.parseInt(tid), mask.byteSize(), mask);
						}
					}
				}
			}
		}
		done.retainAll(alive); // thread ids are reused
	}

	/** Allowed processors except one physical core's; null when there are too few cores to spare one. */
	private static MemorySegment maskWithoutLastCore() throws Exception {
		Set<Integer> allowed = new HashSet<>();
		for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
			if (line.startsWith("Cpus_allowed_list:")) {
				parse(line.substring(line.indexOf(':') + 1).trim(), allowed);
			}
		}
		int last = allowed.stream().max(Integer::compare).orElseThrow();
		Set<Integer> core = new HashSet<>();
		parse(Files.readString(Path.of("/sys/devices/system/cpu/cpu" + last + "/topology/thread_siblings_list")).trim(), core);
		Set<Integer> rest = new HashSet<>(allowed);
		rest.removeAll(core);
		if (rest.size() < core.size() * 3) {
			return null;
		}
		MemorySegment m = Arena.global().allocate(128, 8); // cpu_set_t
		for (int c : rest) {
			m.setAtIndex(JAVA_LONG, c / 64, m.getAtIndex(JAVA_LONG, c / 64) | 1L << (c % 64));
		}
		return m;
	}

	private static void parse(String list, Set<Integer> out) {
		for (String part : list.split(",")) {
			String[] r = part.split("-");
			for (int i = Integer.parseInt(r[0].trim()); i <= Integer.parseInt(r[r.length - 1].trim()); i++) {
				out.add(i);
			}
		}
	}
}
