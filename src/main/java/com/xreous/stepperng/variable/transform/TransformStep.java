package com.xreous.stepperng.variable.transform;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * One entry in a {@link TransformChain}: a transform id plus its enabled options. The raw id is
 * kept even when it does not resolve, so a chain exported from a newer build survives a round trip
 * through an older one and fails visibly instead of being dropped.
 */
public final class TransformStep {

    private final String id;
    private final ValueTransform transform;
    private final Set<String> flags;

    public TransformStep(String id, Set<String> flags) {
        this.id = Objects.requireNonNull(id);
        this.transform = ValueTransform.fromId(id);
        this.flags = Collections.unmodifiableSet(new TreeSet<>(flags == null ? Set.of() : flags));
    }

    public TransformStep(ValueTransform transform, TransformOption... options) {
        this.id = transform.id();
        this.transform = transform;
        TreeSet<String> f = new TreeSet<>();
        for (TransformOption o : options) f.add(o.key());
        this.flags = Collections.unmodifiableSet(f);
    }

    public String id() { return id; }

    /** Null when the id is not known to this build. */
    public ValueTransform transform() { return transform; }

    public Set<String> flags() { return flags; }

    public boolean has(TransformOption option) { return flags.contains(option.key()); }

    public TransformStep with(TransformOption option, boolean enabled) {
        TreeSet<String> f = new TreeSet<>(flags);
        if (enabled) f.add(option.key()); else f.remove(option.key());
        return new TransformStep(id, f);
    }

    byte[] apply(byte[] in) throws TransformException {
        if (transform == null) {
            throw new TransformException("unknown transform \"" + id + "\" (created by a newer Stepper version?)");
        }
        return transform.apply(in, flags);
    }

    public String label() {
        if (transform == null) return "Unknown (" + id + ")";
        StringBuilder sb = new StringBuilder(transform.label());
        for (TransformOption o : transform.options()) {
            if (has(o)) sb.append(" (").append(o.shortLabel()).append(')');
        }
        return sb.toString();
    }

    @Override
    public String toString() { return label(); }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TransformStep other)) return false;
        return id.equalsIgnoreCase(other.id) && flags.equals(other.flags);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id.toLowerCase(java.util.Locale.ROOT), flags);
    }
}
