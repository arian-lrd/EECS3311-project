package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.HuntAssistLauncher;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import ca.yorku.eecs3311.huntassist.testing.XssAutoScanService;
import ca.yorku.eecs3311.huntassist.testing.lab.XssLab;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringWriter;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Course KUMA protocol: one persistent HuntAssist conversation per Case and one
 * JSON response line for each Input. The fixture is synthetic and loopback-only.
 */
public final class EvalSession {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FIXTURE_MEMORY = "/evaluation/xss.json";

    private EvalSession() {}

    public static int run(HuntAssistLauncher launcher, Reader input, PrintWriter out, PrintWriter err) {
        return run(launcher, input, out, err, 8787);
    }

    static int run(HuntAssistLauncher launcher, Reader input, PrintWriter out, PrintWriter err, int port) {
        Path store = null;
        try {
            store = Files.createTempDirectory("huntassist-eval-");
            try (XssLab lab = new XssLab(port)) {
                Path selectedStore = store;
                return launcher.runWithStore(selectedStore, false, 0, context -> {
                    context.getBean(ProjectService.class).create(
                            "KUMA synthetic XSS lab", List.of("127.0.0.1"), List.of(),
                            "Only the bundled loopback lab is authorized in this evaluation session.");
                    try (InputStream memory = EvalSession.class.getResourceAsStream(FIXTURE_MEMORY)) {
                        if (memory == null) throw new IllegalStateException("Synthetic evaluation memory is missing.");
                        context.getBean(MemoryService.class).importBundle(memory);
                    } catch (IOException failure) {
                        throw new IllegalStateException("Synthetic evaluation memory could not be closed.", failure);
                    }
                    return exchange(input, out, context.getBean(ProjectService.class),
                            context.getBean(XssAutoScanService.class), context.getBean(TestingService.class),
                            lab.baseUri());
                });
            }
        } catch (Exception failure) {
            err.println("Evaluation session failed. Check the local fixture, store, and JSON-lines protocol.");
            err.flush();
            return 1;
        } finally {
            if (store != null) removeTemporaryStore(store);
        }
    }

    private static int exchange(Reader input, PrintWriter out, ProjectService projects,
                                XssAutoScanService scans, TestingService testing, URI lab) {
        ChatIntentParser parser = new ChatIntentParser();
        StringWriter transcript = new StringWriter();
        ChatSession agent = new ChatSession(Reader.nullReader(), new PrintWriter(transcript, true),
                projects, scans, testing, parser);
        boolean ended = false;
        try {
            BufferedReader lines = input instanceof BufferedReader buffered ? buffered : new BufferedReader(input);
            String line;
            while ((line = lines.readLine()) != null) {
                if (line.length() > 262_144) throw new IllegalArgumentException("Evaluation Input is too long.");
                JsonNode request = JSON.readTree(line);
                if (request == null || !request.isObject()
                        || !request.path("id").isString() || !request.path("input").isString()
                        || !request.path("otlp").isObject()) {
                    throw new IllegalArgumentException("Invalid evaluation Input.");
                }
                String id = request.path("id").asString();
                if (id.isEmpty() || id.length() > 128) throw new IllegalArgumentException("Invalid Input id.");
                String question = request.path("input").asString();
                String answer;
                if (ended) {
                    answer = "This HuntAssist session has ended.";
                } else {
                    ChatIntentParser.Intent intent = parser.parse(question);
                    if (intent == ChatIntentParser.Simple.HELP) {
                        answer = "This evaluation can test only the bundled synthetic XSS lab. "
                                + "Try: test " + lab + "/auto for XSS. You can also say "
                                + "list workspaces, use workspace KUMA synthetic XSS lab, "
                                + "show the last result, or show payloads. "
                                + "Private sign-in, session files, scope changes, and external scans are unavailable.";
                    } else if (intent instanceof ChatIntentParser.Scan scan && !isBundledLab(scan.url(), lab)) {
                        answer = "This evaluation session can test only the bundled synthetic XSS lab at "
                                + lab + "/auto. No request was sent to the supplied site.";
                    } else if (intent instanceof ChatIntentParser.SignIn
                            || intent instanceof ChatIntentParser.SessionFile
                            || intent == ChatIntentParser.Simple.ADD_PENDING_SCOPE) {
                        answer = "Private sign-in, session files, and scope changes are unavailable in this "
                                + "synthetic evaluation session.";
                    } else {
                        int start = transcript.getBuffer().length();
                        ended = agent.processOneInput(question);
                        answer = transcript.getBuffer().substring(start).strip();
                        if (answer.isEmpty()) answer = "Please enter a supported HuntAssist request.";
                    }
                }
                out.println(JSON.writeValueAsString(Map.of(
                        "id", id, "output", answer, "telemetry_export_ok", false)));
                out.flush();
                if (out.checkError()) throw new IOException("The evaluation response pipe closed.");
            }
            return 0;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("The evaluation exchange failed.", failure);
        }
    }

    private static boolean isBundledLab(String url, URI lab) {
        try {
            URI target = URI.create(url);
            return "http".equalsIgnoreCase(target.getScheme())
                    && "127.0.0.1".equals(target.getHost())
                    && target.getPort() == lab.getPort()
                    && target.getUserInfo() == null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static void removeTemporaryStore(Path store) {
        try (var paths = Files.walk(store)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (IOException ignored) { /* disposable fixture */ }
            });
        } catch (IOException ignored) {
            // The evaluation store contains only synthetic data and is under the OS temp directory.
        }
    }
}
