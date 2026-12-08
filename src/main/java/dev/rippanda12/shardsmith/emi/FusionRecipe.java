package dev.rippanda12.shardsmith.emi;

import dev.emi.emi.api.recipe.BasicEmiRecipe;
import dev.emi.emi.api.render.EmiTexture;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import dev.rippanda12.shardsmith.Engine;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One card per output shard. Inputs/outputs are the cheapest pair (that drives EMI's recipe tree);
 * the other pairs are listed in the tooltip. Ids under fusion/faster/ when fusing beats hunting.
 */
public class FusionRecipe extends BasicEmiRecipe {

    private final List<? extends EmiIngredient> shown;
    private final List<Component> alternatives;

    private FusionRecipe(Identifier id, List<EmiIngredient> in, List<? extends EmiIngredient> shown, EmiStack out,
                         List<Component> alternatives) {
        super(ShardsmithEmiPlugin.FUSION, id, 108, 18);
        inputs.addAll(in);
        outputs.add(out);
        this.shown = shown;
        this.alternatives = alternatives;
    }

    static FusionRecipe create(Engine.Data d, Engine.Params p, Engine.Solve solve, Engine.Shard s, Map<String, EmiStack> byId) {
        List<Engine.Recipe> rs = new ArrayList<>();
        for (Engine.Recipe r : d.recipes(s.id)) if (byId.containsKey(r.a()) && byId.containsKey(r.b())) rs.add(r);
        if (rs.isEmpty()) return null;
        Engine.Mult m = Engine.multipliers(p);
        Comparator<Engine.Recipe> byCost = Comparator.comparingDouble(r -> Engine.recipeUnitCost(r, d, solve.cost, m.craftPenalty(), m.crocodile()));
        rs.sort(byCost);
        Engine.Recipe best = rs.getFirst();
        boolean faster = solve.choice.get(s.id) != null;
        String path = (faster ? "fusion/faster/" : "fusion/") + s.internalId.toLowerCase(Locale.ROOT);
        Engine.Shard a = d.shard(best.a()), b = d.shard(best.b());
        EmiStack sa = byId.get(a.id), sb = byId.get(b.id);
        List<EmiIngredient> in = new ArrayList<>();
        List<EmiIngredient> shown;
        if (a.id.equals(b.id)) {
            in.add(sa.copy().setAmount(2L * a.fuse));
            shown = List.of(sa.copy().setAmount(a.fuse), sa.copy().setAmount(a.fuse));
        } else {
            in.add(sa.copy().setAmount(a.fuse));
            in.add(sb.copy().setAmount(b.fuse));
            shown = in;
        }
        List<Component> alts = new ArrayList<>();
        alts.add(Component.literal("§7Cheapest: §f" + time(Engine.recipeUnitCost(best, d, solve.cost, m.craftPenalty(), m.crocodile()))
                + "§7 per shard" + (faster ? "" : " §8(hunting is faster)")));
        if (rs.size() > 1) {
            alts.add(Component.literal("§7Alternatives:"));
            for (int i = 1; i < rs.size() && i <= 12; i++) {
                Engine.Recipe r = rs.get(i);
                alts.add(Component.literal("§8- §f" + d.shard(r.a()).name + " §7+ §f" + d.shard(r.b()).name
                        + " §8(" + time(Engine.recipeUnitCost(r, d, solve.cost, m.craftPenalty(), m.crocodile())) + ")"));
            }
            if (rs.size() > 13) alts.add(Component.literal("§8… " + (rs.size() - 13) + " more"));
        }
        return new FusionRecipe(Identifier.fromNamespaceAndPath("shardsmith", path), in, shown,
                byId.get(s.id).copy().setAmount(best.out()), alts);
    }

    static String time(double h) {
        if (!Double.isFinite(h)) return "—";
        if (h >= 1) return String.format("%.1fh", h);
        if (h * 60 >= 1) return String.format("%.0fm", h * 60);
        return String.format("%.0fs", Math.max(1, h * 3600));
    }

    @Override
    public void addWidgets(WidgetHolder widgets) {
        FusionPlanRecipe.addSlots(widgets, shown, outputs.getFirst(), this);
        widgets.addTooltipText(alternatives, 56, 0, 24, 18);
    }
}
