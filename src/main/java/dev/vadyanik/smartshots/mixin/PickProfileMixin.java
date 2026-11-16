package dev.vadyanik.smartshots.mixin;

import dev.vadyanik.smartshots.config.SmartShotsConfig;
import dev.vadyanik.smartshots.gui.GalleryScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/** Middle click while aiming at another player opens their profile (instead of picking). */
@Mixin(Minecraft.class)
public abstract class PickProfileMixin {
	private static final double RANGE = 96;

	@Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
	private void smartshots$profile(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		if (!SmartShotsConfig.get().middleClickProfile || mc.level == null || mc.player == null) {
			return;
		}
		Player target = aimedPlayer(mc);
		if (target != null) {
			GalleryScreen.openProfile(mc, target.getPlainTextName());
			ci.cancel();
		}
	}

	/** The nearest other player under the crosshair within {@link #RANGE}, not behind blocks. */
	private static Player aimedPlayer(Minecraft mc) {
		var camera = mc.gameRenderer.mainCamera();
		Vec3 eye = camera.position();
		Vec3 look = mc.player.getViewVector(1.0F);
		Vec3 end = eye.add(look.scale(RANGE));
		HitResult block = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player));
		double limit = block.getType() == HitResult.Type.MISS ? RANGE * RANGE : block.getLocation().distanceToSqr(eye);
		Player best = null;
		double bestDist = limit;
		for (Player p : mc.level.players()) {
			if (p == mc.player || p.isSpectator() || p.isInvisible()) {
				continue;
			}
			Optional<Vec3> hit = p.getBoundingBox().inflate(0.2).clip(eye, end);
			if (hit.isPresent()) {
				double d = hit.get().distanceToSqr(eye);
				if (d < bestDist) {
					bestDist = d;
					best = p;
				}
			}
		}
		return best;
	}
}
