package com.xreous.stepperng.variable.transform;

/** A boolean option on a {@link ValueTransform}. The key is the serialised form. */
public enum TransformOption {

    PLUS_AS_SPACE("plusAsSpace", "Treat \"+\" as space", "+ as space");

    private final String key;
    private final String label;
    private final String shortLabel;

    TransformOption(String key, String label, String shortLabel) {
        this.key = key;
        this.label = label;
        this.shortLabel = shortLabel;
    }

    public String key() { return key; }

    public String label() { return label; }

    /** Compact form used in chain summaries, e.g. "URL decode (+ as space)". */
    public String shortLabel() { return shortLabel; }
}
