package dev.rippanda12.shardsmith.emi;

import dev.emi.emi.api.recipe.BasicEmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.render.EmiTexture;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Objects;

/** One fusion step of a planner plan; not registered, only used as a recipe-tree resolution. */
public class FusionPlanRecipe extends BasicEmiRecipe {

    private final List<? extends EmiIngredient> shown;

    FusionPlanRecipe(String outId, EmiStack out, long outQty, String aId, EmiStack a, long na, String bId, EmiStack b, long nb) {
        super(ShardsmithEmiPlugin.FUSION, Identifier.fromNamespaceAndPath("shardsmith",
                "/fusion_plan/" + Integer.toHexString(Objects.hash(outId, aId, bId, outQty))), 108, 18);
        if (aId.equals(bId)) {
            inputs.add(a.copy().setAmount(na + nb));
            shown = List.of(a.copy().setAmount(na), a.copy().setAmount(nb));
        } else {
            inputs.add(a.copy().setAmount(na));
            inputs.add(b.copy().setAmount(nb));
            shown = inputs;
        }
        outputs.add(out.copy().setAmount(outQty));
    }

    @Override
    public void addWidgets(WidgetHolder widgets) {
        addSlots(widgets, shown, outputs.getFirst(), this);
    }

    static void addSlots(WidgetHolder widgets, List<? extends EmiIngredient> in, EmiStack out, EmiRecipe recipe) {
        widgets.addSlot(in.get(0), 0, 0);
        if (in.size() > 1) {
            widgets.addText(Component.literal("+"), 22, 5, 0xFF404040, false);
            widgets.addSlot(in.get(1), 30, 0);
        }
        widgets.addTexture(EmiTexture.EMPTY_ARROW, 56, 1);
        widgets.addSlot(out, 86, 0).recipeContext(recipe);
    }
}
