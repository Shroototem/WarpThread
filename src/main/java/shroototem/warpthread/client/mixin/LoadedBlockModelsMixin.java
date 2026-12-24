package shroototem.warpthread.client.mixin;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.PlayerSkinRenderCache;
import net.minecraft.client.renderer.block.LoadedBlockModels;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.block.model.BlockStateModelWrapper;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.util.thread.ParallelMapTransform;
import net.minecraft.world.level.block.state.BlockState;
//? if neoforge
//import net.neoforged.neoforge.client.entity.animation.json.AnimationLoader;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer4.MixinNeighbours;

@Mixin(LoadedBlockModels.class)
public abstract class LoadedBlockModelsMixin {
	@Shadow
	@Final
	private static Matrix4fc IDENTITY;

	@Shadow
	@Final
	private Map<BlockState, BlockModel.Unbaked> unbakedModels;

	@Shadow
	@Final
	private EntityModelSet entityModelSet;

	@Shadow
	@Final
	private SpriteGetter sprites;

	@Shadow
	@Final
	private PlayerSkinRenderCache playerSkinRenderCache;

	//? if neoforge {
	/*@Inject(
		method = "bake(Ljava/util/function/Function;Lnet/minecraft/client/renderer/block/dispatch/BlockStateModel;Ljava/util/concurrent/Executor;Lnet/neoforged/neoforge/client/entity/animation/json/AnimationLoader$PendingAnimations;)Ljava/util/concurrent/CompletableFuture;",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	*///?} else {
	@Inject(method = "bake", at = @At("HEAD"), cancellable = true)
	//?}
	private void warpthread$parallelBakeBlockModels(
		Function<BlockState, BlockStateModel> modelGetter,
		BlockStateModel missingModel,
		Executor executor,
		//? if neoforge
		//AnimationLoader.PendingAnimations pendingAnimations,
		CallbackInfoReturnable<CompletableFuture<Map<BlockState, BlockModel>>> cir
	) {
		if (this.unbakedModels.size() < 64
			|| !WarpThreadRuntime.mayBakeModelsOnDemand(ModelBakery.class, ModelManager.class)
			|| !MixinNeighbours.changing(LoadedBlockModels.class).isEmpty()) {
			return;
		}
		BlockStateModelWrapper missingWrapper = new BlockStateModelWrapper(missingModel, List.of(), IDENTITY);
		BlockModel.BakingContext context = new BlockModel.BakingContext(
			this.entityModelSet,
			this.sprites,
			this.playerSkinRenderCache,
			modelGetter,
			missingWrapper
			//? if neoforge
			//, pendingAnimations
		);
		cir.setReturnValue(
			ParallelMapTransform.schedule(
				this.unbakedModels,
				(state, unbaked) -> unbaked.bake(context, IDENTITY),
				executor
			)
		);
	}
}
