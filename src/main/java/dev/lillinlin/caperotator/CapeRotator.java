package dev.lillinlin.caperotator;

import com.mojang.authlib.properties.Property;
import com.mojang.authlib.services.ServicesKeyType;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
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
    private static final int FADE_OUT = 30;
    private static final int MAX_CAPES = 200;
    private static final long UPLOAD_COOLDOWN_MILLIS = 2_000;

    private final Path dir = FabricLoader.getInstance().getConfigDir().resolve("caperotator");
    private final Random random = new Random();
    private final Map<UUID, Integer> countdown = new HashMap<>();
    private final Map<UUID, Long> lastUpload = new HashMap<>();
    private final Set<UUID> requested = new HashSet<>();
    private Config config = new Config();
    private CapeStore store;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.clientboundPlay().register(CapeGlint.TYPE, CapeGlint.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CapeUploadResult.TYPE, CapeUploadResult.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CapeUpload.TYPE, CapeUpload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CapeNameSync.TYPE, CapeNameSync.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CapeUpload.TYPE,
                (payload, context) -> upload(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(CapeNameSync.TYPE,
                (payload, context) -> syncCapeName(context.player(), payload));
        ServerLifecycleEvents.SERVER_STARTING.register(server -> load());
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> join(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            countdown.remove(handler.getPlayer().getUUID());
            requested.remove(handler.getPlayer().getUUID());
            lastUpload.remove(handler.getPlayer().getUUID());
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
        record(player, Appearance.current(player));
    }

    private void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            if (!store.entry(id).enabled && !requested.contains(id)) continue;
            int left = countdown.getOrDefault(id, config.intervalTicks()) - 1;
            if (left == FADE_OUT && store.pick(id, Appearance.current(player), random) != null) {
                glint(player, FADE_OUT);
            }
            if (left <= 0) {
                if (busy(player)) {
                    left = FADE_OUT + 100;
                } else {
                    swap(player);
                    requested.remove(id);
                    left = config.intervalTicks();
                }
            }
            countdown.put(id, left);
        }
    }

    private void glint(ServerPlayer player, int ticks) {
        if (!config.glint || player.isInvisible()) return;
        for (ServerPlayer viewer : player.level().players()) {
            if (ServerPlayNetworking.canSend(viewer, CapeGlint.TYPE)) {
                ServerPlayNetworking.send(viewer, new CapeGlint(player.getId(), ticks));
            }
        }
    }

    private void record(ServerPlayer player, CapeStore.Look look) {
        try {
            if (store.record(player.getUUID(), look)) {
                int total = store.entry(player.getUUID()).looks.size();
                player.sendSystemMessage(Component.literal("[披风] 已收集新披风，共 " + total + " 款"));
            }
        } catch (IOException e) {
            LOG.error("保存披风记录失败", e);
        }
    }

    private void syncCapeName(ServerPlayer player, CapeNameSync payload) {
        try {
            store.setName(player.getUUID(), payload.cape(), payload.name());
        } catch (IOException e) {
            LOG.warn("保存披风名称失败：{}", e.toString());
        }
    }

    private void upload(ServerPlayer player, CapeUpload upload) {
        UUID id = player.getUUID();
        long now = System.currentTimeMillis();
        if (now - lastUpload.getOrDefault(id, 0L) < UPLOAD_COOLDOWN_MILLIS) {
            uploadResult(player, false, "上传过于频繁，请稍后重试");
            return;
        }
        lastUpload.put(id, now);

        CapeStore.Look look = CapeStore.decode(upload.value(), upload.signature());
        if (look == null || look.cape() == null) {
            uploadResult(player, false, "外观数据无效或没有披风");
            return;
        }
        Property property = new Property("textures", upload.value(), upload.signature());
        boolean signed = player.level().getServer().services().servicesKeySet()
                .keys(ServicesKeyType.PROFILE_PROPERTY).stream()
                .anyMatch(key -> key.validateProperty(property));
        if (!signed) {
            uploadResult(player, false, "Mojang 签名验证失败");
            LOG.warn("拒绝了 {} 上传的无效签名外观", player.getGameProfile().name());
            return;
        }
        if (!id.toString().replace("-", "").equals(CapeStore.profileId(upload.value()))) {
            uploadResult(player, false, "披风数据不属于当前登录账号");
            LOG.warn("拒绝了 {} 上传的其他账号外观", player.getGameProfile().name());
            return;
        }
        boolean alreadyStored = store.entry(id).looks.containsKey(look.cape());
        if (!alreadyStored && store.entry(id).looks.size() >= MAX_CAPES) {
            uploadResult(player, false, "已达到服务器保存上限（" + MAX_CAPES + " 款）");
            return;
        }
        try {
            store.record(id, look, upload.name());
            uploadResult(player, true, "已保存");
            if (!alreadyStored) {
                int total = store.entry(id).looks.size();
                player.sendSystemMessage(Component.literal("[披风] 已收集新披风，共 " + total + " 款"));
            }
        } catch (IOException e) {
            LOG.error("保存披风记录失败", e);
            uploadResult(player, false, "服务器保存文件失败，请联系管理员");
        }
    }

    private void uploadResult(ServerPlayer player, boolean accepted, String message) {
        if (ServerPlayNetworking.canSend(player, CapeUploadResult.TYPE)) {
            ServerPlayNetworking.send(player, new CapeUploadResult(accepted, message));
        }
    }

    private static boolean busy(ServerPlayer p) {
        return !p.isAlive() || p.isPassenger() || p.isVehicle() || p.isSleeping() || p.isSpectator()
                || p.isFallFlying() || p.containerMenu != p.inventoryMenu;
    }

    private boolean swap(ServerPlayer player) {
        CapeStore.Look look = store.pick(player.getUUID(), Appearance.current(player), random);
        if (look == null) return false;
        Appearance.apply(player, look, config.vanillaSelfRefresh);
        if (config.sound) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 1.2f);
        }
        return true;
    }

    private int list(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        CapeStore.Look look = Appearance.current(player);
        int total = store.entry(player.getUUID()).looks.size();
        int usable = look == null ? 0 : store.usable(player.getUUID(), look.skin()).size();
        CapeStore.Entry entry = store.entry(player.getUUID());
        reply(context, "已收集 " + total + " 款，当前皮肤可轮换 " + usable + " 款，自动轮换："
                + (entry.enabled ? "开" : "关"));
        if (total == 0) {
            reply(context, "还没有保存任何披风。输入 /capecollect 开始收集。");
        } else {
            reply(context, "已保存披风名称：");
            int index = 0;
            StringBuilder line = new StringBuilder();
            for (String cape : entry.looks.keySet()) {
                String item = (index + 1) + ". " + store.name(entry, cape);
                if (line.length() > 0) line.append("、");
                line.append(item);
                index++;
                if (index % 3 == 0 || index == total) {
                    reply(context, line.toString());
                    line.setLength(0);
                }
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    private int next(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        if (busy(player)) {
            reply(context, "当前状态下不能切换（骑乘、滑翔、打开容器等）");
        } else if (countdown.getOrDefault(player.getUUID(), 0) > config.intervalTicks() - 200) {
            reply(context, "刚切换或刚进服，请 10 秒后再试");
        } else if (store.pick(player.getUUID(), Appearance.current(player), random) != null) {
            requested.add(player.getUUID());
            countdown.put(player.getUUID(), FADE_OUT + 1);
            reply(context, "正在切换披风");
        } else {
            reply(context, "没有可换的披风：换一款后重新进服，或用 /capecollect（需客户端模组）");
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
            reply(context, "开关状态未能保存，请联系管理员");
            return 0;
        }
        reply(context, "自动轮换已" + (entry.enabled ? "开启" : "关闭") + "（仅影响你自己）");
        return Command.SINGLE_SUCCESS;
    }

    private static void reply(CommandContext<CommandSourceStack> context, String text) {
        context.getSource().sendSuccess(() -> Component.literal("[披风] " + text), false);
    }
}