package com.xreous.stepperng.util.dialog;

import com.xreous.stepperng.Stepper;
import com.xreous.stepperng.variable.transform.TransformChain;
import com.xreous.stepperng.variable.transform.TransformOption;
import com.xreous.stepperng.variable.transform.TransformStep;
import com.xreous.stepperng.variable.transform.ValueTransform;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * Edits the ordered transform chain applied to a variable's captured value, with a live preview
 * of each step's output against a sample (the last raw capture, when there is one).
 */
public class TransformChainDialog extends JDialog {

    private final DefaultListModel<TransformStep> chainModel = new DefaultListModel<>();
    private final JList<ValueTransform> availableList = new JList<>(ValueTransform.values());
    private final JList<TransformStep> chainList = new JList<>(chainModel);
    private final JPanel optionsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final JTextArea sampleArea = new JTextArea(3, 50);
    private final JTextArea previewArea = new JTextArea(6, 50);
    private TransformChain result;

    private TransformChainDialog(Window owner, String title, TransformChain initial, String sample) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        for (TransformStep s : initial.getSteps()) chainModel.addElement(s);
        sampleArea.setText(sample == null ? "" : sample);
        build();
        refreshOptions();
        refreshPreview();
        pack();
        setMinimumSize(getPreferredSize());
        setLocationRelativeTo(owner);
    }

    /**
     * Shows the dialog and returns the edited chain, or null if the operator cancelled.
     * {@code sample} seeds the preview; it may be null.
     */
    public static TransformChain show(Component parent, String variableName, TransformChain initial, String sample) {
        Window owner = parent != null ? SwingUtilities.getWindowAncestor(parent) : null;
        if (owner == null) {
            try {
                Component frame = Stepper.suiteFrame();
                owner = frame instanceof Window w ? w : SwingUtilities.getWindowAncestor(frame);
            } catch (Exception ignored) {}
        }
        TransformChainDialog d = new TransformChainDialog(owner, "Transforms — " + variableName,
                initial == null ? TransformChain.EMPTY : initial, sample);
        d.setVisible(true);
        return d.result;
    }

    private void build() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JLabel intro = new JLabel("<html>Applied in order to each captured value, after the regex match. "
                + "If a step fails, the variable keeps its previous value and the error is shown on the variable.</html>");
        root.add(intro, BorderLayout.NORTH);

        // Available transforms
        availableList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        availableList.setVisibleRowCount(ValueTransform.values().length);
        availableList.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) addSelected();
            }
        });
        JButton addButton = new JButton("Add →");
        addButton.addActionListener(e -> addSelected());
        JPanel availablePanel = new JPanel(new BorderLayout(4, 4));
        availablePanel.add(new JLabel("Available"), BorderLayout.NORTH);
        availablePanel.add(new JScrollPane(availableList), BorderLayout.CENTER);
        availablePanel.add(addButton, BorderLayout.SOUTH);

        // Chain
        chainList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        chainList.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                    boolean isSelected, boolean cellHasFocus) {
                return super.getListCellRendererComponent(list, (index + 1) + ". " + value, index, isSelected, cellHasFocus);
            }
        });
        chainList.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) refreshOptions(); });
        JButton up = new JButton("Up");
        up.addActionListener(e -> move(-1));
        JButton down = new JButton("Down");
        down.addActionListener(e -> move(1));
        JButton remove = new JButton("Remove");
        remove.addActionListener(e -> removeSelected());
        JPanel chainButtons = new JPanel(new GridLayout(1, 0, 4, 0));
        chainButtons.add(up);
        chainButtons.add(down);
        chainButtons.add(remove);
        JPanel chainSouth = new JPanel(new BorderLayout(4, 4));
        chainSouth.add(optionsPanel, BorderLayout.NORTH);
        chainSouth.add(chainButtons, BorderLayout.SOUTH);
        JPanel chainPanel = new JPanel(new BorderLayout(4, 4));
        chainPanel.add(new JLabel("Applied (in order)"), BorderLayout.NORTH);
        chainPanel.add(new JScrollPane(chainList), BorderLayout.CENTER);
        chainPanel.add(chainSouth, BorderLayout.SOUTH);

        JPanel lists = new JPanel(new GridLayout(1, 2, 8, 0));
        lists.add(availablePanel);
        lists.add(chainPanel);

        // Preview
        sampleArea.setLineWrap(true);
        sampleArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refreshPreview(); }
            @Override public void removeUpdate(DocumentEvent e) { refreshPreview(); }
            @Override public void changedUpdate(DocumentEvent e) { refreshPreview(); }
        });
        previewArea.setEditable(false);
        previewArea.setLineWrap(true);
        Font mono = new Font(Font.MONOSPACED, Font.PLAIN, sampleArea.getFont().getSize());
        sampleArea.setFont(mono);
        previewArea.setFont(mono);
        JPanel preview = new JPanel(new GridLayout(2, 1, 0, 4));
        JPanel samplePanel = new JPanel(new BorderLayout(2, 2));
        samplePanel.add(new JLabel("Sample input (last raw capture; editable)"), BorderLayout.NORTH);
        samplePanel.add(new JScrollPane(sampleArea), BorderLayout.CENTER);
        JPanel outPanel = new JPanel(new BorderLayout(2, 2));
        outPanel.add(new JLabel("Preview"), BorderLayout.NORTH);
        outPanel.add(new JScrollPane(previewArea), BorderLayout.CENTER);
        preview.add(samplePanel);
        preview.add(outPanel);

        JPanel center = new JPanel(new BorderLayout(8, 8));
        center.add(lists, BorderLayout.NORTH);
        center.add(preview, BorderLayout.CENTER);
        root.add(center, BorderLayout.CENTER);

        // OK / Cancel
        JButton ok = new JButton("OK");
        ok.addActionListener(e -> { result = currentChain(); setVisible(false); });
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> { result = null; setVisible(false); });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(ok);
        buttons.add(cancel);
        root.add(buttons, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(ok);

        setContentPane(root);
    }

    private TransformChain currentChain() {
        List<TransformStep> steps = new ArrayList<>();
        for (int i = 0; i < chainModel.size(); i++) steps.add(chainModel.get(i));
        return steps.isEmpty() ? TransformChain.EMPTY : new TransformChain(steps);
    }

    private void addSelected() {
        ValueTransform t = availableList.getSelectedValue();
        if (t == null) return;
        chainModel.addElement(new TransformStep(t));
        chainList.setSelectedIndex(chainModel.size() - 1);
        refreshPreview();
    }

    private void removeSelected() {
        int i = chainList.getSelectedIndex();
        if (i < 0) return;
        chainModel.remove(i);
        if (!chainModel.isEmpty()) chainList.setSelectedIndex(Math.min(i, chainModel.size() - 1));
        refreshOptions();
        refreshPreview();
    }

    private void move(int delta) {
        int i = chainList.getSelectedIndex();
        int j = i + delta;
        if (i < 0 || j < 0 || j >= chainModel.size()) return;
        TransformStep s = chainModel.remove(i);
        chainModel.add(j, s);
        chainList.setSelectedIndex(j);
        refreshPreview();
    }

    private void refreshOptions() {
        optionsPanel.removeAll();
        int i = chainList.getSelectedIndex();
        TransformStep step = i >= 0 ? chainModel.get(i) : null;
        if (step != null && step.transform() != null) {
            for (TransformOption option : step.transform().options()) {
                JCheckBox box = new JCheckBox(option.label(), step.has(option));
                box.addActionListener(e -> {
                    int idx = chainList.getSelectedIndex();
                    if (idx < 0) return;
                    chainModel.set(idx, chainModel.get(idx).with(option, box.isSelected()));
                    refreshPreview();
                });
                optionsPanel.add(box);
            }
        }
        optionsPanel.revalidate();
        optionsPanel.repaint();
    }

    private void refreshPreview() {
        TransformChain chain = currentChain();
        String sample = sampleArea.getText();
        if (chain.isEmpty()) {
            previewArea.setText("No transforms: the captured value is stored as matched.");
            return;
        }
        if (sample.isEmpty()) {
            previewArea.setText("No sample. Execute the step, or paste a value above.");
            return;
        }
        TransformChain.Result r = chain.trace(sample);
        StringBuilder sb = new StringBuilder();
        List<TransformStep> steps = chain.getSteps();
        for (int i = 0; i < r.trace().size(); i++) {
            sb.append(i + 1).append(". ").append(steps.get(i).label()).append(" → ").append(r.trace().get(i)).append('\n');
        }
        if (r.ok()) {
            sb.append("\nStored value: ").append(r.value());
        } else {
            sb.append("\nFAILED: ").append(r.error()).append("\nThe variable would keep its previous value.");
        }
        previewArea.setText(sb.toString());
        previewArea.setCaretPosition(0);
    }
}
