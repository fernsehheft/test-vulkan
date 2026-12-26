package io.github.fernsehheft.pyroclast.shaders;

import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPack;
import io.github.fernsehheft.pyroclast.core.shaderpack.UniformValues;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4f;

/** Fills in what programs can know about the game. */
final class GameValues {
    private static final List<String> CATEGORIES = List.of("NONE", "TAIGA", "EXTREME_HILLS", "JUNGLE", "MESA", "PLAINS", "SAVANNA", "ICY", "THE_END",
            "BEACH", "FOREST", "OCEAN", "DESERT", "RIVER", "SWAMP", "MUSHROOM", "NETHER", "UNDERGROUND", "MOUNTAIN");

    private static final Map<Item, Integer> items = new HashMap<>();

    private GameValues() {}

    /** Names for the expressions of a pack. */
    static void constants(UniformValues values) {
        var biomes = Minecraft.getInstance().level.registryAccess().lookupOrThrow(Registries.BIOME);
        biomes.keySet().forEach(key -> values.constant("BIOME_" + key.getPath().toUpperCase(Locale.ROOT), biomes.getId(biomes.getValue(key))));
        for (int i = 0; i < CATEGORIES.size(); i++) values.constant("CAT_" + CATEGORIES.get(i), i);
        values.constant("PPT_NONE", 0);
        values.constant("PPT_RAIN", 1);
        values.constant("PPT_SNOW", 2);
    }

    static void load(ShaderPack pack) {
        items.clear();
        pack.ids("item").forEach((id, names) -> {
            for (String name : names) {
                Identifier key = Identifier.tryParse(name);
                if (key != null) BuiltInRegistries.ITEM.getOptional(key).ifPresent(item -> items.putIfAbsent(item, id));
            }
        });
    }

    static void update(UniformValues v, Camera camera, float partialTick, Vector4f fogColor) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        Vec3 position = camera.position();
        Entity entity = camera.entity();
        v.camera(position.x, position.y, position.z);

        v.set("worldTime", Math.floorMod(level.getDayTime(), 24000L));
        v.set("worldDay", level.getDayTime() / 24000L);
        v.set("moonPhase", camera.attributeProbe().getValue(EnvironmentAttributes.MOON_PHASE, partialTick).index());
        v.set("near", 0.05);
        v.set("far", mc.options.getEffectiveRenderDistance() * 16);
        v.set("rainStrength", level.getRainLevel(partialTick));
        v.set("thunderStrength", level.getThunderLevel(partialTick));
        v.set("screenBrightness", mc.options.gamma().get());
        v.set("hideGUI", mc.options.hideGui);
        v.set("firstPersonCamera", mc.options.getCameraType().isFirstPerson());
        v.set("isSpectator", player.isSpectator());
        v.set("isRightHanded", player.getMainArm() == net.minecraft.world.entity.HumanoidArm.RIGHT);
        v.set("isEyeInWater", switch (camera.getFluidInCamera()) {
            case WATER -> 1;
            case LAVA -> 2;
            case POWDER_SNOW -> 3;
            default -> 0;
        });
        LivingEntity living = entity instanceof LivingEntity l ? l : player;
        v.set("nightVision", living.hasEffect(MobEffects.NIGHT_VISION) ? GameRenderer.getNightVisionScale(living, partialTick) : 0);
        v.set("blindness", living.getEffectBlendFactor(MobEffects.BLINDNESS, partialTick));
        v.set("darknessFactor", living.getEffectBlendFactor(MobEffects.DARKNESS, partialTick));
        BlockPos eye = BlockPos.containing(entity.getEyePosition(partialTick));
        v.set("eyeBrightness", level.getBrightness(LightLayer.BLOCK, eye) * 16, level.getBrightness(LightLayer.SKY, eye) * 16);
        v.set("eyeAltitude", position.y);
        Vec3 eyes = entity.getEyePosition(partialTick);
        v.set("eyePosition", eyes.x, eyes.y, eyes.z);
        v.set("relativeEyePosition", position.x - eyes.x, position.y - eyes.y, position.z - eyes.z);
        Vec3 look = entity.getViewVector(partialTick);
        v.set("playerLookVector", look.x, look.y, look.z);
        v.set("playerBodyVector", look.x, look.y, look.z);

        int sky = camera.attributeProbe().getValue(EnvironmentAttributes.SKY_COLOR, partialTick);
        v.set("skyColor", ARGB.redFloat(sky), ARGB.greenFloat(sky), ARGB.blueFloat(sky));
        v.set("fogColor", fogColor.x, fogColor.y, fogColor.z);
        double far = v.number("far");
        double water = camera.getFluidInCamera() == net.minecraft.world.level.material.FogType.WATER ? 96 : far;
        v.set("fogStart", water == far ? far - Mth.clamp(far / 10, 4, 64) : -8);
        v.set("fogEnd", water);
        v.set("fogMode", 9729);
        v.set("fogShape", 1);
        v.set("fogDensity", 0);

        held(v, player.getMainHandItem(), "");
        held(v, player.getOffhandItem(), "2");
        v.set("playerMood", player.getCurrentMood());
        v.set("is_sneaking", player.isCrouching());
        v.set("is_sprinting", player.isSprinting());
        v.set("is_hurt", player.hurtTime > 0);
        v.set("is_invisible", player.isInvisible());
        v.set("is_burning", player.isOnFire());
        v.set("is_on_ground", player.onGround());
        v.set("currentPlayerHealth", player.getHealth() / player.getMaxHealth());
        v.set("maxPlayerHealth", player.getMaxHealth());
        v.set("currentPlayerHunger", player.getFoodData().getFoodLevel() / 20.0);
        v.set("maxPlayerHunger", 20);
        v.set("currentPlayerAir", player.getAirSupply() / (double) player.getMaxAirSupply());
        v.set("maxPlayerAir", player.getMaxAirSupply());

        v.set("bedrockLevel", level.getMinY());
        v.set("heightLimit", level.getHeight());
        v.set("logicalHeightLimit", level.dimensionType().logicalHeight());
        v.set("hasCeiling", level.dimensionType().hasCeiling());
        v.set("hasSkylight", level.dimensionType().hasSkyLight());
        v.set("ambientLight", level.dimensionType().ambientLight());
        v.set("cloudHeight", camera.attributeProbe().getValue(EnvironmentAttributes.CLOUD_HEIGHT, partialTick));
        v.set("cloudTime", (level.getGameTime() + partialTick) * 0.03);
        var atlas = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        v.set("atlasSize", atlas.getWidth(0), atlas.getHeight(0));

        BlockPos block = camera.blockPosition();
        Holder<Biome> biome = level.getBiome(block);
        v.set("biome", level.registryAccess().lookupOrThrow(Registries.BIOME).getId(biome.value()));
        v.set("biome_category", CATEGORIES.indexOf(category(biome)));
        v.set("biome_precipitation", switch (biome.value().getPrecipitationAt(block, level.getSeaLevel())) {
            case NONE -> 0;
            case RAIN -> 1;
            case SNOW -> 2;
        });
        v.set("temperature", biome.value().getBaseTemperature());
        v.set("rainfall", biome.value().hasPrecipitation() ? 0.5 : 0);
    }

    private static void held(UniformValues v, ItemStack stack, String suffix) {
        v.set("heldItemId" + suffix, items.getOrDefault(stack.getItem(), -1));
        v.set("heldBlockLightValue" + suffix, stack.getItem() instanceof BlockItem item ? item.getBlock().defaultBlockState().getLightEmission() : 0);
    }

    private static String category(Holder<Biome> biome) {
        if (biome.is(BiomeTags.IS_NETHER)) return "NETHER";
        if (biome.is(BiomeTags.IS_END)) return "THE_END";
        if (biome.is(BiomeTags.IS_OCEAN)) return "OCEAN";
        if (biome.is(BiomeTags.IS_RIVER)) return "RIVER";
        if (biome.is(BiomeTags.IS_BEACH)) return "BEACH";
        if (biome.is(BiomeTags.IS_BADLANDS)) return "MESA";
        if (biome.is(BiomeTags.IS_JUNGLE)) return "JUNGLE";
        if (biome.is(BiomeTags.IS_SAVANNA)) return "SAVANNA";
        if (biome.is(BiomeTags.IS_TAIGA)) return "TAIGA";
        if (biome.is(BiomeTags.IS_FOREST)) return "FOREST";
        String name = biome.unwrapKey().map(key -> key.identifier().getPath()).orElse("");
        if (name.contains("desert")) return "DESERT";
        if (name.contains("swamp")) return "SWAMP";
        if (name.contains("mushroom")) return "MUSHROOM";
        if (name.contains("cave") || name.equals("deep_dark")) return "UNDERGROUND";
        if (name.contains("snowy") || name.contains("ice") || name.contains("frozen")) return "ICY";
        if (biome.is(BiomeTags.IS_MOUNTAIN)) return "MOUNTAIN";
        if (name.contains("windswept")) return "EXTREME_HILLS";
        return name.contains("plains") || name.contains("meadow") ? "PLAINS" : "NONE";
    }
}
