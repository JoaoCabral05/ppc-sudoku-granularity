package pt.ulisboa.fc.ppc.sudoku.experiment;

import pt.ulisboa.fc.ppc.sudoku.load.MixPattern;
import pt.ulisboa.fc.ppc.sudoku.load.MixPattern.Mix;
import pt.ulisboa.fc.ppc.sudoku.load.RatePattern;
import pt.ulisboa.fc.ppc.sudoku.policy.Aimd;
import pt.ulisboa.fc.ppc.sudoku.policy.FixedG;
import pt.ulisboa.fc.ppc.sudoku.policy.NeverSplit;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.runtime.PartOrder;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Everything that defines one run. Parsed from {@code key=value} arguments; unknown keys are rejected
 * so a typo cannot silently fall back to a default. For {@code aimd}, {@code g} is the starting G.
 */
public record RunConfig(String policy, long gNs, int workers, double rate, String mix,
                        double warmUpSeconds, double measureSeconds, long seed, int queueCapacity, int intervalMs,
                        String order, AimdParams aimd) {

    /** Settings used only by the {@code aimd} policy. The target has no default: it must come from the pilot. */
    public record AimdParams(String direction, long targetNs, long gMinNs, long gMaxNs, long stepNs) {}

    /** Easy-only load. */
    public static final Mix EASY = new Mix(1, 0, 0);
    /** Steady mixed load. */
    public static final Mix MIXED = new Mix(0.85, 0.10, 0.05);
    /** Background of a burst run, and the burst itself. */
    public static final Mix CALM = new Mix(0.95, 0.05, 0);
    public static final Mix HARD_BURST = new Mix(0.5, 0, 0.5);

    public RunConfig {
        if (gNs <= 0 || workers <= 0 || rate <= 0 || warmUpSeconds < 0 || measureSeconds <= 0
                || queueCapacity <= 0 || intervalMs <= 0) {
            // Not "this": the fields are not assigned yet, so it would print the defaults.
            throw new IllegalArgumentException("Invalid run config: g=" + gNs + " workers=" + workers + " rate=" + rate
                    + " warmup=" + warmUpSeconds + " measure=" + measureSeconds + " queue=" + queueCapacity
                    + " interval=" + intervalMs);
        }
        // Record fields are assigned after this body, so validate through the parameters.
        policyFor(policy, gNs, aimd, workers);
        orderFor(order);
        mixFor(mix, warmUpSeconds, measureSeconds);
    }

    /** Parses {@code key=value} arguments over the defaults. */
    public static RunConfig parse(String... args) {
        Map<String, String> v = new HashMap<>(Map.of(
                "policy", "fixedG", "g", "200000", "workers", "8", "rate", "2000", "mix", "mixed",
                "warmup", "10", "measure", "30", "seed", "1", "queue", "10000", "interval", "50"));
        // Map.of takes at most 10 pairs
        v.putAll(Map.of("order", "parts", "direction", "reversed", "target", "0", "gmin", "100000",
                "gmax", "5000000", "step", "100000"));
        for (String a : args) {
            int eq = a.indexOf('=');
            if (eq <= 0 || !v.containsKey(a.substring(0, eq))) {
                throw new IllegalArgumentException("Unknown argument: " + a + " (keys: " + v.keySet() + ")");
            }
            v.put(a.substring(0, eq), a.substring(eq + 1));
        }
        return new RunConfig(v.get("policy"), Long.parseLong(v.get("g")), Integer.parseInt(v.get("workers")),
                Double.parseDouble(v.get("rate")), v.get("mix"), Double.parseDouble(v.get("warmup")),
                Double.parseDouble(v.get("measure")), Long.parseLong(v.get("seed")),
                Integer.parseInt(v.get("queue")), Integer.parseInt(v.get("interval")), v.get("order"),
                new AimdParams(v.get("direction"), Long.parseLong(v.get("target")), Long.parseLong(v.get("gmin")),
                        Long.parseLong(v.get("gmax")), Long.parseLong(v.get("step"))));
    }

    public Policy newPolicy() {
        return policyFor(policy, gNs, aimd, workers);
    }

    private static Policy policyFor(String policy, long gNs, AimdParams a, int workers) {
        return switch (policy) {
            case "fixedG" -> new FixedG(gNs);
            case "neverSplit" -> new NeverSplit(gNs);
            case "aimd" -> new Aimd(directionFor(a.direction()), gNs, a.targetNs(), a.gMinNs(), a.gMaxNs(), a.stepNs(),
                    workers);
            default -> throw new IllegalArgumentException("Unknown policy: " + policy);
        };
    }

    private static Aimd.Direction directionFor(String direction) {
        return switch (direction) {
            case "reversed" -> Aimd.Direction.REVERSED;
            case "original" -> Aimd.Direction.ORIGINAL;
            case "queue" -> Aimd.Direction.QUEUE;
            default -> throw new IllegalArgumentException("Unknown direction: " + direction);
        };
    }

    public PartOrder partOrder() {
        return orderFor(order);
    }

    private static PartOrder orderFor(String order) {
        return switch (order) {
            case "parts" -> PartOrder.PARTS_FIRST;
            case "requests" -> PartOrder.REQUESTS_FIRST;
            default -> throw new IllegalArgumentException("Unknown order: " + order);
        };
    }

    public RatePattern ratePattern() {
        return RatePattern.constant(rate);
    }

    /** The burst starts a third into the measured phase and lasts up to 3 s. */
    public MixPattern mixPattern() {
        return mixFor(mix, warmUpSeconds, measureSeconds);
    }

    private static MixPattern mixFor(String mix, double warmUpSeconds, double measureSeconds) {
        return switch (mix) {
            case "easy" -> MixPattern.constant(EASY);
            case "mixed" -> MixPattern.constant(MIXED);
            case "burst" -> MixPattern.burst(CALM, HARD_BURST, warmUpSeconds + measureSeconds / 3,
                    Math.min(3, measureSeconds / 5));
            default -> throw new IllegalArgumentException("Unknown mix: " + mix);
        };
    }

    /**
     * Short unique name of the run, used for its output files and by the sweep to skip finished runs.
     * A fixed policy ignores the controller, so its name leaves out the interval (for it, only the
     * timeline resolution) and the AIMD settings; an {@code aimd} name has both.
     */
    public String id() {
        // shortcut: rate and durations are rounded to whole units, so 30 s and 30.4 s share a name; fine while runs use whole seconds.
        String id = String.format(Locale.ROOT, "%s-g%d-%s-r%.0f-w%d-s%d-wu%.0f-m%.0f-q%d-o%s",
                policy, gNs, mix, rate, workers, seed, warmUpSeconds, measureSeconds, queueCapacity, order);
        if (!policy.equals("aimd")) {
            return id;
        }
        return id + String.format(Locale.ROOT, "-d%s-L%d-gmin%d-gmax%d-a%d-i%d", aimd.direction(), aimd.targetNs(),
                aimd.gMinNs(), aimd.gMaxNs(), aimd.stepNs(), intervalMs);
    }

    /** The configuration as {@code key=value} lines, written next to the results. */
    public List<String> describe() {
        return List.of("policy=" + policy, "g=" + gNs, "workers=" + workers, "rate=" + rate, "mix=" + mix,
                "warmup=" + warmUpSeconds, "measure=" + measureSeconds, "seed=" + seed,
                "queue=" + queueCapacity, "interval=" + intervalMs, "order=" + order,
                "direction=" + aimd.direction(), "target=" + aimd.targetNs(), "gmin=" + aimd.gMinNs(),
                "gmax=" + aimd.gMaxNs(), "step=" + aimd.stepNs());
    }
}
