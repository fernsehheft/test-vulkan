package io.github.fernsehheft.pyroclast.harness;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.LoggerFactory;

/**
 * Lets another program show what a hidden test is doing. The environment variable
 * {@code TEST_LIVE_PICTURE} names a PNG file, which is replaced every few seconds
 * while a file of the same name with {@code .wanted} appended is kept fresh.
 * Nothing is read back from the GPU when nobody is watching or while the frame
 * rate is being measured.
 */
public final class LivePicture {
    private static final String FILE = System.getenv("TEST_LIVE_PICTURE");
    private static final long INTERVAL = 3_000_000_000L;
    private static final long WANTED_MILLIS = 10_000;
    private static final int MAX_WIDTH = 960;

    private static final AtomicBoolean busy = new AtomicBoolean();
    private static long last = System.nanoTime();

    /** Called once per frame. */
    public static void frame(Minecraft mc) {
        if (FILE == null || FILE.isEmpty() || Harness.isMeasuring() || System.nanoTime() - last < INTERVAL || busy.get()) return;
        last = System.nanoTime();
        try {
            long asked = Files.getLastModifiedTime(Path.of(FILE + ".wanted")).toMillis();
            if (System.currentTimeMillis() - asked > WANTED_MILLIS) return;
        } catch (IOException e) {
            return;
        }
        busy.set(true);
        try {
            Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> Util.ioPool().execute(() -> save(image)));
        } catch (RuntimeException e) {
            busy.set(false);
            failed(e);
        }
    }

    private static void save(NativeImage image) {
        Path file = Path.of(FILE), temp = Path.of(FILE + ".tmp");
        try (image) {
            int width = Math.min(MAX_WIDTH, image.getWidth());
            try (NativeImage small = new NativeImage(width, Math.max(1, image.getHeight() * width / image.getWidth()), false)) {
                image.resizeSubRectTo(0, 0, image.getWidth(), image.getHeight(), small);
                small.writeToFile(temp);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            failed(e);
        } finally {
            busy.set(false);
        }
    }

    /** Never a reason to fail a test. */
    private static void failed(Exception e) {
        LoggerFactory.getLogger("LivePicture").info("No live picture: {}", e.toString());
    }

    private LivePicture() {}
}
