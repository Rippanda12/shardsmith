package dev.rippanda12.shardsmith;

import java.util.*;

/**
 * Java port of the SkyShards calculation engine (MIT, Campionnn/SkyShards):
 * shardData.ts, fusionMath.ts, minCostSolver.ts, recipeTree.ts, invCalculationService.ts.
 */
public final class Engine {

    private Engine() {
    }

    // ---------------------------------------------------------------- model

    public static final class Shard {
        public final String id, name, family, rarity, internalId;
        public final int fuse;

        Shard(String id, String name, String family, String rarity, int fuse, String internalId) {
            this.id = id;
            this.name = name;
            this.family = family;
            this.rarity = rarity;
            this.fuse = fuse;
            this.internalId = internalId;
        }
    }

    public record Recipe(String a, String b, int out, boolean reptile) {
        boolean same(Recipe o) {
            if (o == null) return false;
            String x1 = a.compareTo(b) <= 0 ? a : b, x2 = a.compareTo(b) <= 0 ? b : a;
            String y1 = o.a.compareTo(o.b) <= 0 ? o.a : o.b, y2 = o.a.compareTo(o.b) <= 0 ? o.b : o.a;
            return x1.equals(y1) && x2.equals(y2) && out == o.out && reptile == o.reptile;
        }
    }

    /** Override value meaning "obtain directly". */
    public static final Recipe DIRECT = new Recipe("", "", 0, false);

    /** Static data: fusion-data.json + rates.json. */
    public static final class Base {
        public final Map<String, Shard> shards = new LinkedHashMap<>();
        public final Map<String, List<Recipe>> recipes = new HashMap<>();
        public final Map<String, Double> rates = new HashMap<>();
        public final Map<String, String> byInternalId = new HashMap<>();
    }

    public static final class Params {
        public Map<String, Double> customRates = Map.of();
        public int hunterFortune;
        public boolean excludeChameleon, frogBonus, noWoodenBait, coin, customKuudraTime;
        public int newt, salamander, lizardKing, leviathan, python, kingCobra, seaSerpent, tiamat, crocodile;
        public String kuudraTier = "none";
        public Double moneyPerHour; // null = ignore key cost
        public Double kuudraTimeSeconds;
        public double craftPenalty;

        Params copy() {
            Params p = new Params();
            p.customRates = customRates;
            p.hunterFortune = hunterFortune;
            p.excludeChameleon = excludeChameleon;
            p.frogBonus = frogBonus;
            p.noWoodenBait = noWoodenBait;
            p.coin = coin;
            p.customKuudraTime = customKuudraTime;
            p.newt = newt;
            p.salamander = salamander;
            p.lizardKing = lizardKing;
            p.leviathan = leviathan;
            p.python = python;
            p.kingCobra = kingCobra;
            p.seaSerpent = seaSerpent;
            p.tiamat = tiamat;
            p.crocodile = crocodile;
            p.kuudraTier = kuudraTier;
            p.moneyPerHour = moneyPerHour;
            p.kuudraTimeSeconds = kuudraTimeSeconds;
            p.craftPenalty = craftPenalty;
            return p;
        }
    }

    /** Base data with every shard's effective rate for one set of params. */
    public static final class Data {
        public final Base base;
        public final Map<String, Double> rate = new HashMap<>();

        Data(Base base) {
            this.base = base;
        }

        public Shard shard(String id) {
            return base.shards.get(id);
        }

        public List<Recipe> recipes(String id) {
            return base.recipes.getOrDefault(id, List.of());
        }
    }

    // ---------------------------------------------------------------- shardData.ts

    private static final String KRAKEN = "L15", SHINYFISH = "L23", CHAMELEON = "L4";
    private static final Set<String> NO_FORTUNE = Set.of("C19", "U4", "U16", "U28", "R24", "R25", "R27", "R60", "R64",
            "L4", "L15", "L30", "L33", "L48", "L51");
    private static final Set<String> WOODEN_BAIT = Set.of("R29", "L23", "R59", "R23", "R49");
    private static final Map<String, Boolean> BLACK_HOLE = new HashMap<>();

    static {
        String[] t = {"E33", "E18", "R39", "R36", "R31", "R6", "U38", "U36", "U33", "U32", "U18", "U15", "U12", "C36", "C33",
                "C30", "C21", "C15", "C12", "C9"};
        String[] f = {"L47", "L27", "L26", "L17", "E29", "E20", "E17", "E14", "R56", "R49", "R42", "R38", "R21", "R18", "U30",
                "U29", "U27", "C27", "C20", "C14", "C8"};
        for (String s : t) BLACK_HOLE.put(s, true);
        for (String s : f) BLACK_HOLE.put(s, false);
    }

    private record Tier(double baseTime, double cost, double mult) {
    }

    private static final Map<String, Tier> KUUDRA = Map.of(
            "t1", new Tier(60, 155000, 1), "t2", new Tier(60, 310000, 1), "t3", new Tier(60, 582000, 1),
            "t4", new Tier(60, 1164000, 1.25), "t5", new Tier(100, 2328000, 1.5));

    private static double kuudraRate(Params p) {
        Tier t = KUUDRA.get(p.kuudraTier);
        if (t == null) return 0;
        double run = p.customKuudraTime && p.kuudraTimeSeconds != null ? p.kuudraTimeSeconds : t.baseTime;
        double total = run + 25;
        double mph = p.moneyPerHour == null ? Double.POSITIVE_INFINITY : p.moneyPerHour;
        double costTime = Double.isInfinite(mph) ? 0 : mph == 0 ? 1e12 : t.cost / mph * 3600;
        return t.mult * (3600 / (total + costTime));
    }

    public record Mult(double tiamat, double seaSerpent, double crocodile, double python, double kingCobra, double craftPenalty) {
    }

    public static Mult multipliers(Params p) {
        double tiamat = 1 + 5.0 * p.tiamat / 100;
        double sea = 1 + 2.0 * p.seaSerpent / 100 * tiamat;
        double croc = 1 + 2.0 * p.crocodile / 100;
        double python = 5.0 * p.python / 100 * sea;
        double cobra = p.kingCobra / 100.0 * sea;
        double penalty = p.coin ? p.craftPenalty : p.craftPenalty / 3600;
        return new Mult(tiamat, sea, croc, python, cobra, penalty);
    }

    private static double effectiveRate(String id, Shard s, Base base, Params p, Mult m) {
        if (p.coin) return p.customRates.getOrDefault(id, Double.POSITIVE_INFINITY);
        double rate = p.customRates.containsKey(id) ? p.customRates.get(id) : base.rates.getOrDefault(id, 0.0);
        if (id.equals(KRAKEN) && rate == 0) rate = kuudraRate(p);
        if (rate > 0) {
            if (p.noWoodenBait && WOODEN_BAIT.contains(id)) rate *= id.equals(SHINYFISH) ? 0.1 : 0.05;
            if (!NO_FORTUNE.contains(id)) {
                double fortune = p.hunterFortune + switch (s.rarity) {
                    case "common" -> 2 * p.newt;
                    case "uncommon" -> 2 * p.salamander;
                    case "rare" -> p.lizardKing;
                    case "epic" -> p.leviathan;
                    default -> 0;
                };
                if (p.frogBonus) rate *= 1.1;
                if (BLACK_HOLE.containsKey(id)) {
                    if (BLACK_HOLE.get(id)) rate *= 1 + m.python;
                    fortune *= 1 + m.kingCobra;
                }
                rate *= 1 + fortune / 100;
            }
        }
        if (p.excludeChameleon && id.equals(CHAMELEON)) rate = 0;
        return rate;
    }

    public static Data buildData(Base base, Params p) {
        Data d = new Data(base);
        Mult m = multipliers(p);
        for (Shard s : base.shards.values()) d.rate.put(s.id, effectiveRate(s.id, s, base, p, m));
        return d;
    }

    // ---------------------------------------------------------------- fusionMath.ts

    static double snap(double v) {
        if (!Double.isFinite(v)) return v;
        double r = Math.round(v);
        return Math.abs(v - r) <= 1e-12 * Math.max(1, Math.abs(v)) ? r : v;
    }

    static long craftsFor(double qty, double out) {
        return (long) Math.ceil(snap(qty / out));
    }

    static double effOut(Recipe r, double croc) {
        return r.reptile ? r.out * croc : r.out;
    }

    public static double directCost(Data d, String id, boolean coin) {
        double r = d.rate.getOrDefault(id, 0.0);
        if (r <= 0) return Double.POSITIVE_INFINITY;
        return coin ? r : 1 / r;
    }

    static double costOf(Map<String, Double> c, String id) {
        Double v = c.get(id);
        return v == null || v == 0 ? Double.POSITIVE_INFINITY : v; // TS `|| Infinity`
    }

    public static double recipeUnitCost(Recipe r, Data d, Map<String, Double> minCosts, double penalty, double croc) {
        double total = costOf(minCosts, r.a) * d.shard(r.a).fuse + costOf(minCosts, r.b) * d.shard(r.b).fuse + penalty;
        return total / effOut(r, croc);
    }

    public record CycleStep(String out, Recipe recipe) {
    }

    record CycleQty(long roundedCrafts, int stepCount, Map<String, Double> inputs) {
        double forInput(String id) {
            return inputs.getOrDefault(id, 0.0) * ((double) roundedCrafts / stepCount);
        }
    }

    static CycleQty cycleQuantities(String shard, List<CycleStep> steps, double required, Data d, double croc) {
        CycleStep outStep = null;
        for (CycleStep s : steps) if (s.out.equals(shard)) { outStep = s; break; }
        if (outStep == null) return null;
        double expected = effOut(outStep.recipe, croc);
        double consumed = 0;
        for (CycleStep s : steps) {
            if (s.recipe.a.equals(shard)) consumed += d.shard(shard).fuse;
            if (s.recipe.b.equals(shard)) consumed += d.shard(shard).fuse;
        }
        double net = snap(expected - consumed);
        long expectedCrafts = craftsFor(required, net > 0 ? net : expected);
        int n = steps.size();
        long rounded = (long) Math.ceil((double) expectedCrafts / n) * n;
        Set<String> outs = new HashSet<>();
        for (CycleStep s : steps) outs.add(s.out);
        Map<String, Double> ins = new HashMap<>();
        for (CycleStep s : steps) {
            for (String in : List.of(s.recipe.a, s.recipe.b)) {
                if (!outs.contains(in)) ins.merge(in, (double) d.shard(in).fuse, Double::sum);
            }
        }
        return new CycleQty(rounded, n, ins);
    }

    // ---------------------------------------------------------------- minCostSolver.ts

    public static final class Solve {
        public final Map<String, Double> cost = new HashMap<>();
        /** Chosen recipe per shard; null = direct. */
        public final Map<String, Recipe> choice = new HashMap<>();
    }

    public static Solve minCosts(Data d, Params p, Map<String, Recipe> overrides) {
        Solve s = new Solve();
        Mult m = multipliers(p);
        double tol = p.coin ? 1e-2 : 1e-10;
        List<String> ids = new ArrayList<>(d.base.shards.keySet());
        Map<String, Set<String>> dependents = new HashMap<>();
        for (String id : ids) dependents.put(id, new HashSet<>());
        for (String o : ids) for (Recipe r : d.recipes(o)) {
            dependents.get(r.a).add(o);
            dependents.get(r.b).add(o);
        }
        for (String id : ids) {
            s.cost.put(id, directCost(d, id, p.coin));
            s.choice.put(id, null);
        }
        for (var e : overrides.entrySet()) if (e.getValue() != DIRECT) s.choice.put(e.getKey(), e.getValue());
        if (!overrides.isEmpty()) {
            for (List<String> cycle : findCycles(s.choice)) {
                boolean allInf = cycle.stream().allMatch(c -> !Double.isFinite(costOf(s.cost, c)));
                if (allInf) for (String c : cycle) s.cost.put(c, 1e10);
            }
        }
        ArrayDeque<String> queue = new ArrayDeque<>(ids);
        Set<String> inQueue = new HashSet<>(ids);
        while (!queue.isEmpty()) {
            String o = queue.poll();
            inQueue.remove(o);
            double cur = s.cost.get(o);
            Recipe curR = s.choice.get(o);
            double bestC = cur;
            Recipe bestR = curR;
            boolean changed = false;
            if (overrides.containsKey(o)) {
                Recipe ov = overrides.get(o);
                if (ov == DIRECT) {
                    double dc = directCost(d, o, p.coin);
                    if (Math.abs(dc - cur) > tol) { bestC = dc; bestR = null; changed = true; }
                } else {
                    double nc = unit(ov, d, s.cost, m);
                    if (nc < cur - tol || !ov.same(curR)) { bestC = nc; bestR = ov; changed = true; }
                }
            } else {
                for (Recipe r : d.recipes(o)) {
                    double c = unit(r, d, s.cost, m);
                    if (c < bestC - tol) { bestC = c; bestR = r; }
                }
                changed = bestC < cur - tol || bestR != curR;
            }
            if (changed) {
                s.cost.put(o, bestC);
                s.choice.put(o, bestR);
                for (String dep : dependents.get(o)) if (inQueue.add(dep)) queue.add(dep);
            }
        }
        return s;
    }

    private static double unit(Recipe r, Data d, Map<String, Double> cost, Mult m) {
        return (cost.get(r.a) * d.shard(r.a).fuse + cost.get(r.b) * d.shard(r.b).fuse + m.craftPenalty) / effOut(r, m.crocodile);
    }

    static List<List<String>> findCycles(Map<String, Recipe> choices) {
        Map<String, List<String>> graph = new HashMap<>();
        for (var e : choices.entrySet()) if (e.getValue() != null) graph.put(e.getKey(), List.of(e.getValue().a, e.getValue().b));
        Map<String, Integer> index = new HashMap<>(), low = new HashMap<>();
        Set<String> onStack = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        List<List<String>> cycles = new ArrayList<>();
        int[] counter = {0};
        for (String node : graph.keySet()) if (!index.containsKey(node)) tarjan(node, graph, index, low, onStack, stack, cycles, counter);
        return cycles;
    }

    private static void tarjan(String node, Map<String, List<String>> g, Map<String, Integer> index, Map<String, Integer> low,
                               Set<String> onStack, Deque<String> stack, List<List<String>> cycles, int[] counter) {
        index.put(node, counter[0]);
        low.put(node, counter[0]);
        counter[0]++;
        stack.push(node);
        onStack.add(node);
        for (String nb : g.get(node)) {
            if (!g.containsKey(nb)) continue;
            if (!index.containsKey(nb)) {
                tarjan(nb, g, index, low, onStack, stack, cycles, counter);
                low.put(node, Math.min(low.get(node), low.get(nb)));
            } else if (onStack.contains(nb)) {
                low.put(node, Math.min(low.get(node), index.get(nb)));
            }
        }
        if (low.get(node).equals(index.get(node))) {
            List<String> scc = new ArrayList<>();
            String member;
            do {
                member = stack.pop();
                onStack.remove(member);
                scc.add(member);
            } while (!member.equals(node));
            if (scc.size() > 1 || g.get(node).contains(node)) cycles.add(scc);
        }
    }

    static Map<String, Double> exclusivityScores(Data d, Map<String, Double> minCosts) {
        Map<String, Double> max = new HashMap<>();
        for (String id : d.base.shards.keySet()) max.put(id, 0.0);
        double maxOut = 0;
        for (String id : d.base.shards.keySet()) {
            double v = minCosts.getOrDefault(id, 0.0);
            if (Double.isFinite(v)) maxOut = Math.max(maxOut, v);
        }
        if (maxOut == 0) maxOut = 1;
        for (String o : d.base.shards.keySet()) {
            List<Recipe> rs = d.recipes(o);
            if (rs.isEmpty()) continue;
            double val = minCosts.getOrDefault(o, 0.0);
            if (val <= 0 || !Double.isFinite(val)) continue;
            double norm = val / maxOut;
            Map<Integer, List<Recipe>> byQty = new LinkedHashMap<>();
            for (Recipe r : rs) byQty.computeIfAbsent(r.out, k -> new ArrayList<>()).add(r);
            for (var e : byQty.entrySet()) {
                double weight = norm * Math.sqrt(e.getKey());
                Map<String, Integer> usage = new HashMap<>();
                for (Recipe r : e.getValue()) for (String in : new HashSet<>(List.of(r.a, r.b))) usage.merge(in, 1, Integer::sum);
                for (var u : usage.entrySet()) {
                    double presence = (double) u.getValue() / e.getValue().size();
                    if (presence < 0.8) continue;
                    double w = (presence - 0.8) / 0.2 * weight;
                    if (w > max.getOrDefault(u.getKey(), 0.0)) max.put(u.getKey(), w);
                }
            }
        }
        Map<String, Double> out = new HashMap<>();
        for (var e : max.entrySet()) out.put(e.getKey(), Math.min(1, Math.max(0, e.getValue())));
        return out;
    }

    // ---------------------------------------------------------------- recipeTree.ts

    public enum Kind { DIRECT, RECIPE, CYCLE, INVENTORY, GROUP }

    public static final class Node {
        public String shard;
        public Kind kind;
        public double qty;
        public Recipe recipe;
        public Node[] inputs;
        public long crafts;
        public List<CycleStep> steps;
        public double multiplier = 1;
        public Node inputRecipe;
        public List<Node> cycleInputs;
        public List<Node> parts;

        static Node leaf(String shard, Kind kind, double qty) {
            Node n = new Node();
            n.shard = shard;
            n.kind = kind;
            n.qty = qty;
            return n;
        }

        static Node group(List<Node> parts) {
            if (parts.size() == 1) return parts.getFirst();
            Node n = new Node();
            n.kind = Kind.GROUP;
            n.parts = parts;
            n.shard = parts.getFirst().shard;
            for (Node p : parts) n.qty += p.qty;
            return n;
        }

        Node deepCopy() {
            Node n = new Node();
            n.shard = shard;
            n.kind = kind;
            n.qty = qty;
            n.recipe = recipe;
            n.crafts = crafts;
            n.steps = steps;
            n.multiplier = multiplier;
            if (inputs != null) n.inputs = new Node[]{inputs[0].deepCopy(), inputs[1].deepCopy()};
            if (inputRecipe != null) n.inputRecipe = inputRecipe.deepCopy();
            if (cycleInputs != null) n.cycleInputs = new ArrayList<>(cycleInputs.stream().map(Node::deepCopy).toList());
            if (parts != null) n.parts = new ArrayList<>(parts.stream().map(Node::deepCopy).toList());
            return n;
        }
    }

    /** Everything one calculation shares. */
    static final class Ctx {
        final Data data;
        final Params params;
        final Map<String, Recipe> choices;
        final List<List<String>> cycles;
        Solve noCroc;

        Ctx(Data data, Params params, Map<String, Recipe> choices, List<List<String>> cycles) {
            this.data = data;
            this.params = params;
            this.choices = choices;
            this.cycles = cycles;
        }

        Solve noCroc() {
            if (noCroc == null) {
                Params p = params.copy();
                p.seaSerpent = p.tiamat = p.crocodile = 0;
                noCroc = minCosts(data, p, Map.of());
            }
            return noCroc;
        }
    }

    static Node buildTree(Ctx c, String shard, Map<String, Recipe> choices, List<List<String>> cycles) {
        for (List<String> cyc : cycles) if (cyc.contains(shard)) return buildCycle(c, shard, choices, cyc);
        Recipe r = choices.get(shard);
        if (r == null) return Node.leaf(shard, Kind.DIRECT, 0);
        Node n = Node.leaf(shard, Kind.RECIPE, 0);
        n.recipe = r;
        n.inputs = new Node[]{buildTree(c, r.a, choices, cycles), buildTree(c, r.b, choices, cycles)};
        return n;
    }

    private static Node buildCycle(Ctx c, String shard, Map<String, Recipe> choices, List<String> cycle) {
        List<CycleStep> steps = new ArrayList<>();
        for (String node : cycle) if (choices.get(node) != null) steps.add(new CycleStep(node, choices.get(node)));
        Solve nc = c.noCroc();
        String entry = shard;
        double entryCost = costOf(nc.cost, shard);
        for (CycleStep st : steps) {
            double cost = costOf(nc.cost, st.out);
            if (cost < entryCost) { entryCost = cost; entry = st.out; }
        }
        Node inputRecipe = buildTree(c, entry, nc.choice, List.of());
        assign(inputRecipe, c.data.shard(entry).fuse, c.data, new long[1], 1);
        Set<String> outs = new HashSet<>();
        for (CycleStep st : steps) outs.add(st.out);
        LinkedHashSet<String> ext = new LinkedHashSet<>();
        for (CycleStep st : steps) for (String in : List.of(st.recipe.a, st.recipe.b))
            if (!outs.contains(in) && c.data.shard(in) != null) ext.add(in);
        Node n = Node.leaf(shard, Kind.CYCLE, 0);
        n.steps = steps;
        n.inputRecipe = inputRecipe;
        n.cycleInputs = new ArrayList<>();
        for (String in : ext) n.cycleInputs.add(buildTree(c, in, nc.choice, List.of()));
        return n;
    }

    static void assign(Node t, double required, Data d, long[] crafts, double croc) {
        t.qty = required;
        if (t.kind == Kind.RECIPE) {
            long cn = craftsFor(required, effOut(t.recipe, croc));
            t.crafts = cn;
            crafts[0] += cn;
            assign(t.inputs[0], cn * d.shard(t.recipe.a).fuse, d, crafts, croc);
            assign(t.inputs[1], cn * d.shard(t.recipe.b).fuse, d, crafts, croc);
        } else if (t.kind == Kind.CYCLE) {
            CycleQty cq = cycleQuantities(t.shard, t.steps, required, d, croc);
            if (cq == null) return;
            t.multiplier = croc;
            crafts[0] += cq.roundedCrafts;
            t.crafts = cq.roundedCrafts;
            for (Node in : t.cycleInputs) assign(in, cq.forInput(in.shard), d, crafts, croc);
        }
    }

    static Node quantified(Ctx c, String shard, double qty) {
        Node t = buildTree(c, shard, c.choices, c.cycles);
        assign(t, qty, c.data, new long[1], multipliers(c.params).crocodile);
        return t;
    }

    public static final class Result {
        public double timePerShard, totalTime, produced, craftTime;
        public long crafts;
        public Map<String, Double> totalQuantities = new LinkedHashMap<>();
        /** Shards taken from inventory, by id. */
        public Map<String, Double> used = new LinkedHashMap<>();
        public Node tree;
        public boolean inventory;
    }

    private static void stats(Node n, Result r) {
        switch (n.kind) {
            case DIRECT -> r.totalQuantities.merge(n.shard, n.qty, Double::sum);
            case INVENTORY -> r.used.merge(n.shard, n.qty, Double::sum);
            case RECIPE -> {
                r.crafts += n.crafts;
                stats(n.inputs[0], r);
                stats(n.inputs[1], r);
            }
            case CYCLE -> {
                r.crafts += n.crafts;
                stats(n.inputRecipe, r);
                for (Node in : n.cycleInputs) stats(in, r);
            }
            case GROUP -> {
                for (Node p : n.parts) stats(p, r);
            }
        }
    }

    private static void finish(Result r, Ctx c) {
        stats(r.tree, r);
        r.craftTime = r.crafts * multipliers(c.params).craftPenalty;
        double t = 0;
        for (var e : r.totalQuantities.entrySet()) t += directCost(c.data, e.getKey(), c.params.coin) * e.getValue();
        r.totalTime = t + r.craftTime;
    }

    /** Plain calculation (calculationService / recipeTree calculatePath). */
    public static Result calculate(Data d, Params p, String target, int qty, Map<String, Recipe> overrides) {
        Solve s = minCosts(d, p, overrides);
        List<List<String>> cycles = p.crocodile > 0 || !overrides.isEmpty() ? findCycles(s.choice) : List.of();
        Ctx c = new Ctx(d, p, s.choice, cycles);
        Result r = new Result();
        r.tree = quantified(c, target, qty);
        finish(r, c);
        Recipe top = s.choice.get(target);
        double croc = multipliers(p).crocodile;
        r.produced = top == null ? qty : snap(craftsFor(qty, effOut(top, croc)) * effOut(top, croc));
        r.timePerShard = r.totalTime / r.produced;
        return r;
    }

    // ---------------------------------------------------------------- invCalculationService.ts

    public static Result calculateWithInventory(Data d, Params p, String target, int qty, Map<String, Recipe> overrides,
                                                Map<String, Double> inventory) {
        Solve s = minCosts(d, p, overrides);
        List<List<String>> cycles = p.crocodile > 0 || !overrides.isEmpty() ? findCycles(s.choice) : List.of();
        Ctx c = new Ctx(d, p, s.choice, cycles);
        Map<String, Double> excl = exclusivityScores(d, s.cost);
        Result best = null;
        for (boolean alts : new boolean[]{true, false}) {
            Map<String, Double> inv = new HashMap<>(inventory);
            Node plain = quantified(c, target, qty);
            Node tree = merge(new Substitution(c, s.cost, excl, overrides, inv, plain).processNode(plain, alts, new HashSet<>()));
            Result r = new Result();
            r.tree = tree;
            r.inventory = true;
            finish(r, c);
            if (best == null || r.totalTime < best.totalTime) best = r;
        }
        best.produced = qty;
        best.timePerShard = qty > 0 ? best.totalTime / qty : 0;
        return best;
    }

    private static final class Substitution {
        final Ctx c;
        final Map<String, Double> minCosts, excl, inventory, demand = new HashMap<>();
        final Map<String, Recipe> overrides;
        final IdentityHashMap<Node, Node> processed = new IdentityHashMap<>();
        final double croc, penalty;

        Substitution(Ctx c, Map<String, Double> minCosts, Map<String, Double> excl, Map<String, Recipe> overrides,
                     Map<String, Double> inventory, Node tree) {
            this.c = c;
            this.minCosts = minCosts;
            this.excl = excl;
            this.overrides = overrides;
            this.inventory = inventory;
            Mult m = multipliers(c.params);
            croc = m.crocodile;
            penalty = m.craftPenalty;
            collectDemand(tree);
        }

        void collectDemand(Node n) {
            if (n.kind == Kind.GROUP) { n.parts.forEach(this::collectDemand); return; }
            demand.merge(n.shard, n.qty, Double::sum);
            if (n.kind == Kind.RECIPE) { collectDemand(n.inputs[0]); collectDemand(n.inputs[1]); }
            else if (n.kind == Kind.CYCLE) { collectDemand(n.inputRecipe); n.cycleInputs.forEach(this::collectDemand); }
        }

        void requantify(Node n, double q) {
            assign(n, q, c.data, new long[1], croc);
        }

        Node remember(Node n, Node result) {
            if (n.kind != Kind.DIRECT) processed.put(n, result);
            return result;
        }

        Node processNode(Node n, boolean alts, Set<String> path) {
            if (n.kind == Kind.GROUP) {
                List<Node> out = new ArrayList<>();
                for (Node p : n.parts) out.add(processNode(p, alts, path));
                return Node.group(out);
            }
            if (n.kind == Kind.INVENTORY) return n;
            if (n.kind != Kind.DIRECT && processed.containsKey(n)) return processed.get(n);
            double owned = path.contains(n.shard) ? 0 : inventory.getOrDefault(n.shard, 0.0);
            if (owned >= n.qty) {
                inventory.put(n.shard, owned - n.qty);
                return remember(n, Node.leaf(n.shard, Kind.INVENTORY, n.qty));
            }
            if (owned > 0) {
                Node from = Node.leaf(n.shard, Kind.INVENTORY, owned);
                double rest = n.qty - owned;
                inventory.put(n.shard, 0.0);
                if (n.kind == Kind.DIRECT) return Node.group(new ArrayList<>(List.of(from, Node.leaf(n.shard, Kind.DIRECT, rest))));
                Node crafted = n.deepCopy();
                requantify(crafted, rest);
                return remember(n, Node.group(new ArrayList<>(List.of(from, processNode(crafted, alts, path)))));
            }
            if (n.kind == Kind.DIRECT) return n;
            if (alts && n.kind == Kind.RECIPE) {
                Node split = tryAlternatives(n, path);
                if (split != null) return remember(n, split);
            }
            processChildren(n, alts, path);
            return remember(n, n);
        }

        void processChildren(Node n, boolean alts, Set<String> path) {
            if (n.kind == Kind.RECIPE) {
                n.inputs[0] = processNode(n.inputs[0], alts, path);
                n.inputs[1] = processNode(n.inputs[1], alts, path);
            } else if (n.kind == Kind.CYCLE) {
                n.inputRecipe = processNode(n.inputRecipe, alts, path);
                for (int i = 0; i < n.cycleInputs.size(); i++) n.cycleInputs.set(i, processNode(n.cycleInputs.get(i), alts, path));
            }
        }

        record Cand(Recipe recipe, double out, long crafts, double cost) {
        }

        Node tryAlternatives(Node n, Set<String> path) {
            if (path.contains(n.shard)) return null;
            List<Recipe> avail = c.data.recipes(n.shard);
            if (avail.size() <= 1 || overrides.containsKey(n.shard)) return null;
            List<Recipe> alts = avail.stream().filter(r -> !r.same(n.recipe)).toList();
            if (alts.isEmpty()) return null;
            Set<String> childPath = new HashSet<>(path);
            childPath.add(n.shard);
            double remaining = n.qty;
            List<Node> segments = new ArrayList<>();
            while (remaining > 0) {
                Map<String, Double> surplus = surplus();
                Cand best = null;
                for (Recipe r : alts) {
                    Cand cd = evaluate(r, n, remaining, surplus, path);
                    if (cd != null && (best == null || cd.cost < best.cost)) best = cd;
                }
                if (best == null || best.crafts <= 0) break;
                double produced = Math.min(remaining, Math.floor(snap(best.crafts * best.out)));
                if (produced <= 0) break;
                Node seg = recipeNode(n.shard, best.recipe, best.crafts, produced);
                processChildren(seg, true, childPath);
                segments.add(seg);
                remaining -= produced;
            }
            if (segments.isEmpty()) return null;
            if (remaining > 0) {
                requantify(n, remaining);
                processChildren(n, true, childPath);
                segments.add(n);
            }
            return Node.group(segments);
        }

        Map<String, Double> surplus() {
            Map<String, Double> out = new HashMap<>();
            for (var e : inventory.entrySet()) {
                double dem = demand.getOrDefault(e.getKey(), 0.0);
                boolean keepBack = excl.getOrDefault(e.getKey(), 0.0) > 0 && dem == 0;
                out.put(e.getKey(), keepBack ? 0 : Math.max(0, e.getValue() - dem));
            }
            return out;
        }

        Cand evaluate(Recipe r, Node n, double remaining, Map<String, Double> surplus, Set<String> path) {
            for (String in : List.of(r.a, r.b)) if (in.equals(n.shard) || path.contains(in)) return null;
            Set<String> shared = Set.of(n.recipe.a, n.recipe.b);
            Map<String, Double> fair = new HashMap<>();
            for (String in : List.of(r.a, r.b))
                fair.put(in, (shared.contains(in) ? inventory.getOrDefault(in, 0.0) : surplus.getOrDefault(in, 0.0)));
            boolean any = false;
            for (String in : List.of(r.a, r.b)) if (fair.get(in) >= c.data.shard(in).fuse) any = true;
            if (!any) return null;
            Map<String, Double> discounts = new HashMap<>();
            for (String in : List.of(r.a, r.b)) {
                if (shared.contains(in)) discounts.put(in, 1.0);
                else {
                    double av = surplus.getOrDefault(in, 0.0), dem = demand.getOrDefault(in, 0.0);
                    discounts.put(in, av + dem > 0 ? av / (av + dem) : 0);
                }
            }
            long supported = Long.MAX_VALUE;
            boolean limited = false;
            for (String in : List.of(r.a, r.b)) {
                if (shared.contains(in)) continue;
                double av = surplus.getOrDefault(in, 0.0);
                int fuse = c.data.shard(in).fuse;
                if (av >= fuse) {
                    supported = Math.min(supported, (long) Math.floor(av / fuse));
                    limited = true;
                }
            }
            if (!limited || supported <= 0) return null;
            double out = effOut(r, croc);
            long crafts = Math.min(supported, craftsFor(remaining, out));
            double segQty = Math.min(remaining, crafts * out);
            double curOut = effOut(n.recipe, croc);
            double curCost = effectiveCost(n.recipe, inventory, craftsFor(segQty, curOut), null, false, null);
            double cost = effectiveCost(r, fair, crafts, discounts, true, shared);
            if (cost >= curCost) return null;
            return new Cand(r, out, crafts, cost);
        }

        double effectiveCost(Recipe r, Map<String, Double> inv, long crafts, Map<String, Double> discounts, boolean withExcl,
                             Set<String> shared) {
            double total = penalty;
            for (String in : List.of(r.a, r.b)) {
                int fuse = c.data.shard(in).fuse;
                double owned = inv.getOrDefault(in, 0.0);
                double base = costOf(minCosts, in) * fuse;
                if (owned < fuse) { total += base; continue; }
                double coverage = crafts > 0 ? Math.min(1, owned / (fuse * crafts)) : 1;
                total += (1 - coverage * (discounts == null ? 1 : discounts.getOrDefault(in, 1.0))) * base;
                if (withExcl && (shared == null || !shared.contains(in))) {
                    double e = excl.getOrDefault(in, 0.0);
                    if (e > 0) total += base * e;
                }
            }
            return total / effOut(r, croc);
        }

        Node recipeNode(String shard, Recipe r, long crafts, double qty) {
            Node n = Node.leaf(shard, Kind.RECIPE, qty);
            n.recipe = r;
            n.crafts = crafts;
            n.inputs = new Node[]{quantified(c, r.a, crafts * c.data.shard(r.a).fuse), quantified(c, r.b, crafts * c.data.shard(r.b).fuse)};
            return n;
        }
    }

    /** mergeTreeSegments: flatten nested groups, merge adjacent same-shard/method segments. */
    static Node merge(Node t) {
        if (t.kind == Kind.GROUP) {
            List<Node> merged = new ArrayList<>();
            for (Node e : t.parts) {
                Node res = merge(e);
                for (Node n : res.kind == Kind.GROUP ? res.parts : List.of(res)) {
                    Node prev = merged.isEmpty() ? null : merged.getLast();
                    if (prev != null && canMerge(prev, n)) merged.set(merged.size() - 1, mergeNodes(prev, n));
                    else merged.add(n);
                }
            }
            return Node.group(merged);
        }
        if (t.kind == Kind.RECIPE) {
            t.inputs = new Node[]{merge(t.inputs[0]), merge(t.inputs[1])};
        } else if (t.kind == Kind.CYCLE) {
            t.inputRecipe = merge(t.inputRecipe);
            t.cycleInputs = new ArrayList<>(t.cycleInputs.stream().map(Engine::merge).toList());
        }
        return t;
    }

    private static boolean canMerge(Node a, Node b) {
        if (!a.shard.equals(b.shard) || a.kind != b.kind) return false;
        if (a.kind == Kind.DIRECT || a.kind == Kind.INVENTORY) return true;
        return a.kind == Kind.RECIPE && a.recipe.same(b.recipe);
    }

    private static Node mergeNodes(Node a, Node b) {
        if (a.kind == Kind.RECIPE) {
            Node n = Node.leaf(a.shard, Kind.RECIPE, a.qty + b.qty);
            n.recipe = a.recipe;
            n.crafts = a.crafts + b.crafts;
            n.inputs = new Node[]{merge(Node.group(new ArrayList<>(List.of(a.inputs[0], b.inputs[0])))),
                    merge(Node.group(new ArrayList<>(List.of(a.inputs[1], b.inputs[1]))))};
            return n;
        }
        return Node.leaf(a.shard, a.kind, a.qty + b.qty);
    }

    // ---------------------------------------------------------------- alternatives

    public record Alt(Recipe recipe, double cost, boolean current) {
    }

    /** Every way to get {@code shard}: direct first (unless a direct input), then recipes cheapest first. */
    public static List<Alt> alternatives(Data d, Params p, Map<String, Recipe> overrides, String shard, Recipe current,
                                         boolean directInput) {
        Solve s = minCosts(d, p, overrides);
        Mult m = multipliers(p);
        List<Alt> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Recipe r : d.recipes(shard)) {
            if (!seen.add(r.a + "-" + r.b + "-" + r.out)) continue;
            out.add(new Alt(r, recipeUnitCost(r, d, s.cost, m.craftPenalty, m.crocodile), !directInput && r.same(current)));
        }
        out.sort(Comparator.comparingDouble(Alt::cost));
        if (!directInput) out.addFirst(new Alt(DIRECT, directCost(d, shard, p.coin), current == null));
        return out;
    }
}
