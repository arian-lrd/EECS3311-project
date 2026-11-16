package ca.yorku.eecs3311.huntassist.testing.browser;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitUntilState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Opens a visible browser so the user can complete arbitrary login, MFA, or SSO steps themselves. */
@Service
public class InteractiveLoginService {
    private static final int LOGIN_TIMEOUT_MS = 5 * 60 * 1000;

    private final ProjectService projects;
    private final String executable;

    public InteractiveLoginService(ProjectService projects,
                                   @Value("${huntassist.browser.path:${HUNTASSIST_BROWSER:}}") String executable) {
        this.projects = projects;
        this.executable = executable == null ? "" : executable.strip();
    }

    /**
     * Password and form values are entered directly into the target and are not collected. Filtered
     * in-scope session cookies/site storage are returned for ephemeral in-memory reuse only.
     */
    public EphemeralBrowserSession capture(UUID projectId, String loginUrl) {
        projects.require(projectId);
        URI start = target(projectId, loginUrl);
        AtomicReference<String> lastTopLevelUrl = new AtomicReference<>(start.toASCIIString());
        try (Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))) {
            BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(false)
                    .setTimeout(15_000).setArgs(List.of("--no-proxy-server", "--disable-background-networking",
                            "--disable-component-update", "--disable-sync", "--disable-extensions"));
            if (executable.isBlank()) launch.setChannel("chrome");
            else launch.setExecutablePath(Path.of(executable));
            try (Browser browser = playwright.chromium().launch(launch);
                 BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                         .setAcceptDownloads(false).setIgnoreHTTPSErrors(false).setJavaScriptEnabled(true))) {
                context.clearPermissions();
                context.onPage(page -> observeTopLevel(page, lastTopLevelUrl));
                Page page = context.newPage();
                observeTopLevel(page, lastTopLevelUrl);
                try {
                    page.navigate(start.toASCIIString(), new Page.NavigateOptions()
                            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(15_000));
                } catch (PlaywrightException incompleteLoad) {
                    if (page.isClosed()) throw incompleteLoad;
                }
                context.waitForCondition(() -> context.pages().isEmpty(),
                        new BrowserContext.WaitForConditionOptions().setTimeout(LOGIN_TIMEOUT_MS));
                URI finished = safeUri(lastTopLevelUrl.get());
                if (finished == null || finished.getHost() == null
                        || !projects.isInScope(projectId, finished.getHost())) {
                    throw AppException.refused("The login browser did not finish on a host included in this workspace.");
                }
                return EphemeralBrowserSession.fromStorageState(context.storageState(),
                        host -> projects.isInScope(projectId, host), finished.getHost());
            }
        } catch (AppException failure) {
            throw failure;
        } catch (PlaywrightException failure) {
            throw AppException.unavailable("The sign-in browser could not complete. Install Google Chrome, retry, and close every sign-in window when finished.");
        }
    }

    private static void observeTopLevel(Page page, AtomicReference<String> url) {
        page.onFrameNavigated(frame -> {
            if (frame == page.mainFrame()) url.set(frame.url());
        });
    }

    private URI target(UUID projectId, String value) {
        try {
            if (value == null || value.length() > 8_192 || value.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException();
            }
            URI uri = URI.create(value.strip());
            if (!SetSupport.HTTP_SCHEMES.contains(uri.getScheme() == null ? "" : uri.getScheme().toLowerCase())
                    || uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() == 0
                    || uri.getPort() > 65_535) throw new IllegalArgumentException();
            if (!projects.isInScope(projectId, uri.getHost())) {
                throw AppException.refused("The sign-in URL is outside this workspace's scope.");
            }
            return uri;
        } catch (IllegalArgumentException failure) {
            throw AppException.invalid("Enter a complete in-scope HTTP or HTTPS sign-in URL without embedded credentials.");
        }
    }

    private static URI safeUri(String value) {
        try { return URI.create(value); }
        catch (IllegalArgumentException failure) { return null; }
    }

    private static final class SetSupport {
        private static final java.util.Set<String> HTTP_SCHEMES = java.util.Set.of("http", "https");
    }
}
