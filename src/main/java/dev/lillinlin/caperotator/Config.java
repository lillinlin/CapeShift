package dev.lillinlin.caperotator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public double intervalMinutes = 5;
    public boolean particles = true;
    public boolean sound = true;
    /** 装了客户端模组的人能看到披风上的附魔光效 */
    public boolean glint = true;
    /** 没装客户端模组的玩家是否重生以看到自己的新披风（会出现加载画面） */
    public boolean vanillaSelfRefresh = false;

    static Config load(Path file) throws IOException {
        Config config = new Config();
        if (Files.exists(file)) {
            Config read = GSON.fromJson(Files.readString(file), Config.class);
            if (read != null) config = read;
        } else {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(config));
        }
        // 下限 30 秒，避免频繁刷新外观
        if (!(config.intervalMinutes >= 0.5)) config.intervalMinutes = 0.5;
        return config;
    }

    int intervalTicks() {
        return (int) Math.min(Integer.MAX_VALUE, Math.round(intervalMinutes * 60 * 20));
    }
}
