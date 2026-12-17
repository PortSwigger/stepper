package com.xreous.stepperng.util;

import com.xreous.stepperng.Stepper;
import com.xreous.stepperng.sequence.StepSequence;
import com.xreous.stepperng.step.Step;
import com.xreous.stepperng.variable.StepVariable;
import com.xreous.stepperng.variable.DynamicGlobalVariable;
import com.xreous.stepperng.variable.DynamicGlobalVariableManager;
import com.xreous.stepperng.variable.StaticGlobalVariable;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Centralised duplicate-name detection. User actions: non-blocking warning. Imports: single summary.
 * Names are compared case-insensitively, matching {@code SequenceManager.findSequence} semantics.
 *
 * <p>Step variables: one identifier is one logical value. Two variables with the same identifier
 * in one step is a configuration error (only the later one resolves). The same identifier in
 * different steps is the shared-name feature and is not reported, unless the spellings differ
 * only by case: those are substituted and synced as separate values, while published-variable
 * lookup and highlighting treat them as one.
 */
public final class DuplicateNameWarning {

    private DuplicateNameWarning() {}

    public static void checkSequenceTitle(Component parent, StepSequence sequence) {
        if (sequence == null) return;
        String title = sequence.getTitle();
        if (title == null || title.isBlank()) return;
        int matches = 0;
        for (StepSequence other : Stepper.getSequenceManager().getSequences()) {
            if (other == sequence) continue;
            if (title.equalsIgnoreCase(other.getTitle())) matches++;
        }
        if (matches > 0) warn(parent, "sequence", title,
                "Cross-sequence references like $VAR:" + title + ":name$ become ambiguous.");
    }


    public static void checkStaticGlobalName(Component parent, StaticGlobalVariable variable) {
        DynamicGlobalVariableManager mgr = Stepper.getDynamicGlobalVariableManager();
        if (mgr == null || variable == null) return;
        String name = variable.getIdentifier();
        if (name == null || name.isBlank()) return;
        int matches = 0;
        for (StaticGlobalVariable v : mgr.getStaticVariables()) {
            if (v == variable) continue;
            if (name.equalsIgnoreCase(v.getIdentifier())) matches++;
        }
        if (matches > 0) warn(parent, "static global variable ($GVAR)", name, null);
    }

    public static void checkDynamicGlobalName(Component parent, DynamicGlobalVariable variable) {
        DynamicGlobalVariableManager mgr = Stepper.getDynamicGlobalVariableManager();
        if (mgr == null || variable == null) return;
        String name = variable.getIdentifier();
        if (name == null || name.isBlank()) return;
        int matches = 0;
        for (DynamicGlobalVariable v : mgr.getVariables()) {
            if (v == variable) continue;
            if (name.equalsIgnoreCase(v.getIdentifier())) matches++;
        }
        if (matches > 0) warn(parent, "dynamic global variable ($DVAR)", name, null);
    }

    // --- step variables ------------------------------------------------------------------

    /**
     * Identifiers used more than once within one step, compared ignoring case. Pre- and
     * post-execution variables share one namespace. Keyed by lower-case identifier; the value
     * lists every spelling in declaration order.
     */
    public static Map<String, List<String>> findStepCollisions(List<String> identifiers) {
        Map<String, List<String>> byKey = new LinkedHashMap<>();
        for (String id : identifiers) {
            if (id == null || id.isBlank()) continue;
            byKey.computeIfAbsent(id.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(id);
        }
        byKey.values().removeIf(l -> l.size() < 2);
        return byKey;
    }

    /**
     * Identifiers across a sequence that match ignoring case but are spelled differently.
     * Exact repeats are not reported. Keyed by lower-case identifier; the value is every spelling.
     */
    public static Map<String, Set<String>> findCaseVariants(List<String> identifiers) {
        Map<String, Set<String>> byKey = new LinkedHashMap<>();
        for (String id : identifiers) {
            if (id == null || id.isBlank()) continue;
            byKey.computeIfAbsent(id.toLowerCase(Locale.ROOT), k -> new LinkedHashSet<>()).add(id);
        }
        byKey.values().removeIf(s -> s.size() < 2);
        return byKey;
    }

    private static List<String> identifiersOf(Step step) {
        List<String> ids = new ArrayList<>();
        for (StepVariable v : step.getVariableManager().getVariables()) ids.add(v.getIdentifier());
        return ids;
    }

    private static List<String> identifiersOf(StepSequence sequence) {
        List<String> ids = new ArrayList<>();
        for (Step s : sequence.getSteps()) ids.addAll(identifiersOf(s));
        return ids;
    }

    /**
     * Explains why {@code identifier} in {@code step} is flagged, or returns null if it is not.
     * Used for cell tooltips and highlighting, so it is called on every paint of an identifier
     * cell: results come from a per-sequence {@link CollisionIndex} and repeat calls allocate nothing.
     */
    public static String describeStepVariableCollision(Step step, String identifier) {
        if (step == null || identifier == null || identifier.isBlank()) return null;
        return indexFor(step).describe(step, identifier);
    }

    private static String buildDescription(String identifier, List<String> inStep, Set<String> variants) {
        List<String> parts = new ArrayList<>();
        if (inStep != null) {
            parts.add("This step defines \"" + identifier + "\" " + inStep.size()
                    + " times. Only the last one is used when $VAR:" + identifier + "$ is resolved.");
        }
        if (variants != null) {
            parts.add("Spellings " + String.join(", ", quoteAll(variants)) + " differ only by case. They are"
                    + " substituted and synced as separate values, but published-variable lookup treats them as one.");
        }
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    // --- collision cache -----------------------------------------------------------------

    /** The cached index for the step's sequence, rebuilt when stale; uncached for a step with no sequence. */
    private static CollisionIndex indexFor(Step step) {
        StepSequence seq = step.getSequence();
        if (seq == null) return new CollisionIndex(null, step);
        if (seq.getCollisionIndex() instanceof CollisionIndex idx && idx.isCurrent(seq, step)) return idx;
        CollisionIndex idx = new CollisionIndex(seq, step);
        seq.setCollisionIndex(idx);
        return idx;
    }

    /**
     * Collision results for one sequence, plus a flat snapshot of its (step, identifier) pairs in
     * order. {@link #isCurrent} compares the snapshot against the live lists without allocating,
     * so any add, remove, rename or reorder (including paths that fire no event, such as
     * {@code setIdentifier} or direct edits to the step list) rebuilds the index on the next lookup.
     * Held on the sequence itself so it goes when the sequence does.
     */
    private static final class CollisionIndex {
        private static final String NONE = new String("");

        private final Step[] owners;
        private final String[] ids;
        private final Map<Step, Map<String, List<String>>> inStep = new IdentityHashMap<>();
        private final Map<String, Set<String>> caseVariants;
        /** Memoised descriptions per step and exact spelling; {@link #NONE} marks "no collision". */
        private final Map<Step, Map<String, String>> descriptions = new IdentityHashMap<>();

        CollisionIndex(StepSequence seq, Step lone) {
            List<Step> ownerList = new ArrayList<>();
            List<String> idList = new ArrayList<>();
            if (seq != null) {
                for (Step s : seq.getSteps()) collect(s, ownerList, idList);
            } else {
                collect(lone, ownerList, idList);
            }
            owners = ownerList.toArray(new Step[0]);
            ids = idList.toArray(new String[0]);
            caseVariants = seq != null ? findCaseVariants(idList) : Map.of();
        }

        private void collect(Step s, List<Step> ownerList, List<String> idList) {
            List<String> stepIds = identifiersOf(s);
            for (String id : stepIds) { ownerList.add(s); idList.add(id); }
            Map<String, List<String>> c = findStepCollisions(stepIds);
            if (!c.isEmpty()) inStep.put(s, c);
        }

        boolean isCurrent(StepSequence seq, Step lone) {
            try {
                int pos = 0;
                if (seq != null) {
                    List<Step> steps = seq.getSteps();
                    for (int i = 0; i < steps.size(); i++) {
                        pos = match(steps.get(i), pos);
                        if (pos < 0) return false;
                    }
                } else {
                    pos = match(lone, pos);
                    if (pos < 0) return false;
                }
                return pos == ids.length;
            } catch (IndexOutOfBoundsException concurrentEdit) {
                return false;
            }
        }

        /** Advances past {@code s}'s identifiers if they match the snapshot; -1 on any difference. */
        private int match(Step s, int pos) {
            List<StepVariable> vars = s.getVariableManager().getVariables();
            for (int j = 0; j < vars.size(); j++, pos++) {
                if (pos >= ids.length || owners[pos] != s
                        || !Objects.equals(ids[pos], vars.get(j).getIdentifier())) return -1;
            }
            return pos;
        }

        synchronized String describe(Step step, String identifier) {
            Map<String, String> forStep = descriptions.computeIfAbsent(step, k -> new HashMap<>());
            String d = forStep.get(identifier);
            if (d == null) {
                String key = identifier.toLowerCase(Locale.ROOT);
                Map<String, List<String>> c = inStep.get(step);
                d = buildDescription(identifier, c != null ? c.get(key) : null, caseVariants.get(key));
                if (d == null) d = NONE;
                forStep.put(identifier, d);
            }
            return d == NONE ? null : d;
        }
    }

    /** Non-blocking warning after a step variable is added or renamed. */
    public static void checkStepVariableName(Component parent, Step step, StepVariable variable) {
        if (variable == null) return;
        String detail = describeStepVariableCollision(step, variable.getIdentifier());
        if (detail == null) return;
        final String msg = "Variable identifier \"" + variable.getIdentifier() + "\" collides with another.\n\n"
                + detail + "\n\nEach identifier should hold one logical value. Please rename one of them.";
        SwingUtilities.invokeLater(() ->
                JOptionPane.showMessageDialog(resolveParent(parent), msg,
                        "Stepper — Duplicate Name", JOptionPane.WARNING_MESSAGE));
    }

    /** Summary lines for step-variable collisions in one sequence; empty when there are none. */
    public static List<String> summariseStepVariables(StepSequence sequence) {
        List<String> lines = new ArrayList<>();
        String seqTitle = sequence.getTitle() == null ? "(untitled)" : sequence.getTitle();
        int index = 0;
        for (Step step : sequence.getSteps()) {
            index++;
            String stepLabel = step.getTitle() != null && !step.getTitle().isBlank()
                    ? step.getTitle() : "Step " + index;
            for (List<String> spellings : findStepCollisions(identifiersOf(step)).values()) {
                lines.add("  • Sequence \"" + seqTitle + "\", " + stepLabel + ": variable \""
                        + spellings.get(0) + "\" defined ×" + spellings.size() + " in one step");
            }
        }
        for (Set<String> variants : findCaseVariants(identifiersOf(sequence)).values()) {
            lines.add("  • Sequence \"" + seqTitle + "\": variables " + String.join(", ", quoteAll(variants))
                    + " differ only by case");
        }
        return lines;
    }

    private static List<String> quoteAll(Iterable<String> names) {
        List<String> out = new ArrayList<>();
        for (String n : names) out.add("\"" + n + "\"");
        return out;
    }

    /**
     * Scans the current state for any duplicate names across all three scopes.
     * Returns a human-readable summary, or null if nothing collides.
     */
    public static String summarise() {
        List<String> lines = new ArrayList<>();

        if (Stepper.getSequenceManager() != null) {
            Map<String, Integer> seqCounts = new HashMap<>();
            for (StepSequence s : Stepper.getSequenceManager().getSequences()) {
                if (s.getTitle() == null) continue;
                seqCounts.merge(s.getTitle().toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
            Set<String> reported = new HashSet<>();
            for (StepSequence s : Stepper.getSequenceManager().getSequences()) {
                if (s.getTitle() == null) continue;
                String key = s.getTitle().toLowerCase(Locale.ROOT);
                if (seqCounts.getOrDefault(key, 0) > 1 && reported.add(key)) {
                    lines.add("  • Sequence \"" + s.getTitle() + "\" (×" + seqCounts.get(key) + ")");
                }
            }
            for (StepSequence s : Stepper.getSequenceManager().getSequences()) {
                lines.addAll(summariseStepVariables(s));
            }
        }

        DynamicGlobalVariableManager mgr = Stepper.getDynamicGlobalVariableManager();
        if (mgr != null) {
            collectGlobalDupes(mgr.getStaticVariables().stream().map(StaticGlobalVariable::getIdentifier).toList(),
                    "$GVAR", lines);
            collectGlobalDupes(mgr.getVariables().stream().map(DynamicGlobalVariable::getIdentifier).toList(),
                    "$DVAR", lines);
        }

        if (lines.isEmpty()) return null;
        StringBuilder sb = new StringBuilder("Stepper detected duplicate names. Please rename to avoid ambiguous variable resolution:\n\n");
        for (String l : lines) sb.append(l).append('\n');
        return sb.toString();
    }

    /** Runs {@link #summarise()} and shows a warning dialog on the EDT if anything collides (import, load, export). */
    public static void warnImportSummary(Component parent) {
        String summary = summarise();
        if (summary == null) return;
        SwingUtilities.invokeLater(() ->
                JOptionPane.showMessageDialog(resolveParent(parent), summary,
                        "Stepper — Duplicate Names", JOptionPane.WARNING_MESSAGE));
    }

    private static void collectGlobalDupes(List<String> names, String label, List<String> out) {
        Map<String, Integer> counts = new HashMap<>();
        for (String n : names) {
            if (n == null) continue;
            counts.merge(n.toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > 1) {
                out.add("  • " + label + ":" + e.getKey() + " (×" + e.getValue() + ")");
            }
        }
    }

    private static void warn(Component parent, String scope, String name, String detail) {
        StringBuilder sb = new StringBuilder("Another ").append(scope)
                .append(" named \"").append(name).append("\" already exists.");
        if (detail != null) sb.append("\n\n").append(detail);
        sb.append("\n\nPlease rename one of them.");
        final String msg = sb.toString();
        SwingUtilities.invokeLater(() ->
                JOptionPane.showMessageDialog(resolveParent(parent), msg,
                        "Stepper — Duplicate Name", JOptionPane.WARNING_MESSAGE));
    }

    private static Component resolveParent(Component parent) {
        if (parent != null) return parent;
        try { return Stepper.suiteFrame(); } catch (Exception ignored) { return null; }
    }
}

