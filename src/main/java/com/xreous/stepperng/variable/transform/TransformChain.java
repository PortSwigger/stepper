package com.xreous.stepperng.variable.transform;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Ordered, immutable list of transforms applied to a captured value. Steps pass bytes to each
 * other; only the final result has to be valid UTF-8.
 *
 * <p>Serialised as {@code [{"op":"urld","plusAsSpace":true},{"op":"b64d"}]}. Plain string entries
 * ({@code ["b64d"]}) are accepted on read.
 */
public final class TransformChain {

    public static final TransformChain EMPTY = new TransformChain(List.of());

    private final List<TransformStep> steps;

    public TransformChain(List<TransformStep> steps) {
        this.steps = steps == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(steps));
    }

    public static TransformChain of(TransformStep... steps) {
        return new TransformChain(List.of(steps));
    }

    public List<TransformStep> getSteps() { return steps; }

    public boolean isEmpty() { return steps.isEmpty(); }

    /** Outcome of running the chain. On failure {@code value} is null and {@code error} is set. */
    public record Result(String value, String error, int failedStep, List<String> trace) {
        public boolean ok() { return error == null; }
    }

    public Result apply(String raw) {
        return run(raw, false);
    }

    /** As {@link #apply}, also recording a display form of the output of every step (for previews). */
    public Result trace(String raw) {
        return run(raw, true);
    }

    private Result run(String raw, boolean trace) {
        List<String> outputs = trace ? new ArrayList<>() : null;
        if (raw == null || steps.isEmpty()) return new Result(raw, null, -1, outputs);
        byte[] current = raw.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < steps.size(); i++) {
            TransformStep step = steps.get(i);
            try {
                current = step.apply(current);
            } catch (TransformException e) {
                return new Result(null, "Step " + (i + 1) + " (" + step.label() + "): " + e.getMessage(), i, outputs);
            } catch (RuntimeException e) {
                return new Result(null, "Step " + (i + 1) + " (" + step.label() + "): " + e, i, outputs);
            }
            if (outputs != null) outputs.add(display(current));
        }
        try {
            return new Result(ValueTransform.text(current), null, -1, outputs);
        } catch (TransformException e) {
            return new Result(null, "Result is binary, not UTF-8 text. Add Hex or Base64 encode as the last step.",
                    steps.size() - 1, outputs);
        }
    }

    private static String display(byte[] bytes) {
        try {
            return ValueTransform.text(bytes);
        } catch (TransformException e) {
            StringBuilder sb = new StringBuilder("[binary, ").append(bytes.length).append(" bytes] ");
            int n = Math.min(bytes.length, 32);
            for (int i = 0; i < n; i++) sb.append(String.format("%02x", bytes[i] & 0xFF));
            if (bytes.length > n) sb.append('…');
            return sb.toString();
        }
    }

    /** e.g. {@code URL decode (+ as space) → Base64 decode}; empty string when there are no steps. */
    public String describe() {
        return steps.stream().map(TransformStep::label).collect(Collectors.joining(" → "));
    }

    // --- JSON ------------------------------------------------------------------------------

    public JsonArray toJson() {
        JsonArray arr = new JsonArray();
        for (TransformStep s : steps) {
            JsonObject o = new JsonObject();
            o.addProperty("op", s.id());
            for (String f : s.flags()) o.addProperty(f, true);
            arr.add(o);
        }
        return arr;
    }

    public static TransformChain fromJson(JsonElement json) {
        if (json == null || !json.isJsonArray()) return EMPTY;
        List<TransformStep> out = new ArrayList<>();
        for (JsonElement el : json.getAsJsonArray()) {
            if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                out.add(new TransformStep(el.getAsString(), Set.of()));
            } else if (el.isJsonObject()) {
                JsonObject o = el.getAsJsonObject();
                if (!o.has("op") || !o.get("op").isJsonPrimitive()) continue;
                Set<String> flags = new TreeSet<>();
                for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                    if (e.getKey().equals("op")) continue;
                    JsonElement v = e.getValue();
                    if (v.isJsonPrimitive() && ((JsonPrimitive) v).isBoolean() && v.getAsBoolean()) flags.add(e.getKey());
                }
                out.add(new TransformStep(o.get("op").getAsString(), flags));
            }
        }
        return out.isEmpty() ? EMPTY : new TransformChain(out);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TransformChain other && steps.equals(other.steps);
    }

    @Override
    public int hashCode() { return steps.hashCode(); }

    @Override
    public String toString() { return describe(); }
}
