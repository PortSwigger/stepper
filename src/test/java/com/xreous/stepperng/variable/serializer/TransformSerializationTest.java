package com.xreous.stepperng.variable.serializer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.xreous.stepperng.variable.DynamicGlobalVariable;
import com.xreous.stepperng.variable.RegexVariable;
import com.xreous.stepperng.variable.transform.TransformChain;
import com.xreous.stepperng.variable.transform.TransformOption;
import com.xreous.stepperng.variable.transform.TransformStep;
import com.xreous.stepperng.variable.transform.ValueTransform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TransformSerializationTest {

    private final Gson gson = new GsonBuilder()
            .registerTypeAdapter(RegexVariable.class, new RegexVariableSerializer())
            .registerTypeAdapter(DynamicGlobalVariable.class, new DynamicGlobalVariableSerializer())
            .create();

    @Test
    void legacyRegexJsonRoundTripsUnchanged() {
        String legacy = "{\"type\":\"Regex\",\"identifier\":\"tok\",\"value\":\"abc\",\"pattern\":\"t=(\\\\w+)\",\"published\":true}";
        RegexVariable v = gson.fromJson(legacy, RegexVariable.class);
        assertTrue(v.getTransforms().isEmpty());
        assertEquals(JsonParser.parseString(legacy), gson.toJsonTree(v));
    }

    @Test
    void regexTransformsRoundTrip() {
        RegexVariable v = new RegexVariable("tok", "t=(\\S+)");
        v.setTransforms(TransformChain.of(
                new TransformStep(ValueTransform.URL_DECODE, TransformOption.PLUS_AS_SPACE),
                new TransformStep(ValueTransform.BASE64_DECODE)));
        v.setValue("decoded");
        JsonObject json = gson.toJsonTree(v).getAsJsonObject();
        assertEquals(JsonParser.parseString("[{\"op\":\"urld\",\"plusAsSpace\":true},{\"op\":\"b64d\"}]"),
                json.get("transforms"));

        RegexVariable back = gson.fromJson(json, RegexVariable.class);
        assertEquals(v.getTransforms(), back.getTransforms());
        assertEquals("decoded", back.getValue(), "stored value is not transformed again on import");
    }

    @Test
    void unknownTransformSurvivesRoundTrip() {
        String json = "{\"type\":\"Regex\",\"identifier\":\"tok\",\"value\":\"\",\"pattern\":\"x\","
                + "\"transforms\":[{\"op\":\"inflate\",\"raw\":true},\"b64d\"]}";
        RegexVariable v = gson.fromJson(json, RegexVariable.class);
        assertEquals(2, v.getTransforms().getSteps().size());
        assertNull(v.getTransforms().getSteps().get(0).transform());
        assertEquals(JsonParser.parseString("[{\"op\":\"inflate\",\"raw\":true},{\"op\":\"b64d\"}]"),
                gson.toJsonTree(v).getAsJsonObject().get("transforms"));
    }

    @Test
    void legacyDvarJsonRoundTripsUnchanged() {
        String legacy = "{\"identifier\":\"sid\",\"regex\":\"sid=(\\\\w+)\",\"hostFilter\":\"example\"}";
        DynamicGlobalVariable d = gson.fromJson(legacy, DynamicGlobalVariable.class);
        assertTrue(d.getTransforms().isEmpty());
        assertEquals(JsonParser.parseString(legacy), gson.toJsonTree(d));
    }

    @Test
    void dvarTransformsRoundTrip() {
        DynamicGlobalVariable d = new DynamicGlobalVariable("sid", "sid=(\\w+)", null);
        d.setTransforms(TransformChain.of(new TransformStep(ValueTransform.HEX_ENCODE)));
        DynamicGlobalVariable back = gson.fromJson(gson.toJson(d), DynamicGlobalVariable.class);
        assertEquals(d.getTransforms(), back.getTransforms());
    }
}
