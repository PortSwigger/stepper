package com.xreous.stepperng.variable;

import com.xreous.stepperng.variable.transform.TransformChain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public class DynamicGlobalVariable extends StepVariable {

    public static final String DVAR_PREFIX = "$DVAR:";
    public static final String DVAR_SUFFIX = "$";

    private String regexString;
    private Pattern regex;
    private String hostFilter;
    private Pattern hostPattern;
    private boolean captureFromRequests;
    private transient volatile TransformChain transforms = TransformChain.EMPTY;

    public DynamicGlobalVariable() {
        this("", null, null);
    }

    public DynamicGlobalVariable(String identifier, String regexString, String hostFilter) {
        this(identifier, regexString, hostFilter, false);
    }

    public DynamicGlobalVariable(String identifier, String regexString, String hostFilter, boolean captureFromRequests) {
        super(identifier);
        setRegex(regexString);
        setHostFilter(hostFilter);
        this.captureFromRequests = captureFromRequests;
    }

    @Override
    public String getType() {
        return "Dynamic Global";
    }

    public void setRegex(String regexString) {
        this.regexString = regexString;
        try {
            if (regexString != null && !regexString.isEmpty()) {
                this.regex = Pattern.compile(regexString, Pattern.DOTALL);
            } else {
                this.regex = null;
            }
        } catch (PatternSyntaxException e) {
            this.regex = null;
        }
    }

    public String getRegexString() {
        return regexString;
    }

    public void setHostFilter(String hostFilter) {
        this.hostFilter = hostFilter;
        try {
            if (hostFilter != null && !hostFilter.isEmpty()) {
                this.hostPattern = Pattern.compile(hostFilter, Pattern.CASE_INSENSITIVE);
            } else {
                this.hostPattern = null;
            }
        } catch (PatternSyntaxException e) {
            this.hostPattern = null;
        }
    }

    public String getHostFilter() {
        return hostFilter;
    }

    public boolean matchesHost(String host) {
        if (hostPattern == null) return true;
        if (host == null) return false;
        return hostPattern.matcher(host).find();
    }

    public boolean updateFromResponse(String responseText, String host) {
        if (regex == null || responseText == null) return false;
        if (!matchesHost(host)) return false;
        return applyRegex(responseText);
    }

    public boolean updateFromRequest(String requestText, String host) {
        if (!captureFromRequests) return false;
        if (regex == null || requestText == null) return false;
        if (!matchesHost(host)) return false;
        return applyRegex(requestText);
    }

    private boolean applyRegex(String text) {
        Matcher m = regex.matcher(text);
        if (m.find()) {
            String raw = m.groupCount() > 0 ? m.group(1) : m.group();
            CaptureOutcome outcome = storeCapture(raw, this.transforms);
            if (outcome.changed() && this.value != null) {
                notifyChanges();
                return true;
            }
            if (outcome.errorStateChanged()) notifyChanges();
        }
        return false;
    }

    public TransformChain getTransforms() {
        return transforms;
    }

    /**
     * Replaces the transform chain. If something was captured this session, the new chain is
     * re-applied to that raw capture so the value reflects the change straight away.
     */
    public void setTransforms(TransformChain chain) {
        this.transforms = chain == null ? TransformChain.EMPTY : chain;
        clearCaptureState();
        String raw = this.lastRawCapture;
        if (raw != null) storeCapture(raw, this.transforms);
        notifyChanges();
    }

    public boolean isCaptureFromRequests() {
        return captureFromRequests;
    }

    public void setCaptureFromRequests(boolean captureFromRequests) {
        this.captureFromRequests = captureFromRequests;
    }

    public boolean isValid() {
        return regex != null;
    }

    @Override
    public String getValuePreview() {
        return this.value;
    }

    public static String createDvarString(String identifier) {
        return DVAR_PREFIX + identifier + DVAR_SUFFIX;
    }

    public static Pattern createDvarPattern(String identifier) {
        return Pattern.compile(Pattern.quote(DVAR_PREFIX + identifier + DVAR_SUFFIX));
    }

    public static Pattern createDvarCaptureRegex() {
        return Pattern.compile("\\$DVAR:([^$]+)\\$");
    }
}

