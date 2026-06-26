package com.github.repeaterlogger;

import javax.swing.table.AbstractTableModel;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Table model for the log table, with columns chosen to mirror Burp's Proxy
 * HTTP history (Host, Method, URL, Status, Length, MIME type, Title, Time,
 * Comment) so the view feels familiar. All mutation happens on the Swing EDT
 * (see {@link LoggerTab}), so internal collections need no synchronization.
 */
public class LogTableModel extends AbstractTableModel {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // Column order roughly follows Burp's HTTP history.
    private static final String[] COLUMNS = {
            "#", "Host", "Method", "URL", "Status", "Length",
            "MIME type", "Title", "RTT (ms)", "Time", "Comment"
    };

    static final int COL_SEQ = 0;
    static final int COL_HOST = 1;
    static final int COL_METHOD = 2;
    static final int COL_URL = 3;
    static final int COL_STATUS = 4;
    static final int COL_LENGTH = 5;
    static final int COL_MIME = 6;
    static final int COL_TITLE = 7;
    static final int COL_RTT = 8;
    static final int COL_TIME = 9;
    static final int COL_COMMENT = 10;

    private final List<LogEntry> entries = new ArrayList<>();
    private final Map<Integer, LogEntry> byMessageId = new HashMap<>();

    // ---------- AbstractTableModel ----------

    @Override
    public int getRowCount() { return entries.size(); }

    @Override
    public int getColumnCount() { return COLUMNS.length; }

    @Override
    public String getColumnName(int column) { return COLUMNS[column]; }

    @Override
    public Class<?> getColumnClass(int columnIndex) {
        switch (columnIndex) {
            case COL_SEQ:
            case COL_STATUS:
            case COL_LENGTH:
            case COL_RTT:
                return Integer.class;
            default:
                return String.class;
        }
    }

    @Override
    public boolean isCellEditable(int rowIndex, int columnIndex) {
        return columnIndex == COL_COMMENT; // Comment is editable inline
    }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
        LogEntry e = entries.get(rowIndex);
        switch (columnIndex) {
            case COL_SEQ:    return e.getSequence();
            case COL_HOST:   return e.getHost();
            case COL_METHOD: return e.getMethod();
            case COL_URL:    return e.getPath();
            case COL_STATUS: return e.getStatusCode() < 0 ? null : e.getStatusCode();
            case COL_LENGTH: return e.getResponseLength() < 0 ? null : e.getResponseLength();
            case COL_MIME:   return e.getMimeType();
            case COL_TITLE:  return e.getTitle();
            case COL_RTT:    return e.getRttMillis() < 0 ? null : (int) e.getRttMillis();
            case COL_TIME:   return e.getTime().format(TIME_FMT);
            case COL_COMMENT:return e.getNotes();
            default:         return null;
        }
    }

    @Override
    public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
        if (columnIndex == COL_COMMENT) {
            entries.get(rowIndex).setNotes(aValue == null ? "" : aValue.toString());
            fireTableCellUpdated(rowIndex, columnIndex);
        }
    }

    // ---------- Accessors / mutators (EDT only) ----------

    public LogEntry getEntry(int rowIndex) {
        return entries.get(rowIndex);
    }

    public LogEntry getByMessageId(int messageId) {
        return byMessageId.get(messageId);
    }

    public int indexOf(LogEntry entry) {
        return entries.indexOf(entry);
    }

    public void addEntry(LogEntry entry) {
        int row = entries.size();
        entries.add(entry);
        byMessageId.put(entry.getMessageId(), entry);
        fireTableRowsInserted(row, row);
    }

    /** Re-fire the row's update events (call after mutating an existing entry). */
    public void entryUpdated(LogEntry entry) {
        int row = entries.indexOf(entry);
        if (row >= 0) {
            fireTableRowsUpdated(row, row);
        }
    }

    public void removeRows(int[] modelRows) {
        java.util.Arrays.sort(modelRows);
        for (int i = modelRows.length - 1; i >= 0; i--) {
            int row = modelRows[i];
            if (row >= 0 && row < entries.size()) {
                LogEntry e = entries.remove(row);
                byMessageId.remove(e.getMessageId());
                fireTableRowsDeleted(row, row);
            }
        }
    }

    public void clear() {
        int size = entries.size();
        if (size == 0) return;
        entries.clear();
        byMessageId.clear();
        fireTableRowsDeleted(0, size - 1);
    }

    public List<LogEntry> getAllEntries() {
        return new ArrayList<>(entries);
    }

    public int maxSequence() {
        int max = 0;
        for (LogEntry e : entries) {
            if (e.getSequence() > max) max = e.getSequence();
        }
        return max;
    }
}
