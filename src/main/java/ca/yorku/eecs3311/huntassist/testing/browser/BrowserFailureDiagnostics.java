package ca.yorku.eecs3311.huntassist.testing.browser;

import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.TimeoutError;

/** Identifies the failed operation without retaining exception text containing target/session data. */
final class BrowserFailureDiagnostics {
    enum Stage {
        RUNTIME("starting the browser automation runtime"),
        LAUNCH("launching Chrome or Chromium"),
        CONTEXT("creating an isolated browser context"),
        PAGE("creating a bounded browser page"),
        PROBE("running the bounded browser operation"),
        CLOSE("closing isolated browser resources");

        private final String description;
        Stage(String description) { this.description = description; }
    }

    private Stage stage = Stage.RUNTIME;

    void at(Stage stage) { this.stage = stage; }

    String message(PlaywrightException failure) {
        String reason = failure instanceof TimeoutError ? "timed out" : "failed";
        String advice = stage == Stage.LAUNCH
                ? " Check that Google Chrome is installed or HUNTASSIST_BROWSER names an executable Chromium browser."
                : " Retry when local browser resources are available; check the browser runtime configuration if it persists.";
        return "Browser operation " + reason + " while " + stage.description + "." + advice;
    }
}
