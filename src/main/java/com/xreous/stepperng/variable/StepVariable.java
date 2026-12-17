package com.xreous.stepperng.variable;

import com.xreous.stepperng.Stepper;
import com.xreous.stepperng.sequence.StepSequence;
import com.xreous.stepperng.variable.transform.TransformChain;

import java.util.Objects;
import java.util.regex.Pattern;

public abstract class StepVariable {

    private static String variablePrepend = "$VAR:";
    private static String variableAppend = "$";

    protected transient VariableManager variableManager;
    protected String identifier;
    // Volatile: DVARs and published RegexVariables are written from Burp HTTP worker threads
    // and read from other workers / the EDT for previews.
    protected volatile String value;
    protected boolean published;
    protected transient long lastUpdated;
    // Capture diagnostics; session-only. Written from HTTP worker threads, read by the EDT.
    protected transient volatile String lastRawCapture;
    protected transient volatile String transformError;

    private StepVariable(){

    }

    StepVariable(String identifier){
        this.identifier = identifier;
        this.value = "";
        this.published = false;
    }

    public abstract String getType();

    public String getIdentifier() {
        return identifier;
    }

    public void setIdentifier(String identifier) {
        this.identifier = identifier;
    }

    public abstract boolean isValid();

    public void setValue(String value) {
        this.value = value;
        this.lastUpdated = System.currentTimeMillis();
    }

    public abstract String getValuePreview();

    public long getLastUpdated() { return lastUpdated; }

    /** The text the regex matched before any transform, or null if nothing has been captured this session. */
    public String getLastRawCapture() { return lastRawCapture; }

    /** Why the last capture could not be transformed, or null if it succeeded. */
    public String getTransformError() { return transformError; }

    /** Result of {@link #storeCapture}: whether a value was written, whether it differs, whether the error state flipped. */
    protected record CaptureOutcome(boolean stored, boolean changed, boolean errorStateChanged) {}

    /**
     * Writes a freshly captured value through {@code chain}. On transform failure the previous value
     * is kept and the error is recorded; the error is logged once per distinct message, not per
     * capture, since passthrough and DVAR capture run on every proxied response.
     * Does not notify listeners; callers decide.
     */
    protected CaptureOutcome storeCapture(String raw, TransformChain chain) {
        String previousError = this.transformError;
        this.lastRawCapture = raw;
        TransformChain.Result result = (chain == null ? TransformChain.EMPTY : chain).apply(raw);
        if (!result.ok()) {
            this.transformError = result.error();
            boolean flipped = !result.error().equals(previousError);
            if (flipped) logTransformError(result.error());
            return new CaptureOutcome(false, false, flipped);
        }
        this.transformError = null;
        String old = this.value;
        this.value = result.value();
        this.lastUpdated = System.currentTimeMillis();
        return new CaptureOutcome(true, !Objects.equals(old, result.value()), previousError != null);
    }

    /** Drops capture diagnostics, e.g. after the transform chain is changed. */
    protected void clearCaptureState() {
        this.transformError = null;
    }

    private void logTransformError(String error) {
        try {
            Stepper.montoya.logging().logToError("Stepper: transform failed for variable \"" + identifier
                    + "\": " + error + ". Previous value kept.");
        } catch (Throwable ignored) {
            // No Burp context (unit tests) or logging unavailable.
        }
    }

    public void notifyChanges(){
        if(this.variableManager != null) variableManager.onVariableChange(this);
    }

    public void setVariableManager(VariableManager variableManager){
        this.variableManager = variableManager;
    }

    public VariableManager getVariableManager(){
        return this.variableManager;
    }

    public String getValue() {
        return this.value;
    }

    public boolean isPublished() { return published; }
    public void setPublished(boolean published) {
        this.published = published;
        notifyChanges();
    }

    public static Pattern createIdentifierPatternWithSequence(String sequence, String identifier){
        return Pattern.compile(Pattern.quote(createVariableString(sequence, identifier)), Pattern.CASE_INSENSITIVE);
    }

    public static Pattern createIdentifierPattern(String identifier){
        return Pattern.compile(Pattern.quote(createVariableString(identifier)), Pattern.CASE_INSENSITIVE);
    }

    public static Pattern createIdentifierPattern(StepVariable stepVariable){
        return createIdentifierPattern(stepVariable.getIdentifier());
    }

    public static Pattern createIdentifierPatternWithSequence(StepSequence sequence, StepVariable variable){
        return createIdentifierPatternWithSequence(sequence.getTitle(), variable.getIdentifier());
    }

    public static Pattern createIdentifierCaptureRegex(){
        return Pattern.compile(Pattern.quote(variablePrepend) + "(.*?)" + Pattern.quote(variableAppend));
    }

    public static String createVariableString(String sequence, String identifier){
        return variablePrepend + sequence + ":" + identifier + variableAppend;
    }

    public static String createVariableString(String identifier){
        return variablePrepend + identifier + variableAppend;
    }
}
