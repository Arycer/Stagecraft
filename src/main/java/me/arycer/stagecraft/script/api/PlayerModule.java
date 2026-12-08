package me.arycer.stagecraft.script.api;

import me.arycer.stagecraft.script.ScriptContext;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import static me.arycer.stagecraft.script.api.StageModule.function;

/**
 * {@code player}, {@code inventory}, {@code tab_list}, {@code fly}, {@code use}, {@code attack}, {@code sneak},
 * {@code set_input} and the raw interaction packets {@code interact_entity_packet} / {@code interact_block_packet}.
 */
public final class PlayerModule implements StageModule {
    /** {@code stage.player().vehicle_id} / {@code vehicle_type} when the player is not riding anything. */
    static final int NOT_MOUNTED_ID = -1;
    static final String NOT_MOUNTED_TYPE = "none";

    @Override
    public void install(LuaTable stage, ScriptContext context) {
        stage.set("player", function(a -> context.onClientGet(() -> player(context.client()))));
        stage.set("inventory", function(a -> context.onClientGet(() -> inventory(context.client()))));
        stage.set("tab_list", function(a -> context.onClientGet(() -> tabList(context.client()))));
        stage.set("target", function(a -> context.onClientGet(() -> LuaValue.valueOf(describe(context.client().crosshairTarget)))));
        stage.set("use", function(a -> {
            context.onClient(() -> use(context.client()));
            return LuaValue.NIL;
        }));
        stage.set("attack", function(a -> {
            context.onClient(() -> attack(context.client()));
            return LuaValue.NIL;
        }));
        // Keys held by this run; released when the run ends, whatever its result. Touched on the client thread only.
        HeldInputs inputs = new HeldInputs((input, pressed) -> {
            var client = context.client();
            if (client != null) input.binding(client.options).setPressed(pressed);
        });
        context.onFinish(() -> {
            var client = context.client();
            if (client == null) return;
            if (client.isOnThread()) inputs.releaseAll(); else client.execute(inputs::releaseAll);
        });
        stage.set("sneak", function(a -> {
            boolean sneaking = a.optboolean(1, true);
            // The sneak key itself: the player's input reads it every tick and tells the server. Opening a screen
            // releases every key, like the real keyboard.
            context.onClient(() -> inputs.set(GameInput.SNEAK, sneaking));
            return LuaValue.NIL;
        }));
        stage.set("set_input", function(a -> {
            // Validated before touching the client so a typo fails fast with the list of valid names.
            GameInput input;
            try { input = GameInput.parse(a.checkjstring(1)); }
            catch (IllegalArgumentException error) { throw new org.luaj.vm2.LuaError(error.getMessage()); }
            boolean pressed = a.optboolean(2, true);
            context.onClient(() -> {
                if (context.client().player == null) throw new IllegalStateException("Not connected");
                inputs.set(input, pressed);
            });
            return LuaValue.NIL;
        }));
        stage.set("interact_entity_packet", function(a -> {
            boolean at = a.optboolean(1, false);
            context.onClient(() -> interactEntityPacket(context.client(), at));
            return LuaValue.NIL;
        }));
        stage.set("interact_block_packet", function(a -> {
            context.onClient(() -> interactBlockPacket(context.client()));
            return LuaValue.NIL;
        }));
        stage.set("fly", function(a -> {
            boolean flying = a.optboolean(1, true);
            context.onClient(() -> {
                var player = context.client().player;
                if (player == null || !player.getAbilities().allowFlying) throw new IllegalStateException("This player is not allowed to fly");
                player.getAbilities().flying = flying;
                player.sendAbilitiesUpdate();
            });
            return LuaValue.NIL;
        }));
    }

    /** Right-click in the world with the main hand: entity, block, then item use (like {@code doItemUse}). */
    private static void use(MinecraftClient client) {
        var player = client.player;
        if (player == null || client.interactionManager == null) throw new IllegalStateException("Not connected");
        HitResult hit = client.crosshairTarget;
        if (hit instanceof EntityHitResult entityHit) {
            // Fabric fires UseEntityCallback from MinecraftClient.doItemUse, before the interaction manager; mods
            // that open a screen on right-click (quest givers, shops) listen there, so it is fired here too.
            var callback = UseEntityCallback.EVENT.invoker().interact(player, player.getWorld(), Hand.MAIN_HAND, entityHit.getEntity(), entityHit);
            if (callback != ActionResult.PASS) {
                if (callback.isAccepted() && client.getNetworkHandler() != null) {
                    Vec3d offset = entityHit.getPos().subtract(entityHit.getEntity().getPos());
                    client.getNetworkHandler().sendPacket(PlayerInteractEntityC2SPacket.interactAt(entityHit.getEntity(), player.isSneaking(), Hand.MAIN_HAND, offset));
                }
                if (callback.shouldSwingHand()) player.swingHand(Hand.MAIN_HAND);
                return;
            }
            var result = client.interactionManager.interactEntityAtLocation(player, entityHit.getEntity(), entityHit, Hand.MAIN_HAND);
            if (!result.isAccepted()) result = client.interactionManager.interactEntity(player, entityHit.getEntity(), Hand.MAIN_HAND);
            if (result.isAccepted()) {
                if (result.shouldSwingHand()) player.swingHand(Hand.MAIN_HAND);
                return;
            }
        }
        if (hit instanceof BlockHitResult blockHit) {
            var result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, blockHit);
            if (result.isAccepted()) {
                if (result.shouldSwingHand()) player.swingHand(Hand.MAIN_HAND);
                return;
            }
        }
        var result = client.interactionManager.interactItem(player, Hand.MAIN_HAND);
        if (!result.isAccepted()) throw new IllegalStateException("Nothing was used (crosshair=" + describe(hit) + ")");
        if (result.shouldSwingHand()) player.swingHand(Hand.MAIN_HAND);
    }

    /**
     * Test helper: sends the vanilla entity-interaction C2S packet for the entity under the crosshair, whatever the
     * local prediction says. It does not call {@code UseEntityCallback} or the interaction manager, so client-side
     * mod logic does not run; only the server sees the interaction.
     */
    private static void interactEntityPacket(MinecraftClient client, boolean at) {
        var player = client.player;
        var handler = client.getNetworkHandler();
        if (player == null || handler == null) throw new IllegalStateException("Not connected");
        if (!(client.crosshairTarget instanceof EntityHitResult entityHit))
            throw new IllegalStateException("No entity under the crosshair (crosshair=" + describe(client.crosshairTarget) + ")");
        Entity entity = entityHit.getEntity();
        handler.sendPacket(at
                ? PlayerInteractEntityC2SPacket.interactAt(entity, player.isSneaking(), Hand.MAIN_HAND, entityHit.getPos().subtract(entity.getPos()))
                : PlayerInteractEntityC2SPacket.interact(entity, player.isSneaking(), Hand.MAIN_HAND));
    }

    /**
     * Test helper: sends {@code PlayerInteractBlockC2SPacket} for the block under the crosshair with a valid
     * sequence number. It goes through {@code ClientPlayerInteractionManager#interactBlock}, which syncs the selected
     * slot, predicts locally, allocates the sequence and always sends the packet (unless the block is outside the
     * world border); the local result is ignored, so the server sees the interaction even when the client predicts a failure.
     */
    private static void interactBlockPacket(MinecraftClient client) {
        var player = client.player;
        if (player == null || client.getNetworkHandler() == null || client.interactionManager == null || client.world == null)
            throw new IllegalStateException("Not connected");
        if (!(client.crosshairTarget instanceof BlockHitResult blockHit) || blockHit.getType() == HitResult.Type.MISS)
            throw new IllegalStateException("No block under the crosshair (crosshair=" + describe(client.crosshairTarget) + ")");
        if (!client.world.getWorldBorder().contains(blockHit.getBlockPos()))
            throw new IllegalStateException("Block " + blockHit.getBlockPos().toShortString() + " is outside the world border: the client would not send the packet");
        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, blockHit);
    }

    /** Left-click attack on the entity under the crosshair (like {@code doAttack}). */
    private static void attack(MinecraftClient client) {
        var player = client.player;
        if (player == null || client.interactionManager == null) throw new IllegalStateException("Not connected");
        if (client.crosshairTarget instanceof EntityHitResult entityHit) {
            client.interactionManager.attackEntity(player, entityHit.getEntity());
            player.swingHand(Hand.MAIN_HAND);
        } else {
            throw new IllegalStateException("No entity under the crosshair (crosshair=" + describe(client.crosshairTarget) + ")");
        }
    }

    private static String describe(HitResult hit) {
        if (hit == null) return "null";
        if (hit.getType() == HitResult.Type.MISS) return "MISS at " + hit.getPos().toString();
        if (hit instanceof EntityHitResult entityHit) return "entity " + entityHit.getEntity().getName().getString();
        if (hit instanceof BlockHitResult blockHit) return "block " + blockHit.getBlockPos().toShortString() + " " + blockHit.getSide();
        return hit.getType().name();
    }

    private static LuaValue player(MinecraftClient client) {
        var player = client.player;
        if (player == null || client.world == null) throw new IllegalStateException("Not connected");
        LuaTable table = new LuaTable();
        table.set("name", player.getGameProfile().getName());
        table.set("x", player.getX());
        table.set("y", player.getY());
        table.set("z", player.getZ());
        table.set("yaw", player.getYaw());
        table.set("pitch", player.getPitch());
        table.set("dimension", client.world.getRegistryKey().getValue().toString());
        table.set("gamemode", client.interactionManager == null || client.interactionManager.getCurrentGameMode() == null
                ? "unknown" : client.interactionManager.getCurrentGameMode().getName());
        table.set("health", player.getHealth());
        table.set("food", player.getHungerManager().getFoodLevel());
        table.set("flying", LuaValue.valueOf(player.getAbilities().flying));
        table.set("on_ground", LuaValue.valueOf(player.isOnGround()));
        table.set("selected_slot", player.getInventory().selectedSlot);
        Entity vehicle = player.getVehicle();
        table.set("mounted", LuaValue.valueOf(vehicle != null));
        table.set("vehicle_id", vehicle == null ? NOT_MOUNTED_ID : vehicle.getId());
        table.set("vehicle_type", vehicle == null ? NOT_MOUNTED_TYPE : Registries.ENTITY_TYPE.getId(vehicle.getType()).toString());
        if (vehicle != null) table.set("vehicle_uuid", vehicle.getUuidAsString());
        return table;
    }

    /** Non-empty slots as {@code {slot=…, id=…, count=…}}, in slot order (vanilla inventory indices). */
    private static LuaValue inventory(MinecraftClient client) {
        var player = client.player;
        if (player == null) throw new IllegalStateException("Not connected");
        LuaTable list = new LuaTable();
        var inventory = player.getInventory();
        int n = 0;
        for (int slot = 0; slot < inventory.size(); slot++) {
            ItemStack stack = inventory.getStack(slot);
            if (stack.isEmpty()) continue;
            LuaTable item = new LuaTable();
            item.set("slot", slot);
            item.set("id", Registries.ITEM.getId(stack.getItem()).toString());
            item.set("count", stack.getCount());
            list.set(++n, item);
        }
        return list;
    }

    /**
     * The tab list as the client would draw it now, sorted by name: {@code {name, uuid, text, display}}. {@code text} is
     * the drawn name (with what mods add to it); {@code display}, the name the server sent, or nil.
     */
    private static LuaValue tabList(MinecraftClient client) {
        var handler = client.getNetworkHandler();
        if (handler == null) throw new IllegalStateException("Not connected");
        var entries = new java.util.ArrayList<>(handler.getPlayerList());
        entries.sort(java.util.Comparator.comparing(entry -> entry.getProfile().getName(), String.CASE_INSENSITIVE_ORDER));
        LuaTable list = new LuaTable();
        int n = 0;
        for (var entry : entries) {
            LuaTable row = new LuaTable();
            row.set("name", entry.getProfile().getName());
            row.set("uuid", entry.getProfile().getId().toString());
            row.set("text", client.inGameHud.getPlayerListHud().getPlayerName(entry).getString());
            if (entry.getDisplayName() != null) row.set("display", entry.getDisplayName().getString());
            list.set(++n, row);
        }
        return list;
    }
}
