package com.github.repeaterlogger;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;

import java.time.LocalDateTime;

/**
 * A single captured Repeater exchange. The response (and timing) are filled in
 * once it arrives, so an entry may briefly exist in a "pending" state with no
 * response.
 *
 * Instances are mutated only on the Swing Event Dispatch Thread.
 */
public class LogEntry {

    private final int sequence;
    private final int messageId;
    private final LocalDateTime time;
    private final long sentAtMillis;

    private HttpRequest request;
    private HttpResponse response; // null until a response is received
    private long rttMillis = -1;
    private String notes = "";
    private String cachedMime = "";
    private String cachedTitle = "";

    public LogEntry(int sequence, int messageId, HttpRequest request,
                    LocalDateTime time, long sentAtMillis) {
        this.sequence = sequence;
        this.messageId = messageId;
        this.request = request;
        this.time = time;
        this.sentAtMillis = sentAtMillis;
    }

    public int getSequence() { return sequence; }
    public int getMessageId() { return messageId; }
    public LocalDateTime getTime() { return time; }
    public long getSentAtMillis() { return sentAtMillis; }

    public HttpRequest getRequest() { return request; }
    public void setRequest(HttpRequest request) { this.request = request; }

    public HttpResponse getResponse() { return response; }

    public void setResponse(HttpResponse response) {
        this.response = response;
        // Compute MIME type and Title ONCE here, not on every table repaint/filter.
        // These derive from untrusted response data, so we also bound the work.
        this.cachedMime = computeMimeType(response);
        this.cachedTitle = computeTitle(response, this.cachedMime);
    }

    public long getRttMillis() { return rttMillis; }
    public void setRttMillis(long rttMillis) { this.rttMillis = rttMillis; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes == null ? "" : notes; }

    // ---- Derived display values (defensive: Repeater requests can be unusual) ----

    public String getMethod() {
        try { return request != null ? request.method() : ""; }
        catch (Exception e) { return ""; }
    }

    public String getHost() {
        try {
            return (request != null && request.httpService() != null)
                    ? request.httpService().host() : "";
        } catch (Exception e) { return ""; }
    }

    public int getPort() {
        try {
            return (request != null && request.httpService() != null)
                    ? request.httpService().port() : 0;
        } catch (Exception e) { return 0; }
    }

    public boolean isSecure() {
        try {
            return request != null && request.httpService() != null
                    && request.httpService().secure();
        } catch (Exception e) { return false; }
    }

    public String getPath() {
        try { return request != null ? request.path() : ""; }
        catch (Exception e) { return ""; }
    }

    public String getUrl() {
        try { return request != null ? request.url() : ""; }
        catch (Exception e) { return getHost() + getPath(); }
    }

    /** HTTP status code, or -1 if no response yet. */
    public int getStatusCode() {
        try { return response != null ? response.statusCode() : -1; }
        catch (Exception e) { return -1; }
    }

    /** Response body length in bytes, or -1 if no response yet. */
    public int getResponseLength() {
        try { return response != null ? response.body().length() : -1; }
        catch (Exception e) { return -1; }
    }

    public boolean hasResponse() {
        return response != null;
    }

    /** Short MIME label derived from the Content-Type header (HTML, JSON, script, ...). */
    public String getMimeType() {
        return cachedMime == null ? "" : cachedMime;
    }

    /** Page title for HTML responses, mirroring Burp's Title column. */
    public String getTitle() {
        return cachedTitle == null ? "" : cachedTitle;
    }

    private static String computeMimeType(HttpResponse response) {
        try {
            if (response == null) return "";
            String contentType = "";
            for (var h : response.headers()) {
                if (h.name() != null && h.name().equalsIgnoreCase("Content-Type")) {
                    contentType = h.value() == null ? "" : h.value();
                    break;
                }
            }
            return simplifyMime(contentType);
        } catch (Exception e) {
            return "";
        }
    }

    // Only scan the start of the body for <title>; it lives in <head> near the top,
    // and bounding the input neutralises any pathological-input / ReDoS concern.
    private static final int TITLE_SCAN_LIMIT = 65_536;

    private static String computeTitle(HttpResponse response, String mime) {
        try {
            if (response == null || !"HTML".equals(mime)) return "";
            String body = response.bodyToString();
            if (body == null) return "";
            if (body.length() > TITLE_SCAN_LIMIT) {
                body = body.substring(0, TITLE_SCAN_LIMIT);
            }
            java.util.regex.Matcher m = TITLE_PATTERN.matcher(body);
            if (m.find()) {
                String title = m.group(1).trim().replaceAll("\\s+", " ");
                // Bound the stored title length as well.
                return title.length() > 300 ? title.substring(0, 300) : title;
            }
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    private static final java.util.regex.Pattern TITLE_PATTERN =
            java.util.regex.Pattern.compile("<title[^>]*>(.*?)</title>",
                    java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);

    private static String simplifyMime(String contentType) {
        if (contentType == null) return "";
        String ct = contentType.toLowerCase();
        if (ct.isEmpty()) return "";
        if (ct.contains("html")) return "HTML";
        if (ct.contains("json")) return "JSON";
        if (ct.contains("javascript") || ct.contains("ecmascript")) return "script";
        if (ct.contains("css")) return "CSS";
        if (ct.contains("xml")) return "XML";
        if (ct.contains("x-www-form-urlencoded") || ct.contains("multipart/form")) return "form";
        if (ct.startsWith("image/")) return "image";
        if (ct.startsWith("text/plain")) return "text";
        if (ct.contains("pdf")) return "PDF";
        // Fall back to the subtype, e.g. "application/octet-stream" -> "octet-stream".
        int slash = ct.indexOf('/');
        String sub = slash >= 0 ? ct.substring(slash + 1) : ct;
        int semi = sub.indexOf(';');
        if (semi >= 0) sub = sub.substring(0, semi);
        return sub.trim();
    }
}
