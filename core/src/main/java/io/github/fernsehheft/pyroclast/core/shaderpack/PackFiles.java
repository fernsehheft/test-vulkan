package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** The files below the "shaders" folder of a pack, read into memory. Paths start with a slash. */
public final class PackFiles {
    /** Guards against archives that unpack to absurd sizes. */
    private static final long MAX_TOTAL_SIZE = 256L << 20;

    private final Map<String, byte[]> files;

    public PackFiles(Map<String, byte[]> files) {
        this.files = Map.copyOf(files);
    }

    public static boolean isPack(Path path) {
        if (Files.isDirectory(path)) return Files.isDirectory(path.resolve("shaders"));
        if (!path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) return false;
        try (ZipFile zip = new ZipFile(path.toFile())) {
            return prefix(zip) != null;
        } catch (IOException e) {
            return false;
        }
    }

    public static PackFiles open(Path path) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        long total = 0;
        if (Files.isDirectory(path)) {
            Path root = path.resolve("shaders");
            try (Stream<Path> all = Files.walk(root)) {
                for (Path file : (Iterable<Path>) all.filter(Files::isRegularFile)::iterator) {
                    total += Files.size(file);
                    if (total > MAX_TOTAL_SIZE) throw new IOException("The shader pack is too large");
                    files.put("/" + root.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
                }
            }
            return new PackFiles(files);
        }
        try (ZipFile zip = new ZipFile(path.toFile())) {
            String prefix = prefix(zip);
            if (prefix == null) throw new IOException("There is no shaders folder in " + path.getFileName());
            for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith(prefix)) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    byte[] bytes = in.readNBytes((int) (MAX_TOTAL_SIZE - total + 1));
                    total += bytes.length;
                    if (total > MAX_TOTAL_SIZE) throw new IOException("The shader pack is too large");
                    files.put(entry.getName().substring(prefix.length() - 1), bytes);
                }
            }
        }
        return new PackFiles(files);
    }

    /** Some archives have the shaders folder inside another one. */
    private static String prefix(ZipFile zip) {
        String best = null;
        for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
            String name = entries.nextElement().getName();
            int at = name.startsWith("shaders/") ? 0 : name.indexOf("/shaders/") + 1;
            if (at == 0 && !name.startsWith("shaders/")) continue;
            String prefix = name.substring(0, at + "shaders/".length());
            if (best == null || prefix.length() < best.length()) best = prefix;
        }
        return best;
    }

    public boolean exists(String path) {
        return files.containsKey(path);
    }

    public byte[] bytes(String path) {
        return files.get(path);
    }

    /** Returns null if there is no such file. */
    public String text(String path) {
        byte[] bytes = files.get(path);
        if (bytes == null) return null;
        String text = new String(bytes, StandardCharsets.UTF_8);
        return (text.startsWith("\uFEFF") ? text.substring(1) : text).replace("\r\n", "\n").replace('\r', '\n');
    }

    public Iterable<String> paths() {
        return files.keySet();
    }
}
