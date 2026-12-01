package com.xreous.stepperng.variable.serializer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.xreous.stepperng.sequence.StepSequence;
import com.xreous.stepperng.sequence.serializer.StepSequenceSerializer;
import com.xreous.stepperng.step.Step;
import com.xreous.stepperng.step.serializer.StepSerializer;
import com.xreous.stepperng.variable.DynamicGlobalVariable;
import com.xreous.stepperng.variable.PromptVariable;
import com.xreous.stepperng.variable.RegexVariable;
import com.xreous.stepperng.variable.StaticGlobalVariable;
import com.xreous.stepperng.variable.StepVariable;
import com.xreous.stepperng.variable.transform.TransformChain;
import com.xreous.stepperng.variable.transform.TransformOption;
import com.xreous.stepperng.variable.transform.TransformStep;
import com.xreous.stepperng.variable.transform.ValueTransform;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Transforms survive the whole-file path used by Export, auto-backup and project persistence:
 * sequence -> step -> variable, plus the dynamicVariables section, through the same adapter set
 * that StepperPreferenceFactory registers.
 */
class ExportRoundTripTest {

    /** Mirrors StepperPreferenceFactory.registerTypeAdapters(), which needs Burp to construct. */
    private static Gson exportGson() {
        return new GsonBuilder()
                .registerTypeAdapter(new TypeToken<StepSequence>(){}.getType(), new StepSequenceSerializer())
                .registerTypeAdapter(new TypeToken<Step>(){}.getType(), new StepSerializer())
                .registerTypeAdapter(new TypeToken<StepVariable>(){}.getType(), new VariableSerializer())
                .registerTypeAdapter(new TypeToken<PromptVariable>(){}.getType(), new PromptVariableSerializer())
                .registerTypeAdapter(new TypeToken<RegexVariable>(){}.getType(), new RegexVariableSerializer())
                .registerTypeAdapter(new TypeToken<DynamicGlobalVariable>(){}.getType(), new DynamicGlobalVariableSerializer())
                .registerTypeAdapter(new TypeToken<StaticGlobalVariable>(){}.getType(), new StaticGlobalVariableSerializer())
                .create();
    }

    @Test
    void transformsSurviveExportAndImport() {
        TransformChain stepChain = TransformChain.of(
                new TransformStep(ValueTransform.URL_DECODE, TransformOption.PLUS_AS_SPACE),
                new TransformStep(ValueTransform.BASE64_DECODE));
        TransformChain dvarChain = TransformChain.of(new TransformStep(ValueTransform.JSON_UNESCAPE));

        StepSequence seq = new StepSequence("Login");
        Step step = new Step(seq, "POST /login");
        seq.getSteps().add(step);
        RegexVariable token = new RegexVariable("token", "token=([^&]+)");
        step.getVariableManager().addVariable(token);
        token.setTransforms(stepChain);
        step.getVariableManager().addVariable(new RegexVariable("plain", "p=(\\w+)"));

        DynamicGlobalVariable dvar = new DynamicGlobalVariable("sid", "\"sid\":\"([^\"]+)\"", null);
        dvar.setTransforms(dvarChain);

        // Same shape OptionsPanel export and AutoBackupManager write.
        Gson gson = exportGson();
        JsonObject root = new JsonObject();
        root.add("sequences", gson.toJsonTree(List.of(seq), new TypeToken<ArrayList<StepSequence>>(){}.getType()));
        root.add("dynamicVariables", gson.toJsonTree(List.of(dvar), new TypeToken<ArrayList<DynamicGlobalVariable>>(){}.getType()));
        String json = gson.toJson(root);
        assertTrue(json.contains("\"transforms\""), json);

        JsonObject back = gson.fromJson(json, JsonObject.class);
        List<StepSequence> seqs = gson.fromJson(back.getAsJsonArray("sequences"), new TypeToken<ArrayList<StepSequence>>(){}.getType());
        List<DynamicGlobalVariable> dvars = gson.fromJson(back.getAsJsonArray("dynamicVariables"),
                new TypeToken<ArrayList<DynamicGlobalVariable>>(){}.getType());

        List<StepVariable> vars = seqs.get(0).getSteps().get(0).getVariableManager().getVariables();
        RegexVariable tokenBack = (RegexVariable) vars.stream().filter(v -> v.getIdentifier().equals("token")).findFirst().orElseThrow();
        RegexVariable plainBack = (RegexVariable) vars.stream().filter(v -> v.getIdentifier().equals("plain")).findFirst().orElseThrow();
        assertEquals(stepChain, tokenBack.getTransforms());
        assertTrue(plainBack.getTransforms().isEmpty());
        assertEquals(dvarChain, dvars.get(0).getTransforms());

        // Project persistence (StateManager) saves one sequence at a time via StepSequence.class.
        StepSequence single = gson.fromJson(gson.toJson(seq, StepSequence.class), StepSequence.class);
        RegexVariable singleToken = (RegexVariable) single.getSteps().get(0).getVariableManager().getVariables().get(0);
        assertEquals(stepChain, singleToken.getTransforms());
    }
}
