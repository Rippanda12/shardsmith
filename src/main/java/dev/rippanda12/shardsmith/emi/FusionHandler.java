package dev.rippanda12.shardsmith.emi;

import dev.emi.emi.api.recipe.EmiPlayerInventory;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.handler.EmiCraftContext;
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler;
import dev.emi.emi.api.stack.EmiStack;
import dev.rippanda12.shardsmith.FusionFill;
import dev.rippanda12.shardsmith.Shardsmith;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

/** EMI "+" on a fusion recipe: fills the Fusion Box when it's open, otherwise opens the planner for that shard. */
public class FusionHandler<T extends AbstractContainerMenu> implements EmiRecipeHandler<T> {

    @Override
    public EmiPlayerInventory getInventory(AbstractContainerScreen<T> screen) {
        return new EmiPlayerInventory(List.of());
    }

    @Override
    public boolean supportsRecipe(EmiRecipe recipe) {
        return recipe instanceof FusionRecipe || recipe instanceof FusionPlanRecipe;
    }

    @Override
    public boolean canCraft(EmiRecipe recipe, EmiCraftContext<T> context) {
        return true;
    }

    @Override
    public boolean craft(EmiRecipe recipe, EmiCraftContext<T> context) {
        String out = id(recipe.getOutputs().getFirst());
        if (out == null) return false;
        if (FusionFill.inFusionMenu()) {
            var ins = recipe.getInputs();
            EmiStack a = ins.get(0).getEmiStacks().getFirst();
            EmiStack b = ins.size() > 1 ? ins.get(1).getEmiStacks().getFirst() : a;
            String ia = id(a), ib = id(b);
            if (ia == null || ib == null) return false;
            FusionFill.start(ia, ib, out, fusionsNeeded(recipe, out));
            return true;
        }
        Shardsmith.openLater(out);
        return true;
    }

    @Override
    public List<ClientTooltipComponent> getTooltip(EmiRecipe recipe, EmiCraftContext<T> context) {
        return List.of(ClientTooltipComponent.create(Component.literal(
                FusionFill.inFusionMenu() ? "Pick these shards in the Fusion Box" : "Open in Shardsmith").getVisualOrderText()));
    }

    /** Bazaar id of a shard stack, by identity with the stacks we registered. */
    static String id(EmiStack st) {
        if (st == null || st.isEmpty()) return null;
        for (Map.Entry<String, EmiStack> e : ShardsmithEmiPlugin.stacks.entrySet()) {
            if (e.getValue().isEqual(st)) return e.getKey();
        }
        return null;
    }

    /** Fusions this step needs in EMI's current recipe tree (1 if it isn't in the tree). */
    private static long fusionsNeeded(EmiRecipe recipe, String outId) {
        var tree = dev.emi.emi.bom.BoM.tree;
        if (tree == null || tree.goal == null) return 1;
        long total = 0;
        ArrayDeque<dev.emi.emi.bom.MaterialNode> q = new ArrayDeque<>(List.of(tree.goal));
        while (!q.isEmpty()) {
            var n = q.poll();
            if (n.recipe != null && outId.equals(id(n.recipe.getOutputs().getFirst()))) {
                total += n == tree.goal ? tree.batches : n.neededBatches;
            }
            if (n.children != null) q.addAll(n.children);
        }
        return Math.max(1, total);
    }
}
