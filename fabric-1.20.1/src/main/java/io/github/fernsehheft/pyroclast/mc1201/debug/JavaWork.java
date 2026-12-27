package io.github.fernsehheft.pyroclast.mc1201.debug;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;

/** What Java counts itself. The values only grow. */
final class JavaWork {
	private static final com.sun.management.ThreadMXBean THREADS =
		ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean threads ? threads : null;
	/** ZGC also counts the time in which it works next to the game. */
	private static final List<GarbageCollectorMXBean> COLLECTORS =
		ManagementFactory.getGarbageCollectorMXBeans().stream().filter(collector -> !collector.getName().endsWith("Cycles")).toList();

	private JavaWork() {}

	/** How long the calling thread has had a core. */
	static long threadNanos() {
		return THREADS == null ? 0 : THREADS.getCurrentThreadCpuTime();
	}

	/** Size of all objects the calling thread has made. */
	static long threadBytes() {
		return THREADS == null ? 0 : THREADS.getCurrentThreadAllocatedBytes();
	}

	static long cleanUpMillis() {
		long millis = 0;
		for (GarbageCollectorMXBean collector : COLLECTORS) millis += Math.max(0, collector.getCollectionTime());
		return millis;
	}
}
