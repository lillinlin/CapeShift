package dev.lillinlin.caperotator.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public interface TrackedEntityInvoker {
    @Invoker("removePlayer")
    void caperotator$removePlayer(ServerPlayer viewer);

    @Invoker("updatePlayer")
    void caperotator$updatePlayer(ServerPlayer viewer);
}
