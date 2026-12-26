package shroototem.warpthread.client.layer4;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import net.minecraft.client.color.item.ItemTintSource;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.EmptyModel;
import net.minecraft.client.renderer.item.ItemModel;
import net.minecraft.resources.Identifier;
import shroototem.warpthread.layer4.OnDemandMap;

/**
 * Baked item models. Standard cuboid and empty item models are baked on first lookup, while any custom mod
 * {@link ItemModel.Unbaked} or custom tint source is baked eagerly during reload.
 */
public final class LazyItemModelMap extends OnDemandMap<Identifier, ClientItem, ItemModel> {
	private static final String VANILLA_TINTS_PACKAGE = ItemTintSource.class.getPackageName();

	private final BiFunction<Identifier, ClientItem, ItemModel> bakerFn;

	public LazyItemModelMap(
		Map<Identifier, ItemModel> eagerModels,
		Map<Identifier, ClientItem> deferredItems,
		BiFunction<Identifier, ClientItem, ItemModel> bakerFn
	) {
		super(eagerModels, deferredItems);
		this.bakerFn = bakerFn;
	}

	public static boolean isStandardDeferrableItem(ClientItem item) {
		if (item == null || item.model() == null) {
			return false;
		}
		ItemModel.Unbaked model = item.model();
		Class<?> type = model.getClass();
		if (type == EmptyModel.Unbaked.class) {
			return true;
		}
		if (type != CuboidItemModelWrapper.Unbaked.class) {
			return false;
		}
		List<ItemTintSource> tints = ((CuboidItemModelWrapper.Unbaked) model).tints();
		for (int i = 0; i < tints.size(); i++) {
			ItemTintSource tint = tints.get(i);
			if (tint == null || !VANILLA_TINTS_PACKAGE.equals(tint.getClass().getPackageName())) {
				return false;
			}
		}
		return true;
	}

	@Override
	protected ItemModel make(Identifier id, ClientItem source) {
		return this.bakerFn.apply(id, source);
	}
}
