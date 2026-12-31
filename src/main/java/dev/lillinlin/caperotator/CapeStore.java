package dev.lillinlin.caperotator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** 保存玩家戴过的每款披风对应的 Mojang 签名外观。不依赖 Minecraft 类，便于单独测试。 */
public final class CapeStore {
    public record Look(String cape, String skin, String value, String signature) {}

    public static final class Entry {
        public boolean enabled = true;
        public Map<String, Look> looks = new LinkedHashMap<>();
        /** Display aliases keyed by the cape texture URL. Missing entries are compatible with older saves. */
        public Map<String, String> names = new LinkedHashMap<>();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private final Map<String, Entry> players = new HashMap<>();

    public CapeStore(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            Map<String, Entry> read = GSON.fromJson(Files.readString(file),
                    new TypeToken<Map<String, Entry>>() {}.getType());
            if (read != null) players.putAll(read);
        }
    }

    public Entry entry(UUID id) {
        return players.computeIfAbsent(id.toString(), key -> new Entry());
    }

    /** 解析 textures 属性；没有签名或格式不对时返回 null。cape 可能为 null（当前没戴披风）。 */
    public static Look decode(String value, String signature) {
        if (value == null || signature == null) return null;
        try {
            String json = new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
            JsonObject textures = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("textures");
            return new Look(url(textures, "CAPE"), url(textures, "SKIN"), value, signature);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 外观所属账号（无连字符的 UUID）；解析失败返回 null。 */
    public static String profileId(String value) {
        try {
            String json = new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
            return JsonParser.parseString(json).getAsJsonObject().get("profileId").getAsString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String url(JsonObject textures, String key) {
        return textures.has(key) ? textures.getAsJsonObject(key).get("url").getAsString() : null;
    }

    /** 返回 true 表示收集到了一款新披风。同一款披风用最新的外观覆盖。 */
    public boolean record(UUID id, Look look) throws IOException {
        return record(id, look, null);
    }

    /** Save a display name when it is known; old records without names remain valid. */
    public boolean record(UUID id, Look look, String name) throws IOException {
        if (look == null || look.cape() == null) return false;
        Entry entry = entry(id);
        boolean isNew = entry.looks.put(look.cape(), look) == null;
        if (name != null && !name.isBlank()) {
            entry.names.put(look.cape(), name.strip());
        }
        save();
        return isNew;
    }

    public void setName(UUID id, String cape, String name) throws IOException {
        if (cape == null || name == null || name.isBlank()) return;
        Entry entry = entry(id);
        if (!entry.looks.containsKey(cape)) return;
        if (entry.names == null) entry.names = new LinkedHashMap<>();
        entry.names.put(cape, name.strip());
        save();
    }

    public String name(Entry entry, String cape) {
        String name = entry.names == null ? null : entry.names.get(cape);
        if (name != null && !name.isBlank()) return name;
        String path = cape.substring(cape.lastIndexOf('/') + 1);
        return "未知名称（" + path.substring(0, Math.min(8, path.length())) + "）";
    }

    /** 只用与当前皮肤一致的记录，避免轮换时把皮肤换回旧的。 */
    public List<Look> usable(UUID id, String currentSkin) {
        List<Look> result = new ArrayList<>();
        for (Look look : entry(id).looks.values()) {
            if (java.util.Objects.equals(look.skin(), currentSkin)) result.add(look);
        }
        return result;
    }

    /** 随机挑一款和当前不同的；没有可换的返回 null。 */
    public Look pick(UUID id, Look current, Random random) {
        if (current == null) return null;
        List<Look> choices = usable(id, current.skin());
        choices.removeIf(look -> look.cape().equals(current.cape()));
        return choices.isEmpty() ? null : choices.get(random.nextInt(choices.size()));
    }

    public void save() throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, GSON.toJson(players));
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
