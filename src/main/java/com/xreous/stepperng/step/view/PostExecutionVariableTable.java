package com.xreous.stepperng.step.view;

import com.xreous.stepperng.step.Step;
import com.xreous.stepperng.step.StepVariableManager;
import com.xreous.stepperng.util.DuplicateNameWarning;
import com.xreous.stepperng.util.dialog.TransformChainDialog;
import com.xreous.stepperng.util.view.CaptureValueRenderer;
import com.xreous.stepperng.util.view.IdentifierCollisionRenderer;
import com.xreous.stepperng.util.view.PostExecutionStepVariableEditor;
import com.xreous.stepperng.util.view.PostExecutionStepVariableRenderer;
import com.xreous.stepperng.util.view.TableColumnSizer;
import com.xreous.stepperng.variable.PostExecutionStepVariable;
import com.xreous.stepperng.variable.RegexVariable;
import com.xreous.stepperng.variable.VariableManager;
import com.xreous.stepperng.variable.StepVariable;
import com.xreous.stepperng.variable.listener.StepVariableListener;
import com.xreous.stepperng.variable.transform.TransformChain;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

public class PostExecutionVariableTable extends JTable {

    static final int COL_IDENTIFIER = 0;
    static final int COL_CONDITION = 1;
    static final int COL_TRANSFORM = 2;
    static final int COL_VALUE = 3;
    static final int COL_PUBLISHED = 4;

    private final VariableManager variableManager;
    private Step step;

    public PostExecutionVariableTable(VariableManager variableManager){
        this(variableManager, null);
    }

    public PostExecutionVariableTable(VariableManager variableManager, Step step){
        super();
        this.variableManager = variableManager;
        this.step = step;
        this.setModel(new PostExecutionVariableTableModel(variableManager));
        this.getColumnModel().getColumn(COL_IDENTIFIER).setCellRenderer(new IdentifierCollisionRenderer(this::currentStep));
        this.getColumnModel().getColumn(COL_CONDITION).setCellRenderer(new PostExecutionStepVariableRenderer());
        this.getColumnModel().getColumn(COL_CONDITION).setCellEditor(new PostExecutionStepVariableEditor());
        this.getColumnModel().getColumn(COL_TRANSFORM).setCellRenderer(new TransformSummaryRenderer());
        this.getColumnModel().getColumn(COL_VALUE).setCellRenderer(new CaptureValueRenderer(this::variableAt));
        this.createDefaultTableHeader();

        FontMetrics metrics = this.getFontMetrics(this.getFont());
        int fontHeight = metrics.getHeight();
        this.setRowHeight( fontHeight + 10 );

        this.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);

        // Columns: Identifier, Condition, Transform, Value (uncapped so it fills the viewport), Published
        TableColumnSizer.install(this, new int[]{16, 24, 20, 0, TableColumnSizer.HEADER});

        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) { handlePopup(e); }
            @Override
            public void mouseReleased(MouseEvent e) { handlePopup(e); }
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
                int row = rowAtPoint(e.getPoint());
                if (row >= 0 && columnAtPoint(e.getPoint()) == COL_TRANSFORM) {
                    StepVariable var = variableAt(row);
                    if (var instanceof RegexVariable rv) editTransforms(rv);
                }
            }
        });
    }

    private Step currentStep() {
        if (step != null) return step;
        return variableManager instanceof StepVariableManager svm ? svm.getStep() : null;
    }

    private StepVariable variableAt(int row) {
        return variableManager.getPostExecutionVariables().get(row);
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        int col = columnAtPoint(e.getPoint());
        if (col == COL_TRANSFORM && rowAtPoint(e.getPoint()) >= 0) return "Double-click to edit transforms";
        return super.getToolTipText(e);
    }

    private void editTransforms(RegexVariable var) {
        String sample = var.getLastRawCapture();
        if (sample == null) {
            Step s = currentStep();
            if (s != null) sample = var.peekRawCapture(s.getResponse());
        }
        TransformChain edited = TransformChainDialog.show(this, var.getIdentifier(), var.getTransforms(), sample);
        if (edited != null && !edited.equals(var.getTransforms())) var.setTransforms(edited);
    }

    private void handlePopup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int row = rowAtPoint(e.getPoint());
        if (row < 0 || row >= variableManager.getPostExecutionVariables().size()) return;
        setRowSelectionInterval(row, row);
        PostExecutionStepVariable var = variableManager.getPostExecutionVariables().get(row);

        JPopupMenu menu = new JPopupMenu();

        String seqTitle = (step != null && step.getSequence() != null) ? step.getSequence().getTitle() : null;
        if (seqTitle != null) {
            String usage = "$VAR:" + seqTitle + ":" + var.getIdentifier() + "$";
            JMenuItem copyRef = new JMenuItem("Copy Variable Reference: " + usage);
            copyRef.addActionListener(a -> copyToClipboard(usage));
            menu.add(copyRef);
        }
        String inSeqUsage = "$VAR:" + var.getIdentifier() + "$";
        JMenuItem copyInSeqRef = new JMenuItem("Copy In-Sequence Reference: " + inSeqUsage);
        copyInSeqRef.addActionListener(a -> copyToClipboard(inSeqUsage));
        menu.add(copyInSeqRef);

        String val = var.getValue();
        if (val != null && !val.isEmpty()) {
            String displayVal = val.length() > 60 ? val.substring(0, 60) + "..." : val;
            JMenuItem copyValue = new JMenuItem("Copy Value: " + displayVal);
            copyValue.addActionListener(a -> copyToClipboard(val));
            menu.add(copyValue);
        }

        String raw = var.getLastRawCapture();
        if (raw != null && !raw.isEmpty() && var instanceof RegexVariable rv && !rv.getTransforms().isEmpty()) {
            JMenuItem copyRaw = new JMenuItem("Copy Raw Capture (before transforms)");
            copyRaw.addActionListener(a -> copyToClipboard(raw));
            menu.add(copyRaw);
        }

        JMenuItem copyName = new JMenuItem("Copy Variable Name: " + var.getIdentifier());
        copyName.addActionListener(a -> copyToClipboard(var.getIdentifier()));
        menu.add(copyName);

        if (var instanceof RegexVariable rv && rv.getConditionText() != null && !rv.getConditionText().isEmpty()) {
            JMenuItem copyRegex = new JMenuItem("Copy Regex");
            copyRegex.addActionListener(a -> copyToClipboard(rv.getConditionText()));
            menu.add(copyRegex);
        }

        menu.addSeparator();
        if (var instanceof RegexVariable rv) {
            JMenuItem editTransforms = new JMenuItem("Edit Transforms…");
            editTransforms.addActionListener(a -> editTransforms(rv));
            menu.add(editTransforms);
        }
        JMenuItem togglePublished = new JMenuItem(var.isPublished() ? "Unpublish" : "Publish");
        togglePublished.addActionListener(a -> {
            var.setPublished(!var.isPublished());
            ((AbstractTableModel) getModel()).fireTableRowsUpdated(row, row);
        });
        menu.add(togglePublished);

        menu.show(this, e.getX(), e.getY());
    }

    private void copyToClipboard(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    public void setStep(Step step) {
        this.step = step;
    }

    /** Empty chains read as a muted "none" so the column doesn't look broken or unfinished. */
    private static class TransformSummaryRenderer extends javax.swing.table.DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            setForeground(null);
            setBackground(null);
            boolean empty = value == null || value.toString().isEmpty();
            Component c = super.getTableCellRendererComponent(table, empty ? "none" : value, isSelected, hasFocus, row, column);
            if (empty && !isSelected) c.setForeground(com.xreous.stepperng.util.view.Themes.disabledForeground(table));
            return c;
        }
    }

    private class PostExecutionVariableTableModel extends AbstractTableModel implements StepVariableListener {

        private final VariableManager variableManager;

        private PostExecutionVariableTableModel(VariableManager variableManager){
            this.variableManager = variableManager;
            this.variableManager.addVariableListener(this);
        }

        @Override
        public Class<?> getColumnClass(int i) {
            if (i == COL_PUBLISHED) return Boolean.class;
            return String.class;
        }

        @Override
        public String getColumnName(int i) {
            switch(i){
                case COL_IDENTIFIER: return "Identifier";
                case COL_CONDITION: return "Condition";
                case COL_TRANSFORM: return "Transform";
                case COL_VALUE: return "Value";
                case COL_PUBLISHED: return "Published";
                default: return "N/A";
            }
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == COL_IDENTIFIER || column == COL_CONDITION || column == COL_PUBLISHED;
        }

        @Override
        public int getRowCount() {
            return this.variableManager.getPostExecutionVariables().size();
        }

        @Override
        public int getColumnCount() {
            return 5;
        }

        @Override
        public Object getValueAt(int row, int col) {
            PostExecutionStepVariable variable = this.variableManager.getPostExecutionVariables().get(row);
            switch (col){
                case COL_IDENTIFIER: return variable.getIdentifier();
                case COL_CONDITION: return variable;
                case COL_TRANSFORM: return variable instanceof RegexVariable rv ? rv.getTransforms().describe() : "";
                case COL_VALUE: return variable.getValue();
                case COL_PUBLISHED: return variable.isPublished();
            }

            return "";
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            PostExecutionStepVariable var = this.variableManager.getPostExecutionVariables().get(row);
            switch (col){
                case COL_IDENTIFIER: {
                    String old = var.getIdentifier();
                    var.setIdentifier((String) value);
                    if (value != null && !value.equals(old)) {
                        DuplicateNameWarning.checkStepVariableName(PostExecutionVariableTable.this, currentStep(), var);
                    }
                    break;
                }
                case COL_CONDITION: var.setCondition((String) value); break;
                case COL_PUBLISHED: var.setPublished((Boolean) value); break;
            }
            this.fireTableRowsUpdated(row, row);
        }

        @Override
        public void onVariableAdded(StepVariable variable) {
            SwingUtilities.invokeLater(this::fireTableDataChanged);
        }

        @Override
        public void onVariableRemoved(StepVariable variable) {
            SwingUtilities.invokeLater(this::fireTableDataChanged);
        }

        @Override
        public void onVariableChange(StepVariable variable) {
            SwingUtilities.invokeLater(this::fireTableDataChanged);
        }
    }
}
