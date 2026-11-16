package ca.yorku.eecs3311.huntassist.testing.browser;

import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.TimeoutError;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserFailureDiagnosticsTest {
    @Test void distinguishesLaunchTimeoutFromRuntimeOrProbeFailuresWithoutRetainingSecrets() {
        var diagnostics = new BrowserFailureDiagnostics();
        String privateDetails = "https://private.invalid/?token=secret Cookie: session=private";
        assertThat(diagnostics.message(new PlaywrightException(privateDetails)))
                .contains("starting the browser automation runtime")
                .doesNotContain("installed", privateDetails, "secret", "private.invalid");

        diagnostics.at(BrowserFailureDiagnostics.Stage.LAUNCH);
        assertThat(diagnostics.message(new TimeoutError(privateDetails)))
                .contains("timed out", "launching Chrome or Chromium", "HUNTASSIST_BROWSER")
                .doesNotContain(privateDetails, "secret");

        diagnostics.at(BrowserFailureDiagnostics.Stage.PROBE);
        assertThat(diagnostics.message(new PlaywrightException(privateDetails)))
                .contains("running the bounded browser operation")
                .doesNotContain("installed", "timed out", privateDetails);
    }
}
