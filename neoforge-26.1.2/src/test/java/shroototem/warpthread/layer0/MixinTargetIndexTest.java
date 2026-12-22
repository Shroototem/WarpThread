package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

class MixinTargetIndexTest {
	@Test
	void namesTargetsPackagesAndNestHosts() {
		Map<String, Set<String>> hosts = new ConcurrentHashMap<>();
		MixinTargetIndex index = new MixinTargetIndex(
			Set.of("net.minecraft.Target"), Set.of("mod.mixin.", "other."), hosts);

		assertTrue(index.mayConcern("net.minecraft.Target"));
		assertTrue(index.mayConcern("mod.mixin.SomeMixin"));
		assertTrue(index.mayConcern("mod.mixin.client.deep.SomeMixin"));
		assertTrue(index.mayConcern("other.Thing"));

		assertFalse(index.mayConcern("net.minecraft.Target$Inner"));
		assertFalse(index.mayConcern("net.minecraft.Other"));
		assertFalse(index.mayConcern("mod.mixinhelpers.Helper"));
		assertFalse(index.mayConcern("mod.Mixin"));
		assertFalse(index.mayConcern("NoPackage"));

		hosts.put("net.minecraft.Other", Set.of("net.minecraft.Other$1"));
		assertTrue(index.mayConcern("net.minecraft.Other"), "nest hosts found later count too");
	}
}
