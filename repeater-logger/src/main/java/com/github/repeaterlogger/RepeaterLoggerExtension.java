package com.github.repeaterlogger;

import burp.api.montoya.BurpExtension;
import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.handler.HttpHandler;
import burp.api.montoya.http.handler.HttpRequestToBeSent;
import burp.api.montoya.http.handler.HttpResponseReceived;
import burp.api.montoya.http.handler.RequestToBeSentAction;
import burp.api.montoya.http.handler.ResponseReceivedAction;

/**
 * Repeater Logger.
 *
 * A lightweight Burp Suite extension that captures every request/response pair
 * issued from the Repeater tool and presents them in a single, searchable table.
 * Unlike Burp's per-tab Repeater history, this gives you one consolidated view of
 * everything you have sent through Repeater across all tabs and (optionally) across
 * Burp sessions, since entries are persisted into the project file.
 *
 * Works on both Community and Professional editions.
 */
public class RepeaterLoggerExtension implements BurpExtension {

    public static final String NAME = "Repeater Logger";

    @Override
    public void initialize(MontoyaApi api) {
        api.extension().setName(NAME);

        // The tab owns the table model, the editors and the persistence layer.
        LoggerTab loggerTab = new LoggerTab(api);

        // Register the UI tab in the main Burp window.
        api.userInterface().registerSuiteTab(NAME, loggerTab.getUiComponent());

        // Register an HTTP handler. It sees traffic from every tool, so we filter
        // down to Repeater only. We record on send (so failed/aborted requests still
        // show up) and update the same entry when the response arrives.
        api.http().registerHttpHandler(new HttpHandler() {
            @Override
            public RequestToBeSentAction handleHttpRequestToBeSent(HttpRequestToBeSent requestToBeSent) {
                // Never let a logging failure interfere with the user's actual traffic.
                try {
                    if (requestToBeSent.toolSource().isFromTool(ToolType.REPEATER)) {
                        loggerTab.recordRequest(requestToBeSent.messageId(), requestToBeSent);
                    }
                } catch (Exception e) {
                    api.logging().logToError("recordRequest failed: " + e.getMessage());
                }
                return RequestToBeSentAction.continueWith(requestToBeSent);
            }

            @Override
            public ResponseReceivedAction handleHttpResponseReceived(HttpResponseReceived responseReceived) {
                try {
                    if (responseReceived.toolSource().isFromTool(ToolType.REPEATER)) {
                        loggerTab.recordResponse(
                                responseReceived.messageId(),
                                responseReceived,
                                responseReceived.initiatingRequest());
                    }
                } catch (Exception e) {
                    api.logging().logToError("recordResponse failed: " + e.getMessage());
                }
                return ResponseReceivedAction.continueWith(responseReceived);
            }
        });

        // Save outstanding state when the extension is unloaded / Burp is closed.
        api.extension().registerUnloadingHandler(loggerTab::onUnload);

        api.logging().logToOutput(NAME + " loaded. Send something through Repeater to see it here.");
    }
}
