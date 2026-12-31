package dev.lillinlin.caperotator;

import com.mojang.brigadier.Command;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class CapeRotatorClient implements ClientModInitializer {
    private static final Map<Integer, Long> GLINTS = new ConcurrentHashMap<>();

    public static boolean isGlinting(int entityId) {
        Long until = GLINTS.get(entityId);
        return until != null && System.currentTimeMillis() < until;
    }

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(CapeGlint.TYPE, (payload, context) ->
                GLINTS.put(payload.entityId(), System.currentTimeMillis() + payload.ticks() * 50L));
        ClientPlayNetworking.registerGlobalReceiver(CapeUploadResult.TYPE, (payload, context) ->
                CapeCollector.receiveUploadResult(payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            GLINTS.clear();
            CapeCollector.connectionClosed();
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> CapeCollector.restoreNow());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommands.literal("capecollect").executes(context -> {
                    CapeCollector.start();
                    return Command.SINGLE_SUCCESS;
                })));
    }
}