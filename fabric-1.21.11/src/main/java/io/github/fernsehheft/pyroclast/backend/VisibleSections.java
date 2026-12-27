package io.github.fernsehheft.pyroclast.backend;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.jspecify.annotations.Nullable;

/**
 * Notices when the visible terrain changes. The game looks at every visible section several times per frame, although
 * at a high frame rate most frames see exactly the same sections and meshes as the one before.
 */
public final class VisibleSections {
    /** Counts changes of meshes, which may come from any thread. */
    private static final AtomicInteger meshes = new AtomicInteger();
    private static final AtomicInteger dirtied = new AtomicInteger();

    /** The sections that the camera sees. */
    static final Tracker camera = new Tracker();

    /** What is known about each visible section, found in one pass because reaching all the meshes is slow. */
    private static @Nullable SectionDraws[] draws = new SectionDraws[4096];
    private static int drawsCount;
    private static ObjectArrayList<RenderSection> withBlockEntities = new ObjectArrayList<>();
    private static ObjectArrayList<RenderSection> translucent = new ObjectArrayList<>();
    private static ObjectArrayList<RenderSection> dirty = new ObjectArrayList<>();
    private static int seenList = -1, seenMeshes, seenDirtied;

    /** Compares a list of sections with the one of the frame before. */
    static final class Tracker {
        private RenderSection[] seen = new RenderSection[4096];
        private int count;
        private int version;

        /** Returns a number that changes whenever there are other sections, or in another order. */
        int version(List<RenderSection> sections) {
            int size = sections.size();
            boolean same = size == count;
            if (seen.length < size) seen = Arrays.copyOf(seen, size * 3 / 2);
            for (int i = 0; i < size; i++) {
                RenderSection section = sections.get(i);
                if (seen[i] != section) {
                    seen[i] = section;
                    same = false;
                }
            }
            if (same) return version;
            if (size < count) Arrays.fill(seen, size, count, null);
            count = size;
            return ++version;
        }

        void clear() {
            Arrays.fill(seen, null);
            count = 0;
            version++;
        }
    }

    /** Looks at the sections again if there are others, or if some have a new mesh. */
    private static void refresh(List<RenderSection> visible) {
        int list = camera.version(visible);
        // Read before the sections, so that a change in the meantime is noticed next time.
        int meshesNow = meshes.get(), dirtiedNow = dirtied.get();
        if (list == seenList && meshesNow == seenMeshes) return;
        int size = visible.size();
        if (draws.length < size) draws = new SectionDraws[size * 3 / 2];
        withBlockEntities.clear();
        translucent.clear();
        dirty.clear();
        for (int i = 0; i < size; i++) {
            RenderSection section = visible.get(i);
            if (section.isDirty()) dirty.add(section);
            SectionMesh mesh = section.getSectionMesh();
            SectionDraws known = SectionDraws.of(mesh);
            draws[i] = known;
            if (known != null ? known.blockEntities : !mesh.getRenderableBlockEntities().isEmpty()) withBlockEntities.add(section);
            if (known != null ? known.translucent : mesh.hasTranslucentGeometry()) translucent.add(section);
        }
        if (size < drawsCount) Arrays.fill(draws, size, drawsCount, null);
        drawsCount = size;
        seenList = list;
        seenMeshes = meshesNow;
        seenDirtied = dirtiedNow;
    }

    public static void meshChanged() {
        meshes.incrementAndGet();
    }

    public static void becameDirty() {
        dirtied.incrementAndGet();
    }

    static int meshVersion() {
        return meshes.get();
    }

    /** The draws of each section, or null for one without. Longer than the list. */
    static @Nullable SectionDraws[] draws(List<RenderSection> visible) {
        refresh(visible);
        return draws;
    }

    public static ObjectArrayList<RenderSection> withBlockEntities(List<RenderSection> visible) {
        refresh(visible);
        return withBlockEntities;
    }

    public static ObjectArrayList<RenderSection> translucent(List<RenderSection> visible) {
        refresh(visible);
        return translucent;
    }

    public static ObjectArrayList<RenderSection> dirty(List<RenderSection> visible) {
        refresh(visible);
        int now = dirtied.get();
        if (now != seenDirtied) {
            dirty.clear();
            for (RenderSection section : visible) {
                if (section.isDirty()) dirty.add(section);
            }
            seenDirtied = now;
        }
        return dirty;
    }

    /** Forgets the sections of a world that is being left. */
    public static void clear() {
        camera.clear();
        Arrays.fill(draws, null);
        drawsCount = 0;
        withBlockEntities = new ObjectArrayList<>();
        translucent = new ObjectArrayList<>();
        dirty = new ObjectArrayList<>();
        seenList = -1;
    }

    private VisibleSections() {}
}
