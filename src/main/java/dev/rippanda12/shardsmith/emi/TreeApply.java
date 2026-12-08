package dev.rippanda12.shardsmith.emi;

import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.bom.BoM;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Makes a planner plan EMI's recipe-tree goal: same fusions, hunted shards as leaves. */
final class TreeApply {

    private TreeApply() {
    }

    static void apply(String target, long quantity, List<Map<String, Object>> steps) {
        Map<String, EmiStack> index = ShardsmithEmiPlugin.stacks;
        Map<String, EmiRecipe> recipes = new HashMap<>();
        Map<String, EmiStack> leaves = new HashMap<>();
        for (Map<String, Object> st : steps) {
            String outId = (String) st.get("out");
            EmiStack out = index.get(outId);
            if (out == null) continue;
            if (Boolean.TRUE.equals(st.get("direct"))) {
                leaves.put(outId, out);
                continue;
            }
            String aId = (String) st.get("a"), bId = (String) st.get("b");
            EmiStack a = index.get(aId), b = index.get(bId);
            if (a == null || b == null) continue;
            recipes.put(outId, new FusionPlanRecipe(outId, out, ((Number) st.get("q")).longValue(),
                    aId, a, ((Number) st.get("na")).longValue(), bId, b, ((Number) st.get("nb")).longValue()));
        }
        EmiRecipe root = recipes.get(target);
        if (root == null) return; // hunted directly: nothing to craft
        BoM.setGoal(root);
        var tree = BoM.tree;
        recipes.values().forEach(r -> tree.resolutions.put(r.getOutputs().getFirst().copy().setAmount(1), r));
        leaves.values().forEach(s -> tree.resolutions.put(s.copy().setAmount(1), null));
        long perCraft = root.getOutputs().getFirst().getAmount();
        tree.batches = Math.max(1, (quantity + perCraft - 1) / perCraft);
        tree.recalculate();
        BoM.craftingMode = true;
    }
}
