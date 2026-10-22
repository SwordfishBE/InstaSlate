package net.instaslate;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.instaslate.config.InstaSlateConfig;
import net.instaslate.config.InstaSlateConfigManager;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public class InstaSlate implements ModInitializer {

    public static final String MOD_ID = "instaslate";
    public static final String MOD_NAME = FabricLoader.getInstance()
            .getModContainer(MOD_ID)
            .map(container -> container.getMetadata().getName())
            .orElse("InstaSlate");
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static InstaSlateConfigManager configManager;
    private static volatile InstaSlateConfig config;

    @Override
    public void onInitialize() {
        configManager = new InstaSlateConfigManager();
        config = configManager.load();
        ServerTickEvents.END_SERVER_TICK.register(InstaSlate::updateBoostedTools);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> ToolBoosts.restoreAll());

        LOGGER.info("{} Mod initialized. Version: {}", getLogPrefix(), getModVersion());
        UpdateChecker.checkForUpdates();
    }

    public static InstaSlateConfig getConfig() {
        return config;
    }

    public static InstaSlateConfig loadConfigForEditing() {
        InstaSlateConfig editableConfig = new InstaSlateConfig();
        editableConfig.setEnabled(config.isEnabled());
        return editableConfig;
    }

    public static void applyEditedConfig(InstaSlateConfig editedConfig) {
        editedConfig.validate();
        configManager.save(editedConfig);
        config = editedConfig;
        LOGGER.debug("{} Config updated: enabled={}", getLogPrefix(), config.isEnabled());
    }

    public static String getLogPrefix() {
        return "[" + MOD_NAME + "]";
    }

    public static String getModVersion() {
        return FabricLoader.getInstance()
                .getModContainer(MOD_ID)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    private static void updateBoostedTools(MinecraftServer server) {
        Set<ItemStack> active = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ItemStack stack = player.getMainHandItem();
            ToolBoosts.restoreLegacy(stack);
            if (shouldBoostMainHandTool(player, stack)) {
                active.add(stack);
            }
        }
        ToolBoosts.restoreInactive(active);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            updateBoostedMainHandTool(player, active);
        }
    }

    private static void updateBoostedMainHandTool(ServerPlayer player, Set<ItemStack> active) {
        Inventory inventory = player.getInventory();
        ItemStack mainHandStack = player.getMainHandItem();
        boolean changed = active.contains(mainHandStack) && ToolBoosts.boost(mainHandStack);

        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!active.contains(stack)) {
                changed |= ToolBoosts.restore(stack);
            }
        }
        if (player.containerMenu != player.inventoryMenu) {
            for (var slot : player.containerMenu.slots) {
                ItemStack stack = slot.getItem();
                if (!active.contains(stack) && ToolBoosts.restore(stack)) {
                    slot.setChanged();
                    changed = true;
                }
            }
        }
        changed |= ToolBoosts.restore(player.containerMenu.getCarried());
        if (changed) {
            inventory.setChanged();
        }
        // Also sync profiles restored by restoreInactive, including a transferred tool.
        player.containerMenu.broadcastChanges();
    }

    static boolean shouldBoostMainHandTool(Player player, ItemStack mainHandStack) {
        if (!config.isEnabled() || !mainHandStack.is(Items.NETHERITE_PICKAXE)) {
            return false;
        }

        HolderGetter<Enchantment> enchantments = player.level()
                .registryAccess()
                .lookupOrThrow(Registries.ENCHANTMENT);

        int efficiencyLevel = EnchantmentHelper.getItemEnchantmentLevel(
                enchantments.getOrThrow(Enchantments.EFFICIENCY),
                mainHandStack
        );

        if (efficiencyLevel < 5) {
            return false;
        }

        MobEffectInstance haste = player.getEffect(MobEffects.HASTE);
        return haste != null && haste.getAmplifier() >= 1;
    }

}
