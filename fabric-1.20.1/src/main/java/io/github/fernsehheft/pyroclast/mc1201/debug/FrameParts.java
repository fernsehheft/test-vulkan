package io.github.fernsehheft.pyroclast.mc1201.debug;

import io.github.fernsehheft.pyroclast.core.GpuWait;
import io.github.fernsehheft.pyroclast.core.UploadReads;
import io.github.fernsehheft.pyroclast.core.gl.FrameTimer;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Measures how long the parts of each frame take on the render thread. A part inside of another one counts only for
 * itself. Costs nothing but a comparison while it is off.
 */
public final class FrameParts {
	public enum Part {
		TICK("Game tick without the rest"),
		BLOCK_TICKS("Blocks working in the tick"),
		WAITING_BLOCKS("Blocks that waited"),
		ENTITY_TICKS("Animals and items moving"),
		TERRAIN("Drawing terrain"),
		ENTITIES("Drawing animals and items"),
		BLOCK_ENTITIES("Drawing machines, chests"),
		PARTICLES("Particles and weather"),
		HUD("HUD"),
		GPU_WAIT("Waiting for graphics card"),
		LIMIT("Waiting for the FPS limit"),
		OTHER("Everything else");

		final String label;

		Part(String label) {
			this.label = label;
		}
	}

	/** One frame. The times are in milliseconds. */
	static final class Frame {
		long end;
		float total;
		final float[] parts = new float[PARTS.length];
		float gpu;
		int draws;
		int blockEntities;
		int farBlockEntities;
		int ticks;
		long uploadReads;
		/** How long the render thread had a core. Windows only counts it in steps of about 16 ms. */
		float worked;
		/** The part of the frame in which Java stopped everything to clean up memory. */
		int cleanUp;
		/** Bytes of new objects made by the render thread. */
		long allocated;
	}

	static final Part[] PARTS = Part.values();
	private static final int KEPT = 8192;
	private static final Frame[] FRAMES = new Frame[KEPT];
	/** How many frames there have been. Written last, so that other threads see complete frames. */
	private static volatile int count;

	private static volatile boolean on;
	private static final long[] nanos = new long[PARTS.length];
	private static final Part[] stack = new Part[16];
	private static int depth;
	private static Part current = Part.OTHER;
	private static long last;
	private static long waited;
	private static long frameStart;
	private static int draws;
	private static int ticks;
	private static long uploadReads;
	private static long worked;
	private static long cleanUp;
	private static long allocated;
	private static int blockEntities;
	private static int farBlockEntities;
	private static Vec3 camera = Vec3.ZERO;

	private FrameParts() {}

	static void setOn(boolean on) {
		FrameParts.on = on;
		FrameTimer.setMeasuring(on);
		frameStart = 0;
	}

	public static void push(Part part) {
		if (!on || depth == stack.length) return;
		if (part == Part.BLOCK_TICKS) ticks++;
		stack[depth++] = current;
		change(part);
	}

	public static void pop() {
		if (on && depth > 0) change(stack[--depth]);
	}

	/** Goes on with another part on the same level. */
	public static void change(Part part) {
		if (!on || part == current) return;
		add(System.nanoTime());
		current = part;
	}

	private static void add(long now) {
		long waitedNow = GpuWait.nanos();
		long waiting = waitedNow - waited;
		nanos[current.ordinal()] += now - last - waiting;
		nanos[Part.GPU_WAIT.ordinal()] += waiting;
		last = now;
		waited = waitedNow;
	}

	/** Called for every block entity that is drawn one by one. */
	public static void drawn(BlockPos pos) {
		if (!on) return;
		blockEntities++;
		if (camera.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 32 * 32) farBlockEntities++;
	}

	/** Called when a frame has been shown. */
	public static void endFrame() {
		if (!on) return;
		long now = System.nanoTime();
		if (frameStart != 0) {
			add(now);
			Frame frame = FRAMES[count % KEPT];
			if (frame == null) frame = FRAMES[count % KEPT] = new Frame();
			frame.end = now;
			frame.total = (now - frameStart) / 1e6F;
			for (int i = 0; i < nanos.length; i++) frame.parts[i] = nanos[i] / 1e6F;
			frame.gpu = (float) FrameTimer.gpuMillis();
			frame.draws = VkGl.draws() - draws;
			frame.blockEntities = blockEntities;
			frame.farBlockEntities = farBlockEntities;
			frame.ticks = ticks;
			frame.uploadReads = UploadReads.bytes() - uploadReads;
			frame.worked = (JavaWork.threadNanos() - worked) / 1e6F;
			frame.cleanUp = (int) (JavaWork.cleanUpMillis() - cleanUp);
			frame.allocated = JavaWork.threadBytes() - allocated;
			count++;
			DebugDisplay.frameEnded(frame);
		}
		Arrays.fill(nanos, 0);
		depth = 0;
		current = Part.OTHER;
		frameStart = last = now;
		waited = GpuWait.nanos();
		draws = VkGl.draws();
		uploadReads = UploadReads.bytes();
		worked = JavaWork.threadNanos();
		cleanUp = JavaWork.cleanUpMillis();
		allocated = JavaWork.threadBytes();
		blockEntities = farBlockEntities = ticks = 0;
		camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
	}

	/** The frames of the last seconds, the oldest first. For any thread; one that is replaced meanwhile does not matter. */
	static Frame[] since(long time) {
		int end = count;
		int start = end;
		while (start > 0 && end - start < KEPT - 256 && FRAMES[(start - 1) % KEPT].end - time > 0) start--;
		Frame[] result = new Frame[end - start];
		for (int i = start; i < end; i++) result[i - start] = FRAMES[i % KEPT];
		return result;
	}
}
