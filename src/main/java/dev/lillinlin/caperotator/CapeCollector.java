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
import java.util.ArrayList;
import java.util.List;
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
    /** 同一账号的签名外观大约每分钟只能查一次 */
    private static final int QUERY_GAP_SECONDS = 65;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15)).build();
    private static volatile boolean running;
    /** 需要恢复原披风时非空 */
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
        try {
            JsonObject profile = json(authorized(token, API).GET());
            String original = null;
            List<JsonObject> pending = new ArrayList<>();
            for (JsonElement element : profile.getAsJsonArray("capes")) {
                JsonObject cape = element.getAsJsonObject();
                // 当前戴着的这款在进服时已经记录
                if ("ACTIVE".equals(cape.get("state").getAsString())) original = cape.get("id").getAsString();
                else pending.add(cape);
            }
            if (pending.isEmpty()) {
                say("没有其他需要收集的披风");
                return;
            }
            say("开始收集 " + pending.size() + " 款披风，约需 " + (pending.size() * QUERY_GAP_SECONDS / 60 + 1)
                    + " 分钟，期间请不要退出游戏或改皮肤");
            String previous = original;
            synchronized (CapeCollector.class) {
                restore = () -> setActive(token, previous);
            }
            int done = 0;
            for (JsonObject cape : pending) {
                if (!connected(connection)) return;
                setActive(token, cape.get("id").getAsString());
                if (upload(connection, uuid, texture(cape.get("url").getAsString()))) {
                    done++;
                    say("已收集 " + done + "/" + pending.size());
                }
            }
            say("收集完成，成功 " + done + "/" + pending.size() + " 款");
        } catch (Exception e) {
            LOG.warn("收集披风失败", e);
            say("收集失败：" + e.getMessage());
        } finally {
            restoreNow();
            running = false;
        }
    }

    /** 恢复收集前的披风；游戏退出时也会调用。 */
    static synchronized void restoreNow() {
        if (restore == null) return;
        try {
            restore.run();
        } catch (RuntimeException e) {
            LOG.warn("恢复原披风失败", e);
            say("恢复原披风失败，请到启动器或官网手动换回");
        }
        restore = null;
    }

    private static boolean upload(ClientPacketListener connection, String uuid, String expected)
            throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            for (int second = 0; second < QUERY_GAP_SECONDS; second++) {
                if (!connected(connection)) return false;
                Thread.sleep(1000);
            }
            HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(
                    URI.create(SESSION + uuid + "?unsigned=false")).timeout(Duration.ofSeconds(15)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) continue;
            JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
            for (JsonElement element : body.getAsJsonArray("properties")) {
                JsonObject property = element.getAsJsonObject();
                if (!"textures".equals(property.get("name").getAsString())) continue;
                String value = property.get("value").getAsString();
                String signature = property.get("signature").getAsString();
                CapeStore.Look look = CapeStore.decode(value, signature);
                // Mojang 有缓存，拿到的还是旧披风就再等一轮
                if (look == null || look.cape() == null || !texture(look.cape()).equals(expected)) continue;
                Minecraft.getInstance().execute(() -> {
                    if (connected(connection)) ClientPlayNetworking.send(new CapeUpload(value, signature));
                });
                return true;
            }
        }
        return false;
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
        json(request);
    }

    private static HttpRequest.Builder authorized(String token, String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token);
    }

    private static JsonObject json(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("Mojang 接口返回 " + response.statusCode());
            }
            return JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("无法连接 Mojang 接口", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("收集被中断", e);
        }
    }

    private static String texture(String url) {
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private static boolean connected(ClientPacketListener connection) {
        return Minecraft.getInstance().getConnection() == connection;
    }

    private static void say(String text) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) client.player.sendSystemMessage(Component.literal("[披风] " + text));
        });
    }
}
