package autokit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Saved kits: name -> (inventory slot 0-40 -> item). Stored in config/autokit.json. */
final class Presets {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("autokit.json");

    static JsonObject load() {
        if (!Files.exists(FILE)) return new JsonObject();
        try {
            return JsonParser.parseString(Files.readString(FILE)).getAsJsonObject();
        } catch (Exception e) {
            // Keep the unreadable file so a later save does not destroy it.
            try { Files.move(FILE, FILE.resolveSibling("autokit.broken-" + System.currentTimeMillis() + ".json")); }
            catch (IOException ignored) { }
            return new JsonObject();
        }
    }

    private static void write(JsonObject all) {
        try { Files.writeString(FILE, all.toString()); }
        catch (IOException e) { e.printStackTrace(); }
    }

    static void save(Minecraft mc, String name) {
        var ops = mc.player.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        JsonObject kit = new JsonObject();
        for (int i = 0; i <= 40; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            int slot = i;
            ItemStack.CODEC.encodeStart(ops, stack).result().ifPresent(json -> kit.add(String.valueOf(slot), json));
        }
        JsonObject all = load();
        all.add(name, kit);
        write(all);
    }

    static void delete(String name) {
        JsonObject all = load();
        all.remove(name);
        write(all);
    }

    static Map<Integer, ItemStack> get(Minecraft mc, String name) {
        var ops = mc.player.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        Map<Integer, ItemStack> kit = new LinkedHashMap<>();
        JsonObject json = load().getAsJsonObject(name);
        if (json == null) return kit;
        for (var e : json.entrySet()) {
            ItemStack.CODEC.parse(ops, e.getValue()).result()
                    .ifPresent(stack -> kit.put(Integer.parseInt(e.getKey()), stack));
        }
        return kit;
    }
}
