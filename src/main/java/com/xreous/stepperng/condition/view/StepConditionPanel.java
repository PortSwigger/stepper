package com.xreous.stepperng.condition.view;

import com.xreous.stepperng.condition.ConditionFailAction;
import com.xreous.stepperng.condition.StepCondition;
import com.xreous.stepperng.step.Step;
import com.xreous.stepperng.step.view.StepRef;
import com.xreous.stepperng.util.view.Themes;
import com.xreous.stepperng.util.view.WrapLayout;

import javax.swing.*;
import java.awt.*;
import java.util.List;

public class StepConditionPanel extends JPanel {

    private final Step step;
    private final JComboBox<StepCondition.ConditionType> typeCombo;
    private final JTextField patternField;
    private final JComboBox<StepCondition.MatchMode> matchModeCombo;
    private final JComboBox<ConditionFailAction> actionCombo;
    private final JComboBox<StepRef> gotoCombo;
    private final JSpinner retrySpinner;
    private final JSpinner delaySpinner;
    private final JComboBox<ConditionFailAction> elseActionCombo;
    private final JComboBox<StepRef> elseGotoCombo;

    private final JLabel validationHint;
    private final JLabel retryLabel;
    private final JLabel delayLabel;
    private final JLabel msLabel;
    private final JLabel thenLabel;
    private final JLabel elseLabel;
    // Clauses wrap as units, so a label never ends a line with its control on the next one.
    private final JPanel elseClause;
    private final JPanel retryClause;

    /** Gap between clauses; wider than the gap inside one so the groups read as separate. */
    private static final int CLAUSE_GAP = 12;

    private boolean updating = false;

    public StepConditionPanel(Step step) {
        super(new WrapLayout(FlowLayout.LEFT, CLAUSE_GAP, 2));
        this.step = step;
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Themes.lineColor(this)),
                BorderFactory.createEmptyBorder(2, 2, 4, 2)));

        StepCondition cond = step.getCondition();
        if (cond == null) cond = new StepCondition();

        updating = true;

        typeCombo = new JComboBox<>(StepCondition.ConditionType.values());
        typeCombo.setSelectedItem(cond.getType());

        patternField = new JTextField(cond.getPattern(), 16);

        matchModeCombo = new JComboBox<>(StepCondition.MatchMode.values());
        matchModeCombo.setSelectedItem(cond.getMatchMode());

        actionCombo = new JComboBox<>(ConditionFailAction.values());
        actionCombo.setSelectedItem(cond.getAction());

        gotoCombo = new JComboBox<>();
        gotoCombo.setRenderer(new StepRef.Renderer());
        rebuildGotoCombo(gotoCombo, cond.getGotoTarget());

        retrySpinner = new JSpinner(new SpinnerNumberModel(cond.getRetryCount(), 0, 20, 1));
        delaySpinner = new JSpinner(new SpinnerNumberModel((int) cond.getRetryDelayMs(), 0, 30000, 100));

        elseActionCombo = new JComboBox<>(ConditionFailAction.values());
        elseActionCombo.setSelectedItem(cond.getElseAction());

        elseGotoCombo = new JComboBox<>();
        elseGotoCombo.setRenderer(new StepRef.Renderer());
        rebuildGotoCombo(elseGotoCombo, cond.getElseGotoTarget());

        Runnable applyAndUpdate = () -> {
            if (updating) return;
            updateFieldVisibility();
            String gotoTarget = selectedStepId(gotoCombo);
            String elseGotoTarget = selectedStepId(elseGotoCombo);
            StepCondition c = new StepCondition(
                    (StepCondition.ConditionType) typeCombo.getSelectedItem(),
                    patternField.getText(),
                    (StepCondition.MatchMode) matchModeCombo.getSelectedItem(),
                    (ConditionFailAction) actionCombo.getSelectedItem(),
                    gotoTarget != null ? gotoTarget : "",
                    (int) retrySpinner.getValue(),
                    (long) (int) delaySpinner.getValue()
            );
            c.setElseAction((ConditionFailAction) elseActionCombo.getSelectedItem());
            c.setElseGotoTarget(elseGotoTarget != null ? elseGotoTarget : "");
            this.step.setCondition(c);
            if (this.step.getSequence() != null) this.step.getSequence().stepModified(this.step);
        };

        typeCombo.addActionListener(e -> applyAndUpdate.run());
        matchModeCombo.addActionListener(e -> applyAndUpdate.run());
        patternField.addActionListener(e -> applyAndUpdate.run());
        patternField.addFocusListener(new java.awt.event.FocusAdapter() {
            public void focusLost(java.awt.event.FocusEvent e) { applyAndUpdate.run(); }
        });
        actionCombo.addActionListener(e -> applyAndUpdate.run());
        gotoCombo.addActionListener(e -> applyAndUpdate.run());
        retrySpinner.addChangeListener(e -> applyAndUpdate.run());
        delaySpinner.addChangeListener(e -> applyAndUpdate.run());
        elseActionCombo.addActionListener(e -> applyAndUpdate.run());
        elseGotoCombo.addActionListener(e -> applyAndUpdate.run());

        JLabel header = new JLabel("Condition:");
        header.setFont(header.getFont().deriveFont(Font.BOLD));
        add(clause(header, new JLabel("If"), typeCombo));
        add(clause(matchModeCombo, patternField));
        thenLabel = new JLabel("Then");
        add(clause(thenLabel, actionCombo, gotoCombo));
        elseLabel = new JLabel("Else");
        elseClause = clause(elseLabel, elseActionCombo, elseGotoCombo);
        add(elseClause);
        retryLabel = new JLabel("Retry");
        delayLabel = new JLabel("times, every");
        msLabel = new JLabel("ms");
        retryClause = clause(retryLabel, retrySpinner, delayLabel, delaySpinner, msLabel);
        add(retryClause);

        validationHint = new JLabel("  (validation step - action ignored)");
        validationHint.setFont(validationHint.getFont().deriveFont(Font.ITALIC));
        validationHint.setForeground(Themes.disabledForeground(validationHint));
        validationHint.setVisible(false);
        add(validationHint);

        updateFieldVisibility();

        updating = false;
        updateValidationStepState();
    }


    /** A row of related controls that the outer WrapLayout moves to a new line as one piece. */
    private static JPanel clause(Component... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        p.setOpaque(false);
        for (Component c : parts) p.add(c);
        return p;
    }

    private boolean isValidationStep() {
        if (step.getSequence() == null) return false;
        String valId = step.getSequence().getValidationStepId();
        if (valId != null && step.getStepId().equals(valId)) return true;
        return isPostValidationStep();
    }

    private boolean isPostValidationStep() {
        if (step.getSequence() == null) return false;
        String postValId = step.getSequence().getPostValidationStepId();
        return postValId != null && step.getStepId().equals(postValId);
    }

    private void updateValidationStepState() {
        boolean isVal = isValidationStep();
        if (isVal) {
            validationHint.setText(isPostValidationStep()
                    ? "  (post-validation step - action ignored)"
                    : "  (pre-validation step - action ignored)");
        }
        validationHint.setVisible(isVal);
        actionCombo.setEnabled(!isVal);
        gotoCombo.setEnabled(!isVal);
        retrySpinner.setEnabled(!isVal);
        delaySpinner.setEnabled(!isVal);
        thenLabel.setEnabled(!isVal);
        retryLabel.setEnabled(!isVal);
        delayLabel.setEnabled(!isVal);
        msLabel.setEnabled(!isVal);
        elseLabel.setEnabled(!isVal);
        elseActionCombo.setEnabled(!isVal);
        elseGotoCombo.setEnabled(!isVal);
    }

    public void refreshValidationState() {
        updateValidationStepState();
    }

    public void refreshStepCombos() {
        StepCondition cond = step.getCondition();
        String currentGotoId = cond != null ? cond.getGotoTarget() : "";
        String currentElseGotoId = cond != null ? cond.getElseGotoTarget() : "";
        rebuildGotoCombo(gotoCombo, currentGotoId);
        rebuildGotoCombo(elseGotoCombo, currentElseGotoId);
    }

    private void updateFieldVisibility() {
        boolean isAlways = typeCombo.getSelectedItem() == StepCondition.ConditionType.ALWAYS;
        patternField.setVisible(!isAlways);
        matchModeCombo.setVisible(!isAlways);

        retryClause.setVisible(!isAlways);

        boolean showGoto = actionCombo.getSelectedItem() == ConditionFailAction.GOTO_STEP;
        gotoCombo.setVisible(showGoto);

        int retries = (int) retrySpinner.getValue();
        boolean showDelay = !isAlways && retries > 0;
        // "Retry 0" reads as a complete phrase; "Retry 3 times, every 500 ms" once retries are set.
        delayLabel.setVisible(showDelay);
        delaySpinner.setVisible(showDelay);
        msLabel.setVisible(showDelay);

        thenLabel.setText(isAlways ? "→" : "Then");

        boolean showElse = !isAlways;
        elseClause.setVisible(showElse);
        boolean showElseGoto = showElse && elseActionCombo.getSelectedItem() == ConditionFailAction.GOTO_STEP;
        elseGotoCombo.setVisible(showElseGoto);

        revalidate();
        repaint();
    }

    private void rebuildGotoCombo(JComboBox<StepRef> combo, String selectedStepIdOrTitle) {
        // Left alone when unchanged, so frequent step updates do not close an open dropdown.
        if (comboMatchesSiblings(combo)) return;
        boolean wasUpdating = updating;
        updating = true;
        try {
            combo.removeAllItems();
            combo.addItem(StepRef.NONE_GOTO);
            StepRef toSelect = StepRef.NONE_GOTO;
            if (step.getSequence() != null) {
                List<Step> siblings = step.getSequence().getSteps();
                for (int i = 0; i < siblings.size(); i++) {
                    Step s = siblings.get(i);
                    if (s == step) continue;
                    StepRef ref = new StepRef(s, i + 1);
                    combo.addItem(ref);
                    if (selectedStepIdOrTitle != null && !selectedStepIdOrTitle.isEmpty()
                            && (selectedStepIdOrTitle.equals(s.getStepId())
                                || selectedStepIdOrTitle.equalsIgnoreCase(s.getTitle()))) {
                        toSelect = ref;
                    }
                }
            }
            combo.setSelectedItem(toSelect);
        } finally {
            updating = wasUpdating;
        }
    }

    private boolean comboMatchesSiblings(JComboBox<StepRef> combo) {
        if (combo.getItemCount() == 0 || combo.getItemAt(0) != StepRef.NONE_GOTO) return false;
        List<Step> siblings = step.getSequence() != null ? step.getSequence().getSteps() : List.of();
        int idx = 1;
        for (int i = 0; i < siblings.size(); i++) {
            Step s = siblings.get(i);
            if (s == step) continue;
            if (idx >= combo.getItemCount()) return false;
            StepRef existing = combo.getItemAt(idx++);
            if (existing.getStep() != s || !existing.toString().equals(new StepRef(s, i + 1).toString())) return false;
        }
        return idx == combo.getItemCount();
    }

    private static String selectedStepId(JComboBox<StepRef> combo) {
        Object sel = combo.getSelectedItem();
        if (sel instanceof StepRef r) return r.getStepId();
        return null;
    }
}

