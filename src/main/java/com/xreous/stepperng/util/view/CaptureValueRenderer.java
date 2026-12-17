package com.xreous.stepperng.util.view;

import com.xreous.stepperng.variable.StepVariable;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.util.function.IntFunction;

/**
 * Value cell for captured variables. When the last capture failed to transform, the cell is
 * highlighted (the value shown is the previous one) and the tooltip carries the error and the raw match.
 */
public class CaptureValueRenderer extends DefaultTableCellRenderer {

    private static final int RAW_PREVIEW_CHARS = 200;
    private final IntFunction<StepVariable> variableAtRow;

    public CaptureValueRenderer(IntFunction<StepVariable> variableAtRow) {
        this.variableAtRow = variableAtRow;
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                   boolean hasFocus, int row, int column) {
        setForeground(null);
        setBackground(null);
        Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
        StepVariable var = null;
        try {
            var = variableAtRow.apply(table.convertRowIndexToModel(row));
        } catch (IndexOutOfBoundsException ignored) {
            // Row removed between paint scheduling and render.
        }
        String error = var != null ? var.getTransformError() : null;
        if (error != null) {
            if (!isSelected) {
                c.setBackground(Themes.badBackground(table));
                c.setForeground(Color.WHITE);
            }
            String raw = var.getLastRawCapture();
            if (raw != null && raw.length() > RAW_PREVIEW_CHARS) raw = raw.substring(0, RAW_PREVIEW_CHARS) + "…";
            setToolTipText("<html><b>Transform failed; previous value kept.</b><br>"
                    + IdentifierCollisionRenderer.escape(error)
                    + (raw != null ? "<br>Raw capture: <code>" + IdentifierCollisionRenderer.escape(raw) + "</code>" : "")
                    + "</html>");
        } else {
            setToolTipText(null);
        }
        return c;
    }
}
