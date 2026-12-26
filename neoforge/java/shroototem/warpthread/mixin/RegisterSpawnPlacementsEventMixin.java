package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacementType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RegisterSpawnPlacementsEvent.class)
public abstract class RegisterSpawnPlacementsEventMixin {
	@WrapMethod(method = "register(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/entity/SpawnPlacementType;Lnet/minecraft/world/level/levelgen/Heightmap$Types;Lnet/minecraft/world/entity/SpawnPlacements$SpawnPredicate;Lnet/neoforged/neoforge/event/entity/RegisterSpawnPlacementsEvent$Operation;)V")
	private <T extends Entity> void warpthread$syncRegisterFull(
		EntityType<T> entityType,
		SpawnPlacementType placementType,
		Heightmap.Types heightmap,
		SpawnPlacements.SpawnPredicate<T> predicate,
		RegisterSpawnPlacementsEvent.Operation operation,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(entityType, placementType, heightmap, predicate, operation);
		}
	}

	@WrapMethod(method = "register(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/entity/SpawnPlacements$SpawnPredicate;Lnet/neoforged/neoforge/event/entity/RegisterSpawnPlacementsEvent$Operation;)V")
	private <T extends Entity> void warpthread$syncRegisterPredOp(
		EntityType<T> entityType,
		SpawnPlacements.SpawnPredicate<T> predicate,
		RegisterSpawnPlacementsEvent.Operation operation,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(entityType, predicate, operation);
		}
	}
}
