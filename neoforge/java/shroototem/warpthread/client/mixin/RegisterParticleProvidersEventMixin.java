package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleResources;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RegisterParticleProvidersEvent.class)
public abstract class RegisterParticleProvidersEventMixin {
	@WrapMethod(method = "registerSpecial")
	private <T extends ParticleOptions> void warpthread$syncRegisterSpecial(
		ParticleType<T> type,
		ParticleProvider<T> provider,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(type, provider);
		}
	}

	@WrapMethod(method = "registerSpriteSet")
	private <T extends ParticleOptions> void warpthread$syncRegisterSpriteSet(
		ParticleType<T> type,
		ParticleResources.SpriteParticleRegistration<T> registration,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(type, registration);
		}
	}
}
