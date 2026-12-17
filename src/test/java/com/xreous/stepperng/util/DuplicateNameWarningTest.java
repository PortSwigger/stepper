package com.xreous.stepperng.util;

import com.xreous.stepperng.sequence.StepSequence;
import com.xreous.stepperng.step.Step;
import com.xreous.stepperng.variable.PromptVariable;
import com.xreous.stepperng.variable.RegexVariable;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DuplicateNameWarningTest {

    @Test
    void stepCollisionsIgnoreCase() {
        Map<String, List<String>> c = DuplicateNameWarning.findStepCollisions(List.of("token", "csrf", "Token", "other"));
        assertEquals(Map.of("token", List.of("token", "Token")), c);
    }

    @Test
    void stepCollisionsExactRepeat() {
        assertEquals(Map.of("a", List.of("a", "a")), DuplicateNameWarning.findStepCollisions(List.of("a", "a")));
    }

    @Test
    void noStepCollisions() {
        assertTrue(DuplicateNameWarning.findStepCollisions(List.of("a", "b", "", " ")).isEmpty());
    }

    @Test
    void exactRepeatsAcrossStepsAreTheSharedNameFeature() {
        assertTrue(DuplicateNameWarning.findCaseVariants(List.of("jwt", "jwt", "jwt")).isEmpty());
    }

    @Test
    void caseVariantsAcrossStepsAreReported() {
        assertEquals(Map.of("jwt", Set.of("jwt", "JWT")),
                DuplicateNameWarning.findCaseVariants(List.of("jwt", "csrf", "JWT", "jwt")));
    }

    private static Step step(StepSequence seq, String title) {
        Step s = new Step(seq, title);
        seq.getSteps().add(s);
        return s;
    }

    @Test
    void describeCoversPreAndPostInOneStep() {
        StepSequence seq = new StepSequence("Login");
        Step login = step(seq, "login");
        login.getVariableManager().addVariable(new PromptVariable("token"));
        login.getVariableManager().addVariable(new RegexVariable("token", "x"));
        String d = DuplicateNameWarning.describeStepVariableCollision(login, "token");
        assertNotNull(d);
        assertTrue(d.contains("2 times"), d);
    }

    @Test
    void describeIgnoresSharedNameAcrossSteps() {
        StepSequence seq = new StepSequence("Login");
        Step a = step(seq, "a");
        Step b = step(seq, "b");
        a.getVariableManager().addVariable(new RegexVariable("jwt", "x"));
        b.getVariableManager().addVariable(new RegexVariable("jwt", "y"));
        assertNull(DuplicateNameWarning.describeStepVariableCollision(a, "jwt"));
        assertTrue(DuplicateNameWarning.summariseStepVariables(seq).isEmpty());
    }

    @Test
    void describeFlagsCaseVariantAcrossSteps() {
        StepSequence seq = new StepSequence("Login");
        Step a = step(seq, "a");
        Step b = step(seq, "b");
        a.getVariableManager().addVariable(new RegexVariable("jwt", "x"));
        b.getVariableManager().addVariable(new RegexVariable("JWT", "y"));
        String d = DuplicateNameWarning.describeStepVariableCollision(b, "JWT");
        assertNotNull(d);
        assertTrue(d.contains("differ only by case"), d);
        assertEquals(1, DuplicateNameWarning.summariseStepVariables(seq).size());
    }

    @Test
    void describeReusesCachedResultUntilIdentifiersChange() {
        StepSequence seq = new StepSequence("Login");
        Step a = step(seq, "a");
        Step b = step(seq, "b");
        RegexVariable lower = new RegexVariable("jwt", "x");
        RegexVariable upper = new RegexVariable("JWT", "y");
        a.getVariableManager().addVariable(lower);
        b.getVariableManager().addVariable(upper);

        String first = DuplicateNameWarning.describeStepVariableCollision(b, "JWT");
        assertNotNull(first);
        assertSame(first, DuplicateNameWarning.describeStepVariableCollision(b, "JWT"), "repeat paint hits the cache");

        // setIdentifier fires no event; the snapshot check still sees the rename.
        upper.setIdentifier("other");
        assertNull(DuplicateNameWarning.describeStepVariableCollision(b, "other"));
        assertNull(DuplicateNameWarning.describeStepVariableCollision(a, "jwt"));

        upper.setIdentifier("Jwt");
        assertNotNull(DuplicateNameWarning.describeStepVariableCollision(a, "jwt"));

        // Direct edits to the step list, as import and drag-and-drop do, also invalidate it.
        seq.getSteps().remove(b);
        assertNull(DuplicateNameWarning.describeStepVariableCollision(a, "jwt"));

        a.getVariableManager().addVariable(new PromptVariable("jwt"));
        assertTrue(DuplicateNameWarning.describeStepVariableCollision(a, "jwt").contains("2 times"));
        a.getVariableManager().removeVariable(lower);
        assertNull(DuplicateNameWarning.describeStepVariableCollision(a, "jwt"));
    }
}
