package autokit;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

final class KitRunner {
    private static final int RADIUS = 10;
    private static final int CLICK_DELAY = 2;   // ticks between slot clicks
    private static final int ITEM_DELAY = 7;    // pause before a different item (20 ticks = 1 second)
    private static final float TURN_SPEED = 150; // top head speed, degrees per second
    private static final float TURN_ACCEL = 450; // how gently the head starts moving

    private enum State { IDLE, SEARCH, TURN, WAIT_OPEN, LOOT, ARRANGE }
    private record Click(int slot, int button, ClickType type) { }

    private State state = State.IDLE;
    private Map<Integer, ItemStack> kit;
    private final List<BlockPos> pending = new ArrayList<>();
    private final Deque<Click> clicks = new ArrayDeque<>();
    private BlockPos target;
    private int wait, age, menuId, moves;
    private float goalYaw, goalPitch, speed;
    private boolean aiming; // true while the head still has to move
    private long lastFrame;
    private ItemStack last; // the item taken most recently

    void start(Minecraft mc, String name) {
        kit = Presets.get(mc, name);
        if (kit.isEmpty()) { say(mc, "That kit is empty or could not be read"); return; }
        pending.clear();
        clicks.clear();
        BlockPos center = mc.player.blockPosition();
        for (BlockPos p : BlockPos.betweenClosed(center.offset(-RADIUS, -RADIUS, -RADIUS),
                                                 center.offset(RADIUS, RADIUS, RADIUS))) {
            if (p.distSqr(center) > RADIUS * RADIUS) continue;
            BlockEntity be = mc.level.getBlockEntity(p);
            if (be instanceof ChestBlockEntity || be instanceof ShulkerBoxBlockEntity) pending.add(p.immutable());
        }
        moves = 0;
        last = null;
        enter(State.SEARCH);
    }

    /** Stops a running kit. False if none was running. */
    boolean cancel(Minecraft mc) {
        if (state == State.IDLE) return false;
        stop(mc, "Cancelled");
        return true;
    }

    void tick(Minecraft mc) {
        if (state == State.IDLE) return;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || !player.isAlive()) { state = State.IDLE; return; }
        age++;
        if (wait > 0) { wait--; return; }

        switch (state) {
            case SEARCH -> search(mc);
            case TURN -> turn(mc);
            case WAIT_OPEN -> {
                var menu = player.containerMenu;
                if (menu instanceof ChestMenu || menu instanceof ShulkerBoxMenu) {
                    menuId = menu.containerId;
                    wait = 6; // let the contents arrive
                    enter(State.LOOT);
                } else if (age > 40) {
                    enter(State.SEARCH); // locked, blocked or laggy
                }
            }
            case LOOT -> {
                if (player.containerMenu.containerId != menuId) { stop(mc, "Cancelled"); return; }
                if (!clicks.isEmpty()) { click(mc); return; }
                if (!planTake(player)) {
                    player.closeContainer();
                    wait = 5;
                    enter(State.SEARCH);
                }
            }
            case ARRANGE -> {
                if (!clicks.isEmpty()) { click(mc); return; }
                if (player.containerMenu != player.inventoryMenu || moves++ > 60 || !planArrange(player)) finish(mc);
            }
            default -> { }
        }
    }

    private void search(Minecraft mc) {
        if (mc.screen != null || age % 5 != 1) return; // check 4 times a second to save CPU
        if (missing(mc.player).isEmpty() || pending.isEmpty()) { enter(State.ARRANGE); return; }
        pending.sort(Comparator.comparingDouble(p -> p.distToCenterSqr(mc.player.position())));
        for (BlockPos p : pending) {
            if (visibleHit(mc, p) != null) {
                target = p;
                enter(State.TURN);
                return;
            }
        }
        if (age % 20 == 1) say(mc, pending.size() + " container(s) left: walk closer. Press K to cancel.");
        if (age > 600) enter(State.ARRANGE); // give up after 30 seconds
    }

    private void turn(Minecraft mc) {
        LocalPlayer player = mc.player;
        BlockHitResult hit = visibleHit(mc, target);
        if (hit == null || mc.screen != null) { enter(State.SEARCH); return; }
        Vec3 d = hit.getLocation().subtract(player.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f;
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        goalYaw = yaw;
        goalPitch = pitch;
        if (Math.abs(Mth.wrapDegrees(yaw - player.getYRot())) > 1 || Math.abs(pitch - player.getXRot()) > 1) {
            age = 0;
            aiming = true; // frame() turns the head
            return;
        }
        aiming = false;
        if (age < 3) return; // pause while looking at it
        markVisited(mc, target);
        mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        player.swing(InteractionHand.MAIN_HAND);
        enter(State.WAIT_OPEN);
    }

    /** Runs every frame, so the head glides instead of jumping 20 times a second. */
    void frame(Minecraft mc) {
        long now = System.nanoTime();
        float dt = Math.min((now - lastFrame) / 1e9f, 0.05f);
        lastFrame = now;
        LocalPlayer player = mc.player;
        if (state != State.TURN || !aiming || player == null || mc.screen != null) { speed = 0; return; }
        float dy = Mth.wrapDegrees(goalYaw - player.getYRot());
        float dp = goalPitch - player.getXRot();
        float left = (float) Math.sqrt(dy * dy + dp * dp);
        if (left < 0.5f) { speed = 0; return; }
        // speed up gently, then slow down near the target
        speed = Math.min(speed + TURN_ACCEL * dt, Math.min(TURN_SPEED, left * 6 + 10));
        float part = Math.min(1, speed * dt / left);
        player.setYRot(player.getYRot() + dy * part);
        player.setXRot(player.getXRot() + dp * part);
    }

    /** A ray from the eyes that actually lands on this block within reach, or null. */
    private BlockHitResult visibleHit(Minecraft mc, BlockPos pos) {
        Vec3 eye = mc.player.getEyePosition();
        double reach = mc.player.blockInteractionRange();
        if (eye.distanceTo(Vec3.atCenterOf(pos)) > reach + 1) return null; // too far, skip the rays
        // middle first, then spots near the top, bottom and sides
        double[] spots = {.5, .15, .85};
        for (double ox : spots) for (double oy : spots) for (double oz : spots) {
            Vec3 aim = new Vec3(pos.getX() + ox, pos.getY() + oy, pos.getZ() + oz);
            BlockHitResult hit = mc.level.clip(new ClipContext(eye, aim,
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)
                    && eye.distanceTo(hit.getLocation()) <= reach) return hit;
        }
        return null;
    }

    private void markVisited(Minecraft mc, BlockPos pos) {
        pending.remove(pos);
        BlockState block = mc.level.getBlockState(pos);
        if (block.getBlock() instanceof ChestBlock && block.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            pending.remove(pos.relative(ChestBlock.getConnectedDirection(block))); // other half of a double chest
        }
    }

    // ---- matching ----

    static boolean matches(ItemStack have, ItemStack want) {
        if (have.isEmpty() || have.getItem() != want.getItem()) return false;
        return have.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY)
                        .equals(want.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY))
                && have.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY)
                        .equals(want.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY))
                && Objects.equals(have.get(DataComponents.POTION_CONTENTS), want.get(DataComponents.POTION_CONTENTS))
                && Objects.equals(have.get(DataComponents.CONTAINER), want.get(DataComponents.CONTAINER))
                // rocket flight duration and explosions
                && Objects.equals(have.get(DataComponents.FIREWORKS), want.get(DataComponents.FIREWORKS));
    }

    /** What the inventory still lacks, one entry per kit slot. */
    private Map<Integer, ItemStack> missing(LocalPlayer player) {
        int[] spare = new int[41];
        for (int i = 0; i <= 40; i++) spare[i] = player.getInventory().getItem(i).getCount();
        Map<Integer, ItemStack> out = new LinkedHashMap<>();
        kit.forEach((slot, want) -> {
            int need = want.getCount();
            for (int i = 0; i <= 40 && need > 0; i++) {
                if (!matches(player.getInventory().getItem(i), want)) continue;
                int used = Math.min(need, spare[i]);
                spare[i] -= used;
                need -= used;
            }
            if (need > 0) out.put(slot, want.copyWithCount(need));
        });
        return out;
    }

    // ---- taking items ----

    /** Queues the clicks for one item transfer. False if nothing here is useful. */
    private boolean planTake(LocalPlayer player) {
        var menu = player.containerMenu;
        if (!menu.getCarried().isEmpty()) return false;
        int size = menu.slots.size() - 36;
        var needed = new ArrayList<>(missing(player).entrySet());
        // Items matching the last one go first, so identical items move together.
        needed.sort(Comparator.comparingInt(e -> last != null && matches(e.getValue(), last) ? 0 : 1));
        for (var e : needed) {
            ItemStack want = e.getValue();
            for (int src = 0; src < size; src++) {
                ItemStack found = menu.getSlot(src).getItem();
                if (!matches(found, want)) continue;
                int dst = destination(player, e.getKey(), found);
                if (dst < 0) continue;
                ItemStack there = player.getInventory().getItem(dst);
                int n = Math.min(want.getCount(), Math.min(found.getCount(), found.getMaxStackSize() - there.getCount()));
                int dstSlot = size + (dst < 9 ? 27 + dst : dst - 9);
                clicks.add(new Click(src, 0, ClickType.PICKUP));
                if (n == found.getCount()) {
                    clicks.add(new Click(dstSlot, 0, ClickType.PICKUP));
                } else {
                    for (int i = 0; i < n; i++) clicks.add(new Click(dstSlot, 1, ClickType.PICKUP));
                    clicks.add(new Click(src, 0, ClickType.PICKUP)); // put the rest back
                }
                if (last != null && !matches(want, last)) wait = ITEM_DELAY;
                last = want;
                return true;
            }
        }
        return false;
    }

    /** Best main-inventory slot (0-35) for this item, or -1 if there is no room. */
    private int destination(LocalPlayer player, int preferred, ItemStack item) {
        if (preferred < 36 && fits(player.getInventory().getItem(preferred), item)) return preferred;
        for (int i = 0; i < 36; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (!s.isEmpty() && fits(s, item)) return i;
        }
        for (int i = 0; i < 36; i++) if (!kit.containsKey(i) && player.getInventory().getItem(i).isEmpty()) return i;
        for (int i = 0; i < 36; i++) if (player.getInventory().getItem(i).isEmpty()) return i;
        return -1;
    }

    private static boolean fits(ItemStack there, ItemStack item) {
        return there.isEmpty()
                || (ItemStack.isSameItemSameComponents(there, item) && there.getCount() < there.getMaxStackSize());
    }

    // ---- arranging into the saved layout, including armor and offhand ----

    private static int inventorySlot(int i) {
        if (i < 9) return 36 + i;
        if (i < 36) return i;
        if (i < 40) return 44 - i; // 36..39 (boots..helmet) -> 8..5
        return 45;                 // offhand
    }

    private boolean planArrange(LocalPlayer player) {
        var inv = player.getInventory();
        if (!player.inventoryMenu.getCarried().isEmpty()) return false;
        for (var e : kit.entrySet()) {
            int to = e.getKey();
            if (matches(inv.getItem(to), e.getValue())) continue;
            for (int from = 0; from <= 40; from++) {
                ItemStack s = inv.getItem(from);
                if (!matches(s, e.getValue())) continue;
                ItemStack own = kit.get(from);
                if (own != null && matches(s, own)) continue; // already where it belongs
                clicks.add(new Click(inventorySlot(from), 0, ClickType.PICKUP));
                clicks.add(new Click(inventorySlot(to), 0, ClickType.PICKUP));
                clicks.add(new Click(inventorySlot(from), 0, ClickType.PICKUP));
                return true;
            }
        }
        return false;
    }

    // ---- helpers ----

    private void click(Minecraft mc) {
        Click c = clicks.poll();
        mc.gameMode.handleInventoryMouseClick(mc.player.containerMenu.containerId, c.slot(), c.button(), c.type(), mc.player);
        wait = CLICK_DELAY;
    }

    private void finish(Minecraft mc) {
        var lacking = missing(mc.player);
        if (lacking.isEmpty()) { stop(mc, "Kit complete"); return; }
        StringJoiner list = new StringJoiner(", ");
        lacking.values().forEach(s -> list.add(s.getCount() + "x " + s.getHoverName().getString()));
        state = State.IDLE;
        mc.player.displayClientMessage(Component.literal("[AutoKit] Still missing: " + list), false);
    }

    private void stop(Minecraft mc, String message) {
        clicks.clear();
        state = State.IDLE;
        say(mc, message);
    }

    private void enter(State next) {
        state = next;
        aiming = false;
        age = 0;
    }

    private static void say(Minecraft mc, String message) {
        mc.player.displayClientMessage(Component.literal("[AutoKit] " + message), true);
    }
}
