package com.xreous.stepperng.variable;

import com.xreous.stepperng.variable.transform.TransformChain;
import com.xreous.stepperng.variable.transform.TransformOption;
import com.xreous.stepperng.variable.transform.TransformStep;
import com.xreous.stepperng.variable.transform.ValueTransform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaptureTransformTest {

    private static final TransformChain URL_THEN_B64 = TransformChain.of(
            new TransformStep(ValueTransform.URL_DECODE), new TransformStep(ValueTransform.BASE64_DECODE));

    @Test
    void regexVariableWithoutTransformStoresMatchVerbatim() {
        RegexVariable v = new RegexVariable("t", "token=([^&\\s]+)");
        v.updateFromResponse("GET /?token=YWI%3D&x=1");
        assertEquals("YWI%3D", v.getValue());
        assertNull(v.getTransformError());
    }

    @Test
    void regexVariableAppliesChainAtCapture() {
        RegexVariable v = new RegexVariable("t", "token=([^&\\s]+)");
        v.setTransforms(URL_THEN_B64);
        v.updateFromResponse("GET /?token=YWI%3D&x=1");
        assertEquals("ab", v.getValue());
        assertEquals("YWI%3D", v.getLastRawCapture());
        assertNull(v.getTransformError());
    }

    @Test
    void failedTransformKeepsPreviousValueAndRecordsError() {
        RegexVariable v = new RegexVariable("t", "token=([^&\\s]+)");
        v.setTransforms(URL_THEN_B64);
        v.updateFromResponse("token=YWI%3D");
        assertEquals("ab", v.getValue());

        v.updateFromResponse("token=%%%");
        assertEquals("ab", v.getValue(), "previous value must be kept");
        assertNotNull(v.getTransformError());
        assertEquals("%%%", v.getLastRawCapture());

        v.updateFromResponse("token=Y2Q%3D");
        assertEquals("cd", v.getValue());
        assertNull(v.getTransformError(), "success clears the error");
    }

    @Test
    void setValueIsNeverTransformed() {
        // Sync, import and sequence arguments go through setValue and must not be re-transformed.
        RegexVariable v = new RegexVariable("t", "token=(\\S+)");
        v.setTransforms(URL_THEN_B64);
        v.setValue("YWI=");
        assertEquals("YWI=", v.getValue());
    }

    @Test
    void dynamicGlobalAppliesChainAndReportsChange() {
        DynamicGlobalVariable d = new DynamicGlobalVariable("sid", "sid=([^;]+)", null);
        d.setTransforms(TransformChain.of(new TransformStep(ValueTransform.URL_DECODE, TransformOption.PLUS_AS_SPACE)));
        assertTrue(d.updateFromResponse("Set-Cookie: sid=a+b%21;", "example.com"));
        assertEquals("a b!", d.getValue());
        assertFalse(d.updateFromResponse("Set-Cookie: sid=a+b%21;", "example.com"), "same value is not a change");
    }

    @Test
    void dynamicGlobalFailureKeepsValue() {
        DynamicGlobalVariable d = new DynamicGlobalVariable("sid", "sid=([^;]+)", null);
        d.setTransforms(TransformChain.of(new TransformStep(ValueTransform.BASE64_DECODE)));
        assertTrue(d.updateFromResponse("sid=YWI=;", null));
        assertFalse(d.updateFromResponse("sid=!!!!;", null));
        assertEquals("ab", d.getValue());
        assertNotNull(d.getTransformError());
    }

    @Test
    void dynamicGlobalReappliesNewChainToLastRawCapture() {
        DynamicGlobalVariable d = new DynamicGlobalVariable("sid", "sid=([^;]+)", null);
        d.updateFromResponse("sid=YWI=;", null);
        assertEquals("YWI=", d.getValue());
        d.setTransforms(TransformChain.of(new TransformStep(ValueTransform.BASE64_DECODE)));
        assertEquals("ab", d.getValue());
    }
}
