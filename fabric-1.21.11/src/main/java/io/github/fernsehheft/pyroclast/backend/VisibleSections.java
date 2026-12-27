package io.github.fernsehheft.pyroclast.backend;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;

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

    private static final Selection withBlockEntities = new Selection(meshes, VisibleSections::hasBlockEntities);
    private static final Selection translucent = new Selection(meshes, VisibleSections::isTranslucent);
    private static final Selection dirty = new Selection(dirtied, RenderSection::isDirty);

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

    /** The visible sections with a property that only changes together with a counter. */
    private static final class Selection {
        final AtomicInteger counter;
        final Predicate<RenderSection> filter;
        ObjectArrayList<RenderSection> sections = new ObjectArrayList<>();
        int listVersion = -1;
        int count;

        Selection(AtomicInteger counter, Predicate<RenderSection> filter) {
            this.counter = counter;
            this.filter = filter;
        }

        ObjectArrayList<RenderSection> of(List<RenderSection> visible) {
            int list = camera.version(visible);
            // Read before the sections, so that a change in the meantime is noticed next time.
            int now = counter.get();
            if (list == listVersion && now == count) return sections;
            sections.clear();
            for (RenderSection section : visible) {
                if (filter.test(section)) sections.add(section);
            }
            listVersion = list;
            count = now;
            return sections;
        }

        void clear() {
            sections = new ObjectArrayList<>();
            listVersion = -1;
        }
    }

    private static boolean hasBlockEntities(RenderSection section) {
        SectionMesh mesh = section.getSectionMesh();
        SectionDraws draws = SectionDraws.of(mesh);
        return draws != null ? draws.blockEntities : !mesh.getRenderableBlockEntities().isEmpty();
    }

    private static boolean isTranslucent(RenderSection section) {
        SectionMesh mesh = section.getSectionMesh();
        SectionDraws draws = SectionDraws.of(mesh);
        return draws != null ? draws.translucent : mesh.hasTranslucentGeometry();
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

    public static ObjectArrayList<RenderSection> withBlockEntities(List<RenderSection> visible) {
        return withBlockEntities.of(visible);
    }

    public static ObjectArrayList<RenderSection> translucent(List<RenderSection> visible) {
        return translucent.of(visible);
    }

    public static ObjectArrayList<RenderSection> dirty(List<RenderSection> visible) {
        return dirty.of(visible);
    }

    /** Forgets the sections of a world that is being left. */
    public static void clear() {
        camera.clear();
        withBlockEntities.clear();
        translucent.clear();
        dirty.clear();
    }

    private VisibleSections() {}
}
