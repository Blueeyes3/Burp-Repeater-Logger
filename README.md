# Repeater Logger

A lightweight [Burp Suite](https://portswigger.net/burp) extension that logs **every request and
response you send through Repeater** into one consolidated, searchable table and, optionally,
**persists them into the project file** so they survive Burp restarts.

Burp's Proxy HTTP history only records browser traffic. Repeater keeps a separate history *per tab*,
with no single place to review everything you've sent. This extension fills that gap with a focused,
no-noise view of Repeater activity only.

Built on the modern [Montoya API](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/).
Works on **Community and Professional** editions.

## Features

- **HTTP-history-style layout:** a sortable table on top with Burp-style columns
  (#, Host, Method, URL, Status, Length, MIME type, Title, Time, Comment), and the
  full request/response shown below in native Burp editors - the same shape as the Proxy tab.
- **Layout toggle:** view the Request/Response panes side by side or stacked.
- One table of all Repeater exchanges across every Repeater tab.
- Click any row to view the full request and response in native Burp editors.
- **Persistence into the Burp project file** - close Burp, reopen the project, your log is still there.
  (Toggleable; on by default.)
- **Collapsible filter bar** (Burp-style): free-text search plus status-class (2xx/3xx/4xx/5xx/no-response),
  MIME-type, and in-scope-only checkboxes.
- Live substring filter across all columns.
- Rows tinted by response status class (5xx red, 4xx amber, 3xx blue, pending grey).
- Inline editable **Comment** column per entry, plus auto-extracted page **Title** and **MIME type**.
- Right-click actions: Send to Repeater, Send to Intruder, Copy URL, **Copy as curl command**,
  Save request+response to file, Delete, Clear all.
- Approximate round-trip time per request.
- Export the table to CSV.

## Why this exists (and when to use something else)

The honest landscape:

| Tool | Logs Repeater? | Scope | Persists across sessions? |
|------|----------------|-------|---------------------------|
| Proxy HTTP history | No | Browser traffic only | Yes (project) |
| **Logger++** (nccgroup) | Yes | All tools, heavy filtering/grep/export | No (by default) |
| Burp built-in Logger | Yes | All tools | Varies |
| **Repeater Logger** (this) | Yes | **Repeater only, lightweight** | **Yes (project file)** |

If you want powerful filtering and grep across *all* Burp tools, use **Logger++** - it's excellent.
Reach for this extension when you want something small and Repeater-focused whose log doesn't vanish
when you close Burp.

## Build

Requirements: JDK 17+ and Maven.

```bash
mvn clean package
```

The extension jar is produced at `target/repeater-logger.jar`.
(The Montoya API is `provided` scope - Burp supplies it at runtime, so it isn't bundled.)

## Install

1. In Burp, go to **Extensions → Installed → Add**.
2. Set **Extension type** to **Java**.
3. Select `target/repeater-logger.jar`.
4. A **Repeater Logger** tab appears. Send anything through Repeater to populate it.


## Usage notes

- **Persistence** writes traffic into the current `.burp` project file. Turn the checkbox off if you
  don't want that (e.g. a temporary/throwaway project). With persistence off, the log is in-memory only.
- **Clear** removes entries from both the table and the project file.
- Entries appear as soon as a request is sent (shown grey/pending) and update in place when the
  response arrives.

## Limitations / known constraints

- **No Repeater tab name.** Montoya's `ToolSource` exposes the *tool* (Repeater) but not *which*
  Repeater tab a request came from, so the table can't show the originating tab name. Use the Notes
  column to label entries yourself.
- **RTT is approximate** - measured between the extension seeing the outgoing request and the
  incoming response, not a precise socket-level timing.
- Persisting large volumes of traffic will grow the project file. Use the filter + Clear to keep it tidy,
  or disable persistence for high-volume work.

## Contributing

Issues and PRs welcome. Ideas that would be genuinely useful: JSONL export with full request/response
bodies, column show/hide, regex filtering toggle, and a "copy as curl" action.
