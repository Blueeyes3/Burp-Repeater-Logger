package com.github.repeaterlogger;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.EditorOptions;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.BufferedWriter;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owns the whole UI: the log table, the request/response viewers, the toolbar,
 * and the wiring to the persistence layer. The HTTP handler (in the extension
 * entry point) calls {@link #recordRequest} and {@link #recordResponse} from
 * Burp's own threads; those methods marshal everything onto the Swing EDT.
 */
public class LoggerTab {

    private final MontoyaApi api;
    private final Persistence persistence;

    private final LogTableModel tableModel = new LogTableModel();
    private final JTable table = new JTable(tableModel);
    private final TableRowSorter<LogTableModel> sorter = new TableRowSorter<>(tableModel);

    private final HttpRequestEditor requestEditor;
    private final HttpResponseEditor responseEditor;

    private final JCheckBox persistCheckbox = new JCheckBox("Persist to project file", true);
    private final JLabel countLabel = new JLabel();
    private final JTextField filterField = new JTextField(20);

    // Collapsible filter bar state.
    private final JPanel filterPanel = new JPanel();
    private final JButton filterToggle = new JButton();
    private boolean filterExpanded = false;
    private final JCheckBox cb2xx = new JCheckBox("2xx", true);
    private final JCheckBox cb3xx = new JCheckBox("3xx", true);
    private final JCheckBox cb4xx = new JCheckBox("4xx", true);
    private final JCheckBox cb5xx = new JCheckBox("5xx", true);
    private final JCheckBox cbNoResp = new JCheckBox("No response", true);
    private final JCheckBox cbHtml = new JCheckBox("HTML", true);
    private final JCheckBox cbJson = new JCheckBox("JSON", true);
    private final JCheckBox cbJs = new JCheckBox("JS", true);
    private final JCheckBox cbCss = new JCheckBox("CSS", true);
    private final JCheckBox cbXml = new JCheckBox("XML", true);
    private final JCheckBox cbImage = new JCheckBox("Image", true);
    private final JCheckBox cbOther = new JCheckBox("Other", true);
    private final JCheckBox cbInScope = new JCheckBox("In-scope only", false);

    private final JPanel root = new JPanel(new BorderLayout());
    private final JSplitPane editorSplit;
    private final AtomicInteger sequence = new AtomicInteger(0);

    public LoggerTab(MontoyaApi api) {
        this.api = api;
        this.persistence = new Persistence(api);

        this.requestEditor = api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        this.responseEditor = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);

        this.editorSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                wrap("Request", requestEditor.uiComponent()),
                wrap("Response", responseEditor.uiComponent()));
        this.editorSplit.setResizeWeight(0.5);

        buildUi();
        loadPersisted();
    }

    public Component getUiComponent() {
        return root;
    }

    // ------------------------------------------------------------------
    // UI construction
    // ------------------------------------------------------------------

    private void buildUi() {
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setAutoCreateRowSorter(false);
        table.setRowSorter(sorter);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setFillsViewportHeight(true);
        sorter.setSortsOnUpdates(true);

        applyColumnWidths();
        table.setDefaultRenderer(Object.class, new StatusColorRenderer());
        table.setDefaultRenderer(Integer.class, new StatusColorRenderer());

        // Show the selected exchange in the editors.
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            showSelected();
        });

        // Persist inline comment edits.
        tableModel.addTableModelListener(e -> {
            updateCount();
            if (persistCheckbox.isSelected() && e.getColumn() == LogTableModel.COL_COMMENT
                    && e.getFirstRow() >= 0) {
                try {
                    LogEntry entry = tableModel.getEntry(e.getFirstRow());
                    persistence.save(entry);
                } catch (Exception ignored) {
                }
            }
        });

        table.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent ev) { maybePopup(ev); }
            @Override public void mouseReleased(MouseEvent ev) { maybePopup(ev); }
        });

        // Filtering.
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent e) { applyFilter(); }
        });

        // Editors (orientation is switchable via the toolbar).
        JSplitPane mainSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(table), editorSplit);
        mainSplit.setResizeWeight(0.45);

        // North: action bar on top, collapsible filter bar below it (Burp-style).
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.add(buildActionBar());
        north.add(buildFilterBar());

        root.add(north, BorderLayout.NORTH);
        root.add(mainSplit, BorderLayout.CENTER);

        updateCount();
    }

    private JComponent buildActionBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));

        JButton clearBtn = new JButton("Clear");
        clearBtn.addActionListener(e -> clearAll());

        JButton exportBtn = new JButton("Export CSV");
        exportBtn.addActionListener(e -> exportCsv());

        persistCheckbox.setToolTipText(
                "When on, every logged exchange is written into the current Burp "
                + "project file and reloaded next time you open the project.");
        persistCheckbox.addActionListener(e -> {
            if (persistCheckbox.isSelected()) {
                for (LogEntry entry : tableModel.getAllEntries()) {
                    persistence.save(entry);
                }
            }
        });

        bar.add(clearBtn);
        bar.add(exportBtn);
        bar.add(persistCheckbox);

        bar.add(Box.createHorizontalStrut(12));
        bar.add(new JLabel("Layout:"));
        JComboBox<String> layoutCombo = new JComboBox<>(new String[]{"Side by side", "Stacked"});
        layoutCombo.setToolTipText("How the Request and Response panes are arranged.");
        layoutCombo.addActionListener(e -> {
            boolean sideBySide = layoutCombo.getSelectedIndex() == 0;
            editorSplit.setOrientation(sideBySide
                    ? JSplitPane.HORIZONTAL_SPLIT : JSplitPane.VERTICAL_SPLIT);
            editorSplit.setResizeWeight(0.5);
            editorSplit.revalidate();
            SwingUtilities.invokeLater(() -> editorSplit.setDividerLocation(0.5));
        });
        bar.add(layoutCombo);

        bar.add(Box.createHorizontalStrut(16));
        bar.add(countLabel);
        return bar;
    }

    /** A collapsible filter bar, modelled on Burp's HTTP-history filter. */
    private JComponent buildFilterBar() {
        JPanel container = new JPanel(new BorderLayout());

        filterToggle.setHorizontalAlignment(SwingConstants.LEFT);
        filterToggle.setBorderPainted(false);
        filterToggle.setContentAreaFilled(false);
        filterToggle.setFocusPainted(false);
        filterToggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        filterToggle.addActionListener(e -> {
            filterExpanded = !filterExpanded;
            filterPanel.setVisible(filterExpanded);
            updateFilterToggleText();
            container.revalidate();
        });
        updateFilterToggleText();

        // Build the filter controls.
        filterPanel.setLayout(new BoxLayout(filterPanel, BoxLayout.Y_AXIS));
        filterPanel.setBorder(BorderFactory.createEmptyBorder(2, 8, 6, 8));

        JPanel searchRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        searchRow.add(new JLabel("Search:"));
        searchRow.add(filterField);
        searchRow.add(cbInScope);
        JButton reset = new JButton("Reset filters");
        reset.addActionListener(e -> resetFilters());
        searchRow.add(reset);

        JPanel statusRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        statusRow.add(new JLabel("Status:"));
        for (JCheckBox cb : new JCheckBox[]{cb2xx, cb3xx, cb4xx, cb5xx, cbNoResp}) {
            statusRow.add(cb);
        }

        JPanel mimeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        mimeRow.add(new JLabel("MIME type:"));
        for (JCheckBox cb : new JCheckBox[]{cbHtml, cbJson, cbJs, cbCss, cbXml, cbImage, cbOther}) {
            mimeRow.add(cb);
        }

        filterPanel.add(searchRow);
        filterPanel.add(statusRow);
        filterPanel.add(mimeRow);
        filterPanel.setVisible(filterExpanded);

        // Any change re-applies the filter.
        for (JCheckBox cb : new JCheckBox[]{cb2xx, cb3xx, cb4xx, cb5xx, cbNoResp,
                cbHtml, cbJson, cbJs, cbCss, cbXml, cbImage, cbOther, cbInScope}) {
            cb.addActionListener(e -> applyFilter());
        }

        container.add(filterToggle, BorderLayout.NORTH);
        container.add(filterPanel, BorderLayout.CENTER);
        container.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, Color.LIGHT_GRAY));
        return container;
    }

    private void updateFilterToggleText() {
        filterToggle.setText((filterExpanded ? "\u25BC" : "\u25B6") + "  Filter settings");
    }

    private void resetFilters() {
        filterField.setText("");
        for (JCheckBox cb : new JCheckBox[]{cb2xx, cb3xx, cb4xx, cb5xx, cbNoResp,
                cbHtml, cbJson, cbJs, cbCss, cbXml, cbImage, cbOther}) {
            cb.setSelected(true);
        }
        cbInScope.setSelected(false);
        applyFilter();
    }

    private JComponent wrap(String title, Component inner) {
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createTitledBorder(title));
        p.add(inner, BorderLayout.CENTER);
        return p;
    }

    private void applyColumnWidths() {
        // #, Host, Method, URL, Status, Length, MIME, Title, RTT, Time, Comment
        int[] widths = {50, 170, 70, 320, 60, 80, 90, 220, 80, 150, 180};
        for (int i = 0; i < widths.length && i < table.getColumnCount(); i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
    }

    // ------------------------------------------------------------------
    // Recording (called from Burp threads)
    // ------------------------------------------------------------------

    public void recordRequest(int messageId, HttpRequest request) {
        // Snapshot to an immutable HttpRequest detached from the live object.
        final HttpRequest snapshot = snapshotOrNull(request);
        final int seq = sequence.incrementAndGet();
        final long sentAt = System.currentTimeMillis();
        final LocalDateTime now = LocalDateTime.now();

        SwingUtilities.invokeLater(() -> {
            LogEntry entry = new LogEntry(seq, messageId, snapshot, now, sentAt);
            tableModel.addEntry(entry);
            if (persistCheckbox.isSelected()) {
                persistence.save(entry);
            }
        });
    }

    public void recordResponse(int messageId, HttpResponse response, HttpRequest initiatingRequest) {
        final HttpResponse respSnapshot = HttpResponse.httpResponse(response.toByteArray());
        final HttpRequest reqSnapshot = snapshotOrNull(initiatingRequest);
        final long arrivedAt = System.currentTimeMillis();
        final LocalDateTime now = LocalDateTime.now();

        SwingUtilities.invokeLater(() -> {
            LogEntry entry = tableModel.getByMessageId(messageId);
            if (entry == null) {
                // Response arrived without a recorded request (rare). Create one.
                int seq = sequence.incrementAndGet();
                entry = new LogEntry(seq, messageId,
                        reqSnapshot, now, arrivedAt);
                tableModel.addEntry(entry);
            }
            entry.setResponse(respSnapshot);
            if (entry.getRequest() == null && reqSnapshot != null) {
                entry.setRequest(reqSnapshot);
            }
            long rtt = arrivedAt - entry.getSentAtMillis();
            entry.setRttMillis(rtt >= 0 ? rtt : -1);
            tableModel.entryUpdated(entry);

            if (persistCheckbox.isSelected()) {
                persistence.save(entry);
            }
        });
    }

    private static HttpRequest snapshotOrNull(HttpRequest request) {
        if (request == null) return null;
        try {
            return HttpRequest.httpRequest(request.httpService(), request.toByteArray());
        } catch (Exception e) {
            try { return HttpRequest.httpRequest(request.toByteArray()); }
            catch (Exception e2) { return null; }
        }
    }

    public void onUnload() {
        if (persistCheckbox.isSelected()) {
            for (LogEntry entry : tableModel.getAllEntries()) {
                persistence.save(entry);
            }
        }
    }

    // ------------------------------------------------------------------
    // Selection / display
    // ------------------------------------------------------------------

    private void showSelected() {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) {
            clearEditors();
            return;
        }
        LogEntry entry = tableModel.getEntry(table.convertRowIndexToModel(viewRow));
        try { requestEditor.setRequest(entry.getRequest()); } catch (Exception ignored) {}
        try { responseEditor.setResponse(entry.getResponse()); } catch (Exception ignored) {}
    }

    private void clearEditors() {
        try { requestEditor.setRequest(null); } catch (Exception ignored) {}
        try { responseEditor.setResponse(null); } catch (Exception ignored) {}
    }

    private void loadPersisted() {
        List<LogEntry> persisted = persistence.loadAll();
        if (persisted.isEmpty()) return;
        SwingUtilities.invokeLater(() -> {
            for (LogEntry entry : persisted) {
                tableModel.addEntry(entry);
            }
            sequence.set(tableModel.maxSequence());
            api.logging().logToOutput("Restored " + persisted.size()
                    + " Repeater log entr" + (persisted.size() == 1 ? "y" : "ies")
                    + " from the project file.");
        });
    }

    private void updateCount() {
        int total = tableModel.getRowCount();
        int shown = table.getRowCount(); // view rows = after filtering
        if (shown == total) {
            countLabel.setText(total + " entries");
        } else {
            countLabel.setText(shown + " of " + total + " entries");
        }
    }

    private void applyFilter() {
        sorter.setRowFilter(new LogRowFilter());
        updateCount();
    }

    /**
     * Row filter mirroring Burp's HTTP-history filtering: free-text search plus
     * status-class, MIME-type and scope checkboxes. Reads the underlying
     * {@link LogEntry} so it can filter on data not shown in any single column.
     */
    private class LogRowFilter extends RowFilter<LogTableModel, Integer> {
        @Override
        public boolean include(Entry<? extends LogTableModel, ? extends Integer> rowEntry) {
            LogEntry e;
            try {
                e = rowEntry.getModel().getEntry(rowEntry.getIdentifier());
            } catch (Exception ex) {
                return true;
            }

            // Status class.
            int status = e.getStatusCode();
            if (status < 0) {
                if (!cbNoResp.isSelected()) return false;
            } else if (status >= 200 && status < 300) {
                if (!cb2xx.isSelected()) return false;
            } else if (status >= 300 && status < 400) {
                if (!cb3xx.isSelected()) return false;
            } else if (status >= 400 && status < 500) {
                if (!cb4xx.isSelected()) return false;
            } else if (status >= 500) {
                if (!cb5xx.isSelected()) return false;
            }

            // MIME type (only applies once a response exists).
            if (e.hasResponse()) {
                String mime = e.getMimeType();
                if (!mimeAllowed(mime)) return false;
            }

            // Scope.
            if (cbInScope.isSelected()) {
                try {
                    if (!api.scope().isInScope(e.getUrl())) return false;
                } catch (Exception ignored) {
                    // If scope can't be resolved, don't hide the row.
                }
            }

            // Free-text search across the visible fields.
            String text = filterField.getText();
            if (text != null && !text.isEmpty()) {
                String haystack = (e.getHost() + " " + e.getMethod() + " " + e.getPath() + " "
                        + e.getMimeType() + " " + e.getTitle() + " " + e.getNotes() + " "
                        + (status < 0 ? "" : status)).toLowerCase();
                if (!haystack.contains(text.toLowerCase())) return false;
            }
            return true;
        }

        private boolean mimeAllowed(String mime) {
            if (mime == null) mime = "";
            switch (mime) {
                case "HTML":   return cbHtml.isSelected();
                case "JSON":   return cbJson.isSelected();
                case "script": return cbJs.isSelected();
                case "CSS":    return cbCss.isSelected();
                case "XML":    return cbXml.isSelected();
                case "image":  return cbImage.isSelected();
                default:       return cbOther.isSelected();
            }
        }
    }

    // ------------------------------------------------------------------
    // Context menu + actions
    // ------------------------------------------------------------------

    private void maybePopup(MouseEvent ev) {
        if (!ev.isPopupTrigger()) return;
        int viewRow = table.rowAtPoint(ev.getPoint());
        if (viewRow >= 0 && !table.isRowSelected(viewRow)) {
            table.setRowSelectionInterval(viewRow, viewRow);
        }
        buildPopup().show(table, ev.getX(), ev.getY());
    }

    private JPopupMenu buildPopup() {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem toRepeater = new JMenuItem("Send to Repeater");
        toRepeater.addActionListener(e -> withSelected(entry ->
                api.repeater().sendToRepeater(entry.getRequest())));

        JMenuItem toIntruder = new JMenuItem("Send to Intruder");
        toIntruder.addActionListener(e -> withSelected(entry ->
                api.intruder().sendToIntruder(entry.getRequest())));

        JMenuItem copyUrl = new JMenuItem("Copy URL");
        copyUrl.addActionListener(e -> withFirstSelected(entry -> copyToClipboard(entry.getUrl())));

        JMenuItem copyCurl = new JMenuItem("Copy as curl command");
        copyCurl.addActionListener(e -> withFirstSelected(entry -> copyToClipboard(buildCurl(entry))));

        JMenuItem saveReqResp = new JMenuItem("Save request + response to file...");
        saveReqResp.addActionListener(e -> withFirstSelected(this::saveExchangeToFile));

        JMenuItem delete = new JMenuItem("Delete");
        delete.addActionListener(e -> deleteSelected());

        JMenuItem clear = new JMenuItem("Clear all");
        clear.addActionListener(e -> clearAll());

        menu.add(toRepeater);
        menu.add(toIntruder);
        menu.addSeparator();
        menu.add(copyUrl);
        menu.add(copyCurl);
        menu.add(saveReqResp);
        menu.addSeparator();
        menu.add(delete);
        menu.add(clear);
        return menu;
    }

    private interface EntryAction { void run(LogEntry entry); }

    private void withSelected(EntryAction action) {
        int[] viewRows = table.getSelectedRows();
        for (int viewRow : viewRows) {
            LogEntry entry = tableModel.getEntry(table.convertRowIndexToModel(viewRow));
            if (entry.getRequest() != null) {
                try { action.run(entry); } catch (Exception ignored) {}
            }
        }
    }

    private void withFirstSelected(EntryAction action) {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) return;
        LogEntry entry = tableModel.getEntry(table.convertRowIndexToModel(viewRow));
        try { action.run(entry); } catch (Exception ignored) {}
    }

    private void deleteSelected() {
        int[] viewRows = table.getSelectedRows();
        int[] modelRows = new int[viewRows.length];
        int[] messageIds = new int[viewRows.length];
        for (int i = 0; i < viewRows.length; i++) {
            int modelRow = table.convertRowIndexToModel(viewRows[i]);
            modelRows[i] = modelRow;
            messageIds[i] = tableModel.getEntry(modelRow).getMessageId();
        }
        tableModel.removeRows(modelRows);
        for (int id : messageIds) {
            persistence.delete(id);
        }
        clearEditors();
    }

    private void clearAll() {
        int choice = JOptionPane.showConfirmDialog(root,
                "Clear all logged Repeater entries?\n"
                + "This also removes them from the project file.",
                "Clear log", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) return;
        tableModel.clear();
        persistence.clearAll();
        clearEditors();
    }

    private void copyToClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(text == null ? "" : text), null);
        } catch (Exception ignored) {
        }
    }

    private void saveExchangeToFile(LogEntry entry) {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("repeater-" + entry.getSequence() + ".txt"));
        if (chooser.showSaveDialog(root) != JFileChooser.APPROVE_OPTION) return;
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("==== REQUEST ====\n");
            if (entry.getRequest() != null) sb.append(entry.getRequest().toString()).append("\n\n");
            sb.append("==== RESPONSE ====\n");
            if (entry.getResponse() != null) sb.append(entry.getResponse().toString());
            Files.write(chooser.getSelectedFile().toPath(),
                    sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(root, "Save failed: " + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Build a curl command equivalent to the captured request. Headers are
     * single-quoted with proper shell escaping; Content-Length is dropped so
     * curl recomputes it.
     */
    private String buildCurl(LogEntry entry) {
        HttpRequest req = entry.getRequest();
        if (req == null) return "";
        StringBuilder sb = new StringBuilder("curl -i ");

        String method = entry.getMethod();
        if (method != null && !method.isEmpty() && !method.equalsIgnoreCase("GET")) {
            sb.append("-X ").append(shellQuote(method)).append(' ');
        }

        sb.append(shellQuote(entry.getUrl())).append(' ');

        try {
            for (var h : req.headers()) {
                String name = h.name();
                if (name == null) continue;
                if (name.equalsIgnoreCase("Content-Length")) continue;
                sb.append("-H ").append(shellQuote(name + ": "
                        + (h.value() == null ? "" : h.value()))).append(' ');
            }
        } catch (Exception ignored) {
        }

        try {
            if (req.body() != null && req.body().length() > 0
                    && !"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
                sb.append("--data-raw ").append(shellQuote(req.bodyToString())).append(' ');
            }
        } catch (Exception ignored) {
        }

        return sb.toString().trim();
    }

    /** POSIX-shell single-quote escaping: ' becomes '\'' . */
    private static String shellQuote(String value) {
        if (value == null) value = "";
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private void exportCsv() {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("repeater-log.csv"));
        if (chooser.showSaveDialog(root) != JFileChooser.APPROVE_OPTION) return;
        try (BufferedWriter w = Files.newBufferedWriter(
                chooser.getSelectedFile().toPath(), StandardCharsets.UTF_8)) {
            w.write("Seq,Time,Method,Host,Port,URL,Status,Length,MIME,Title,RTTms,Comment");
            w.newLine();
            for (LogEntry e : tableModel.getAllEntries()) {
                w.write(String.join(",",
                        String.valueOf(e.getSequence()),
                        csv(e.getTime().toString()),
                        csv(e.getMethod()),
                        csv(e.getHost()),
                        String.valueOf(e.getPort()),
                        csv(e.getPath()),
                        e.getStatusCode() < 0 ? "" : String.valueOf(e.getStatusCode()),
                        e.getResponseLength() < 0 ? "" : String.valueOf(e.getResponseLength()),
                        csv(e.getMimeType()),
                        csv(e.getTitle()),
                        e.getRttMillis() < 0 ? "" : String.valueOf(e.getRttMillis()),
                        csv(e.getNotes())));
                w.newLine();
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(root, "Export failed: " + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static String csv(String value) {
        if (value == null) return "";
        // Defend against CSV/formula injection: spreadsheet apps execute a cell that
        // begins with = + - @ (or tab/CR). Response titles, headers and URLs are
        // attacker-influenced, so prefix a single quote to force literal text.
        if (!value.isEmpty()) {
            char first = value.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@'
                    || first == '\t' || first == '\r') {
                value = "'" + value;
            }
        }
        String escaped = value.replace("\"", "\"\"");
        return "\"" + escaped + "\"";
    }

    // ------------------------------------------------------------------
    // Renderer: tint rows by response status class
    // ------------------------------------------------------------------

    private class StatusColorRenderer extends DefaultTableCellRenderer {
        StatusColorRenderer() {
            // Cell values include attacker-controlled text (titles, headers). JLabel
            // would otherwise interpret a leading "<html>" as markup (and fetch remote
            // images), so disable HTML rendering and treat everything as literal text.
            putClientProperty("html.disable", Boolean.TRUE);
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value,
                boolean isSelected, boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(
                    t, value, isSelected, hasFocus, row, column);
            if (!isSelected) {
                Color bg = t.getBackground();
                try {
                    LogEntry entry = tableModel.getEntry(t.convertRowIndexToModel(row));
                    int status = entry.getStatusCode();
                    if (status >= 500) bg = new Color(255, 224, 224);
                    else if (status >= 400) bg = new Color(255, 244, 214);
                    else if (status >= 300) bg = new Color(224, 240, 255);
                    else if (status < 0) bg = new Color(238, 238, 238); // pending
                } catch (Exception ignored) {
                }
                c.setBackground(bg);
            }
            return c;
        }
    }
}
