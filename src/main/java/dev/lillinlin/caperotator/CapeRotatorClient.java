package dev.lillinlin.caperotator;

import com.mojang.brigadier.Command;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class CapeRotatorClient implements ClientModInitializer {
    /** 实体 id → 光效结束时间（毫秒） */
    private static final Map<Integer, Long> GLINTS = new ConcurrentHashMap<>();

    public static boolean isGlinting(int entityId) {
        Long until = GLINTS.get(entityId);
        return until != null && System.currentTimeMillis() < until;
    }

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(CapeGlint.TYPE, (payload, context) ->
                GLINTS.put(payload.entityId(), System.currentTimeMillis() + payload.ticks() * 50L));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> GLINTS.clear());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> CapeCollector.restoreNow());

        // 只能由玩家本人在客户端触发，服务器无法远程改动账号
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommands.literal("capecollect").executes(context -> {
                    CapeCollector.start();
                    return Command.SINGLE_SUCCESS;
                })));
    }
}
