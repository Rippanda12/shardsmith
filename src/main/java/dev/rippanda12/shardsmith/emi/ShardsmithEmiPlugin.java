package dev.rippanda12.shardsmith.emi;

import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiStack;
import dev.rippanda12.shardsmith.Engine;
import dev.rippanda12.shardsmith.Settings;
import dev.rippanda12.shardsmith.ShardRepo;
import dev.rippanda12.shardsmith.Shardsmith;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Optional EMI plugin: one shard fusion recipe per output shard, from Shardsmith's own data and solver. */
@EmiEntrypoint
public class ShardsmithEmiPlugin implements EmiPlugin {

    public static final EmiRecipeCategory FUSION = new EmiRecipeCategory(
            Identifier.fromNamespaceAndPath("shardsmith", "fusion"), EmiStack.of(Items.PRISMARINE_SHARD));

    /** Shard stacks by Bazaar id, from the last registration; used for the planner's "Send to EMI". */
    static volatile Map<String, EmiStack> stacks = Map.of();

    @Override
    public void register(EmiRegistry registry) {
        registry.addCategory(FUSION);
        FusionHandler<?> handler = new FusionHandler<>();
        registry.addRecipeHandler(null, handler);
        for (var type : List.of(MenuType.GENERIC_9x1, MenuType.GENERIC_9x2, MenuType.GENERIC_9x3,
                MenuType.GENERIC_9x4, MenuType.GENERIC_9x5, MenuType.GENERIC_9x6)) {
            registry.addRecipeHandler(type, new FusionHandler<>());
        }
        Shardsmith.treeSink = TreeApply::apply;
        // Deferred: runs after every plugin's register(), so SkyEMI's item stacks exist by then.
        registry.addDeferredRecipes(this::addRecipes);
    }

    private void addRecipes(java.util.function.Consumer<dev.emi.emi.api.recipe.EmiRecipe> registry) {
        Engine.Base base = ShardRepo.await(30);
        if (base == null) {
            Shardsmith.LOGGER.warn("Shardsmith EMI: fusion data unavailable, no fusion recipes registered");
            return;
        }
        Function<String, ItemStack> items = itemsReady(base);
        if (items == null) {
            Shardsmith.LOGGER.warn("Shardsmith EMI: no item provider (SkyEMI) yet, no fusion recipes registered");
            return;
        }
        Map<String, EmiStack> byId = new HashMap<>();
        for (Engine.Shard s : base.shards.values()) {
            ItemStack st;
            try {
                st = items.apply(s.internalId);
            } catch (Exception e) {
                st = null;
            }
            if (st != null && !st.isEmpty()) byId.put(s.id, EmiStack.of(st));
        }
        Engine.Params p = Settings.get().params();
        Engine.Data d = Engine.buildData(base, p);
        Engine.Solve solve = Engine.minCosts(d, p, Map.of());
        Map<String, EmiStack> byBazaar = new HashMap<>();
        int n = 0;
        for (Engine.Shard s : base.shards.values()) {
            EmiStack out = byId.get(s.id);
            if (out == null) continue;
            byBazaar.put(s.internalId, out);
            FusionRecipe r = FusionRecipe.create(d, p, solve, s, byId);
            if (r != null) {
                registry.accept(r);
                n++;
            }
        }
        stacks = byBazaar;
        Shardsmith.LOGGER.info("Shardsmith EMI: registered {} fusion recipes", n);
    }

    /** The item provider if it is set and returns real stacks; null otherwise. */
    private static Function<String, ItemStack> itemsReady(Engine.Base base) {
        Function<String, ItemStack> p = Shardsmith.itemProvider;
        if (p == null || base.shards.isEmpty()) return null;
        try {
            ItemStack st = p.apply(base.shards.values().iterator().next().internalId);
            return st != null && !st.isEmpty() ? p : null;
        } catch (Exception e) {
            return null;
        }
    }
}
