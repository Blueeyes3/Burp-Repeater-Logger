package com.github.repeaterlogger;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.persistence.PersistedObject;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Persists captured entries into the Burp <em>project</em> file via the Montoya
 * persistence API. This is the main thing this extension adds over Logger++:
 * close Burp, reopen the same project, and your Repeater log is still there.
 *
 * Each entry is stored as a child {@link PersistedObject} keyed by
 * "entry_&lt;messageId&gt;", so updating an entry simply overwrites it.
 *
 * Everything is wrapped in try/catch: persistence is a convenience, and a single
 * malformed entry should never break logging.
 */
public class Persistence {

    private static final String KEY_PREFIX = "entry_";

    private final MontoyaApi api;
    private final PersistedObject root;

    public Persistence(MontoyaApi api) {
        this.api = api;
        this.root = api.persistence().extensionData();
    }

    /** Write (or overwrite) a single entry. */
    public void save(LogEntry entry) {
        try {
            PersistedObject child = PersistedObject.persistedObject();
            child.setInteger("seq", entry.getSequence());
            child.setInteger("messageId", entry.getMessageId());
            child.setString("host", entry.getHost());
            child.setInteger("port", entry.getPort());
            child.setInteger("secure", entry.isSecure() ? 1 : 0);
            child.setString("time", entry.getTime().toString());
            child.setString("sentAt", String.valueOf(entry.getSentAtMillis()));
            child.setInteger("rtt", (int) entry.getRttMillis());
            child.setString("notes", entry.getNotes());

            if (entry.getRequest() != null) {
                child.setByteArray("req", entry.getRequest().toByteArray());
            }
            if (entry.getResponse() != null) {
                child.setByteArray("resp", entry.getResponse().toByteArray());
                child.setInteger("hasResp", 1);
            } else {
                child.setInteger("hasResp", 0);
            }

            root.setChildObject(KEY_PREFIX + entry.getMessageId(), child);
        } catch (Exception e) {
            api.logging().logToError("Persist failed for messageId "
                    + entry.getMessageId() + ": " + e.getMessage());
        }
    }

    public void delete(int messageId) {
        try {
            root.deleteChildObject(KEY_PREFIX + messageId);
        } catch (Exception ignored) {
        }
    }

    public void clearAll() {
        try {
            Set<String> keys = root.childObjectKeys();
            for (String key : new ArrayList<>(keys)) {
                if (key.startsWith(KEY_PREFIX)) {
                    root.deleteChildObject(key);
                }
            }
        } catch (Exception e) {
            api.logging().logToError("Clearing persisted log failed: " + e.getMessage());
        }
    }

    /** Load all persisted entries, ordered by their original sequence number. */
    public List<LogEntry> loadAll() {
        List<LogEntry> result = new ArrayList<>();
        try {
            Set<String> keys = root.childObjectKeys();
            for (String key : keys) {
                if (!key.startsWith(KEY_PREFIX)) continue;
                try {
                    LogEntry entry = readEntry(root.getChildObject(key));
                    if (entry != null) result.add(entry);
                } catch (Exception perEntry) {
                    api.logging().logToError("Skipping unreadable entry " + key
                            + ": " + perEntry.getMessage());
                }
            }
        } catch (Exception e) {
            api.logging().logToError("Loading persisted log failed: " + e.getMessage());
        }
        result.sort(Comparator.comparingInt(LogEntry::getSequence));
        return result;
    }

    private LogEntry readEntry(PersistedObject child) {
        if (child == null) return null;

        int seq = orZero(child.getInteger("seq"));
        int messageId = orZero(child.getInteger("messageId"));
        String host = child.getString("host");
        int port = orZero(child.getInteger("port"));
        boolean secure = orZero(child.getInteger("secure")) == 1;
        String timeStr = child.getString("time");
        String sentAtStr = child.getString("sentAt");
        int rtt = orZero(child.getInteger("rtt"));
        String notes = child.getString("notes");

        ByteArray reqBytes = child.getByteArray("req");
        if (reqBytes == null) return null; // can't rebuild without a request

        HttpService service = HttpService.httpService(
                host == null ? "" : host, port, secure);
        HttpRequest request = HttpRequest.httpRequest(service, reqBytes);

        LocalDateTime time;
        try {
            time = LocalDateTime.parse(timeStr);
        } catch (Exception e) {
            time = LocalDateTime.now();
        }
        long sentAt = 0L;
        try {
            sentAt = Long.parseLong(sentAtStr);
        } catch (Exception ignored) {
        }

        LogEntry entry = new LogEntry(seq, messageId, request, time, sentAt);
        entry.setNotes(notes);
        entry.setRttMillis(rtt);

        Integer hasResp = child.getInteger("hasResp");
        if (hasResp != null && hasResp == 1) {
            ByteArray respBytes = child.getByteArray("resp");
            if (respBytes != null) {
                entry.setResponse(HttpResponse.httpResponse(respBytes));
            }
        }
        return entry;
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}
