
package com.hiro.automilk;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.passive.CowEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class AutoMilkClient implements ClientModInitializer {
    private static final double SEARCH_RANGE = 16.0;
    private static final double INTERACT_RANGE = 3.0;
    private static final int REQUIRED_CLICKS = 5;
    private static final int COW_COOLDOWN_TICKS = 20 * 25;

    private static final Set<Item> GREEN_ITEMS = Set.of(
            Items.GREEN_STAINED_GLASS,
            Items.GREEN_STAINED_GLASS_PANE,
            Items.LIME_STAINED_GLASS,
            Items.LIME_STAINED_GLASS_PANE
    );

    private final Map<UUID, Long> cowCooldowns = new HashMap<>();

    private KeyBinding toggleKey;
    private boolean active;
    private boolean minigameStarted;
    private int greenClicks;
    private int clickCooldown;
    private int guiWaitTicks;

    private CowEntity targetCow;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding(
                        "key.automilk.toggle",
                        InputUtil.Type.KEYSYM,
                        GLFW.GLFW_KEY_G,
                        KeyBinding.Category.MISC
                )
        );

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        while (toggleKey.wasPressed()) {
            if (active) stop(client, "OFF");
            else start(client);
        }

        if (!active || client.player == null || client.world == null) return;

        long now = client.world.getTime();

        cowCooldowns.entrySet().removeIf(
                entry -> now >= entry.getValue()
        );

        if (clickCooldown > 0) clickCooldown--;

        if (!minigameStarted) {
            findOrApproachCow(client);
            return;
        }

        if (client.currentScreen == null ||
                client.player.currentScreenHandler == null) {
            if (++guiWaitTicks > 80) {
                skipCurrentCow(client, "GUI tidak tersedia.");
            }
            return;
        }

        guiWaitTicks = 0;

        if (greenClicks >= REQUIRED_CLICKS) {
            finishCow(client);
            return;
        }

        if (clickCooldown == 0 && client.interactionManager != null) {
            Slot greenSlot = findGreenSlot(
                    client.player.currentScreenHandler
            );

            if (greenSlot != null) {
                client.interactionManager.clickSlot(
                        client.player.currentScreenHandler.syncId,
                        greenSlot.id,
                        0,
                        SlotActionType.PICKUP,
                        client.player
                );

                greenClicks++;
                clickCooldown = 6;

                message(client, "Kaca hijau " +
                        greenClicks + "/" + REQUIRED_CLICKS);
            }
        }
    }

    private void start(MinecraftClient client) {
        if (client.player == null || client.world == null) return;

        active = true;
        resetCycle();

        message(client, "ON - mencari sapi...");
    }

    private void stop(MinecraftClient client, String state) {
        active = false;
        resetCycle();

        if (client.options != null) {
            client.options.forwardKey.setPressed(false);
        }

        message(client, "Auto Milk " + state);
    }

    private void finishCow(MinecraftClient client) {
        if (targetCow != null && client.world != null) {
            cowCooldowns.put(
                    targetCow.getUuid(),
                    client.world.getTime() + COW_COOLDOWN_TICKS
            );
        }

        if (client.currentScreen != null) {
            client.setScreen(null);
        }

        resetCycle();
        message(client, "Sapi selesai. Mencari sapi berikutnya...");
    }

    private void skipCurrentCow(MinecraftClient client, String reason) {
        if (targetCow != null && client.world != null) {
            cowCooldowns.put(
                    targetCow.getUuid(),
                    client.world.getTime() + 40
            );
        }

        if (client.currentScreen != null) {
            client.setScreen(null);
        }

        resetCycle();
        message(client, reason + " Mencari sapi lain...");
    }

    private void resetCycle() {
        targetCow = null;
        minigameStarted = false;
        greenClicks = 0;
        clickCooldown = 0;
        guiWaitTicks = 0;
    }

    private void findOrApproachCow(MinecraftClient client) {
        var player = client.player;
        if (player == null || client.world == null) return;

        if (targetCow == null || !targetCow.isAlive()) {
            Box area = player.getBoundingBox().expand(SEARCH_RANGE);

            targetCow = client.world.getEntitiesByClass(
                    CowEntity.class,
                    area,
                    cow -> cow.isAlive()
                            && !cowCooldowns.containsKey(cow.getUuid())
            ).stream()
                    .min(Comparator.comparingDouble(
                            player::squaredDistanceTo
                    ))
                    .orElse(null);
        }

        if (targetCow == null) {
            player.setSprinting(false);
            client.options.forwardKey.setPressed(false);
            return;
        }

        if (player.distanceTo(targetCow) > INTERACT_RANGE) {
            faceEntity(
                    player.getEyePos(),
                    targetCow.getBoundingBox().getCenter(),
                    player
            );

            client.options.forwardKey.setPressed(true);
        } else {
            client.options.forwardKey.setPressed(false);

            if (client.interactionManager != null) {
                client.interactionManager.interactEntity(
                        player,
                        targetCow,
                        Hand.MAIN_HAND
                );

                minigameStarted = true;
                guiWaitTicks = 0;
            }
        }
    }

    private void faceEntity(
            Vec3d from,
            Vec3d to,
            net.minecraft.entity.player.PlayerEntity player
    ) {
        Vec3d d = to.subtract(from);
        double horizontal = Math.sqrt(d.x * d.x + d.z * d.z);

        float yaw = (float) (
                MathHelper.atan2(d.z, d.x) * 180.0 / Math.PI
        ) - 90.0F;

        float pitch = (float) (
                -MathHelper.atan2(d.y, horizontal) * 180.0 / Math.PI
        );

        player.setYaw(yaw);
        player.setPitch(MathHelper.clamp(pitch, -35.0F, 35.0F));
    }

    private Slot findGreenSlot(ScreenHandler handler) {
        for (Slot slot : handler.slots) {
            ItemStack stack = slot.getStack();

            if (!stack.isEmpty() &&
                    GREEN_ITEMS.contains(stack.getItem())) {
                return slot;
            }
        }

        return null;
    }

    private void message(MinecraftClient client, String msg) {
        if (client.player != null) {
            client.player.sendMessage(
                    net.minecraft.text.Text.literal(
                            "[AutoMilk] " + msg
                    ),
                    true
            );
        }
    }
}
