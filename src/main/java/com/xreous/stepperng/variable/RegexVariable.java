package com.xreous.stepperng.variable;

import com.xreous.stepperng.step.StepExecutionInfo;
import com.xreous.stepperng.step.StepVariableManager;
import com.xreous.stepperng.variable.transform.TransformChain;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public class RegexVariable extends PostExecutionStepVariable {

    transient Pattern regex = null;
    String regexString = null;
    // Serialised by RegexVariableSerializer, not reflection.
    transient volatile TransformChain transforms = TransformChain.EMPTY;

    public RegexVariable(){
        this(UUID.randomUUID().toString(), null);
    }

    public RegexVariable(String identifier){
        this(identifier, null);
    }

    public RegexVariable(String identifier, String regex){
        super(identifier);
        this.regexString = regex;
        try {
            if(regex != null) {
                this.regex = Pattern.compile(regex, Pattern.DOTALL);
            }
        } catch (PatternSyntaxException ignored) {
        }
    }

    private Pattern ensureCompiled() {
        if (this.regex == null && this.regexString != null && !this.regexString.isEmpty()) {
            try {
                this.regex = Pattern.compile(this.regexString, Pattern.DOTALL);
            } catch (PatternSyntaxException ignored) {}
        }
        return this.regex;
    }

    @Override
    public void setCondition(String regex) {
        this.regexString = regex;
        try{
            this.regex = Pattern.compile(regex, Pattern.DOTALL);
        }catch (PatternSyntaxException e){
            this.regex = null;
        }
        if(this.variableManager != null) {
            ((StepVariableManager) this.variableManager).updateVariableWithPreviousExecutionResult(this);
        }
        notifyChanges();
    }

    @Override
    public String getConditionText() {
        return this.regexString;
    }

    @Override
    public String getValuePreview() {
        return this.value;
    }

    @Override
    public boolean isValid() {
        return ensureCompiled() != null;
    }

    @Override
    public void updateVariableAfterExecution(StepExecutionInfo executionInfo) {
        if(executionInfo == null)
            return;

        String response = new String(executionInfo.getRequestResponse().response().toByteArray().getBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        applyRegex(response);
    }

    public void updateFromResponseBytes(byte[] responseBytes) {
        if (responseBytes == null || responseBytes.length == 0 || ensureCompiled() == null) return;
        applyRegex(new String(responseBytes, java.nio.charset.StandardCharsets.UTF_8));
    }

    public void updateFromResponse(String responseText) {
        if (responseText == null || responseText.isEmpty() || ensureCompiled() == null) return;
        applyRegex(responseText);
    }

    private void applyRegex(String response) {
        Pattern p = ensureCompiled();
        if (p == null) return;
        Matcher m = p.matcher(response);
        if(m.find()) {
            String raw = m.groupCount() > 0 ? m.group(1) : m.group();
            CaptureOutcome outcome = storeCapture(raw, this.transforms);
            if (outcome.stored() || outcome.errorStateChanged()) notifyChanges();
        }
    }

    /** The untransformed match against {@code responseBytes}, without storing anything. Null if no match. */
    public String peekRawCapture(byte[] responseBytes) {
        Pattern p = ensureCompiled();
        if (p == null || responseBytes == null || responseBytes.length == 0) return null;
        Matcher m = p.matcher(new String(responseBytes, java.nio.charset.StandardCharsets.UTF_8));
        if (!m.find()) return null;
        return m.groupCount() > 0 ? m.group(1) : m.group();
    }

    public TransformChain getTransforms() {
        return transforms;
    }

    /** Replaces the transform chain and re-captures from the step's last response, if any. */
    public void setTransforms(TransformChain chain) {
        this.transforms = chain == null ? TransformChain.EMPTY : chain;
        clearCaptureState();
        if (this.variableManager != null) {
            ((StepVariableManager) this.variableManager).updateVariableWithPreviousExecutionResult(this);
        }
        notifyChanges();
    }


    public Pattern getPattern() {
        return ensureCompiled();
    }

    @Override
    public String getType() {
        return "Regex";
    }
}
