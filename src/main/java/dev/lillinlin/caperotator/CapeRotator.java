package dev.lillinlin.caperotator;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class CapeRotator implements ModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("caperotator");
    private static final int FADE_OUT = 30; // 切换前粒子渐强
    private static final int FADE_IN = 20;  // 切换后粒子渐弱

    private final Path dir = FabricLoader.getInstance().getConfigDir().resolve("caperotator");
    private final Random random = new Random();
    /** 距离下次切换的剩余 tick */
    private final Map<UUID, Integer> countdown = new HashMap<>();
    private final Map<UUID, Integer> fadeIn = new HashMap<>();
    private Config config = new Config();
    private CapeStore store;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.clientboundPlay().register(ClientPresent.TYPE, ClientPresent.CODEC);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> load());
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> join(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            countdown.remove(handler.getPlayer().getUUID());
            fadeIn.remove(handler.getPlayer().getUUID());
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
                Commands.literal("cape")
                        .then(Commands.literal("list").executes(this::list))
                        .then(Commands.literal("next").executes(this::next))
                        .then(Commands.literal("toggle").executes(this::toggle))
                        .then(Commands.literal("reload")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(
                                        new Permission.HasCommandLevel(PermissionLevel.GAMEMASTERS))))
                                .executes(context -> {
                                    load();
                                    countdown.replaceAll((id, t) -> config.intervalTicks());
                                    reply(context, "配置已重载，间隔 " + config.intervalMinutes + " 分钟");
                                    return Command.SINGLE_SUCCESS;
                                }))));
    }

    private void load() {
        try {
            config = Config.load(dir.resolve("config.json"));
            store = new CapeStore(dir.resolve("capes.json"));
        } catch (IOException | RuntimeException e) {
            LOG.error("读取 {} 失败", dir, e);
            if (store == null) throw new IllegalStateException(e);
        }
    }

    private void join(ServerPlayer player) {
        countdown.put(player.getUUID(), config.intervalTicks());
        CapeStore.Look look = Appearance.current(player);
        try {
            if (store.record(player.getUUID(), look)) {
                int total = store.entry(player.getUUID()).looks.size();
                player.sendSystemMessage(Component.literal("[披风] 已收集新披风，共 " + total + " 款"));
            }
        } catch (IOException e) {
            LOG.error("保存披风记录失败", e);
        }
    }

    private void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            Integer after = fadeIn.get(id);
            if (after != null) {
                effect(player, after, FADE_IN);
                if (after <= 1) fadeIn.remove(id); else fadeIn.put(id, after - 1);
            }

            if (!store.entry(id).enabled) continue;
            int left = countdown.getOrDefault(id, config.intervalTicks()) - 1;
            if (left <= FADE_OUT && left > 0) {
                if (store.pick(id, Appearance.current(player), random) != null) {
                    effect(player, FADE_OUT - left + 1, FADE_OUT);
                }
            }
            if (left <= 0) {
                if (busy(player)) {
                    left = FADE_OUT + 100; // 稍后再试
                } else {
                    swap(player);
                    left = config.intervalTicks();
                }
            }
            countdown.put(id, left);
        }
    }

    /** 刷新外观会打断这些状态，先不换。 */
    private static boolean busy(ServerPlayer p) {
        return !p.isAlive() || p.isPassenger() || p.isVehicle() || p.isSleeping() || p.isSpectator()
                || p.isFallFlying() || p.containerMenu != p.inventoryMenu;
    }

    private boolean swap(ServerPlayer player) {
        CapeStore.Look look = store.pick(player.getUUID(), Appearance.current(player), random);
        if (look == null) return false;
        Appearance.apply(player, look, config.vanillaSelfRefresh);
        fadeIn.put(player.getUUID(), FADE_IN);
        if (config.sound) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 1.2f);
        }
        return true;
    }

    private void effect(ServerPlayer player, int step, int steps) {
        if (!config.particles || player.isSpectator() || player.isInvisible() || step % 2 != 0) return;
        double yaw = Math.toRadians(player.getYRot());
        double x = player.getX() + Math.sin(yaw) * 0.35;
        double z = player.getZ() - Math.cos(yaw) * 0.35;
        int count = 1 + 7 * step / steps;
        player.level().sendParticles(ParticleTypes.END_ROD, x, player.getY() + 1.0, z,
                count, 0.2, 0.4, 0.2, 0.01);
    }

    private int list(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        CapeStore.Look look = Appearance.current(player);
        int total = store.entry(player.getUUID()).looks.size();
        int usable = look == null ? 0 : store.usable(player.getUUID(), look.skin()).size();
        reply(context, "已收集 " + total + " 款，当前皮肤可轮换 " + usable + " 款，自动轮换："
                + (store.entry(player.getUUID()).enabled ? "开" : "关"));
        return Command.SINGLE_SUCCESS;
    }

    private int next(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        if (busy(player)) {
            reply(context, "当前状态下不能切换（骑乘、滑翔、打开容器等）");
        } else if (countdown.getOrDefault(player.getUUID(), 0) > config.intervalTicks() - 200) {
            reply(context, "刚切换或刚进服，请 10 秒后再试");
        } else if (swap(player)) {
            countdown.put(player.getUUID(), config.intervalTicks());
            reply(context, "已切换披风");
        } else {
            reply(context, "没有可换的披风：换一款披风后重新进服即可收集");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int toggle(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        CapeStore.Entry entry = store.entry(player.getUUID());
        entry.enabled = !entry.enabled;
        countdown.put(player.getUUID(), config.intervalTicks());
        try {
            store.save();
        } catch (IOException e) {
            LOG.error("保存披风记录失败", e);
        }
        reply(context, "自动轮换已" + (entry.enabled ? "开启" : "关闭"));
        return Command.SINGLE_SUCCESS;
    }

    private static void reply(CommandContext<CommandSourceStack> context, String text) {
        context.getSource().sendSuccess(() -> Component.literal("[披风] " + text), false);
    }
}
