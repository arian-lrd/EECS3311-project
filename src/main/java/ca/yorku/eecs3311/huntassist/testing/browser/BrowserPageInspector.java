package ca.yorku.eecs3311.huntassist.testing.browser;

import ca.yorku.eecs3311.huntassist.application.AppException;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Reads a single page in a contained browser and identifies bounded GET inputs and safe crawl
 * links without clicking, submitting forms, following links, or retaining session values.
 */
@Service
public class BrowserPageInspector {
    private static final int MAX_CANDIDATES = 8;
    private static final int MAX_RAW_CANDIDATES = 256;
    private static final int MAX_CRAWL_LINKS = 32;
    private static final int MAX_RAW_CRAWL_LINKS = 256;
    private static final int MAX_REQUESTS = 32;
    private static final int MAX_DOM_BYTES = 512 * 1024;
    private static final int MAX_URL_CHARS = 8_192;
    private static final int NAVIGATION_TIMEOUT_MS = 8_000;
    private static final int INSPECTION_TIMEOUT_MS = 9_000;
    private static final int DOM_SETTLE_POLL_MS = 250;
    private static final int DOM_SETTLE_MAX_MS = 2_000;
    private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,80}");
    private static final Set<String> FORBIDDEN_HEADERS = Set.of("host", "content-length", "connection",
            "transfer-encoding", "proxy-authorization", "proxy-connection", "origin", "referer",
            "upgrade", "trailer", "te", "keep-alive");
    private static final Set<String> RENDERING_RESOURCE_TYPES = Set.of(
            "script", "stylesheet", "image", "font", "xhr", "fetch");
    private static final Pattern STATE_CHANGING_PATH = Pattern.compile(
            "(?i)(?:^|[/_.-])(logout|logoff|signout|delete|remove|destroy|unsubscribe|purchase|checkout|transfer|withdraw|revoke|disable|terminate|reset)(?:$|[/_.-])");
    private static final Pattern STATE_CHANGING_TERM = Pattern.compile(
            "(?i)(?:^|[^a-z0-9])(logout|logoff|signout|delete|remove|destroy|unsubscribe|purchase|checkout|transfer|withdraw|revoke|disable|terminate|reset|confirm)(?:$|[^a-z0-9])");
    private static final Pattern NON_HTML_ASSET_PATH = Pattern.compile(
            "(?i)\\.(?:avif|bmp|css|csv|docx?|eot|gif|gz|ico|jpe?g|js|json|mjs|mov|mp3|mp4|pdf|png|pptx?|rar|svg|tar|tiff?|txt|wav|webm|webp|woff2?|xlsx?|xml|zip)$");
    private static final Pattern SAFE_POST_TERM = Pattern.compile(
            "(?i)(?:^|[^a-z0-9])(search|query|lookup|filter|preview|validate|find)(?:$|[^a-z0-9])");
    private static final Pattern RISKY_POST_TERM = Pattern.compile(
            "(?i)(?:^|[^a-z0-9])(login|signin|register|save|create|update|delete|comment|message|email|upload|cart|checkout|order|payment|subscribe|newsletter|contact|invite|reset|confirm|admin|profile)(?:$|[^a-z0-9])");
    private static final Pattern SENSITIVE_QUERY_NAME = Pattern.compile(
            "(?i)(?:^|[^a-z0-9])(csrf|xsrf|token|nonce|signature|session|sessionid|auth|password|secret|api key)(?:$|[^a-z0-9])");

    public record FormTarget(String sourcePageUrl, String actionUrl, int formIndex,
                             String fingerprint, boolean stored) {
        public FormTarget(String sourcePageUrl, String actionUrl, int formIndex, String fingerprint) {
            this(sourcePageUrl, actionUrl, formIndex, fingerprint, false);
        }
    }

    public record Candidate(String url, String parameter, String location, String source,
                            String discoveredOn, FormTarget form) {
        public Candidate(String url, String parameter, String location, String source) {
            this(url, parameter, location, source, url, null);
        }

        public Candidate(String url, String parameter, String location, String source,
                         String discoveredOn) {
            this(url, parameter, location, source, discoveredOn, null);
        }

        public Candidate {
            discoveredOn = discoveredOn == null ? "" : discoveredOn;
        }
    }

    public record Discovery(String pageUrl, int httpStatus, List<Candidate> candidates,
                            int omittedCandidates, List<String> crawlLinks, List<String> warnings,
                            boolean incomplete) {
        public Discovery(String pageUrl, int httpStatus, List<Candidate> candidates,
                         int omittedCandidates, List<String> warnings) {
            this(pageUrl, httpStatus, candidates, omittedCandidates, List.of(), warnings, false);
        }

        public Discovery(String pageUrl, int httpStatus, List<Candidate> candidates,
                         int omittedCandidates, List<String> crawlLinks, List<String> warnings) {
            this(pageUrl, httpStatus, candidates, omittedCandidates, crawlLinks, warnings, false);
        }

        public Discovery {
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
            crawlLinks = crawlLinks == null ? List.of() : List.copyOf(crawlLinks);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    private final String executable;

    public BrowserPageInspector(@Value("${huntassist.browser.path:${HUNTASSIST_BROWSER:}}") String executable) {
        this.executable = executable == null ? "" : executable.strip();
    }

    public Discovery discover(URI pageUrl, Map<String, String> ephemeralHeaders, Predicate<URI> allowed) {
        return discover(pageUrl, EphemeralBrowserSession.fromHeaders(validatedHeaders(ephemeralHeaders)), allowed);
    }

    public Discovery discover(URI pageUrl, EphemeralBrowserSession ephemeralSession,
                              Predicate<URI> allowed) {
        requireUrl(pageUrl);
        try {
            uniqueQueryParameters(pageUrl);
        } catch (IllegalArgumentException malformedQuery) {
            throw AppException.invalid("The page URL contains an invalid query parameter encoding.");
        }
        if (allowed == null || !isAllowed(allowed, pageUrl)) {
            throw AppException.refused("The page URL is outside the approved scope.");
        }
        EphemeralBrowserSession session = ephemeralSession == null
                ? EphemeralBrowserSession.empty() : ephemeralSession;
        Map<String, String> headers = session.headers();
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger blocked = new AtomicInteger();
        AtomicInteger status = new AtomicInteger();
        AtomicBoolean mainRequested = new AtomicBoolean();
        AtomicBoolean navigationFailed = new AtomicBoolean();
        AtomicBoolean inspectionFailed = new AtomicBoolean();
        List<String> warnings = new ArrayList<>();
        DomInspection[] dom = {DomInspection.empty()};

        BrowserFailureDiagnostics failureContext = new BrowserFailureDiagnostics();
        try (Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))) {
            BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(true)
                    .setTimeout(15_000).setArgs(List.of("--no-proxy-server", "--disable-background-networking",
                            "--disable-component-update", "--disable-sync", "--disable-extensions"));
            if (executable.isBlank()) launch.setChannel("chrome");
            else launch.setExecutablePath(Path.of(executable));
            Browser.NewContextOptions options = session.applyTo(new Browser.NewContextOptions()
                    .setAcceptDownloads(false).setServiceWorkers(ServiceWorkerPolicy.BLOCK)
                    .setIgnoreHTTPSErrors(false).setJavaScriptEnabled(true));
            failureContext.at(BrowserFailureDiagnostics.Stage.LAUNCH);
            Browser opened = playwright.chromium().launch(launch);
            failureContext.at(BrowserFailureDiagnostics.Stage.CONTEXT);
            try (Browser browser = opened;
                 BrowserContext context = browser.newContext(options)) {
                context.setDefaultTimeout(NAVIGATION_TIMEOUT_MS);
                context.setDefaultNavigationTimeout(NAVIGATION_TIMEOUT_MS);
                context.clearPermissions();
                context.setExtraHTTPHeaders(headers);
                long deadline = System.nanoTime() + INSPECTION_TIMEOUT_MS * 1_000_000L;
                context.routeWebSocket("**/*", socket -> { blocked.incrementAndGet(); socket.close(); });
                failureContext.at(BrowserFailureDiagnostics.Stage.PAGE);
                Page page = context.newPage();
                failureContext.at(BrowserFailureDiagnostics.Stage.PROBE);
                page.onPopup(popup -> {
                    blocked.incrementAndGet();
                    popup.close();
                });
                page.onDialog(dialog -> dialog.dismiss());
                page.onDownload(download -> { blocked.incrementAndGet(); download.cancel(); });
                context.route("**/*", route -> {
                    URI requested = safeUri(route.request().url());
                    int count = requests.incrementAndGet();
                    boolean permitted = count <= MAX_REQUESTS && remainingMillis(deadline) > 0
                            && requested != null && sameOrigin(pageUrl, requested)
                            && "GET".equals(route.request().method()) && isAllowed(allowed, requested);
                    if (permitted && route.request().isNavigationRequest()) {
                        boolean mainFrameNavigation;
                        try { mainFrameNavigation = route.request().frame() == page.mainFrame(); }
                        catch (PlaywrightException missingPopupFrame) { mainFrameNavigation = false; }
                        permitted = mainFrameNavigation
                                && mainRequested.compareAndSet(false, true)
                                && sameRequest(pageUrl, requested);
                    } else if (permitted) {
                        // Exact-origin GET XHR/fetch calls may create visible controls in a SPA.
                        // Beacons and every non-GET request remain blocked above.
                        permitted = RENDERING_RESOURCE_TYPES.contains(route.request().resourceType())
                                && !looksStateChanging(requested);
                    }
                    if (!permitted) {
                        blocked.incrementAndGet();
                        route.abort();
                        return;
                    }
                    APIResponse fetched = null;
                    try {
                        fetched = route.fetch(new Route.FetchOptions().setMaxRedirects(0).setMaxRetries(0)
                                .setTimeout(Math.max(1, Math.min(NAVIGATION_TIMEOUT_MS, remainingMillis(deadline)))));
                        if (route.request().isNavigationRequest()) status.set(fetched.status());
                        if (fetched.status() >= 300 && fetched.status() < 400) {
                            blocked.incrementAndGet();
                            route.abort();
                        } else {
                            route.fulfill(new Route.FulfillOptions().setResponse(fetched));
                        }
                    } catch (PlaywrightException failure) {
                        navigationFailed.set(true);
                        blocked.incrementAndGet();
                        route.abort();
                    } finally {
                        if (fetched != null) fetched.dispose();
                    }
                });
                page.onResponse(response -> {
                    if (response.request().isNavigationRequest() && response.request().frame() == page.mainFrame()) {
                        status.set(response.status());
                    }
                });
                Response response = null;
                try {
                    response = page.navigate(pageUrl.toASCIIString(), new Page.NavigateOptions()
                            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                    if (response != null) status.set(response.status());
                } catch (PlaywrightException failure) {
                    navigationFailed.set(true);
                    warnings.add("The page did not finish its bounded navigation; discovery may be incomplete.");
                }
                // A blocked frame, popup, or subrequest can make Playwright report an incomplete
                // navigation even though the requested main document is available. Inspect that
                // document without relaxing any routing rule.
                if (!page.isClosed() && status.get() > 0 && remainingMillis(deadline) > 0) {
                    try {
                        dom[0] = inspectSettledDom(page, deadline);
                    } catch (PlaywrightException failure) {
                        inspectionFailed.set(true);
                        warnings.add("The rendered DOM could not be inspected; discovery may be incomplete.");
                    }
                }
                if (Thread.currentThread().isInterrupted()) {
                    throw new AppException(AppException.Code.CANCELLED, "Page discovery was interrupted.");
                }
                failureContext.at(BrowserFailureDiagnostics.Stage.CLOSE);
            }
        } catch (AppException failure) {
            throw failure;
        } catch (PlaywrightException failure) {
            throw AppException.unavailable(failureContext.message(failure));
        }

        CandidateCollector collector = new CandidateCollector(pageUrl, allowed);
        collector.addDirect();
        for (RawCandidate raw : dom[0].candidates()) collector.add(raw);
        for (String link : dom[0].crawlLinks()) collector.addCrawlLink(link);
        int omitted = collector.omitted() + dom[0].omitted();
        if (dom[0].tooLarge()) {
            warnings.add("The rendered DOM exceeded 512 KiB, so form and link discovery was skipped.");
        }
        if (dom[0].duplicateNames() > 0) {
            warnings.add("Inputs with repeated parameter names were skipped because replacement would be ambiguous.");
        }
        if (dom[0].sensitiveControls() > 0) {
            warnings.add("Hidden, session-like, password, and file controls, plus ambiguous or potentially state-changing POST forms, were excluded from automatic testing.");
        }
        if (collector.skippedStateChanging() > 0) {
            warnings.add("Potentially state-changing paths were excluded from automatic testing.");
        }
        if (collector.skippedUnsafe() > 0) {
            warnings.add("Invalid, cross-origin, or out-of-scope form and link targets were excluded.");
        }
        if (omitted > 0) {
            warnings.add("Additional inputs were omitted to keep discovery within the eight-input limit.");
        }
        if (collector.omittedCrawlLinks() + dom[0].omittedCrawlLinks() > 0) {
            warnings.add("Additional page links were omitted to keep crawling within the per-page link limit.");
        }
        if (blocked.get() > 0) {
            warnings.add("Unsafe or non-GET API calls, frames, redirects, downloads, or sockets were blocked;"
                    + " inputs created only by those responses may not appear in this bounded scan.");
        }
        if (status.get() >= 300) {
            warnings.add("The page returned HTTP " + status.get()
                    + "; automatic testing will not continue from this response.");
        }
        if (navigationFailed.get() && status.get() == 0) {
            warnings.add("No complete page response was available for form or link discovery.");
        }
        boolean incomplete = navigationFailed.get() || inspectionFailed.get() || dom[0].tooLarge()
                || omitted > 0 || collector.omittedCrawlLinks() + dom[0].omittedCrawlLinks() > 0;
        return new Discovery(pageUrl.toASCIIString(), status.get(), collector.candidates(), omitted,
                collector.crawlLinks(), List.copyOf(warnings), incomplete);
    }

    private static DomInspection inspectDom(Page page) {
        Object value = page.evaluate("""
                limits => {
                  const inspectForm = """ + ClassicFormPolicy.INSPECT + """
                  ;
                  const root = document.documentElement;
                  const html = root ? root.outerHTML : '';
                  const size = new TextEncoder().encode(html).length;
                  if (size > limits.domBytes) {
                    return {tooLarge:true, candidates:[], crawlLinks:[], omitted:0,
                            omittedCrawlLinks:0, duplicateNames:0, sensitiveControls:0};
                  }
                  const candidates = [];
                  const crawlLinks = [];
                  let omitted = 0, omittedCrawlLinks = 0, duplicateNames = 0, sensitiveControls = 0;
                  const add = (url, parameter, source, formIndex = -1, actionUrl = '') => {
                    if (candidates.length < limits.rawCandidates) {
                      candidates.push({url, parameter, source, formIndex, actionUrl});
                    }
                    else omitted++;
                  };
                  const addCrawlLink = url => {
                    if (crawlLinks.length < limits.rawCrawlLinks) crawlLinks.push(url);
                    else omittedCrawlLinks++;
                  };
                  for (const [formIndex, form] of Array.from(document.forms).entries()) {
                    const method = (form.getAttribute('method') || 'GET').trim().toUpperCase();
                    let action;
                    try { action = new URL(form.getAttribute('action') || document.URL, document.baseURI); }
                    catch (_) { continue; }
                    action.hash = '';
                    if (method === 'POST') {
                      const inspected = inspectForm(form);
                      if (!inspected) { sensitiveControls++; continue; }
                      add(document.URL, inspected.parameter, inspected.stored ? 'STORED_FORM' : 'POST_FORM', formIndex, action.href);
                      continue;
                    }
                    if (method !== 'GET') continue;
                    action.search = '';
                    const values = [];
                    const counts = new Map();
                    for (const control of Array.from(form.elements)) {
                      if (!control || control.disabled || !control.name) continue;
                      const tag = (control.tagName || '').toLowerCase();
                      if (!['input','textarea','select'].includes(tag)) continue;
                      const type = tag === 'input' ? (control.type || 'text').toLowerCase() : tag;
                      if (type === 'password' || type === 'file' || type === 'hidden'
                          || /(?:^|[_-])(csrf|xsrf|token|nonce|signature|session|auth)(?:$|[_-])/i.test(control.name)) {
                        sensitiveControls++;
                        continue;
                      }
                      if (['submit','button','reset','image'].includes(type)) continue;
                      if ((type === 'checkbox' || type === 'radio') && !control.checked) continue;
                      const selected = tag === 'select'
                        ? Array.from(control.selectedOptions || []).map(option => option.value)
                        : [control.value == null ? '' : String(control.value)];
                      for (const item of selected) {
                        values.push([control.name, item]);
                        counts.set(control.name, (counts.get(control.name) || 0) + 1);
                      }
                    }
                    for (const [name, count] of counts) {
                      if (count !== 1) { duplicateNames++; continue; }
                      const candidate = new URL(action.href);
                      for (const [entryName, entryValue] of values) {
                        candidate.searchParams.append(entryName, entryName === name ? 'huntassist' : entryValue);
                      }
                      add(candidate.href, name, 'GET_FORM');
                    }
                  }
                  const anchors = Array.from(document.querySelectorAll('a[href]'));
                  anchors.sort((a,b) => Number(!a.closest('main')) - Number(!b.closest('main')));
                  for (const anchor of anchors) {
                    let target;
                    try { target = new URL(anchor.getAttribute('href'), document.baseURI); }
                    catch (_) { continue; }
                    let elementAnchor = false;
                    try { elementAnchor = target.origin === location.origin && target.pathname === location.pathname
                        && target.search === location.search && !!document.getElementById(decodeURIComponent(target.hash.slice(1))); }
                    catch (_) {}
                    if (target.hash && target.hash !== '#' && !elementAnchor) add(target.href, '', 'LINK_FRAGMENT');
                    if (!target.search) addCrawlLink(target.href.split('#')[0]);
                    const counts = new Map();
                    for (const [name] of target.searchParams) counts.set(name, (counts.get(name) || 0) + 1);
                    for (const [name, count] of counts) {
                      if (count !== 1) { duplicateNames++; continue; }
                      add(target.href, name, 'LINK');
                    }
                  }
                  return {tooLarge:false, candidates, crawlLinks, omitted, omittedCrawlLinks,
                          duplicateNames, sensitiveControls};
                }
                """, Map.of("domBytes", MAX_DOM_BYTES, "rawCandidates", MAX_RAW_CANDIDATES,
                        "rawCrawlLinks", MAX_RAW_CRAWL_LINKS));
        if (!(value instanceof Map<?, ?> map)) return DomInspection.empty();
        List<RawCandidate> candidates = new ArrayList<>();
        Object rawCandidates = map.get("candidates");
        if (rawCandidates instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> raw)) continue;
                candidates.add(new RawCandidate(text(raw.get("url")), text(raw.get("parameter")),
                        text(raw.get("source")), number(raw.get("formIndex")),
                        text(raw.get("actionUrl"))));
            }
        }
        List<String> crawlLinks = new ArrayList<>();
        Object rawLinks = map.get("crawlLinks");
        if (rawLinks instanceof List<?> list) for (Object item : list) crawlLinks.add(text(item));
        return new DomInspection(Boolean.TRUE.equals(map.get("tooLarge")), List.copyOf(candidates),
                List.copyOf(crawlLinks), number(map.get("omitted")), number(map.get("omittedCrawlLinks")),
                number(map.get("duplicateNames")), number(map.get("sensitiveControls")));
    }

    /**
     * Give bounded same-origin API rendering enough time to add controls without waiting for an
     * unbounded "network idle" condition that many modern applications never reach.
     */
    private static DomInspection inspectSettledDom(Page page, long inspectionDeadline) {
        long started = System.nanoTime();
        long settleDeadline = Math.min(inspectionDeadline,
                started + DOM_SETTLE_MAX_MS * 1_000_000L);
        DomInspection latest = DomInspection.empty();
        while (System.nanoTime() < settleDeadline) {
            int wait = (int) Math.min(DOM_SETTLE_POLL_MS, remainingMillis(settleDeadline));
            if (wait > 0) page.waitForTimeout(wait);
            latest = inspectDom(page);
        }
        return latest;
    }

    private static final class CandidateCollector {
        private final URI pageUrl;
        private final Predicate<URI> allowed;
        private final Map<String, Candidate> candidates = new LinkedHashMap<>();
        private final Map<String, String> crawlLinks = new LinkedHashMap<>();
        private int omitted;
        private int omittedCrawlLinks;
        private int skippedUnsafe;
        private int skippedStateChanging;

        private CandidateCollector(URI pageUrl, Predicate<URI> allowed) {
            this.pageUrl = pageUrl;
            this.allowed = allowed;
        }

        private void addDirect() {
            for (String parameter : uniqueQueryParameters(pageUrl)) {
                accept(pageUrl, parameter, "QUERY", "PAGE_QUERY", false, null);
            }
            if (pageUrl.getRawFragment() != null && !pageUrl.getRawFragment().isBlank()) {
                accept(pageUrl, "", "FRAGMENT", "PAGE_FRAGMENT", false, null);
            }
        }

        private void add(RawCandidate raw) {
            if (Set.of("POST_FORM", "STORED_FORM").contains(raw.source())) {
                boolean stored = "STORED_FORM".equals(raw.source());
                URI source = parseCandidateUrl(raw.url());
                URI action = parseCandidateUrl(raw.actionUrl());
                String description = normalizeIdentifier((action == null ? "" : path(action))
                        + ' ' + raw.parameter());
                if (source == null || action == null || raw.formIndex() < 0 || raw.formIndex() > 200
                        || !sameRequest(pageUrl, source) || !sameOrigin(pageUrl, action)
                        || !isAllowed(allowed, action) || looksStateChanging(action)
                        || (!stored && (!SAFE_POST_TERM.matcher(description).find()
                        || RISKY_POST_TERM.matcher(description).find()))) {
                    skippedStateChanging++;
                    return;
                }
                FormTarget form = new FormTarget(pageUrl.toASCIIString(), action.toASCIIString(),
                        raw.formIndex(), formFingerprint(pageUrl, action, raw.formIndex(), raw.parameter(), stored), stored);
                accept(pageUrl, raw.parameter(), "POST_FORM", raw.source(), true, form);
                return;
            }
            URI target = parseCandidateUrl(raw.url());
            if (target != null && "LINK_FRAGMENT".equals(raw.source())) {
                // Ignore ordinary element anchors; a non-element fragment may feed a client-side sink.
                accept(target, "", "FRAGMENT", raw.source(), true, null);
                return;
            }
            if (target == null || !Set.of("GET_FORM", "LINK").contains(raw.source())) {
                skippedUnsafe++;
                return;
            }
            List<String> parameters;
            try {
                parameters = uniqueQueryParameters(target);
            } catch (IllegalArgumentException malformed) {
                skippedUnsafe++;
                return;
            }
            if (!parameters.contains(raw.parameter())) {
                skippedUnsafe++;
                return;
            }
            accept(target, raw.parameter(), "QUERY", raw.source(), true, null);
        }

        private void addCrawlLink(String value) {
            URI target = parseCandidateUrl(value);
            if (target == null || target.getRawQuery() != null
                    || !sameOrigin(pageUrl, target) || !isAllowed(allowed, target)
                    || NON_HTML_ASSET_PATH.matcher(path(target)).find()) {
                skippedUnsafe++;
                return;
            }
            if (looksStateChanging(target)) {
                skippedStateChanging++;
                return;
            }
            String normalized = target.normalize().toASCIIString();
            int fragment = normalized.indexOf('#');
            if (fragment >= 0) normalized = normalized.substring(0, fragment);
            if (sameRequest(pageUrl, URI.create(normalized)) || crawlLinks.containsKey(normalized)) return;
            if (crawlLinks.size() == MAX_CRAWL_LINKS) {
                omittedCrawlLinks++;
                return;
            }
            crawlLinks.put(normalized, normalized);
        }

        private void accept(URI target, String parameter, String location, String source,
                            boolean discovered, FormTarget form) {
            if (discovered && looksStateChanging(target)) {
                skippedStateChanging++;
                return;
            }
            if (discovered && (!sameOrigin(pageUrl, target) || !isAllowed(allowed, target))) {
                skippedUnsafe++;
                return;
            }
            final boolean sensitiveQuery;
            try {
                sensitiveQuery = queryParameterNames(target).stream().map(BrowserPageInspector::normalizeIdentifier)
                        .anyMatch(name -> SENSITIVE_QUERY_NAME.matcher(name).find());
            } catch (IllegalArgumentException malformedQuery) {
                skippedUnsafe++;
                return;
            }
            if (sensitiveQuery) { skippedUnsafe++; return; }
            if (parameter.length() > 120 || parameter.isBlank()
                    && !"FRAGMENT".equals(location)
                    || parameter.codePoints().anyMatch(Character::isISOControl)) {
                skippedUnsafe++;
                return;
            }
            String url = target.toASCIIString();
            String identity = "FRAGMENT".equals(location) ? url.split("#",2)[0] : url;
            String key = location + '\n' + identity + '\n' + parameter + '\n'
                    + (form == null ? "" : form.fingerprint());
            if (candidates.containsKey(key)) return;
            if (candidates.size() == MAX_CANDIDATES) {
                omitted++;
                return;
            }
            candidates.put(key, new Candidate(url, parameter, location, source,
                    pageUrl.toASCIIString(), form));
        }

        private List<Candidate> candidates() { return List.copyOf(candidates.values()); }
        private List<String> crawlLinks() { return List.copyOf(crawlLinks.values()); }
        private int omitted() { return omitted; }
        private int omittedCrawlLinks() { return omittedCrawlLinks; }
        private int skippedUnsafe() { return skippedUnsafe; }
        private int skippedStateChanging() { return skippedStateChanging; }
    }

    private static String normalizeIdentifier(String value) {
        if (value == null || value.isBlank()) return "";
        return value.replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replace('_', ' ').replace('-', ' ');
    }

    private record RawCandidate(String url, String parameter, String source, int formIndex,
                                String actionUrl) {}
    private record DomInspection(boolean tooLarge, List<RawCandidate> candidates, List<String> crawlLinks,
                                 int omitted, int omittedCrawlLinks, int duplicateNames,
                                 int sensitiveControls) {
        private static DomInspection empty() {
            return new DomInspection(false, List.of(), List.of(), 0, 0, 0, 0);
        }
    }

    private static List<String> uniqueQueryParameters(URI uri) {
        Map<String, Integer> occurrences = new LinkedHashMap<>();
        for (String name : queryParameterNames(uri)) occurrences.merge(name, 1, Integer::sum);
        return occurrences.entrySet().stream().filter(entry -> entry.getValue() == 1)
                .map(Map.Entry::getKey).toList();
    }

    private static List<String> queryParameterNames(URI uri) {
        if (uri.getRawQuery() == null || uri.getRawQuery().isEmpty()) return List.of();
        List<String> names = new ArrayList<>();
        for (String part : uri.getRawQuery().split("&", -1)) {
            String name = decodeQueryName(part.split("=", 2)[0]);
            if (!name.isBlank() && name.length() <= 120 && name.equals(name.strip())
                    && name.codePoints().noneMatch(Character::isISOControl)) names.add(name);
        }
        return List.copyOf(names);
    }

    private static String decodeQueryName(String raw) {
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream decoded = new ByteArrayOutputStream(bytes.length);
        for (int index = 0; index < bytes.length; index++) {
            int value = Byte.toUnsignedInt(bytes[index]);
            if (value == '%') {
                if (index + 2 >= bytes.length) throw new IllegalArgumentException("Incomplete escape");
                int high = Character.digit((char) bytes[++index], 16);
                int low = Character.digit((char) bytes[++index], 16);
                if (high < 0 || low < 0) throw new IllegalArgumentException("Invalid escape");
                decoded.write(high * 16 + low);
            } else {
                decoded.write(value == '+' ? ' ' : value);
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(decoded.toByteArray())).toString();
        } catch (CharacterCodingException failure) {
            throw new IllegalArgumentException("Invalid query parameter encoding", failure);
        }
    }

    public static String formFingerprint(URI sourcePage, URI action, int formIndex, String parameter) {
        return formFingerprint(sourcePage, action, formIndex, parameter, false);
    }

    public static String formFingerprint(URI sourcePage, URI action, int formIndex, String parameter, boolean stored) {
        String canonical = (stored ? "STORED_POST\n" : "POST\n") + sourcePage.toASCIIString() + '\n' + action.toASCIIString()
                + '\n' + formIndex + '\n' + parameter;
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Map<String, String> validatedHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return Map.of();
        if (headers.size() > 16) throw AppException.invalid("Use at most 16 session headers.");
        Map<String, String> result = new LinkedHashMap<>();
        int total = 0;
        for (var entry : headers.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            if (key == null || !HEADER_NAME.matcher(key).matches()
                    || FORBIDDEN_HEADERS.contains(key.toLowerCase(Locale.ROOT))
                    || value == null || value.length() > 4_096
                    || value.codePoints().anyMatch(Character::isISOControl)) {
                throw AppException.invalid("Session headers must be valid values without routing or connection overrides.");
            }
            total += key.length() + value.length();
            if (total > 12_288) throw AppException.invalid("The session headers are too large.");
            result.put(key, value);
        }
        return Map.copyOf(result);
    }

    private static void requireUrl(URI uri) {
        if (uri == null || uri.toASCIIString().length() > MAX_URL_CHARS || uri.getHost() == null
                || uri.getUserInfo() != null || !("http".equalsIgnoreCase(uri.getScheme())
                || "https".equalsIgnoreCase(uri.getScheme())) || uri.getPort() == 0 || uri.getPort() > 65_535) {
            throw AppException.invalid("Choose an absolute HTTP or HTTPS page URL without embedded credentials.");
        }
    }

    private static URI parseCandidateUrl(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_URL_CHARS
                || value.codePoints().anyMatch(Character::isISOControl)) return null;
        try {
            URI uri = URI.create(value);
            requireUrl(uri);
            return uri;
        } catch (AppException | IllegalArgumentException failure) {
            return null;
        }
    }

    private static boolean isAllowed(Predicate<URI> allowed, URI uri) {
        try { return allowed.test(uri); }
        catch (RuntimeException failure) { return false; }
    }

    private static boolean sameOrigin(URI first, URI second) {
        return second != null && first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost()) && port(first) == port(second)
                && second.getUserInfo() == null;
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static boolean sameRequest(URI first, URI second) {
        return sameOrigin(first, second) && path(first).equals(path(second))
                && java.util.Objects.equals(first.getRawQuery(), second.getRawQuery());
    }

    private static String path(URI uri) {
        String path = uri.getRawPath();
        return path == null || path.isEmpty() ? "/" : path;
    }

    static boolean looksStateChanging(URI uri) {
        String rawPath = path(uri);
        String decodedPath = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
        if (STATE_CHANGING_PATH.matcher(rawPath).find()
                || STATE_CHANGING_PATH.matcher(decodedPath).find()) return true;
        if (uri.getRawQuery() == null || uri.getRawQuery().isEmpty()) return false;
        try {
            for (String part : uri.getRawQuery().split("&", -1)) {
                String[] pair = part.split("=", 2);
                if (STATE_CHANGING_TERM.matcher(decodeQueryName(pair[0])).find()) return true;
                if (pair.length == 2 && STATE_CHANGING_TERM.matcher(decodeQueryName(pair[1])).find()) return true;
            }
            return false;
        } catch (IllegalArgumentException malformed) {
            return true;
        }
    }

    private static URI safeUri(String value) {
        try { return URI.create(value); }
        catch (IllegalArgumentException failure) { return null; }
    }

    private static long remainingMillis(long deadline) {
        return Math.max(0, (deadline - System.nanoTime()) / 1_000_000L);
    }

    private static int number(Object value) {
        return value instanceof Number number ? Math.max(0, number.intValue()) : 0;
    }

    private static String text(Object value) { return value == null ? "" : String.valueOf(value); }
}
