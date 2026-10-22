package net.instaslate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.Objects;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;

public final class ToolBoosts {
    private static final float MINING_SPEED = 38.3F;
    private static final String MARKER_KEY = "instaslate:temporary_tool";
    private static final Set<ItemStack> TRACKED = Collections.newSetFromMap(new WeakHashMap<>());
    private static Tool legacyTool;

    private ToolBoosts() {
    }

    public record Marker(boolean missingTool, boolean hadCustomData, float speed) {
        Tool.Rule rule() {
            return Tool.Rule.overrideSpeed(HolderSet.direct(Blocks.DEEPSLATE.builtInRegistryHolder()), speed);
        }
    }

    public record State(Tool original, Tool boosted, Marker marker) {
    }

    public static boolean boost(ItemStack stack) {
        TemporaryToolStack temporary = (TemporaryToolStack) (Object) stack;
        State state = temporary.instaslate$getBoost();
        Tool current = stack.get(DataComponents.TOOL);
        if (state != null && state.boosted().equals(current)) {
            TRACKED.add(stack);
            return writeMarker(stack, state.marker());
        }

        // Rebase on the external edit after removing our previous rule, including packet round trips.
        restore(stack);
        current = stack.get(DataComponents.TOOL);

        Tool source = current != null ? current : Items.NETHERITE_PICKAXE.getDefaultInstance().get(DataComponents.TOOL);
        if (source == null) {
            return false;
        }
        ArrayList<Tool.Rule> rules = new ArrayList<>();
        // Minecraft uses a larger mining divisor when a custom tool denies drops.
        float requiredSpeed = source.isCorrectForDrops(Blocks.DEEPSLATE.defaultBlockState()) ? MINING_SPEED : 188.3F;
        // Override only speed: existing drop rules and durability costs remain authoritative.
        Marker marker = new Marker(current == null, stack.has(DataComponents.CUSTOM_DATA),
                Math.max(requiredSpeed, source.getMiningSpeed(Blocks.DEEPSLATE.defaultBlockState())));
        rules.add(marker.rule());
        rules.addAll(source.rules());
        Tool boosted = new Tool(rules, source.defaultMiningSpeed(), source.damagePerBlock(),
                source.canDestroyBlocksInCreative());
        temporary.instaslate$setBoost(new State(current, boosted, marker));
        stack.set(DataComponents.TOOL, boosted);
        writeMarker(stack, marker);
        TRACKED.add(stack);
        return true;
    }

    public static boolean restore(ItemStack stack) {
        TemporaryToolStack temporary = (TemporaryToolStack) (Object) stack;
        State state = temporary.instaslate$getBoost();
        Marker marker = state != null ? state.marker() : readMarker(stack);
        if (marker == null) {
            return restoreLegacy(stack);
        }
        temporary.instaslate$setBoost(null);
        Tool current = stack.get(DataComponents.TOOL);
        Tool restored = state != null && state.boosted().equals(current)
                ? state.original() : withoutBoostRule(current, marker);
        boolean changed = !Objects.equals(current, restored);
        if (changed) {
            if (restored == null) {
                stack.remove(DataComponents.TOOL);
            } else {
                stack.set(DataComponents.TOOL, restored);
            }
        }
        return clearMarker(stack, marker) || changed;
    }

    private static Tool withoutBoostRule(Tool current, Marker marker) {
        if (current == null) {
            return null;
        }
        ArrayList<Tool.Rule> rules = new ArrayList<>(current.rules());
        if (!rules.remove(marker.rule())) {
            return current;
        }
        Tool restored = new Tool(rules, current.defaultMiningSpeed(), current.damagePerBlock(),
                current.canDestroyBlocksInCreative());
        Tool defaultTool = Items.NETHERITE_PICKAXE.getDefaultInstance().get(DataComponents.TOOL);
        return marker.missingTool() && restored.equals(defaultTool) ? null : restored;
    }

    private static Marker readMarker(ItemStack stack) {
        if (!stack.is(Items.NETHERITE_PICKAXE)) {
            return null;
        }
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null) {
            return null;
        }
        CompoundTag tag = custom.copyTag().getCompoundOrEmpty(MARKER_KEY);
        float speed = tag.getFloatOr("speed", 0.0F);
        if (tag.getIntOr("version", 0) != 1 || !Float.isFinite(speed) || speed <= 0.0F) {
            return null;
        }
        return new Marker(tag.getBooleanOr("missing_tool", false), tag.getBooleanOr("had_custom_data", false), speed);
    }

    private static boolean writeMarker(ItemStack stack, Marker marker) {
        if (marker.equals(readMarker(stack))) {
            return false;
        }
        CompoundTag tag = new CompoundTag();
        tag.putInt("version", 1);
        tag.putBoolean("missing_tool", marker.missingTool());
        tag.putBoolean("had_custom_data", marker.hadCustomData());
        tag.putFloat("speed", marker.speed());
        CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.put(MARKER_KEY, tag));
        return true;
    }

    private static boolean clearMarker(ItemStack stack, Marker marker) {
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null) {
            return false;
        }
        CompoundTag tag = custom.copyTag();
        if (tag.remove(MARKER_KEY) == null) {
            return false;
        }
        if (tag.isEmpty() && !marker.hadCustomData()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        return true;
    }

    public static void restoreInactive(Set<ItemStack> active) {
        TRACKED.removeIf(stack -> {
            if (active.contains(stack)) {
                return false;
            }
            restore(stack);
            return true;
        });
    }

    public static void restoreAll() {
        TRACKED.forEach(ToolBoosts::restore);
        TRACKED.clear();
    }

    public static void copyState(ItemStack source, ItemStack target) {
        if (!target.isEmpty()) {
            ((TemporaryToolStack) (Object) target).instaslate$setBoost(
                    ((TemporaryToolStack) (Object) source).instaslate$getBoost());
        }
    }

    public static DataComponentPatch persistentPatch(ItemStack stack, DataComponentPatch patch) {
        State state = ((TemporaryToolStack) (Object) stack).instaslate$getBoost();
        if (state == null && readMarker(stack) == null && !isLegacy(stack)) {
            return patch;
        }
        // Save a restored copy. Network codecs still see the live, boosted component.
        ItemStack saved = stack.copy();
        restore(saved);
        return saved.getComponentsPatch();
    }

    public static boolean restoreLegacy(ItemStack stack) {
        if (!isLegacy(stack)) {
            return false;
        }
        stack.set(DataComponents.TOOL, Items.NETHERITE_PICKAXE.getDefaultInstance().get(DataComponents.TOOL));
        return true;
    }

    private static boolean isLegacy(ItemStack stack) {
        if (!stack.is(Items.NETHERITE_PICKAXE)) {
            return false;
        }
        if (legacyTool == null) {
            Tool original = Items.NETHERITE_PICKAXE.getDefaultInstance().get(DataComponents.TOOL);
            if (original == null) {
                return false;
            }
            ArrayList<Tool.Rule> rules = new ArrayList<>();
            boolean inserted = false;
            for (Tool.Rule rule : original.rules()) {
                rules.add(rule);
                if (!inserted && rule.correctForDrops().filter(value -> !value).isPresent()) {
                    rules.add(Tool.Rule.minesAndDrops(HolderSet.direct(Blocks.DEEPSLATE.builtInRegistryHolder()), MINING_SPEED));
                    inserted = true;
                }
            }
            if (!inserted) {
                rules.add(0, Tool.Rule.minesAndDrops(HolderSet.direct(Blocks.DEEPSLATE.builtInRegistryHolder()), MINING_SPEED));
            }
            legacyTool = new Tool(rules, original.defaultMiningSpeed(), original.damagePerBlock(),
                    original.canDestroyBlocksInCreative());
        }
        return legacyTool.equals(stack.get(DataComponents.TOOL));
    }
}
