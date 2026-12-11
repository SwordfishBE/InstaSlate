package net.instaslate;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.impl.game.minecraft.McVersionLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;

public class ToolBoostTests {
    @GameTest
    public void snapshotCompatibilityBounds(GameTestHelper helper) throws Exception {
        var dependency = FabricLoader.getInstance().getModContainer(InstaSlate.MOD_ID).orElseThrow()
                .getMetadata().getDependencies().stream()
                .filter(value -> value.getModId().equals("minecraft")).findFirst().orElseThrow();
        for (String id : List.of("26.4-snapshot-6", "26.4-snapshot-7", "26.4-snapshot-10",
                "26.4-pre-1", "26.4-rc-1", "26.4", "26.4.1-rc-1", "26.4.1")) {
            Version normalized = Version.parse(McVersionLookup.normalizeVersion(id, McVersionLookup.getRelease(id)));
            helper.assertTrue(dependency.matches(normalized), "Metadata must accept " + id);
        }
        for (String id : List.of("26.3", "26.4-snapshot-5", "26.4.2", "26.5-snapshot-1", "26.5")) {
            Version normalized = Version.parse(McVersionLookup.normalizeVersion(id, McVersionLookup.getRelease(id)));
            helper.assertFalse(dependency.matches(normalized), "Metadata must reject " + id);
        }
        helper.assertTrue(UpdateChecker.currentMinecraftVersion().orElseThrow()
                        .equals(System.getProperty("instaslate.test.minecraftVersion")),
                "Modrinth must receive the raw snapshot ID, not Loader's normalized alpha version");
        helper.succeed();
    }

    @GameTest
    public void creativePacketRoundTripsRestore(GameTestHelper helper) {
        for (int variant = 0; variant < 4; variant++) {
            ItemStack stack = customPickaxe();
            if (variant == 1) {
                CompoundTag custom = new CompoundTag();
                custom.putString("other_mod:value", "keep me");
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
            } else if (variant == 2) {
                stack.set(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
            } else if (variant == 3) {
                stack.remove(DataComponents.TOOL);
            }
            var original = stack.getComponentsPatch();
            for (int round = 0; round < 4; round++) {
                ToolBoosts.boost(stack);
                var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
                try {
                    ItemStack.STREAM_CODEC.encode(buffer, stack);
                    ItemStack client = ItemStack.STREAM_CODEC.decode(buffer);
                    helper.assertTrue(client.get(DataComponents.TOOL).equals(stack.get(DataComponents.TOOL)),
                            "Client must receive the active mining profile");
                    buffer.clear();
                    ServerboundSetCreativeModeSlotPacket.STREAM_CODEC.encode(buffer,
                            new ServerboundSetCreativeModeSlotPacket(36, client));
                    stack = ServerboundSetCreativeModeSlotPacket.STREAM_CODEC.decode(buffer).itemStack();
                } finally {
                    buffer.release();
                }
                helper.assertTrue(((TemporaryToolStack) (Object) stack).instaslate$getBoost() == null,
                        "Packet return must exercise recovery without transient Java state");
                var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
                var saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
                ItemStack loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
                helper.assertTrue(original.equals(loaded.getComponentsPatch()), "Creative return saves original profile and data");
                ToolBoosts.boost(stack);
                ToolBoosts.restore(stack);
                helper.assertTrue(original.equals(stack.getComponentsPatch()), "Creative round trip fully restores");
            }
        }
        helper.succeed();
    }

    @GameTest
    public void partialExternalEditsDoNotAccumulateRules(GameTestHelper helper) {
        ItemStack stack = customPickaxe();
        Tool original = stack.get(DataComponents.TOOL);
        Tool expected = original;
        for (int round = 0; round < 8; round++) {
            ToolBoosts.boost(stack);
            Tool active = stack.get(DataComponents.TOOL);
            helper.assertTrue(active.rules().size() == original.rules().size() + 1, "Only one temporary rule");
            Tool edited = new Tool(active.rules(), 4.0F + round, 5 + round, true);
            stack.set(DataComponents.TOOL, edited);
            expected = new Tool(original.rules(), edited.defaultMiningSpeed(), edited.damagePerBlock(), true);
            var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
            var saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
            ItemStack loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
            helper.assertTrue(expected.equals(loaded.get(DataComponents.TOOL)), "Saving preserves partial edits without boost");
        }
        ToolBoosts.restore(stack);
        helper.assertTrue(expected.equals(stack.get(DataComponents.TOOL)), "Restoring preserves partial edits without boost");
        helper.assertFalse(stack.has(DataComponents.CUSTOM_DATA), "Own metadata removed after restoration");
        helper.succeed();
    }

    @GameTest
    public void preservesCustomProfile(GameTestHelper helper) {
        ItemStack stack = customPickaxe();
        var original = stack.getComponentsPatch();
        float stoneSpeed = stack.getDestroySpeed(Blocks.STONE.defaultBlockState());
        ToolBoosts.boost(stack);
        Tool tool = stack.get(DataComponents.TOOL);
        helper.assertTrue(stack.getDestroySpeed(Blocks.DEEPSLATE.defaultBlockState()) >= 38.3F, "Deepslate speed");
        helper.assertTrue(stack.getDestroySpeed(Blocks.STONE.defaultBlockState()) == stoneSpeed, "Other block speed");
        helper.assertTrue(tool.damagePerBlock() == 3, "Custom durability cost");
        helper.assertFalse(stack.isCorrectToolForDrops(Blocks.DEEPSLATE.defaultBlockState()), "Custom drop denial");
        ToolBoosts.restore(stack);
        helper.assertTrue(original.equals(stack.getComponentsPatch()), "Exact original profile restored");
        helper.succeed();
    }

    @GameTest
    public void savedAndCopiedToolsRestore(GameTestHelper helper) {
        ItemStack stack = customPickaxe();
        var original = stack.getComponentsPatch();
        ToolBoosts.boost(stack);
        var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        ItemStack loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
        helper.assertTrue(original.equals(loaded.getComponentsPatch()), "Disk must contain original tool");
        helper.assertTrue(stack.getDestroySpeed(Blocks.DEEPSLATE.defaultBlockState()) >= 38.3F, "Saving keeps live boost");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            ItemStack.STREAM_CODEC.encode(buffer, stack);
            ItemStack received = ItemStack.STREAM_CODEC.decode(buffer);
            helper.assertTrue(received.get(DataComponents.TOOL).equals(stack.get(DataComponents.TOOL)),
                    "Vanilla network codec must retain the active boost");
        } finally {
            buffer.release();
        }
        ItemStack copied = stack.copyWithCount(1);
        ToolBoosts.restore(copied);
        helper.assertTrue(original.equals(copied.getComponentsPatch()), "Copy remembers original profile");
        helper.assertTrue(stack.getDestroySpeed(Blocks.DEEPSLATE.defaultBlockState()) >= 38.3F, "Copy restores independently");
        ToolBoosts.restore(stack);
        helper.succeed();
    }

    @GameTest
    public void droppedAndTransferredToolsRestore(GameTestHelper helper) {
        ItemStack stack = customPickaxe();
        var original = stack.getComponentsPatch();
        ToolBoosts.boost(stack);
        ItemStack dropped = stack.copy();
        ItemEntity entity = new ItemEntity(helper.getLevel(), 0, 10, 0, dropped);
        entity.tick();
        helper.assertTrue(original.equals(entity.getItem().getComponentsPatch()), "Dropped copy restores");
        ToolBoosts.restoreInactive(Set.of(stack));
        helper.assertTrue(stack.getDestroySpeed(Blocks.DEEPSLATE.defaultBlockState()) >= 38.3F, "Active tool stays boosted");
        ToolBoosts.restoreInactive(Set.of());
        helper.assertTrue(original.equals(stack.getComponentsPatch()), "Transferred tool restores outside inventory");
        helper.succeed();
    }

    @GameTest
    public void preservesNewExternalChanges(GameTestHelper helper) {
        ItemStack stack = customPickaxe();
        ToolBoosts.boost(stack);
        Tool replacement = new Tool(List.of(), 99.0F, 7, false);
        stack.set(DataComponents.TOOL, replacement);
        ToolBoosts.restore(stack);
        helper.assertTrue(replacement.equals(stack.get(DataComponents.TOOL)), "External edit must survive restoration");
        helper.succeed();
    }

    @GameTest
    public void efficiencyFiveAndHasteTwoStillInstamine(GameTestHelper helper) {
        var player = helper.makeMockServerPlayerInLevel();
        ItemStack stack = Items.NETHERITE_PICKAXE.getDefaultInstance();
        var efficiency = helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.EFFICIENCY);
        stack.enchant(efficiency, 5);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        helper.assertFalse(InstaSlate.shouldBoostMainHandTool(player, stack), "Haste is required");
        player.addEffect(new MobEffectInstance(MobEffects.HASTE, 200, 0));
        helper.assertFalse(InstaSlate.shouldBoostMainHandTool(player, stack), "Haste I is insufficient");
        player.addEffect(new MobEffectInstance(MobEffects.HASTE, 200, 1));
        helper.assertTrue(InstaSlate.shouldBoostMainHandTool(player, stack), "Efficiency V and Haste II qualify");
        ToolBoosts.boost(stack);
        // Mock equipment has no enchantment tick; supply Efficiency V's vanilla attribute value.
        player.getAttribute(Attributes.MINING_EFFICIENCY).setBaseValue(26.0);
        player.setOnGround(true);
        helper.assertTrue(player.getDestroySpeed(Blocks.DEEPSLATE.defaultBlockState()) >= 90.0F,
                "Deepslate hardness 3 needs speed 90 for one-tick mining");
        ItemStack custom = customPickaxe();
        custom.enchant(efficiency, 5);
        player.setItemInHand(InteractionHand.MAIN_HAND, custom);
        helper.assertTrue(InstaSlate.shouldBoostMainHandTool(player, custom), "Custom Netherite pickaxe also qualifies");
        ToolBoosts.boost(custom);
        helper.assertTrue(player.getDestroySpeed(Blocks.DEEPSLATE.defaultBlockState()) >= 300.0F,
                "Custom drop denial must still allow one-tick mining with the larger divisor");
        ToolBoosts.restore(custom);
        stack.remove(DataComponents.ENCHANTMENTS);
        stack.enchant(efficiency, 4);
        helper.assertFalse(InstaSlate.shouldBoostMainHandTool(player, stack), "Efficiency IV is insufficient");
        ToolBoosts.restore(stack);
        helper.succeed();
    }

    @GameTest
    public void legacyBoostIsCleanedUp(GameTestHelper helper) {
        ItemStack stack = Items.NETHERITE_PICKAXE.getDefaultInstance();
        Tool original = stack.get(DataComponents.TOOL);
        var rules = new ArrayList<Tool.Rule>();
        boolean inserted = false;
        for (var rule : original.rules()) {
            rules.add(rule);
            if (!inserted && rule.correctForDrops().filter(value -> !value).isPresent()) {
                rules.add(Tool.Rule.minesAndDrops(HolderSet.direct(Blocks.DEEPSLATE.builtInRegistryHolder()), 38.3F));
                inserted = true;
            }
        }
        if (!inserted) {
            rules.addFirst(Tool.Rule.minesAndDrops(HolderSet.direct(Blocks.DEEPSLATE.builtInRegistryHolder()), 38.3F));
        }
        stack.set(DataComponents.TOOL, new Tool(rules, original.defaultMiningSpeed(), original.damagePerBlock(),
                original.canDestroyBlocksInCreative()));
        var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        ItemStack loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
        helper.assertTrue(original.equals(loaded.get(DataComponents.TOOL)), "Legacy boost is not saved again");
        helper.assertTrue(ToolBoosts.restoreLegacy(stack), "Existing legacy boost is recognized");
        helper.assertTrue(original.equals(stack.get(DataComponents.TOOL)), "Legacy profile is restored");
        helper.succeed();
    }

    @GameTest
    public void missingToolAndTransmutedItemsRestore(GameTestHelper helper) {
        ItemStack missing = Items.NETHERITE_PICKAXE.getDefaultInstance();
        missing.remove(DataComponents.TOOL);
        ToolBoosts.boost(missing);
        ToolBoosts.restore(missing);
        helper.assertTrue(missing.get(DataComponents.TOOL) == null, "Removed tool stays removed after restoration");

        ItemStack ordinary = Items.NETHERITE_PICKAXE.getDefaultInstance();
        var original = ordinary.getComponentsPatch();
        ToolBoosts.boost(ordinary);
        ItemStack converted = ordinary.transmuteCopy(Items.DIAMOND_PICKAXE);
        helper.assertTrue(original.equals(ordinary.getComponentsPatch()), "Transmuting restores the source");
        helper.assertTrue(converted.get(DataComponents.TOOL).equals(Items.DIAMOND_PICKAXE.getDefaultInstance().get(DataComponents.TOOL)),
                "Target item uses its own default tool profile");
        helper.succeed();
    }

    private static ItemStack customPickaxe() {
        ItemStack stack = Items.NETHERITE_PICKAXE.getDefaultInstance();
        Tool tool = new Tool(List.of(
                Tool.Rule.deniesDrops(HolderSet.direct(Blocks.DEEPSLATE.builtInRegistryHolder())),
                Tool.Rule.overrideSpeed(HolderSet.direct(Blocks.STONE.builtInRegistryHolder()), 17.0F)),
                2.0F, 3, false);
        stack.set(DataComponents.TOOL, tool);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Custom test pickaxe"));
        return stack;
    }
}
