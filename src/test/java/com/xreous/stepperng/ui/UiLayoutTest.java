package com.xreous.stepperng.ui;

import com.xreous.stepperng.condition.ConditionFailAction;
import com.xreous.stepperng.condition.StepCondition;
import com.xreous.stepperng.condition.view.StepConditionPanel;
import com.xreous.stepperng.sequence.StepSequence;
import com.xreous.stepperng.sequence.view.SequenceOverviewPanel;
import com.xreous.stepperng.step.Step;
import com.xreous.stepperng.step.view.StepPanel;
import com.xreous.stepperng.util.view.TableColumnSizer;
import com.xreous.stepperng.variable.PromptVariable;
import com.xreous.stepperng.variable.RegexVariable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.swing.*;
import javax.swing.table.TableColumn;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Layout regressions for the step and overview panels, at normal and large (HiDPI-like) font
 * sizes. Each test also writes a screenshot to {@link UiHarness#OUT_DIR} for eyeballing.
 */
@Tag("ui")
class UiLayoutTest {

    @BeforeAll
    static void stubBurp() { UiHarness.installMontoyaStub(); }

    @AfterAll
    static void unstubBurp() { UiHarness.removeMontoyaStub(); }

    private static StepSequence sequenceWithTwoSteps() {
        StepSequence seq = new StepSequence("Login");
        seq.getSteps().add(new Step(seq, "POST /login"));
        seq.getSteps().add(new Step(seq, "GET /me"));
        return seq;
    }

    private static int varsPaneHeight(StepPanel sp) throws Exception {
        JSplitPane right = UiHarness.field(sp, "rightSplit");
        return right.getHeight() - right.getDividerLocation() - right.getDividerSize();
    }

    /** Smallest number of rows any variable table can show in full right now. */
    private static double visibleRows(StepPanel sp) {
        double min = Double.MAX_VALUE;
        for (JTable t : UiHarness.tables(sp)) {
            min = Math.min(min, t.getParent().getHeight() / (double) t.getRowHeight());
        }
        return min;
    }

    @ParameterizedTest(name = "font x{0}")
    @ValueSource(floats = {1.0f, 1.6f})
    void variablePaneShowsEveryRowAndKeepsOperatorHeight(float scale) throws Exception {
        Runnable undo = UiHarness.scaleFonts(scale);
        try {
            StepSequence seq = sequenceWithTwoSteps();
            Step step = seq.getSteps().get(0);
            StepPanel[] holder = new StepPanel[1];
            UiHarness.onEdt(() -> {
                holder[0] = new StepPanel(step, p -> {});
                UiHarness.installTableHeaders(holder[0]);
                holder[0].setSize(1500, 950);
            });
            StepPanel sp = holder[0];
            UiHarness.settle(sp);
            assertTrue(visibleRows(sp) >= 2.95, "empty tables should have room for 3 rows, got " + visibleRows(sp));

            for (int i = 1; i <= 4; i++) {
                int n = i;
                UiHarness.onEdt(() -> step.getVariableManager().addVariable(new RegexVariable("token" + n, "t" + n + "=(\\w+)")));
                UiHarness.settle(sp);
            }
            UiHarness.onEdt(() -> step.getVariableManager().addVariable(new PromptVariable("otp")));
            UiHarness.settle(sp);
            assertTrue(visibleRows(sp) >= 3.95, "4 rows must all be visible after adding, got " + visibleRows(sp));
            UiHarness.snap(sp, "step-panel-x" + scale);

            // The operator drags the pane taller; adding and removing must not shrink it.
            JSplitPane right = UiHarness.field(sp, "rightSplit");
            UiHarness.onEdt(() -> right.setDividerLocation(300));
            UiHarness.settle(sp);
            int dragged = varsPaneHeight(sp);
            UiHarness.onEdt(() -> step.getVariableManager().addVariable(new RegexVariable("csrf", "csrf=(\\w+)")));
            UiHarness.settle(sp);
            assertEquals(dragged, varsPaneHeight(sp), "adding a variable shrank a pane the operator had sized");
            UiHarness.onEdt(() -> step.getVariableManager().removeVariable(step.getVariableManager().getVariables().get(0)));
            UiHarness.settle(sp);
            assertEquals(dragged, varsPaneHeight(sp), "removing a variable resized the pane");
        } finally {
            undo.run();
        }
    }

    @ParameterizedTest(name = "font x{0}")
    @ValueSource(floats = {1.0f, 1.6f})
    void overviewTimestampIsReadableAndColumnsResizable(float scale) throws Exception {
        Runnable undo = UiHarness.scaleFonts(scale);
        try {
            StepSequence seq = sequenceWithTwoSteps();
            RegexVariable jwt = new RegexVariable("jwt", "\"jwt\":\"([^\"]+)\"");
            seq.getSteps().get(1).getVariableManager().addVariable(jwt);
            jwt.setValue("eyJhbGciOiJIUzI1NiJ9." + "x".repeat(200) + ".sig");

            SequenceOverviewPanel[] holder = new SequenceOverviewPanel[1];
            UiHarness.onEdt(() -> {
                holder[0] = new SequenceOverviewPanel(seq);
                holder[0].setSize(1500, 700);
            });
            SequenceOverviewPanel ov = holder[0];
            UiHarness.settle(ov);
            UiHarness.onEdt(() -> {
                var m = SequenceOverviewPanel.class.getDeclaredMethod("doRefresh");
                m.setAccessible(true);
                m.invoke(ov); // refresh() is a no-op while not showing, which headless panels never are
            });
            UiHarness.settle(ov);
            UiHarness.snap(ov, "overview-x" + scale);

            JTable published = UiHarness.tables(ov).stream()
                    .filter(t -> t.getColumnCount() == 6).findFirst().orElseThrow();
            TableColumn updated = published.getColumnModel().getColumn(5);
            FontMetrics fm = published.getFontMetrics(published.getFont());
            assertTrue(updated.getWidth() >= fm.stringWidth("88:88:88"),
                    "Updated column clips its timestamp: " + updated.getWidth() + "px");
            assertTrue(updated.getMaxWidth() > updated.getWidth() + fm.charWidth('M') * 10,
                    "Updated column cannot be dragged wider (max " + updated.getMaxWidth() + ")");
            TableColumn checkbox = published.getColumnModel().getColumn(0);
            assertTrue(checkbox.getWidth() >= TableColumnSizer.headerWidth(published, 0),
                    "Published header is clipped");
            assertTrue(published.getColumnModel().getColumn(4).getWidth()
                            > published.getColumnModel().getColumn(5).getWidth(),
                    "Value column should take the spare width");
        } finally {
            undo.run();
        }
    }

    @ParameterizedTest(name = "font x{0}")
    @ValueSource(floats = {1.0f, 1.6f})
    void conditionStripWrapsWholeClauses(float scale) throws Exception {
        Runnable undo = UiHarness.scaleFonts(scale);
        try {
            StepSequence seq = sequenceWithTwoSteps();
            Step a = seq.getSteps().get(0);
            Step b = seq.getSteps().get(1);
            StepCondition retrying = new StepCondition(StepCondition.ConditionType.STATUS_CODE, "200",
                    StepCondition.MatchMode.MATCHES, ConditionFailAction.GOTO_STEP, b.getStepId(), 3, 500L);
            for (StepCondition cond : new StepCondition[]{new StepCondition(), retrying}) {
                for (int width : new int[]{1500, 1150, 800, 520}) {
                    a.setCondition(cond);
                    JPanel host = new JPanel(new BorderLayout());
                    StepConditionPanel[] cp = new StepConditionPanel[1];
                    UiHarness.onEdt(() -> {
                        cp[0] = new StepConditionPanel(a);
                        host.add(cp[0], BorderLayout.NORTH);
                        host.setSize(width, 600);
                        UiHarness.layoutAll(host);
                        host.setSize(width, cp[0].getPreferredSize().height);
                        UiHarness.layoutAll(host);
                    });
                    String label = (cond == retrying ? "retry" : "plain") + " w=" + width + " x" + scale;
                    for (Component clause : cp[0].getComponents()) {
                        if (!clause.isVisible()) continue;
                        assertTrue(clause.getX() + clause.getWidth() <= width,
                                label + ": a clause runs past the panel edge");
                        assertTrue(clause.getY() + clause.getHeight() <= cp[0].getHeight(),
                                label + ": a clause is cut off at the bottom");
                    }
                    if (width == 800) UiHarness.snap(host, "condition-" + (cond == retrying ? "retry" : "plain") + "-x" + scale);
                }
            }
        } finally {
            undo.run();
        }
    }

    @Test
    void gotoCombosTrackStepsAddedAfterThePanel() throws Exception {
        StepSequence seq = sequenceWithTwoSteps();
        Step a = seq.getSteps().get(0);
        StepConditionPanel[] cp = new StepConditionPanel[1];
        UiHarness.onEdt(() -> cp[0] = new StepConditionPanel(a));
        JComboBox<?> thenGoto = UiHarness.field(cp[0], "gotoCombo");
        JComboBox<?> elseGoto = UiHarness.field(cp[0], "elseGotoCombo");
        assertEquals(2, thenGoto.getItemCount(), "placeholder + the other step");

        Step c = new Step(seq, "POST /logout");
        seq.getSteps().add(c);
        Object selectedBefore = thenGoto.getSelectedItem();
        UiHarness.onEdt(() -> cp[0].refreshStepCombos());
        assertEquals(3, thenGoto.getItemCount(), "new step listed in Then goto");
        assertEquals(3, elseGoto.getItemCount(), "new step listed in Else goto");
        assertEquals("3: POST /logout", thenGoto.getItemAt(2).toString());

        // An unchanged list is left as is rather than rebuilt.
        Object third = thenGoto.getItemAt(2);
        UiHarness.onEdt(() -> cp[0].refreshStepCombos());
        assertSame(third, thenGoto.getItemAt(2));
        assertEquals(selectedBefore.toString(), thenGoto.getSelectedItem().toString());

        seq.getSteps().remove(c);
        UiHarness.onEdt(() -> cp[0].refreshStepCombos());
        assertEquals(2, thenGoto.getItemCount(), "removed step dropped");
    }
}
