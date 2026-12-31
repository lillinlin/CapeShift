package dev.lillinlin.caperotator.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.lillinlin.caperotator.CapeRotatorClient;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** 过渡期间用带附魔光效的材质绘制披风。 */
@Mixin(CapeLayer.class)
public abstract class CapeLayerMixin {
    @Redirect(
            method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/AvatarRenderState;FF)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/rendertype/RenderTypes;entitySolid(Lnet/minecraft/resources/Identifier;)Lnet/minecraft/client/renderer/rendertype/RenderType;"),
            require = 0)
    private RenderType caperotator$glint(Identifier texture, PoseStack pose, SubmitNodeCollector collector,
            int light, AvatarRenderState state, float yRot, float xRot) {
        return CapeRotatorClient.isGlinting(state.id)
                ? RenderTypes.entitySolidGlint(texture)
                : RenderTypes.entitySolid(texture);
    }
}
