package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.io.IOException;
import java.io.InputStream;
//? if >=26.1 {
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import net.minecraft.locale.DeprecatedTranslationsInfo;
import net.minecraft.locale.Language;
//? if neoforge {
/*import net.minecraft.network.chat.Component;
import net.neoforged.fml.i18n.I18nManager;
*///?}
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer0.GameLoader;
import shroototem.warpthread.layer4.MixinNeighbours;
//?}
import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import shroototem.warpthread.client.layer1.LanguagePrefetch;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = ClientLanguage.class, priority = 500)
public abstract class ClientLanguageMixin {
	@ModifyExpressionValue(
		//? if neoforge {
		/*method = "appendFrom(Ljava/lang/String;Ljava/util/List;Ljava/util/Map;Ljava/util/Map;)V",
		*///?} else {
		method = "appendFrom(Ljava/lang/String;Ljava/util/List;Ljava/util/Map;)V",
		//?}
		at = @At(value = UnlessReplaced.INVOKE, target = "Lnet/minecraft/server/packs/resources/Resource;open()Ljava/io/InputStream;"),
		require = 0
	)
	private static InputStream warpthread$openParsed(InputStream stream) throws IOException {
		return LanguagePrefetch.withParsed(stream);
	}

	//? if >=26.1 {
	@Shadow
	@Final
	private static Logger LOGGER;

	@Unique
	private static volatile Boolean warpthread$ours;

	//? if neoforge {
	/*@Invoker("<init>")
	private static ClientLanguage warpthread$create(
		Map<String, String> storage,
		boolean defaultRightToLeft,
		Map<String, Component> componentStorage
	) {
		throw new AssertionError();
	}
	*///?} else {
	@Invoker("<init>")
	private static ClientLanguage warpthread$create(
		Map<String, String> storage,
		boolean defaultRightToLeft
	) {
		throw new AssertionError();
	}
	//?}

	@Inject(method = "loadFrom", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$parallelLoadFrom(
		ResourceManager resourceManager,
		List<String> filenames,
		boolean defaultRightToLeft,
		CallbackInfoReturnable<ClientLanguage> cir
	) {
		Boolean ok = warpthread$ours;
		if (ok == null) {
			ok = MixinNeighbours.changing(ClientLanguage.class).isEmpty();
			warpthread$ours = ok;
		}
		if (!ok || Runtime.getRuntime().availableProcessors() < 4) {
			return;
		}
		Set<String> namespaceSet = resourceManager.getNamespaces();
		if (namespaceSet == null || namespaceSet.size() < 16) {
			return;
		}
		List<String> namespaces = new ArrayList<>(namespaceSet);
		int nsCount = namespaces.size();

		Map<String, String> translations = new HashMap<>(Math.max(1024, nsCount * 64));
		//? if neoforge {
		/*Map<String, Component> componentTranslations = new HashMap<>();
		*///?}

		for (String langCode : filenames) {
			String langPath = String.format(Locale.ROOT, "lang/%s.json", langCode);
			//? if neoforge {
			/*translations.putAll(I18nManager.loadTranslations(langCode));
			*///?}

			@SuppressWarnings("unchecked")
			Map<String, String>[] perNsStrings = new Map[nsCount];
			//? if neoforge {
			/*@SuppressWarnings("unchecked")
			Map<String, Component>[] perNsComponents = new Map[nsCount];
			*///?}

			IntStream.range(0, nsCount).parallel().forEach(GameLoader.eachIndex(i -> {
				String namespace = namespaces.get(i);
				try {
					Identifier id = Identifier.fromNamespaceAndPath(namespace, langPath);
					List<Resource> stack = resourceManager.getResourceStack(id);
					if (stack.isEmpty()) {
						return;
					}
					Map<String, String> localStrings = new HashMap<>();
					//? if neoforge {
					/*Map<String, Component> localComponents = null;
					*///?}
					for (int r = 0; r < stack.size(); r++) {
						Resource resource = stack.get(r);
						try (InputStream in = resource.open()) {
							//? if neoforge {
							/*Map<String, Component>[] compHolder = new Map[]{localComponents};
							Language.loadFromJson(in, localStrings::put, (k, v) -> {
								if (compHolder[0] == null) {
									compHolder[0] = new HashMap<>();
								}
								compHolder[0].put(k, v);
							});
							localComponents = compHolder[0];
							*///?} else {
							Language.loadFromJson(in, localStrings::put);
							//?}
						} catch (IOException e) {
							LOGGER.warn("Failed to load translations for {} from pack {}", langCode, resource.sourcePackId(), e);
						}
					}
					if (!localStrings.isEmpty()) {
						perNsStrings[i] = localStrings;
					}
					//? if neoforge {
					/*if (localComponents != null && !localComponents.isEmpty()) {
						perNsComponents[i] = localComponents;
					}
					*///?}
				} catch (Exception e) {
					LOGGER.warn("Skipped language file: {}:{} ({})", namespace, langPath, e.toString());
				}
			}));

			for (int i = 0; i < nsCount; i++) {
				Map<String, String> local = perNsStrings[i];
				if (local != null) {
					translations.putAll(local);
				}
				//? if neoforge {
				/*Map<String, Component> localComp = perNsComponents[i];
				if (localComp != null) {
					componentTranslations.putAll(localComp);
				}
				*///?}
			}
		}

		DeprecatedTranslationsInfo.loadFromDefaultResource().applyToMap(translations);
		//? if neoforge {
		/*cir.setReturnValue(warpthread$create(
			Map.copyOf(translations),
			defaultRightToLeft,
			Map.copyOf(componentTranslations)
		));
		*///?} else {
		cir.setReturnValue(warpthread$create(Map.copyOf(translations), defaultRightToLeft));
		//?}
	}
	//?}
}
