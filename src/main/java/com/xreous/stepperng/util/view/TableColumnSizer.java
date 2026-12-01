package com.xreous.stepperng.util.view;

import javax.swing.JTable;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.TableColumnModelEvent;
import javax.swing.event.TableColumnModelListener;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import java.awt.FontMetrics;

/**
 * Derives JTable column widths from FontMetrics + per-column soft character caps.
 *
 * <p>Caps only bound the width a column is given automatically; they never stop the operator
 * dragging a column wider. Use {@link #install} to re-pack when rows are added or removed, until
 * the operator resizes a column by hand.
 */
public final class TableColumnSizer {

    /** Cap value meaning "header width only": for checkbox and short fixed-format columns. */
    public static final int HEADER = -1;

    private static final String USER_SIZED = "stepper.columnsUserSized";
    /**
     * How far past its automatic width an operator can drag a non-fill column. Kept finite on
     * purpose: JTable shares spare width in proportion to (max - preferred), so a finite max on
     * every column except the fill column (cap 0) sends the spare space to the fill column instead
     * of spreading it evenly over checkbox and timestamp columns.
     */
    private static final int DRAG_HEADROOM_EM = 60;
    /** Starting width for fill columns (cap 0), so a value column isn't header-narrow before values arrive. */
    private static final int FILL_MIN_PREF_EM = 16;

    private TableColumnSizer() {}

    /**
     * Size columns to fit header + row content, clamped by {@code softCapChars}.
     * A cap of {@code 0} means unbounded; {@link #HEADER} sizes to the header (or a Boolean
     * checkbox). Columns past {@code softCapChars.length} are left alone.
     */
    public static void pack(JTable table, int[] softCapChars) {
        if (table == null || table.getColumnCount() == 0) return;
        TableColumnModel cm = table.getColumnModel();
        FontMetrics fm = table.getFontMetrics(table.getFont());
        int emWidth = Math.max(1, fm.charWidth('M'));
        int padding = emWidth * 2; // ~2 chars for cell insets

        int limit = Math.min(cm.getColumnCount(), softCapChars.length);
        for (int col = 0; col < limit; col++) {
            int headerW = headerWidth(table, col) + padding;
            int cap = softCapChars[col];
            int needed = headerW;
            if (cap != HEADER) {
                int rows = table.getRowCount();
                for (int r = 0; r < rows; r++) {
                    Object v = table.getValueAt(r, col);
                    if (v != null && !(v instanceof Boolean)) {
                        needed = Math.max(needed, fm.stringWidth(v.toString()) + padding);
                    }
                }
            }
            int pref = cap > 0 ? Math.max(headerW, Math.min(needed, emWidth * cap))
                    : cap == 0 ? Math.max(needed, emWidth * FILL_MIN_PREF_EM)
                    : needed;
            TableColumn c = cm.getColumn(col);
            // Header-width columns (checkboxes, short flags) never shrink below their header.
            c.setMinWidth(cap == HEADER ? pref : Math.min(headerW, emWidth * 4));
            c.setMaxWidth(cap == 0 ? Integer.MAX_VALUE : pref + emWidth * DRAG_HEADROOM_EM);
            c.setPreferredWidth(pref);
        }
    }

    /**
     * Packs now, then again whenever the row count changes, until the operator drags a column
     * edge. Value-only updates never re-pack, so widths stay put while values refresh.
     */
    public static void install(JTable table, int[] softCapChars) {
        install(table, () -> pack(table, softCapChars));
    }

    /** As {@link #install(JTable, int[])} with a custom packing routine. */
    public static void install(JTable table, Runnable packer) {
        packer.run();
        int[] lastRows = {table.getRowCount()};
        table.getModel().addTableModelListener(e -> {
            int rows = table.getRowCount();
            if (rows == lastRows[0] || isUserSized(table)) return;
            lastRows[0] = rows;
            javax.swing.SwingUtilities.invokeLater(packer);
        });
        table.getColumnModel().addColumnModelListener(new TableColumnModelListener() {
            @Override public void columnMarginChanged(ChangeEvent e) {
                if (table.getTableHeader() != null && table.getTableHeader().getResizingColumn() != null) {
                    table.putClientProperty(USER_SIZED, Boolean.TRUE);
                }
            }
            @Override public void columnAdded(TableColumnModelEvent e) {}
            @Override public void columnRemoved(TableColumnModelEvent e) {}
            @Override public void columnMoved(TableColumnModelEvent e) {}
            @Override public void columnSelectionChanged(ListSelectionEvent e) {}
        });
    }

    /** Max width for a non-fill column whose preferred width is {@code pref}; see {@link #DRAG_HEADROOM_EM}. */
    public static int dragLimit(JTable table, int pref) {
        return pref + Math.max(1, table.getFontMetrics(table.getFont()).charWidth('M')) * DRAG_HEADROOM_EM;
    }

    public static boolean isUserSized(JTable table) {
        return Boolean.TRUE.equals(table.getClientProperty(USER_SIZED));
    }

    /** Width of the column's header text in the header font (which is often bold). */
    public static int headerWidth(JTable table, int col) {
        java.awt.Font headerFont = table.getTableHeader() != null && table.getTableHeader().getFont() != null
                ? table.getTableHeader().getFont() : table.getFont();
        return table.getFontMetrics(headerFont).stringWidth(String.valueOf(table.getColumnName(col)));
    }

    /** Size a column to {@code sample} (or its header, if wider) and never narrower. The operator can still widen it. */
    public static void fitToSample(JTable table, int col, String sample) {
        if (table == null || col < 0 || col >= table.getColumnCount()) return;
        FontMetrics fm = table.getFontMetrics(table.getFont());
        int pad = fm.charWidth('M') * 2;
        int w = Math.max(fm.stringWidth(sample), headerWidth(table, col)) + pad;
        TableColumn c = table.getColumnModel().getColumn(col);
        c.setMinWidth(w); // fixed-format content (timestamps) stays readable when the table is squeezed
        c.setMaxWidth(w + fm.charWidth('M') * DRAG_HEADROOM_EM);
        c.setPreferredWidth(w);
    }

    /** Hard-cap a single column to fit a max-digit string (e.g., "9999" for row-index columns). */
    public static void fixWidthForDigits(JTable table, int col, int digits) {
        if (table == null || col < 0 || col >= table.getColumnCount()) return;
        FontMetrics fm = table.getFontMetrics(table.getFont());
        int w = fm.stringWidth("9".repeat(Math.max(1, digits))) + fm.charWidth('M') * 2;
        TableColumn c = table.getColumnModel().getColumn(col);
        c.setMinWidth(w);
        c.setPreferredWidth(w);
        c.setMaxWidth(w);
    }
}
