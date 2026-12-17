package com.xreous.stepperng.util.view;

import com.xreous.stepperng.step.Step;
import com.xreous.stepperng.util.DuplicateNameWarning;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.util.function.Supplier;

/** Identifier cell: warning colour and an explanatory tooltip when the identifier collides. */
public class IdentifierCollisionRenderer extends DefaultTableCellRenderer {

    private final Supplier<Step> stepSupplier;

    public IdentifierCollisionRenderer(Supplier<Step> stepSupplier) {
        this.stepSupplier = stepSupplier;
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                   boolean hasFocus, int row, int column) {
        // Reset first: DefaultTableCellRenderer otherwise keeps the last explicit colour for every later cell.
        setForeground(null);
        setBackground(null);
        Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
        String collision = value instanceof String id
                ? DuplicateNameWarning.describeStepVariableCollision(stepSupplier.get(), id) : null;
        if (collision != null) {
            if (!isSelected) c.setForeground(Themes.warningForeground(table));
            setToolTipText("<html>" + escape(collision).replace("\n", "<br>") + "</html>");
        } else {
            setToolTipText(null);
        }
        return c;
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
