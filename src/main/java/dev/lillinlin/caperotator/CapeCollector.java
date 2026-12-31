package dev.lillinlin.caperotator;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 在客户端逐款换上披风并取得 Mojang 签名的外观。
 * 登录令牌只发给 api.minecraftservices.com，绝不发给游戏服务器或写入日志。
 */
final class CapeCollector {
    private static final Logger LOG = LoggerFactory.getLogger("caperotator");
    private static final String API = "https://api.minecraftservices.com/minecraft/profile";
    private static final String SESSION = "https://sessionserver.mojang.com/session/minecraft/profile/";
    private static final int FIRST_POLL_SECONDS = 3;
    private static final int POLL_INTERVAL_SECONDS = 5;
    private static final int MAX_WAIT_SECONDS = 65;
    private static final int SERVER_ACK_TIMEOUT_SECONDS = 15;
    private static final int MAX_HTTP_RETRIES = 10;
    private static final int MAX_RETRY_DELAY_SECONDS = 60;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15)).build();
    private static final AtomicReference<CompletableFuture<CapeUploadResult>> PENDING_UPLOAD =
            new AtomicReference<>();
    private static volatile boolean running;
    private static Runnable restore;

    static void start() {
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener connection = client.getConnection();
        if (connection == null || !ClientPlayNetworking.canSend(CapeUpload.TYPE)) {
            say("当前服务器没有安装本模组");
            return;
        }
        if (running) {
            say("正在收集中，请稍候");
            return;
        }
        running = true;
        String token = client.getUser().getAccessToken();
        String uuid = client.getUser().getProfileId().toString().replace("-", "");
        Thread thread = new Thread(() -> collect(connection, token, uuid), "caperotator-collect");
        thread.setDaemon(true);
        thread.start();
    }

    private static void collect(ClientPacketListener connection, String token, String uuid) {
        int done = 0;
        int total = 0;
        try {
            JsonObject profile = json(authorized(token, API).GET());
            String original = null;
            List<JsonObject> pending = new ArrayList<>();
            if (profile.has("capes") && profile.get("capes").isJsonArray()) {
                for (JsonElement element : profile.getAsJsonArray("capes")) {
                    JsonObject cape = element.getAsJsonObject();
                    if ("ACTIVE".equals(cape.get("state").getAsString())) {
                        original = cape.get("id").getAsString();
                    } else {
                        pending.add(cape);
                    }
                }
            }
            total = pending.size();
            if (pending.isEmpty()) {
                say("没有其他需要收集的披风");
                return;
            }
            say("找到 " + total + " 款待收集披风。现在会更频繁检查 Mojang 签名缓存，实际速度取决于 Mojang 更新速度");
            String previous = original;
            synchronized (CapeCollector.class) {
                restore = () -> setActive(token, previous);
            }

            for (int index = 0; index < pending.size(); index++) {
                if (!connected(connection)) {
                    say("连接已断开，收集提前结束");
                    return;
                }
                JsonObject cape = pending.get(index);
                String capeName = cape.has("alias") ? cape.get("alias").getAsString() : "披风";
                if (capeName.length() > 128) capeName = capeName.substring(0, 128);
                say("正在处理 " + (index + 1) + "/" + total + "：" + capeName);
                setActive(token, cape.get("id").getAsString());

                CapeStore.Look look = awaitSignedLook(connection, uuid,
                        texture(cape.get("url").getAsString()), index + 1, total);
                if (look == null) {
                    say("第 " + (index + 1) + "/" + total + " 款未能取得匹配的 Mojang 签名，跳过");
                    continue;
                }

                CapeUploadResult result = uploadAndConfirm(connection, look, capeName);
                if (result.accepted()) {
                    done++;
                    say("服务器已确认保存 " + done + "/" + total);
                } else {
                    say("服务器未保存第 " + (index + 1) + "/" + total + " 款：" + result.message());
                }
            }
            say("收集结束：服务器确认保存 " + done + "/" + total + " 款");
        } catch (Exception e) {
            LOG.warn("收集披风失败：{}", e.toString());
            say("收集失败：" + safeMessage(e));
        } finally {
            restoreNow();
            running = false;
        }
    }

    private static void syncNames(ClientPacketListener connection, JsonObject profile) {
        if (!ClientPlayNetworking.canSend(CapeNameSync.TYPE)
                || !profile.has("capes") || !profile.get("capes").isJsonArray()) return;
        Minecraft.getInstance().execute(() -> {
            if (!connected(connection)) return;
            for (JsonElement element : profile.getAsJsonArray("capes")) {
                JsonObject cape = element.getAsJsonObject();
                String url = cape.has("url") ? cape.get("url").getAsString() : null;
                String name = cape.has("alias") ? cape.get("alias").getAsString() : null;
                if (url != null && name != null && !name.isBlank()) {
                    ClientPlayNetworking.send(new CapeNameSync(url, name.substring(0, Math.min(128, name.length()))));
                }
            }
        });
    }

    private static CapeStore.Look awaitSignedLook(ClientPacketListener connection, String uuid,
            String expected, int index, int total) throws Exception {
        int waited = 0;
        while (waited <= MAX_WAIT_SECONDS) {
            int sleep = waited == 0 ? FIRST_POLL_SECONDS : POLL_INTERVAL_SECONDS;
            if (waited + sleep > MAX_WAIT_SECONDS) sleep = MAX_WAIT_SECONDS - waited;
            if (sleep > 0) {
                Thread.sleep(sleep * 1000L);
                waited += sleep;
            }
            if (!connected(connection)) return null;

            HttpResponse<String> response = sendWithRetry(HttpRequest.newBuilder(
                    URI.create(SESSION + uuid + "?unsigned=false")));

            if (response.statusCode() == 429) {
                say("Mojang 暂时限制查询，稍后重试（" + index + "/" + total + "）");
                Thread.sleep(POLL_INTERVAL_SECONDS * 1000L);
                waited += POLL_INTERVAL_SECONDS;
                continue;
            }
            if (response.statusCode() != 200) {
                if (waited % 15 < POLL_INTERVAL_SECONDS) {
                    say("等待 Mojang 签名更新（" + index + "/" + total + "，" + waited + " 秒）");
                }
                continue;
            }

            JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
            if (body.has("properties") && body.get("properties").isJsonArray()) {
                for (JsonElement element : body.getAsJsonArray("properties")) {
                    JsonObject property = element.getAsJsonObject();
                    if (!"textures".equals(property.get("name").getAsString())) continue;
                    String value = property.get("value").getAsString();
                    String signature = property.get("signature").getAsString();
                    CapeStore.Look look = CapeStore.decode(value, signature);
                    if (look != null && look.cape() != null && texture(look.cape()).equals(expected)) {
                        return look;
                    }
                }
            }
            if (waited % 15 < POLL_INTERVAL_SECONDS) {
                say("等待 Mojang 签名更新（" + index + "/" + total + "，" + waited + " 秒）");
            }
        }
        return null;
    }

    private static CapeUploadResult uploadAndConfirm(ClientPacketListener connection, CapeStore.Look look,
            String capeName) throws Exception {
        CompletableFuture<CapeUploadResult> future = new CompletableFuture<>();
        if (!PENDING_UPLOAD.compareAndSet(null, future)) {
            throw new IllegalStateException("上一款披风的服务器确认尚未完成");
        }
        Minecraft.getInstance().execute(() -> {
            if (connected(connection) && ClientPlayNetworking.canSend(CapeUpload.TYPE)) {
                ClientPlayNetworking.send(new CapeUpload(look.value(), look.signature(), capeName));
            } else {
                future.completeExceptionally(new IllegalStateException("游戏连接已断开"));
            }
        });
        try {
            return future.get(SERVER_ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("等待服务器保存确认超时", e);
        } finally {
            PENDING_UPLOAD.compareAndSet(future, null);
        }
    }

    static void receiveUploadResult(CapeUploadResult result) {
        CompletableFuture<CapeUploadResult> future = PENDING_UPLOAD.get();
        if (future != null) future.complete(result);
    }

    static void connectionClosed() {
        CompletableFuture<CapeUploadResult> future = PENDING_UPLOAD.get();
        if (future != null) future.completeExceptionally(
                new IllegalStateException("游戏连接已断开"));
    }

    static synchronized void restoreNow() {
        if (restore == null) return;
        try {
            restore.run();
        } catch (RuntimeException e) {
            LOG.warn("恢复原披风失败：{}", e.toString());
            say("恢复原披风失败，请到启动器或官网手动换回");
        }
        restore = null;
    }

    private static void setActive(String token, String capeId) {
        HttpRequest.Builder request = authorized(token, API + "/capes/active");
        if (capeId == null) {
            request.DELETE();
        } else {
            JsonObject body = new JsonObject();
            body.addProperty("capeId", capeId);
            request.header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(body.toString()));
        }
        send(request);
    }

    private static HttpRequest.Builder authorized(String token, String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token);
    }

    private static JsonObject json(HttpRequest.Builder request) {
        HttpResponse<String> response = send(request);
        try {
            return JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IllegalStateException("Mojang 接口返回了无法解析的数据");
        }
    }

    /**
     * Mojang may rate-limit profile changes and session lookups. Retry 429/5xx
     * with Retry-After (when supplied) and capped exponential backoff.
     */
    private static HttpResponse<String> sendWithRetry(HttpRequest.Builder request) {
        for (int attempt = 0; ; attempt++) {
            try {
                HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status / 100 == 2) return response;
                if ((status == 429 || status == 408 || status >= 500) && attempt < MAX_HTTP_RETRIES) {
                    long delay = retryDelay(response, attempt);
                    say("Mojang 接口暂时繁忙（HTTP " + status + "），" + delay
                            + " 秒后自动重试，第 " + (attempt + 1) + "/" + MAX_HTTP_RETRIES + " 次");
                    sleepRetry(delay);
                    continue;
                }
                throw new IllegalStateException("Mojang 接口返回 HTTP " + status
                        + (status == 429 ? "；已达到自动重试上限，请稍后重新输入 /capecollect" : ""));
            } catch (IOException e) {
                if (attempt >= MAX_HTTP_RETRIES) {
                    throw new IllegalStateException("连接 Mojang 接口失败，已达到自动重试上限；稍后可重新输入 /capecollect", e);
                }
                long delay = Math.min(MAX_RETRY_DELAY_SECONDS, 2L << Math.min(attempt, 5));
                say("连接 Mojang 接口失败，" + delay + " 秒后自动重试（" + (attempt + 1)
                        + "/" + MAX_HTTP_RETRIES + "）");
                sleepRetry(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("收集被中断");
            }
        }
    }

    private static long retryDelay(HttpResponse<?> response, int attempt) {
        String header = response.headers().firstValue("Retry-After").orElse(null);
        if (header != null) {
            try {
                return Math.max(1, Math.min(300, Long.parseLong(header.trim())));
            } catch (NumberFormatException ignored) {
                try {
                    long seconds = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
                            .toEpochSecond() - java.time.Instant.now().getEpochSecond();
                    if (seconds > 0) return Math.min(300, seconds);
                } catch (RuntimeException ignoredDate) {
                    // Fall through to exponential backoff for malformed headers.
                }
            }
        }
        return Math.min(MAX_RETRY_DELAY_SECONDS, 2L << Math.min(attempt, 5));
    }

    private static void sleepRetry(long seconds) {
        try {
            Thread.sleep(seconds * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("收集被中断");
        }
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) {
        return sendWithRetry(request);
    }

    private static String texture(String url) {
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private static boolean connected(ClientPacketListener connection) {
        return Minecraft.getInstance().getConnection() == connection;
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static void say(String text) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) client.player.sendSystemMessage(Component.literal("[披风] " + text));
        });
    }
}