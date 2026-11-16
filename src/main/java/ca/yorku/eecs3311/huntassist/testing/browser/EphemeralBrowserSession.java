package ca.yorku.eecs3311.huntassist.testing.browser;

import ca.yorku.eecs3311.huntassist.application.AppException;
import com.microsoft.playwright.Browser;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Credentials that exist only in the current command or browser session. This type is deliberately
 * not a record and is never embedded in persisted scan, plan, run, or evidence objects.
 */
public final class EphemeralBrowserSession {
    private static final int MAX_STORAGE_STATE_CHARS = 256 * 1024;
    private static final int MAX_SECRET_VALUES = 512;
    private static final int MAX_REDACTION_VALUE_CHARS = 8_192;
    private static final int MAX_REDACTION_TOTAL_CHARS = 256 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();
    private static final EphemeralBrowserSession EMPTY = new EphemeralBrowserSession(Map.of(), "", Set.of());

    private final Map<String,String> headers;
    private final String storageState;
    private final Set<String> redactionValues;

    private EphemeralBrowserSession(Map<String,String> headers, String storageState,
                                    Set<String> redactionValues) {
        this.headers = Map.copyOf(headers);
        this.storageState = storageState;
        this.redactionValues = Set.copyOf(redactionValues);
    }

    public static EphemeralBrowserSession empty() { return EMPTY; }

    public static EphemeralBrowserSession fromHeaders(Map<String,String> input) {
        Map<String,String> headers = validateHeaders(input);
        return headers.isEmpty() ? EMPTY : new EphemeralBrowserSession(headers, "", secrets(headers, null));
    }

    public static EphemeralBrowserSession fromStorageState(String storageState) {
        return fromStorageState(storageState, host -> true, "");
    }

    /** Retains only cookies and site storage whose host is explicitly allowed. */
    public static EphemeralBrowserSession fromStorageState(String storageState,
                                                           Predicate<String> allowedHost) {
        return fromStorageState(storageState, allowedHost, "");
    }

    /** Also retains a parent-domain cookie that the browser can send to the scoped final host. */
    public static EphemeralBrowserSession fromStorageState(String storageState,
                                                           Predicate<String> allowedHost,
                                                           String finalHost) {
        if (storageState == null || storageState.isBlank()) return EMPTY;
        String state = storageState.strip();
        if (state.length() > MAX_STORAGE_STATE_CHARS
                || state.codePoints().anyMatch(code -> code == 0)) {
            throw AppException.invalid("The captured browser session is too large or invalid.");
        }
        JsonNode root;
        try {
            root = JSON.readTree(state);
        } catch (RuntimeException failure) {
            throw AppException.invalid("The captured browser session is not valid browser state.");
        }
        if (root == null || !root.isObject() || !root.path("cookies").isArray()
                || !root.path("origins").isArray() || root.path("cookies").size() > 200
                || root.path("origins").size() > 50) {
            throw AppException.invalid("The captured browser session has an unsupported shape.");
        }
        if (allowedHost == null) throw AppException.invalid("The captured browser session needs an approved scope.");
        ObjectNode filtered = ((ObjectNode) root).deepCopy();
        String concreteHost = finalHost == null ? "" : finalHost.strip().toLowerCase();
        ((ArrayNode) filtered.path("cookies")).removeIf(cookie -> {
            String domain = cookieHost(cookie.path("domain"));
            return !allowed(allowedHost, domain)
                    && !(allowed(allowedHost, concreteHost) && domainMatches(concreteHost, domain));
        });
        ((ArrayNode) filtered.path("origins")).removeIf(origin ->
                !allowed(allowedHost, originHost(origin.path("origin"))));
        String bounded = JSON.writeValueAsString(filtered);
        Set<String> values = secrets(Map.of(), filtered);
        return bounded.equals("{\"cookies\":[],\"origins\":[]}")
                ? EMPTY : new EphemeralBrowserSession(Map.of(), bounded, values);
    }

    public EphemeralBrowserSession withHeaders(Map<String,String> additional) {
        Map<String,String> validated = validateHeaders(additional);
        if (validated.isEmpty()) return this;
        Map<String,String> merged = new LinkedHashMap<>(headers);
        merged.putAll(validated);
        return new EphemeralBrowserSession(merged, storageState, secrets(merged,
                storageState.isBlank() ? null : JSON.readTree(storageState)));
    }

    /** Adds transient values that must be removed from saved excerpts, such as live CSRF tokens. */
    public EphemeralBrowserSession withRedactionValues(Collection<String> additional) {
        if (additional == null || additional.isEmpty()) return this;
        Set<String> merged = new LinkedHashSet<>(redactionValues);
        for (String value : additional) addSecret(merged, value);
        return new EphemeralBrowserSession(headers, storageState, merged);
    }

    public Map<String,String> headers() { return headers; }
    public Set<String> redactionValues() { return redactionValues; }
    public boolean isEmpty() { return headers.isEmpty() && storageState.isBlank(); }
    public boolean hasCapturedBrowserState() { return !storageState.isBlank(); }

    public Browser.NewContextOptions applyTo(Browser.NewContextOptions options) {
        if (!storageState.isBlank()) options.setStorageState(storageState);
        return options;
    }

    private static Map<String,String> validateHeaders(Map<String,String> input) {
        if (input == null || input.isEmpty()) return Map.of();
        Map<String,String> result = new LinkedHashMap<>();
        for (var entry : input.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            if (key == null || (!key.equalsIgnoreCase("Cookie") && !key.equalsIgnoreCase("Authorization"))
                    || value == null || value.length() > 8_192
                    || value.codePoints().anyMatch(Character::isISOControl)) {
                throw AppException.invalid("Session data may contain only Cookie or Authorization values without control characters.");
            }
            String canonical = key.equalsIgnoreCase("Cookie") ? "Cookie" : "Authorization";
            if (result.putIfAbsent(canonical, value) != null) {
                throw AppException.invalid("Use each session value only once.");
            }
        }
        return Map.copyOf(result);
    }

    private static Set<String> secrets(Map<String,String> headers, JsonNode state) {
        Set<String> result = new LinkedHashSet<>();
        for (var header : headers.entrySet()) {
            addSecret(result, header.getValue());
            if (header.getKey().equalsIgnoreCase("Authorization")) {
                int separator = header.getValue().indexOf(' ');
                if (separator >= 0) addSecret(result, header.getValue().substring(separator + 1));
            }
            if (header.getKey().equalsIgnoreCase("Cookie")) {
                for (String cookie : header.getValue().split(";")) {
                    int separator = cookie.indexOf('=');
                    if (separator >= 0) addSecret(result, cookie.substring(separator + 1).strip());
                }
            }
        }
        if (state != null) {
            for (JsonNode cookie : state.path("cookies")) addSecret(result, text(cookie.path("value")));
            for (JsonNode origin : state.path("origins")) {
                JsonNode local = origin.path("localStorage");
                if (!local.isArray() || local.size() > 500) {
                    throw AppException.invalid("The captured browser session contains too much local storage.");
                }
                for (JsonNode item : local) addSecret(result, text(item.path("value")));
            }
        }
        return Set.copyOf(result);
    }

    private static void addSecret(Set<String> values, String value) {
        if (value == null || value.isBlank() || value.length() < 4 || values.contains(value)) return;
        if (value.length() > MAX_REDACTION_VALUE_CHARS
                || values.stream().mapToInt(String::length).sum() + value.length() > MAX_REDACTION_TOTAL_CHARS) {
            throw AppException.invalid("The captured browser session contains values that are too large to redact safely.");
        }
        if (values.size() >= MAX_SECRET_VALUES) {
            throw AppException.invalid("The captured browser session contains too many values to redact safely.");
        }
        values.add(value);
    }

    private static String text(JsonNode value) {
        return value != null && value.isString() ? value.stringValue() : "";
    }

    private static String cookieHost(JsonNode value) {
        String domain = text(value).strip().toLowerCase();
        while (domain.startsWith(".")) domain = domain.substring(1);
        return domain;
    }

    private static String originHost(JsonNode value) {
        try {
            URI origin = URI.create(text(value));
            return origin.getHost() == null ? "" : origin.getHost().toLowerCase();
        } catch (IllegalArgumentException failure) {
            return "";
        }
    }

    private static boolean allowed(Predicate<String> allowedHost, String host) {
        if (host.isBlank()) return false;
        try { return allowedHost.test(host); }
        catch (RuntimeException failure) { return false; }
    }

    private static boolean domainMatches(String host, String cookieDomain) {
        return !host.isBlank() && !cookieDomain.isBlank()
                && (host.equals(cookieDomain) || host.endsWith('.' + cookieDomain));
    }
}
