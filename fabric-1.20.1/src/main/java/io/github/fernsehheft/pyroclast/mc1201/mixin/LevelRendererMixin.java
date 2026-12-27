package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.core.gl.GlPackSession;
import io.github.fernsehheft.pyroclast.core.shaderpack.Horizon;
import io.github.fernsehheft.pyroclast.core.shaderpack.ShadowReach;
import io.github.fernsehheft.pyroclast.core.shaderpack.UniformValues;
import io.github.fernsehheft.pyroclast.mc1201.SectionSet;
import io.github.fernsehheft.pyroclast.mc1201.TerrainRenderer;
import io.github.fernsehheft.pyroclast.mc1201.entity.GroupingSource;
import io.github.fernsehheft.pyroclast.mc1201.shaders.HandRenderer;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import it.unimi.dsi.fastutil.objects.ObjectLists;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow
	@Final
	private ObjectArrayList<LevelRenderer.RenderChunkInfo> renderChunksInFrustum;
	@Shadow
	private ViewArea viewArea;
	@Shadow
	private ClientLevel level;
	@Shadow
	@Final
	private RenderBuffers renderBuffers;
	@Shadow
	@Final
	private BlockEntityRenderDispatcher blockEntityRenderDispatcher;

	@Unique
	private final ShadowReach pyroclast$shadowReach = new ShadowReach();
	/** What throws shadows with a shader pack, visible or not. */
	@Unique
	private final List<ChunkRenderDispatcher.RenderChunk> pyroclast$shadowSections = new ArrayList<>();
	@Unique
	private final List<BlockEntity> pyroclast$shadowBlockEntities = new ArrayList<>();

	@Shadow
	public abstract void graphicsChanged();

	@Shadow
	private void renderChunkLayer(RenderType type, PoseStack pose, double x, double y, double z, Matrix4f projection) {
		throw new AssertionError();
	}

	@Shadow
	private void renderEntity(Entity entity, double x, double y, double z, float partialTick, PoseStack pose, MultiBufferSource buffers) {
		throw new AssertionError();
	}

	/** Leaves the game's own loop, which draws one section at a time, with nothing to do. */
	@WrapOperation(method = "renderChunkLayer", at = @At(value = "INVOKE",
		target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;listIterator(I)Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
	private ObjectListIterator<LevelRenderer.RenderChunkInfo> pyroclast$skipLoop(ObjectArrayList<LevelRenderer.RenderChunkInfo> list, int start,
			Operation<ObjectListIterator<LevelRenderer.RenderChunkInfo>> original) {
		return ObjectLists.<LevelRenderer.RenderChunkInfo>emptyList().listIterator();
	}

	@Inject(method = "renderChunkLayer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/ShaderInstance;apply()V", shift = At.Shift.AFTER))
	private void pyroclast$drawLayer(RenderType type, PoseStack pose, double x, double y, double z, Matrix4f projection, CallbackInfo ci) {
		TerrainRenderer.drawLayer(renderChunksInFrustum, type, x, y, z);
	}

	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;clear(IZ)V", shift = At.Shift.AFTER, remap = false))
	private void pyroclast$beginPack(PoseStack pose, float partialTick, long limit, boolean outline, Camera camera, GameRenderer renderer, LightTexture light,
			Matrix4f projection, CallbackInfo ci) {
		if (!Shaders.isActive()) return;
		float[] fog = {FogRenderer.fogRed, FogRenderer.fogGreen, FogRenderer.fogBlue};
		Shaders.begin(camera, partialTick, pose.last().pose(), projection, fog, session -> pyroclast$drawShadow(session, camera.getPosition(), partialTick));
	}

	@Unique
	private void pyroclast$drawShadow(GlPackSession session, Vec3 eye, float partialTick) {
		UniformValues values = session.values;
		Matrix4f projection = RenderSystem.getProjectionMatrix();
		VertexSorting sorting = RenderSystem.getVertexSorting();
		Matrix4f shadowProjection = new Matrix4f(values.shadowProjection);
		PoseStack pose = new PoseStack();
		pose.last().pose().set(values.shadowModelView);
		pose.last().normal().set(values.shadowModelView);
		boolean changed = pyroclast$findShadowSections(values, session.step().shadowDistance(), eye);
		RenderSystem.setProjectionMatrix(shadowProjection, VertexSorting.ORTHOGRAPHIC_Z);
		TerrainRenderer.drawInstead(pyroclast$shadowSections, changed);
		try {
			renderChunkLayer(RenderType.solid(), pose, eye.x, eye.y, eye.z, shadowProjection);
			renderChunkLayer(RenderType.cutoutMipped(), pose, eye.x, eye.y, eye.z, shadowProjection);
			renderChunkLayer(RenderType.cutout(), pose, eye.x, eye.y, eye.z, shadowProjection);
			if (session.pack.properties().flag("shadowEntities", true)) pyroclast$drawEntities(pose, eye, partialTick, session.step().shadowDistance());
			session.step().splitShadow();
			renderChunkLayer(RenderType.translucent(), pose, eye.x, eye.y, eye.z, shadowProjection);
		} finally {
			TerrainRenderer.drawInstead(null, false);
			RenderSystem.setProjectionMatrix(projection, sorting);
		}
	}

	/** Chooses the sections that throw shadows. Returns false if they are still the same, and so are their meshes. */
	@Unique
	private boolean pyroclast$findShadowSections(UniformValues values, float distance, Vec3 eye) {
		// Read before the sections, so that a change in the meantime is noticed in the next frame.
		int version = TerrainRenderer.meshVersion();
		if (!pyroclast$shadowReach.update(viewArea.chunks, version, values.shadowProjection, values.shadowModelView, distance, eye.x, eye.y, eye.z)) return false;
		pyroclast$shadowSections.clear();
		pyroclast$shadowBlockEntities.clear();
		for (ChunkRenderDispatcher.RenderChunk section : viewArea.chunks) {
			ChunkRenderDispatcher.CompiledChunk compiled = section.getCompiledChunk();
			boolean empty = compiled.hasNoRenderableLayers();
			if (empty && compiled.getRenderableBlockEntities().isEmpty()) continue;
			BlockPos origin = section.getOrigin();
			if (!pyroclast$shadowReach.contains(origin.getX(), origin.getY(), origin.getZ())) continue;
			if (!empty) pyroclast$shadowSections.add(section);
			pyroclast$shadowBlockEntities.addAll(compiled.getRenderableBlockEntities());
		}
		return true;
	}

	@Unique
	private void pyroclast$drawEntities(PoseStack pose, Vec3 eye, float partialTick, float distance) {
		MultiBufferSource.BufferSource buffers = renderBuffers.bufferSource();
		for (Entity entity : level.entitiesForRendering()) {
			if (entity.isSpectator() || entity.position().distanceToSqr(eye) > distance * distance) continue;
			renderEntity(entity, eye.x, eye.y, eye.z, partialTick, pose, buffers);
		}
		for (BlockEntity entity : pyroclast$shadowBlockEntities) {
			BlockPos pos = entity.getBlockPos();
			pose.pushPose();
			pose.translate(pos.getX() - eye.x, pos.getY() - eye.y, pos.getZ() - eye.z);
			blockEntityRenderDispatcher.render(entity, partialTick, pose, buffers);
			pose.popPose();
		}
		buffers.endBatch();
	}

	/** Everything opaque is drawn when the game comes to the translucent blocks. */
	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/RenderType;translucent()Lnet/minecraft/client/renderer/RenderType;"))
	private void pyroclast$beforeTranslucent(PoseStack pose, float partialTick, long limit, boolean outline, Camera camera, GameRenderer renderer, LightTexture light,
			Matrix4f projection, CallbackInfo ci) {
		if (Shaders.isDrawing()) Shaders.beforeTranslucent(() -> ((HandRenderer) renderer).pyroclast$drawHand(camera, partialTick));
	}

	@Inject(method = "renderLevel", at = @At("TAIL"))
	private void pyroclast$finishPack(CallbackInfo ci) {
		Shaders.finish();
	}

	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void pyroclast$beginGroups(CallbackInfo ci) {
		((GroupingSource) renderBuffers.bufferSource()).pyroclast$groups().beginLevel();
	}

	@Inject(method = "renderLevel", at = @At("RETURN"))
	private void pyroclast$endGroups(CallbackInfo ci) {
		((GroupingSource) renderBuffers.bufferSource()).pyroclast$groups().endLevel();
	}

	@Inject(method = "renderSky", at = @At("HEAD"))
	private void pyroclast$sky(CallbackInfo ci) {
		Shaders.stage = Shaders.Stage.SKY;
	}

	@Inject(method = "renderSky", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShaderColor(FFFF)V", ordinal = 0, remap = false))
	private void pyroclast$fillHorizon(PoseStack pose, Matrix4f projection, float partialTick, Camera camera, boolean foggy, Runnable fog, CallbackInfo ci) {
		if (!Shaders.isDrawing()) return;
		RenderSystem.setShaderColor(FogRenderer.fogRed, FogRenderer.fogGreen, FogRenderer.fogBlue, 1);
		BufferBuilder builder = Tesselator.getInstance().getBuilder();
		for (int i = 0; i < 2; i++) {
			builder.begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION);
			Horizon.build(i == 0, (x, y, z) -> builder.vertex(pose.last().pose(), x, y, z).endVertex());
			BufferUploader.drawWithShader(builder.end());
		}
	}

	@Inject(method = "renderClouds", at = @At("HEAD"))
	private void pyroclast$clouds(CallbackInfo ci) {
		Shaders.stage = Shaders.Stage.CLOUDS;
	}

	@Inject(method = "renderSnowAndRain", at = @At("HEAD"))
	private void pyroclast$weather(CallbackInfo ci) {
		Shaders.stage = Shaders.Stage.WEATHER;
	}

	@Inject(method = "renderWorldBorder", at = @At("HEAD"))
	private void pyroclast$border(CallbackInfo ci) {
		Shaders.stage = Shaders.Stage.BORDER;
	}

	@Inject(method = {"renderSky", "renderClouds", "renderSnowAndRain", "renderWorldBorder"}, at = @At("RETURN"))
	private void pyroclast$world(CallbackInfo ci) {
		Shaders.stage = Shaders.Stage.WORLD;
	}

	/** Packs draw to one target, not to those of the best graphics mode. */
	@Inject(method = "allChanged", at = @At("HEAD"))
	private void pyroclast$updateTargets(CallbackInfo ci) {
		if (level != null) graphicsChanged();
		pyroclast$shadowReach.reset();
		pyroclast$shadowSections.clear();
		pyroclast$shadowBlockEntities.clear();
	}

	/** Most sections have no block entities, and visiting them all takes longer than drawing the terrain. */
	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
		target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
	private ObjectListIterator<LevelRenderer.RenderChunkInfo> pyroclast$onlyBlockEntities(ObjectArrayList<LevelRenderer.RenderChunkInfo> list,
			Operation<ObjectListIterator<LevelRenderer.RenderChunkInfo>> original) {
		return original.call(list == renderChunksInFrustum ? TerrainRenderer.withBlockEntities(list) : list);
	}

	@WrapOperation(method = "compileChunks", at = @At(value = "INVOKE",
		target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
	private ObjectListIterator<LevelRenderer.RenderChunkInfo> pyroclast$onlyDirty(ObjectArrayList<LevelRenderer.RenderChunkInfo> list,
			Operation<ObjectListIterator<LevelRenderer.RenderChunkInfo>> original) {
		return original.call(list == renderChunksInFrustum ? TerrainRenderer.dirty(list) : list);
	}

	/** Fills the list of visible sections itself and leaves the game's own loop with nothing to do. */
	@WrapOperation(method = "applyFrustum", at = @At(value = "INVOKE", target = "Ljava/util/LinkedHashSet;iterator()Ljava/util/Iterator;"))
	private Iterator<LevelRenderer.RenderChunkInfo> pyroclast$cull(LinkedHashSet<LevelRenderer.RenderChunkInfo> all,
			Operation<Iterator<LevelRenderer.RenderChunkInfo>> original, Frustum frustum) {
		if (!(all instanceof SectionSet sections)) return original.call(all);
		sections.collect(frustum, renderChunksInFrustum);
		return Collections.emptyIterator();
	}

	@Inject(method = {"applyFrustum", "allChanged", "setLevel"}, at = @At("TAIL"))
	private void pyroclast$viewChanged(CallbackInfo ci) {
		TerrainRenderer.invalidate();
	}
}
