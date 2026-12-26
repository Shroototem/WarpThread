package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.EntityCapability;
import net.neoforged.neoforge.capabilities.IBlockCapabilityProvider;
import net.neoforged.neoforge.capabilities.ICapabilityProvider;
import net.neoforged.neoforge.capabilities.ItemCapability;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Synchronizes per-capability provider maps during parallel {@link RegisterCapabilitiesEvent} dispatch.
 * Locking on the capability instance lets independent capabilities (item, fluid, energy, entity) register
 * concurrently without contending on a single global lock.
 */
@Mixin(RegisterCapabilitiesEvent.class)
public abstract class RegisterCapabilitiesEventMixin {
	@WrapMethod(method = "registerBlock")
	private <T, C> void warpthread$syncRegisterBlock(
		BlockCapability<T, C> capability,
		IBlockCapabilityProvider<T, C> provider,
		Block[] blocks,
		Operation<Void> original
	) {
		synchronized (capability) {
			original.call(capability, provider, blocks);
		}
	}

	@WrapMethod(method = "registerBlockEntity")
	private <T, C, BE extends BlockEntity> void warpthread$syncRegisterBlockEntity(
		BlockCapability<T, C> capability,
		BlockEntityType<BE> blockEntityType,
		ICapabilityProvider<? super BE, C, T> provider,
		Operation<Void> original
	) {
		synchronized (capability) {
			original.call(capability, blockEntityType, provider);
		}
	}

	@WrapMethod(method = "isBlockRegistered")
	private boolean warpthread$syncIsBlockRegistered(
		BlockCapability<?, ?> capability,
		Block block,
		Operation<Boolean> original
	) {
		synchronized (capability) {
			return original.call(capability, block);
		}
	}

	@WrapMethod(method = "setProxyable")
	private void warpthread$syncSetProxyable(
		BlockCapability<?, ?> capability,
		Operation<Void> original
	) {
		synchronized (capability) {
			original.call(capability);
		}
	}

	@WrapMethod(method = "setNonProxyable")
	private void warpthread$syncSetNonProxyable(
		BlockCapability<?, ?> capability,
		Operation<Void> original
	) {
		synchronized (capability) {
			original.call(capability);
		}
	}

	@WrapMethod(method = "registerEntity")
	private <T, C, E extends Entity> void warpthread$syncRegisterEntity(
		EntityCapability<T, C> capability,
		EntityType<E> entityType,
		ICapabilityProvider<? super E, C, T> provider,
		Operation<Void> original
	) {
		synchronized (capability) {
			original.call(capability, entityType, provider);
		}
	}

	@WrapMethod(method = "isEntityRegistered")
	private boolean warpthread$syncIsEntityRegistered(
		EntityCapability<?, ?> capability,
		EntityType<?> entityType,
		Operation<Boolean> original
	) {
		synchronized (capability) {
			return original.call(capability, entityType);
		}
	}

	@WrapMethod(method = "registerItem")
	private <T, C> void warpthread$syncRegisterItem(
		ItemCapability<T, C> capability,
		ICapabilityProvider<ItemStack, C, T> provider,
		ItemLike[] items,
		Operation<Void> original
	) {
		synchronized (capability) {
			original.call(capability, provider, items);
		}
	}

	@WrapMethod(method = "isItemRegistered")
	private boolean warpthread$syncIsItemRegistered(
		ItemCapability<?, ?> capability,
		Item item,
		Operation<Boolean> original
	) {
		synchronized (capability) {
			return original.call(capability, item);
		}
	}
}
