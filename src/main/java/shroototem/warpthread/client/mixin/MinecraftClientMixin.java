package shroototem.warpthread.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
//? if neoforge
//import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.StartupPhase;

@Mixin(Minecraft.class)
public abstract class MinecraftClientMixin {
	@Inject(method = "<init>", at = @At("HEAD"))
	private static void warpthread$onMinecraftInitStart(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.POST_BOOTSTRAP_MAIN);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.MOD_INIT);
	}

	@Inject(
		method = "<init>",
		at = @At(
			value = "INVOKE",
			//? if >=26.2 {
			target = "Lcom/mojang/blaze3d/systems/RenderSystem;initBackendSystem()Lnet/minecraft/util/TimeSource$NanoTimeSource;"
			//?} else {
			/*target = "Lcom/mojang/blaze3d/systems/RenderSystem;initBackendSystem(Lcom/mojang/blaze3d/platform/BackendOptions;)Lnet/minecraft/util/TimeSource$NanoTimeSource;"
			*///?}
		)
	)
	private void warpthread$onWindowGpuInitStart(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.MOD_INIT);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.WINDOW_GPU_INIT);
	}

	@Inject(
		method = "<init>",
		at = @At(
			value = "INVOKE",
			target = "Lcom/mojang/blaze3d/systems/RenderSystem;initRenderer(Lcom/mojang/blaze3d/systems/GpuDevice;)V",
			shift = At.Shift.AFTER
		)
	)
	private void warpthread$onWindowGpuInitEnd(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.WINDOW_GPU_INIT);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.CLIENT_SETUP);
	}

	@Inject(method = "onGameLoadFinished", at = @At("RETURN"), require = 0)
	private void warpthread$onGameLoaded(CallbackInfo ci) {
		//? if >=26.2 {
		Object screen = ((Minecraft) (Object) this).gui.screen();
		//?} else {
		/*Object screen = ((Minecraft) (Object) this).screen;
		*///?}
		WarpThreadRuntime.onGameLoaded(screen instanceof TitleScreen);
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void warpthread$onClientClose(CallbackInfo ci) {
		WarpThreadRuntime.shutdown();
	}

	//? if neoforge {
	/*@Unique
	private static final String TARGET_SETUP_PACKS =
		"Lnet/neoforged/neoforge/client/loading/ClientModLoader;setupModResourcePacks(Lnet/minecraft/server/packs/repository/PackRepository;)V";
	@Unique
	private static final String TARGET_REPO_RELOAD =
		"Lnet/minecraft/server/packs/repository/PackRepository;reload()V";
	@Unique
	private static final String TARGET_RENDER_BUFFERS =
		"Lnet/minecraft/client/renderer/RenderBuffers;<init>(I)V";
	@Unique
	private static final String TARGET_GAME_RENDERER =
		"Lnet/minecraft/client/renderer/GameRenderer;<init>(Lnet/minecraft/client/Minecraft;Lnet/minecraft/client/renderer/ItemInHandRenderer;Lnet/minecraft/client/renderer/RenderBuffers;Lnet/minecraft/client/resources/model/ModelManager;)V";
	@Unique
	private static final String TARGET_LEVEL_RENDERER =
		"Lnet/minecraft/client/renderer/LevelRenderer;<init>(Lnet/minecraft/client/Minecraft;Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderDispatcher;Lnet/minecraft/client/renderer/RenderBuffers;Lnet/minecraft/client/renderer/state/GameRenderState;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;)V";
	@Unique
	private static final String TARGET_CLIENT_MOD_LOADER_FINISH =
		"Lnet/neoforged/neoforge/client/loading/ClientModLoader;finish()V";

	@Unique
	private long warpthread$subPhaseStart;

	@Unique
	private void warpthread$endSubPhase(String name) {
		long start = this.warpthread$subPhaseStart;
		this.warpthread$subPhaseStart = 0L;
		if (start > 0L) {
			double ms = (System.nanoTime() - start) / 1_000_000.0;
			if (ms >= 50.0) {
				WarpThreadRuntime.profiler().recordInitPhase("MC." + name, ms);
			}
		}
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_SETUP_PACKS, shift = At.Shift.BEFORE))
	private void warpthread$beforeSetupPacks(CallbackInfo ci) {
		this.warpthread$subPhaseStart = System.nanoTime();
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_SETUP_PACKS, shift = At.Shift.AFTER))
	private void warpthread$afterSetupPacks(CallbackInfo ci) {
		warpthread$endSubPhase("setupModResourcePacks");
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_REPO_RELOAD, shift = At.Shift.BEFORE))
	private void warpthread$beforeRepoReload(CallbackInfo ci) {
		this.warpthread$subPhaseStart = System.nanoTime();
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_REPO_RELOAD, shift = At.Shift.AFTER))
	private void warpthread$afterRepoReload(CallbackInfo ci) {
		warpthread$endSubPhase("resourcePackRepository.reload");
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_RENDER_BUFFERS, shift = At.Shift.BEFORE))
	private void warpthread$beforeRenderBuffers(CallbackInfo ci) {
		this.warpthread$subPhaseStart = System.nanoTime();
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_RENDER_BUFFERS, shift = At.Shift.AFTER))
	private void warpthread$afterRenderBuffers(CallbackInfo ci) {
		warpthread$endSubPhase("RenderBuffers");
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_GAME_RENDERER, shift = At.Shift.BEFORE))
	private void warpthread$beforeGameRenderer(CallbackInfo ci) {
		this.warpthread$subPhaseStart = System.nanoTime();
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_GAME_RENDERER, shift = At.Shift.AFTER))
	private void warpthread$afterGameRenderer(CallbackInfo ci) {
		warpthread$endSubPhase("GameRenderer");
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_LEVEL_RENDERER, shift = At.Shift.BEFORE))
	private void warpthread$beforeLevelRenderer(CallbackInfo ci) {
		this.warpthread$subPhaseStart = System.nanoTime();
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_LEVEL_RENDERER, shift = At.Shift.AFTER))
	private void warpthread$afterLevelRenderer(CallbackInfo ci) {
		warpthread$endSubPhase("LevelRenderer");
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_CLIENT_MOD_LOADER_FINISH, shift = At.Shift.BEFORE))
	private void warpthread$beforeClientModLoaderFinish(CallbackInfo ci) {
		this.warpthread$subPhaseStart = System.nanoTime();
	}

	@Inject(method = "<init>", at = @At(value = "INVOKE", target = TARGET_CLIENT_MOD_LOADER_FINISH, shift = At.Shift.AFTER))
	private void warpthread$afterClientModLoaderFinish(CallbackInfo ci) {
		warpthread$endSubPhase("ClientModLoader.finish");
	}
	*///?}
}
