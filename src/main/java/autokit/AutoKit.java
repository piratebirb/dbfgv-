package autokit;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

public class AutoKit implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        KeyMapping open = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autokit.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, KeyMapping.Category.MISC));
        KitRunner runner = new KitRunner();
        HudRenderCallback.EVENT.register((graphics, delta) -> runner.frame(Minecraft.getInstance()));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (open.consumeClick()) {
                if (mc.player == null) continue;
                if (runner.cancel(mc)) continue;
                mc.setScreen(new KitScreen(runner));
            }
            runner.tick(mc);
        });
    }
}
