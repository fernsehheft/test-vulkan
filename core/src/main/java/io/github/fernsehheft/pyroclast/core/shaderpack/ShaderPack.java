package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A pack in the OptiFine format with the player's options applied. */
public final class ShaderPack {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final Pattern INCLUDE = Pattern.compile("^\\s*#\\s*include\\s+[\"<]([^\">]+)[\">].*$");
    private static final Pattern DRAW_BUFFERS = Pattern.compile("/\\*\\s*(DRAWBUFFERS|RENDERTARGETS)\\s*:\\s*([0-9, ]+?)\\s*\\*/");
    private static final int MAX_INCLUDE_DEPTH = 32;
    private static final Map<GlslTransformer.Stage, String> EXTENSIONS = new EnumMap<>(Map.of(GlslTransformer.Stage.VERTEX, ".vsh",
            GlslTransformer.Stage.GEOMETRY, ".gsh", GlslTransformer.Stage.FRAGMENT, ".fsh", GlslTransformer.Stage.COMPUTE, ".csh"));

    /** Which program to use instead of one that the pack does not have. */
    private static final Map<String, String> FALLBACKS = Map.ofEntries(
            Map.entry("gbuffers_line", "gbuffers_basic"), Map.entry("gbuffers_textured", "gbuffers_basic"),
            Map.entry("gbuffers_textured_lit", "gbuffers_textured"), Map.entry("gbuffers_skybasic", "gbuffers_basic"),
            Map.entry("gbuffers_skytextured", "gbuffers_textured"), Map.entry("gbuffers_clouds", "gbuffers_textured"),
            Map.entry("gbuffers_terrain", "gbuffers_textured_lit"), Map.entry("gbuffers_terrain_solid", "gbuffers_terrain"),
            Map.entry("gbuffers_terrain_cutout", "gbuffers_terrain"), Map.entry("gbuffers_damagedblock", "gbuffers_terrain"),
            Map.entry("gbuffers_block", "gbuffers_terrain"), Map.entry("gbuffers_block_translucent", "gbuffers_block"),
            Map.entry("gbuffers_beaconbeam", "gbuffers_textured"), Map.entry("gbuffers_item", "gbuffers_textured_lit"),
            Map.entry("gbuffers_entities", "gbuffers_textured_lit"), Map.entry("gbuffers_entities_translucent", "gbuffers_entities"),
            Map.entry("gbuffers_entities_glowing", "gbuffers_entities"), Map.entry("gbuffers_lightning", "gbuffers_entities"),
            Map.entry("gbuffers_particles", "gbuffers_textured_lit"), Map.entry("gbuffers_particles_translucent", "gbuffers_particles"),
            Map.entry("gbuffers_armor_glint", "gbuffers_textured"), Map.entry("gbuffers_spidereyes", "gbuffers_textured"),
            Map.entry("gbuffers_hand", "gbuffers_textured_lit"), Map.entry("gbuffers_hand_water", "gbuffers_hand"),
            Map.entry("gbuffers_weather", "gbuffers_textured_lit"), Map.entry("gbuffers_water", "gbuffers_terrain"),
            Map.entry("shadow_solid", "shadow"), Map.entry("shadow_cutout", "shadow"), Map.entry("shadow_water", "shadow"),
            Map.entry("shadow_entities", "shadow"), Map.entry("shadow_block", "shadow"));

    /**
     * @param stages     preprocessed sources
     * @param targets    the color buffers its outputs go to
     * @param constants  the constants of its fragment or compute stage
     * @param replaced   the name of the program in the pack, which differs from the requested one after a fallback
     */
    public record Program(String replaced, Map<GlslTransformer.Stage, Preprocessor.Result> stages, int[] targets, Map<String, String> constants) {}

    /** What the pack does in one dimension. */
    public final class Dimension {
        private final String folder;
        private final Map<String, Program> programs = new HashMap<>();
        private final Map<String, List<String>> passes = new HashMap<>();
        public final Settings settings = new Settings();

        private Dimension(String folder) {
            this.folder = folder;
            List<String> names = new ArrayList<>();
            for (String path : files.paths()) {
                if (!path.startsWith(folder + "/") || path.indexOf('/', folder.length() + 1) >= 0) continue;
                String file = path.substring(folder.length() + 1);
                int dot = file.lastIndexOf('.');
                if (dot < 0 || !EXTENSIONS.containsValue(file.substring(dot))) continue;
                String name = file.substring(0, dot);
                if (isProgram(name) && !names.contains(name)) names.add(name);
            }
            // Later stages win when two programs disagree about a constant.
            names.sort(java.util.Comparator.comparingInt(ShaderPack::order).thenComparing(n -> n));
            Map<String, Program> loaded = new java.util.concurrent.ConcurrentHashMap<>();
            names.parallelStream().forEach(name -> {
                if (!isEnabled(name)) return;
                Program program = load(name);
                if (program != null) loaded.put(name, program);
            });
            for (String name : names) {
                Program program = loaded.get(name);
                if (program == null) continue;
                programs.put(name, program);
                settings.add(program.constants);
                if (!name.startsWith("shadow")) for (int target : program.targets) settings.use(target);
            }
        }

        private boolean isEnabled(String name) {
            String local = folder.isEmpty() ? name : folder.substring(1) + "/" + name;
            String condition = properties.get("program." + local + ".enabled", properties.get("program." + name + ".enabled"));
            return condition == null || Preprocessor.condition(condition, conditionValues());
        }

        private Program load(String name) {
            Map<GlslTransformer.Stage, Preprocessor.Result> stages = new EnumMap<>(GlslTransformer.Stage.class);
            EXTENSIONS.forEach((stage, extension) -> {
                String path = folder + "/" + name + extension;
                if (!files.exists(path)) return;
                Map<String, String> defines = new HashMap<>(macros);
                stages.put(stage, Preprocessor.glsl(options.apply(include(path, 0, new LinkedHashSet<>())), defines));
            });
            GlslTransformer.Stage last = stages.containsKey(GlslTransformer.Stage.FRAGMENT) ? GlslTransformer.Stage.FRAGMENT : GlslTransformer.Stage.COMPUTE;
            if (!stages.containsKey(last)) return null;
            String text = stages.get(last).text();
            Map<String, String> constants = new HashMap<>();
            stages.values().forEach(stage -> constants.putAll(Settings.constants(stage.text())));
            return new Program(name, stages, targets(name, text), constants);
        }

        /** The program of this name, or null. Does not look for a replacement. */
        public Program exact(String name) {
            return programs.get(name);
        }

        /** All programs that the pack has for this dimension. */
        public java.util.Collection<Program> all() {
            return programs.values();
        }

        /** The program for a kind of geometry, following the format's rules for missing ones. Null if there is none at all. */
        public Program geometry(String name) {
            for (String n = name; n != null; n = FALLBACKS.get(n)) {
                Program program = programs.get(n);
                if (program != null && program.stages.containsKey(GlslTransformer.Stage.VERTEX)) return program;
            }
            return null;
        }

        /** The passes of a kind such as "composite" in the order in which they run. */
        public List<String> passes(String kind) {
            return passes.computeIfAbsent(kind, this::findPasses);
        }

        private List<String> findPasses(String kind) {
            List<String> result = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                String name = kind + (i == 0 ? "" : i);
                if (programs.containsKey(name)) result.add(name);
                for (char c = 'a'; c <= 'z'; c++) if (programs.containsKey(name + "_" + c)) result.add(name + "_" + c);
            }
            return result;
        }
    }

    private static int[] targets(String name, String text) {
        int[] result = name.startsWith("shadow") ? new int[] {0, 1} : new int[] {0};
        Matcher m = DRAW_BUFFERS.matcher(text);
        while (m.find()) {
            String list = m.group(2).replace(" ", "");
            if (m.group(1).equals("DRAWBUFFERS")) result = list.replace(",", "").chars().map(c -> c - '0').toArray();
            else result = Arrays.stream(list.split(",")).filter(s -> !s.isEmpty()).mapToInt(Integer::parseInt).toArray();
        }
        return Arrays.stream(result).filter(t -> t >= 0 && t < Settings.BUFFERS).toArray();
    }

    private static boolean isProgram(String name) {
        return name.matches("(shadow|shadow_\\w+|gbuffers_\\w+|final|(setup|begin|shadowcomp|prepare|deferred|composite)\\d*(_[a-z])?|final_[a-z])");
    }

    private static int order(String name) {
        String[] kinds = {"setup", "begin", "shadow", "shadowcomp", "prepare", "gbuffers", "deferred", "composite", "final"};
        int best = 0;
        for (int i = 0; i < kinds.length; i++) if (name.startsWith(kinds[i])) best = i;
        return best;
    }

    public final String name;
    public final PackFiles files;
    public final PackOptions options;
    private final Map<String, String> baseMacros;
    private Map<String, String> macros;
    private PackProperties properties;
    private final Map<String, String> dimensionFolders = new LinkedHashMap<>();
    private final Map<String, Dimension> dimensions = new HashMap<>();
    private final Map<String, Map<String, String>> languages = new HashMap<>();

    /** @param macros what the game defines, such as MC_VERSION */
    public ShaderPack(String name, PackFiles files, Map<String, String> macros, Map<String, String> changedOptions) throws IOException {
        this.name = name;
        this.files = files;
        this.baseMacros = Map.copyOf(macros);
        this.options = PackOptions.scan(files);
        changedOptions.forEach(options::set);
        reload();
    }

    /** Applies changed options. */
    public void reload() {
        dimensions.clear();
        macros = baseMacros;
        Map<String, String> defines = new HashMap<>(baseMacros);
        defines.putAll(options.defines());
        properties = PackProperties.parse(files.text("/shaders.properties"), defines);
        dimensionFolders.clear();
        PackProperties custom = PackProperties.parse(files.text("/dimension.properties"), defines);
        custom.below("dimension.").forEach((folder, ids) -> {
            for (String id : ids.split("\\s+")) dimensionFolders.put(id.indexOf(':') < 0 && !id.equals("*") ? "minecraft:" + id : id, "/" + folder);
        });
        if (dimensionFolders.isEmpty()) {
            Map.of("minecraft:overworld", "/world0", "minecraft:the_nether", "/world-1", "minecraft:the_end", "/world1").forEach((id, folder) -> {
                for (String path : files.paths()) if (path.startsWith(folder + "/")) dimensionFolders.put(id, folder);
            });
        }
    }

    private Map<String, String> conditionValues() {
        Map<String, String> result = new HashMap<>(baseMacros);
        for (PackOptions.Option option : options.all().values()) {
            String value = options.value(option.name());
            result.put(option.name(), option.isSwitch() ? value.equals("true") ? "1" : "0" : value);
        }
        return result;
    }

    public PackProperties properties() {
        return properties;
    }

    /** @param id for example "minecraft:the_nether" */
    public synchronized Dimension dimension(String id) {
        String folder = dimensionFolders.getOrDefault(id, dimensionFolders.getOrDefault("*", ""));
        return dimensions.computeIfAbsent(folder, Dimension::new);
    }

    private String include(String path, int depth, Set<String> open) {
        String source = files.text(path);
        if (source == null) throw new ShaderPackException("The pack has no file " + path);
        if (!source.contains("#include") && !source.contains("# include")) return source;
        open.add(path);
        StringBuilder result = new StringBuilder(source.length() * 2);
        for (String line : source.split("\n", -1)) {
            Matcher m = line.indexOf('#') < 0 ? null : INCLUDE.matcher(line);
            if (m == null || !m.matches()) {
                result.append(line).append('\n');
                continue;
            }
            String target = resolve(path, m.group(1));
            // Files without a guard around them may include each other in branches that are never active.
            if (files.exists(target) && depth < MAX_INCLUDE_DEPTH && !open.contains(target)) result.append(include(target, depth + 1, open)).append('\n');
            else if (!files.exists(target)) LOGGER.warn("Shader pack {}: {} includes missing file {}", name, path, target);
        }
        open.remove(path);
        return result.toString();
    }

    private static String resolve(String from, String to) {
        String full = to.startsWith("/") ? to : from.substring(0, from.lastIndexOf('/') + 1) + to;
        List<String> parts = new ArrayList<>();
        for (String part : full.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
            } else {
                parts.add(part);
            }
        }
        return "/" + String.join("/", parts);
    }

    /**
     * Reads block.properties, item.properties or entity.properties: a number for each list of names.
     *
     * @param kind "block", "item" or "entity"
     */
    public Map<Integer, List<String>> ids(String kind) {
        Map<String, String> defines = new HashMap<>(baseMacros);
        defines.putAll(options.defines());
        Map<Integer, List<String>> result = new TreeMap<>();
        PackProperties.parse(files.text("/" + kind + ".properties"), defines).below(kind + ".").forEach((id, names) -> {
            if (id.matches("-?\\d+")) result.computeIfAbsent(Integer.parseInt(id), i -> new ArrayList<>()).addAll(List.of(names.split("\\s+")));
        });
        return result;
    }

    /** A translated text such as "option.SHADOWS", or null. */
    public String translate(String language, String key) {
        for (String code : new String[] {language, "en_us"}) {
            String value = languages.computeIfAbsent(code, this::language).get(key);
            if (value != null) return value;
        }
        return null;
    }

    private Map<String, String> language(String code) {
        String text = null;
        for (String path : files.paths()) if (path.equalsIgnoreCase("/lang/" + code + ".lang")) text = files.text(path);
        Map<String, String> result = new HashMap<>();
        if (text == null) return result;
        for (String line : text.split("\n")) {
            int at = line.indexOf('=');
            if (at > 0 && !line.startsWith("#")) result.put(line.substring(0, at).strip(), line.substring(at + 1).strip());
        }
        return result;
    }

    /** The names of the pack's presets in order. */
    public List<String> profiles() {
        return List.copyOf(properties.below("profile.").keySet());
    }

    /** Sets all options that a preset mentions. */
    public void applyProfile(String profile) {
        applyProfile(profile, 0);
    }

    private void applyProfile(String profile, int depth) {
        String text = properties.get("profile." + profile);
        if (text == null || depth > 8) return;
        for (String entry : text.split("\\s+")) {
            if (entry.isEmpty() || entry.startsWith("!program.") || entry.startsWith("program.")) continue;
            if (entry.startsWith("profile.")) {
                applyProfile(entry.substring(8), depth + 1);
                continue;
            }
            int at = Math.max(entry.indexOf('='), entry.indexOf(':'));
            if (at > 0) options.set(entry.substring(0, at), entry.substring(at + 1));
            else if (entry.startsWith("!")) options.set(entry.substring(1), "false");
            else options.set(entry, "true");
        }
    }

    /** The preset whose options are all set right now, or null. */
    public String activeProfile() {
        for (String profile : profiles()) {
            Map<String, String> before = options.changes();
            applyProfile(profile);
            boolean same = options.changes().equals(before);
            options.reset();
            before.forEach(options::set);
            if (same) return profile;
        }
        return null;
    }
}
