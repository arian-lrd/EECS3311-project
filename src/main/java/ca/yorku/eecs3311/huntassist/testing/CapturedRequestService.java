package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.domain.project.ProgramScope;
import ca.yorku.eecs3311.huntassist.evidence.TrafficImporter;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Transient request selection from a fresh capture; never reconstructs discarded request data. */
@Service
public class CapturedRequestService {
    private static final int MAX_CAPTURE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_CHOICES = 200;
    private static final int MAX_URL_CHARS = 8_192;

    public record RequestChoice(int sourceIndex, String method, String url,
                                List<String> queryParameters, String limitation) {}

    public record Selection(List<RequestChoice> requests, int totalEntries, int skippedUnsupported,
                            int skippedOutOfScope, int skippedInvalid, int omitted) {}

    private final ProjectService projects;
    private final List<TrafficImporter> importers;

    public CapturedRequestService(ProjectService projects, List<TrafficImporter> importers) {
        this.projects = projects;
        this.importers = List.copyOf(importers);
    }

    public Selection list(UUID projectId, InputStream capture) {
        ProgramScope scope = projects.scope(projectId);
        byte[] bytes = read(capture);
        int first = firstContentByte(bytes);
        TrafficImporter importer = importers.stream().filter(candidate -> candidate.supports(first))
                .findFirst().orElseThrow(() -> AppException.invalid("Expected a Burp XML or HAR JSON capture."));
        List<TrafficImporter.CapturedExchange> exchanges = importer.parse(bytes);
        List<RequestChoice> choices = new ArrayList<>();
        int unsupported = 0, outOfScope = 0, invalid = 0, omitted = 0;
        for (int index = 0; index < exchanges.size(); index++) {
            checkCancellation();
            var exchange = exchanges.get(index);
            if (!"GET".equals(exchange.method())) {
                unsupported++;
                continue;
            }
            URI uri = parseUrl(exchange.url());
            if (uri == null) {
                invalid++;
                continue;
            }
            if (scope.classify(uri.getHost()) != ProgramScope.Decision.IN_SCOPE) {
                outOfScope++;
                continue;
            }
            Map<String, Integer> occurrences = new LinkedHashMap<>();
            try {
                if (uri.getRawQuery() != null) {
                    for (String part : uri.getRawQuery().split("&", -1)) {
                        String rawName = part.split("=", 2)[0];
                        String name = queryName(rawName);
                        if (!name.isBlank() && name.length() <= 120 && name.equals(name.strip()) &&
                                name.codePoints().noneMatch(Character::isISOControl)) {
                            occurrences.merge(name, 1, Integer::sum);
                        }
                    }
                }
            } catch (IllegalArgumentException malformedName) {
                invalid++;
                continue;
            }
            List<String> parameters = occurrences.entrySet().stream()
                    .filter(entry -> entry.getValue() == 1).map(Map.Entry::getKey).toList();
            String limitation = "Only the URL and unique query parameter names are selected. "
                    + "Captured headers, cookies and request bodies are not retained.";
            if (occurrences.values().stream().anyMatch(count -> count > 1)) {
                limitation += " Repeated query parameter names are excluded because their replacement is ambiguous.";
            }
            if (parameters.isEmpty()) {
                limitation += " No unique query parameter is available; use fragment testing only if the page consumes one.";
            }
            if (choices.size() == MAX_CHOICES) {
                omitted++;
            } else {
                choices.add(new RequestChoice(index + 1, "GET", exchange.url(), parameters, limitation));
            }
        }
        return new Selection(List.copyOf(choices), exchanges.size(), unsupported, outOfScope, invalid, omitted);
    }

    private static URI parseUrl(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_URL_CHARS ||
                value.codePoints().anyMatch(Character::isISOControl)) return null;
        try {
            URI uri = URI.create(value);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) ||
                    uri.getHost() == null || uri.getRawUserInfo() != null ||
                    uri.getPort() == 0 || uri.getPort() > 65535) return null;
            return uri;
        } catch (IllegalArgumentException failure) {
            return null;
        }
    }

    private static String queryName(String raw) {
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
            throw new IllegalArgumentException("Invalid query parameter encoding");
        }
    }

    private static byte[] read(InputStream input) {
        if (input == null) throw AppException.invalid("Choose a capture file.");
        try {
            checkCancellation();
            byte[] bytes = input.readNBytes(MAX_CAPTURE_BYTES + 1);
            checkCancellation();
            if (bytes.length > MAX_CAPTURE_BYTES) throw AppException.invalid("Capture exceeds the 16 MiB size limit.");
            return bytes;
        } catch (IOException failure) {
            throw AppException.invalid("The capture could not be read.");
        }
    }

    private static int firstContentByte(byte[] bytes) {
        int start = bytes.length >= 3 && bytes[0] == (byte) 0xef && bytes[1] == (byte) 0xbb
                && bytes[2] == (byte) 0xbf ? 3 : 0;
        for (int index = start; index < bytes.length; index++) {
            int value = Byte.toUnsignedInt(bytes[index]);
            if (value != ' ' && value != '\t' && value != '\r' && value != '\n') return value;
        }
        return -1;
    }

    private static void checkCancellation() {
        if (Thread.currentThread().isInterrupted()) {
            throw new AppException(AppException.Code.CANCELLED, "Capture selection was cancelled.");
        }
    }
}
