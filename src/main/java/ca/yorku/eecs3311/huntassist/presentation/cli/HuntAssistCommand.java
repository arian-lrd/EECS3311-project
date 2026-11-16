package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.HuntAssistLauncher;
import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.evidence.EvidenceService;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import ca.yorku.eecs3311.huntassist.memory.MemoryInterpreter;
import ca.yorku.eecs3311.huntassist.memory.MemoryLearningService;
import ca.yorku.eecs3311.huntassist.review.KnowledgeService;
import ca.yorku.eecs3311.huntassist.review.PlaybookService;
import ca.yorku.eecs3311.huntassist.review.ReviewService;
import ca.yorku.eecs3311.huntassist.review.TemplateSourceReviewService;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import ca.yorku.eecs3311.huntassist.testing.CapturedRequestService;
import ca.yorku.eecs3311.huntassist.testing.XssAutoScanService;
import ca.yorku.eecs3311.huntassist.testing.browser.InteractiveLoginService;
import ca.yorku.eecs3311.huntassist.testing.lab.XssLab;
import org.springframework.context.ConfigurableApplicationContext;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static picocli.CommandLine.ScopeType.INHERIT;

@Command(name = "huntassist", mixinStandardHelpOptions = true, version = "HuntAssist 0.1.0",
        description = "Local traffic evidence and defensive review.")
public final class HuntAssistCommand implements Runnable {
    @Option(names = "--store", defaultValue = "local-data", scope = INHERIT,
            description = "Local database directory (default: ${DEFAULT-VALUE}).")
    private Path store;

    @Option(names = "--format", defaultValue = "table", scope = INHERIT,
            description = "Output format: table or json.")
    private CliOutput.Format format;

    @CommandLine.Spec
    private CommandLine.Model.CommandSpec spec;

    private final HuntAssistLauncher launcher;
    private final CliOutput output;
    private final Reader input;
    private final PrintWriter out;

    private HuntAssistCommand(HuntAssistLauncher launcher, Reader input, PrintWriter out, PrintWriter err) {
        this.launcher = launcher;
        this.input = input;
        this.out = out;
        this.output = new CliOutput(out, err);
    }

    public static int run(HuntAssistLauncher launcher, PrintWriter out, PrintWriter err, String... args) {
        return run(launcher, new InputStreamReader(System.in, StandardCharsets.UTF_8), out, err, args);
    }

    public static int run(HuntAssistLauncher launcher, Reader input, PrintWriter out, PrintWriter err,
                          String... args) {
        HuntAssistCommand root = new HuntAssistCommand(launcher, input, out, err);
        CommandLine cli = new CommandLine(root)
                .addSubcommand(new ProjectCommands(root))
                .addSubcommand(new TrafficCommands(root))
                .addSubcommand(new SurfaceCommands(root))
                .addSubcommand(new SourceCommands(root))
                .addSubcommand(new KnowledgeCommands(root))
                .addSubcommand(new MemoryCommands(root))
                .addSubcommand(new PlaybookCommands(root))
                .addSubcommand(new TestCommands(root))
                .addSubcommand(new LabCommands(root))
                .addSubcommand(new ModuleCommands(root))
                .addSubcommand(new PlanCommands(root))
                .addSubcommand(new CoverageCommands(root))
                .setOut(out).setErr(err)
                .setExpandAtFiles(false)
                .setCaseInsensitiveEnumValuesAllowed(true)
                .setParameterExceptionHandler((error, ignored) -> {
                    root.output.error(error.getCommandLine().getCommandSpec().qualifiedName(), root.format, 2,
                            "Invalid command or arguments. Use --help for syntax.");
                    return 2;
                })
                .setExecutionExceptionHandler((error, command, ignored) ->
                        root.reportError(command.getCommandSpec().qualifiedName(), error));
        return cli.execute(args);
    }

    @Override
    public void run() {
        spec.commandLine().usage(spec.commandLine().getOut());
    }

    @Command(name = "chat", mixinStandardHelpOptions = true,
            description = "Talk to HuntAssist without memorizing terminal commands.")
    int chat() {
        if (format == CliOutput.Format.JSON) {
            throw AppException.invalid("Chat uses conversational output. Omit --format json.");
        }
        Thread caller = Thread.currentThread();
        CountDownLatch closed = new CountDownLatch(1);
        Thread hook = new Thread(() -> {
            caller.interrupt();
            try {
                closed.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "huntassist-chat-cancellation");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            int code = launcher.runWithStore(store, false, 0, context -> new ChatSession(
                    input, out,
                    context.getBean(ProjectService.class),
                    context.getBean(XssAutoScanService.class),
                    context.getBean(TestingService.class),
                    new ChatIntentParser(),
                    context.getBeanProvider(InteractiveLoginService.class).getIfAvailable()).run());
            return caller.isInterrupted() && code == 0 ? 130 : code;
        } catch (RuntimeException failure) {
            if (caller.isInterrupted()) {
                return reportError("chat", new AppException(AppException.Code.CANCELLED,
                        "Conversation interrupted."));
            }
            return reportError("chat", failure);
        } finally {
            closed.countDown();
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // The JVM is already executing the shutdown hook.
            }
        }
    }

    @Command(name = "serve", mixinStandardHelpOptions = true, description = "Start the local browser interface.")
    int serve(@Option(names = "--port", defaultValue = "8765",
            description = "Loopback port (default: ${DEFAULT-VALUE}).") int port) {
        if (port < 1 || port > 65535) {
            throw AppException.invalid("Choose a port from 1 to 65535.");
        }
        CountDownLatch stop = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        Thread hook = new Thread(() -> {
            stop.countDown();
            try {
                closed.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "huntassist-shutdown");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            return launcher.runWithStore(store, true, port, ignored -> {
                output.progress("HuntAssist is listening at http://127.0.0.1:" + port + "/");
                try {
                    stop.await();
                    return 0;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return 130;
                }
            });
        } finally {
            closed.countDown();
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // The JVM is already executing the shutdown hook.
            }
        }
    }

    @Command(name = "analyze", mixinStandardHelpOptions = true, description = "Summarize defensive controls from imported metadata.")
    int analyze(@Option(names = "--project", required = true) UUID project,
                @Option(names = "--endpoint", required = true) UUID endpoint,
                @Option(names = "--module", defaultValue = "xss") String module) {
        return execute("analyze", ctx -> ctx.getBean(ReviewService.class).analyze(project, endpoint, module));
    }

    @Command(name = "ask", mixinStandardHelpOptions = true, description = "Retrieve local evidence and remediation references for a question.")
    int ask(@Option(names = "--project", required = true) UUID project,
            @Option(names = "--endpoint", required = true) UUID endpoint,
            @Option(names = "--module", defaultValue = "xss") String module,
            @Parameters(paramLabel = "QUESTION") String question) {
        return execute("ask", ctx -> ctx.getBean(ReviewService.class).ask(project, endpoint, module, question));
    }

    @Command(name = "compare", mixinStandardHelpOptions = true, description = "Compare recorded observation counts and statuses between two profiles.")
    int compare(@Option(names = "--project", required = true) UUID project,
                @Option(names = "--first", required = true) String first,
                @Option(names = "--second", required = true) String second) {
        return execute("compare", ctx -> ctx.getBean(EvidenceService.class).compare(project, first, second));
    }

    private int execute(String command, Function<ConfigurableApplicationContext, ?> action) {
        Thread caller = Thread.currentThread();
        CountDownLatch closed = new CountDownLatch(1);
        Thread hook = new Thread(() -> {
            caller.interrupt();
            try {
                closed.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "huntassist-cancellation");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            Object result = launcher.runWithStore(store, false, 0, action);
            if (caller.isInterrupted()) {
                return reportError(command, new AppException(AppException.Code.CANCELLED, "Operation interrupted."));
            }
            output.success(command, format, result);
            return 0;
        } catch (RuntimeException e) {
            if (caller.isInterrupted()) {
                return reportError(command, new AppException(AppException.Code.CANCELLED, "Operation interrupted."));
            }
            return reportError(command, e);
        } finally {
            closed.countDown();
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // The JVM is already executing the shutdown hook.
            }
        }
    }

    private int reportError(String command, Throwable error) {
        Throwable cause = error;
        while (!(cause instanceof AppException) && cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        if (cause instanceof AppException failure) {
            int exit = switch (failure.code()) {
                case INVALID -> 2;
                case NOT_FOUND -> 3;
                case REFUSED -> 4;
                case UNAVAILABLE -> 5;
                case CONFLICT -> 6;
                case FAILED -> 7;
                case INTERNAL -> 10;
                case CANCELLED -> 130;
            };
            output.error(command, format, exit, failure.getMessage());
            return exit;
        }
        output.error(command, format, 10, "HuntAssist could not complete the operation.");
        return 10;
    }

    private static Object readFile(Path path, Function<InputStream, ?> action) {
        if (!Files.isRegularFile(path)) {
            throw AppException.invalid("Choose an existing regular input file.");
        }
        try (InputStream input = Files.newInputStream(path)) {
            return action.apply(input);
        } catch (IOException e) {
            throw AppException.invalid("The input file could not be read.");
        }
    }

    private abstract static class Group implements Runnable {
        final HuntAssistCommand root;
        @CommandLine.Spec CommandLine.Model.CommandSpec spec;

        Group(HuntAssistCommand root) { this.root = root; }
        public void run() { spec.commandLine().usage(spec.commandLine().getOut()); }
    }

    @Command(name = "project", mixinStandardHelpOptions = true, description = "Manage local project scope.")
    private static final class ProjectCommands extends Group {
        ProjectCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "create", mixinStandardHelpOptions = true)
        int create(@Option(names = "--name", required = true) String name,
                   @Option(names = "--include", required = true) List<String> includes,
                   @Option(names = "--exclude") List<String> excludes,
                   @Option(names = "--restrictions", defaultValue = "") String restrictions) {
            return root.execute("project create", ctx -> ctx.getBean(ProjectService.class)
                    .create(name, includes, excludes == null ? List.of() : excludes, restrictions));
        }

        @Command(name = "list", mixinStandardHelpOptions = true)
        int list() {
            return root.execute("project list", ctx -> ctx.getBean(ProjectService.class).list());
        }

        @Command(name = "scope", mixinStandardHelpOptions = true)
        int scope(@Option(names = "--project", required = true) UUID project,
                  @Parameters(paramLabel = "HOST") String host) {
            return root.execute("project scope", ctx -> ctx.getBean(ProjectService.class).classify(project, host));
        }
    }

    @Command(name = "traffic", mixinStandardHelpOptions = true, description = "Import and audit local capture metadata.")
    private static final class TrafficCommands extends Group {
        TrafficCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "import", mixinStandardHelpOptions = true)
        int importTraffic(@Option(names = "--project", required = true) UUID project,
                          @Option(names = "--profile", defaultValue = "default") String profile,
                          @Parameters(paramLabel = "FILE") Path path) {
            return root.execute("traffic import", ctx -> {
                root.output.progress("Reading the local capture.");
                return readFile(path, input -> ctx.getBean(EvidenceService.class).importTraffic(project, input, profile));
            });
        }

        @Command(name = "history", mixinStandardHelpOptions = true)
        int history(@Option(names = "--project", required = true) UUID project) {
            return root.execute("traffic history", ctx -> ctx.getBean(EvidenceService.class).imports(project));
        }
    }

    @Command(name = "surface", mixinStandardHelpOptions = true, description = "Browse sanitized capture metadata.")
    private static final class SurfaceCommands extends Group {
        SurfaceCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "list", mixinStandardHelpOptions = true)
        int list(@Option(names = "--project", required = true) UUID project,
                 @Option(names = "--filter", defaultValue = "") String filter) {
            String query = filter.strip().toLowerCase(Locale.ROOT);
            return root.execute("surface list", ctx -> ctx.getBean(EvidenceService.class).inventory(project).stream()
                    .filter(e -> (e.host() + " " + e.method() + " " + e.path()).toLowerCase(Locale.ROOT).contains(query))
                    .toList());
        }

        @Command(name = "evidence", mixinStandardHelpOptions = true)
        int evidence(@Option(names = "--project", required = true) UUID project,
                     @Option(names = "--endpoint", required = true) UUID endpoint) {
            return root.execute("surface evidence", ctx -> ctx.getBean(EvidenceService.class).evidence(project, endpoint));
        }
    }

    @Command(name = "source", mixinStandardHelpOptions = true, description = "Review local template source code.")
    private static final class SourceCommands extends Group {
        SourceCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "review", mixinStandardHelpOptions = true,
                description = "Check a local Thymeleaf HTML template for unescaped dynamic output.")
        int review(@Option(names = "--project", required = true, description = "Workspace ID.") UUID project,
                   @Parameters(paramLabel = "TEMPLATE", description = "UTF-8 .html or .htm file.") Path template) {
            return root.execute("source review", ctx -> readFile(template, input ->
                    ctx.getBean(TemplateSourceReviewService.class).review(project, template.getFileName().toString(), input)));
        }
    }

    @Command(name = "knowledge", mixinStandardHelpOptions = true, description = "Import and find defensive reference notes.")
    private static final class KnowledgeCommands extends Group {
        KnowledgeCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "import", mixinStandardHelpOptions = true)
        int importNote(@Option(names = "--project", required = true) UUID project,
                       @Parameters(paramLabel = "FILE") Path path) {
            return root.execute("knowledge import", ctx -> readFile(path,
                    input -> ctx.getBean(KnowledgeService.class).importNote(project, path.getFileName().toString(), input)));
        }

        @Command(name = "list", mixinStandardHelpOptions = true)
        int list(@Option(names = "--project", required = true) UUID project) {
            return root.execute("knowledge list", ctx -> ctx.getBean(KnowledgeService.class).list(project));
        }

        @Command(name = "search", mixinStandardHelpOptions = true)
        int search(@Option(names = "--project", required = true) UUID project,
                   @Parameters(paramLabel = "QUERY") String query) {
            return root.execute("knowledge search", ctx -> ctx.getBean(KnowledgeService.class).search(project, query));
        }
    }

    @Command(name = "memory", mixinStandardHelpOptions = true,
            description = "Browse source-backed knowledge and lessons by vulnerability type.")
    private static final class MemoryCommands extends Group {
        MemoryCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "list", mixinStandardHelpOptions = true,
                description = "List vulnerability memory libraries in the current store.")
        int list() {
            return root.execute("memory list", ctx -> ctx.getBean(MemoryService.class).list());
        }

        @Command(name = "show", mixinStandardHelpOptions = true,
                description = "Read a vulnerability library with its sources, methods, and lessons.")
        int show(@Option(names = "--type", required = true) String bugType) {
            return root.execute("memory show", ctx -> ctx.getBean(MemoryService.class).read(bugType));
        }

        @Command(name = "import", mixinStandardHelpOptions = true,
                description = "Import a JSON memory bundle, retaining complete original source text.")
        int importBundle(@Parameters(paramLabel = "FILE") Path path) {
            return root.execute("memory import", ctx -> readFile(path,
                    input -> ctx.getBean(MemoryService.class).importBundle(input)));
        }

        @Command(name = "teach", mixinStandardHelpOptions = true,
                description = "Propose a new lesson or correction to a vulnerability library.")
        int teach(@Option(names = "--type", required = true) String bugType,
                  @Option(names = "--title", required = true) String title,
                  @Option(names = "--text", required = true) String text,
                  @Option(names = "--result", defaultValue = "") String result) {
            return root.execute("memory teach", ctx -> ctx.getBean(MemoryService.class)
                    .teach(bugType, title, text, result));
        }

        @Command(name = "approve", mixinStandardHelpOptions = true,
                description = "Accept a proposed lesson for future memory context.")
        int approve(@Option(names = "--type", required = true) String bugType,
                    @Option(names = "--lesson", required = true) String lesson) {
            return root.execute("memory approve", ctx -> ctx.getBean(MemoryService.class)
                    .decideLesson(bugType, lesson, "approve"));
        }

        @Command(name = "reject", mixinStandardHelpOptions = true,
                description = "Keep a proposed lesson out of active memory while preserving history.")
        int reject(@Option(names = "--type", required = true) String bugType,
                   @Option(names = "--lesson", required = true) String lesson) {
            return root.execute("memory reject", ctx -> ctx.getBean(MemoryService.class)
                    .decideLesson(bugType, lesson, "reject"));
        }

        @Command(name = "retire", mixinStandardHelpOptions = true,
                description = "Retire an accepted lesson while preserving its history.")
        int retire(@Option(names = "--type", required = true) String bugType,
                   @Option(names = "--lesson", required = true) String lesson) {
            return root.execute("memory retire", ctx -> ctx.getBean(MemoryService.class)
                    .decideLesson(bugType, lesson, "retire"));
        }

        @Command(name = "context", mixinStandardHelpOptions = true,
                description = "Retrieve relevant structured knowledge and accepted lessons.")
        int context(@Option(names = "--type", required = true) String bugType,
                    @Parameters(paramLabel = "QUERY", defaultValue = "") String query) {
            return root.execute("memory context", ctx -> ctx.getBean(MemoryService.class)
                    .context(bugType, query));
        }

        @Command(name = "interpret", mixinStandardHelpOptions = true,
                description = "Ask the configured local model to structure the stored original notes.")
        int interpret(@Option(names = "--type", required = true) String bugType,
                      @Option(names = "--from-chunk", defaultValue = "0",
                              description = "Start at this zero-based position in the coverage list.") int fromChunk,
                      @Option(names = "--save-partial", description = "Save successful chunk methods even if coverage is incomplete.") boolean savePartial) {
            return root.execute("memory interpret", ctx -> {
                var memory = ctx.getBean(MemoryService.class);
                List<MemoryService.Source> sourceSnapshot;
                List<MemoryService.SourceInput> inputs;
                synchronized (memory) {
                    sourceSnapshot = memory.read(bugType).sources();
                    inputs = memory.sourceInputs(bugType);
                }
                var interpretation = ctx.getBean(MemoryInterpreter.class)
                        .interpret(bugType, inputs, fromChunk);
                boolean save = "INTERPRETED".equals(interpretation.status())
                        || (savePartial && "PARTIAL".equals(interpretation.status()));
                if (save && !interpretation.methods().isEmpty()) {
                    var bundle = new MemoryService.Bundle(1, bugType, List.of(), interpretation.methods());
                    var json = tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
                    synchronized (memory) {
                        if (!sourceSnapshot.equals(memory.read(bugType).sources())) {
                            throw AppException.conflict("The original sources changed during interpretation. Run it again so methods reference the current source text.");
                        }
                        memory.importBundle(new ByteArrayInputStream(json.writeValueAsString(bundle)
                                .getBytes(StandardCharsets.UTF_8)));
                    }
                }
                return interpretation;
            });
        }
    }

    @Command(name = "lab", mixinStandardHelpOptions = true,
            description = "Run synthetic local fixtures for verifying the testing workflow.")
    private static final class LabCommands extends Group {
        LabCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "serve", mixinStandardHelpOptions = true,
                description = "Start the practice website with XSS, IDOR, and other lab bugs on loopback only.")
        int serve(@Option(names = "--port", defaultValue = "8787") int port,
                  @Option(names = "--focus-xss", description = "Keep Harbor Desk navigation on its XSS exercises and controls; all handlers remain unchanged.") boolean focusXss) {
            if (port < 1 || port > 65535) throw AppException.invalid("Choose a lab port from 1 to 65535.");
            CountDownLatch stop = new CountDownLatch(1);
            CountDownLatch closed = new CountDownLatch(1);
            Thread hook = new Thread(() -> {
                stop.countDown();
                try { closed.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException failure) { Thread.currentThread().interrupt(); }
            }, "huntassist-lab-shutdown");
            Runtime.getRuntime().addShutdownHook(hook);
            try (XssLab lab = new XssLab(port, focusXss)) {
                root.output.progress("Harbor Desk practice website is listening at " + lab.baseUri() + "/practice/");
                if (focusXss) root.output.progress("Focused XSS navigation is enabled. Start scans at "
                        + lab.baseUri() + "/practice/xss; this mode does not represent the entire practice website.");
                root.output.progress("Demo accounts: alice / lab-alice and bob / lab-bob. Verification code: 123456.");
                root.output.progress("This deliberately vulnerable app is bound to this computer only. Press Ctrl+C to stop it.");
                stop.await();
                return 0;
            } catch (java.net.BindException busy) {
                throw AppException.conflict("The lab port is already in use. Choose another port with lab serve --port PORT.");
            } catch (IOException failure) {
                throw AppException.unavailable("The local lab could not start.");
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                return 130;
            } finally {
                closed.countDown();
                try { Runtime.getRuntime().removeShutdownHook(hook); }
                catch (IllegalStateException ignored) { /* JVM shutdown is already in progress. */ }
            }
        }
    }

    @Command(name = "test", mixinStandardHelpOptions = true,
            description = "Plan and run bounded browser tests using vulnerability memory.")
    private static final class TestCommands extends Group {
        TestCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "modules", mixinStandardHelpOptions = true,
                description = "List installed executable testing modules.")
        int modules() {
            return root.execute("test modules", ctx -> ctx.getBean(TestingService.class).modules());
        }

        @Command(name = "requests", mixinStandardHelpOptions = true,
                description = "Read scoped GET request choices from a Burp XML or HAR capture without sending them.")
        int requests(@Option(names = "--project", required = true) UUID project,
                     @Parameters(paramLabel = "FILE") Path file) {
            return root.execute("test requests", ctx -> readFile(file,
                    input -> ctx.getBean(CapturedRequestService.class).list(project, input)));
        }

        @Command(name = "plan", mixinStandardHelpOptions = true,
                description = "Compile and save constrained recipes from memory. This does not send website requests.")
        int plan(@Option(names = "--project", required = true) UUID project,
                 @Option(names = "--module", defaultValue = "xss") String module,
                 @Option(names = "--url", required = true) String url,
                 @Option(names = "--parameter", defaultValue = "") String parameter,
                 @Option(names = "--location", defaultValue = "QUERY", description = "QUERY or FRAGMENT.") String location,
                 @Option(names = "--context", defaultValue = "AUTO",
                         description = "AUTO or an exact parser context such as HTML_TEXT, SELECT_OPTION, HTML_ATTRIBUTE_DOUBLE, SCRIPT_DATA, JS_STRING_SINGLE, JS_TEMPLATE, or DOM_HTML.") String contextHint,
                 @Option(names = "--endpoint") UUID endpoint) {
            return root.execute("test plan", ctx -> ctx.getBean(TestingService.class)
                    .plan(project, module, url, parameter, location, contextHint, endpoint));
        }

        @Command(name = "show", mixinStandardHelpOptions = true, description = "Review a saved plan before running it.")
        int show(@Option(names = "--project", required = true) UUID project,
                 @Option(names = "--plan", required = true) UUID plan) {
            return root.execute("test show", ctx -> ctx.getBean(TestingService.class).show(project, plan));
        }

        @Command(name = "plans", mixinStandardHelpOptions = true, description = "List saved plans for a workspace.")
        int plans(@Option(names = "--project", required = true) UUID project) {
            return root.execute("test plans", ctx -> ctx.getBean(TestingService.class).plans(project));
        }

        @Command(name = "run", mixinStandardHelpOptions = true,
                description = "Send a saved plan's bounded test requests and verify browser execution.")
        int run(@Option(names = "--project", required = true) UUID project,
                @Option(names = "--plan", required = true) UUID plan,
                @Option(names = "--headers-file", description = "Optional JSON object with Cookie and/or Authorization for this run only.") Path headersFile) {
            Map<String, String> headers = SessionHeaderFile.read(headersFile);
            return root.execute("test run", ctx -> {
                root.output.progress("Running the saved browser test plan.");
                return ctx.getBean(TestingService.class).run(project, plan, headers);
            });
        }

        @Command(name = "result", mixinStandardHelpOptions = true, description = "Read persisted evidence from a completed run.")
        int result(@Option(names = "--project", required = true) UUID project,
                   @Option(names = "--run", required = true) UUID run) {
            return root.execute("test result", ctx -> ctx.getBean(TestingService.class).result(project, run));
        }

        @Command(name = "history", mixinStandardHelpOptions = true, description = "List browser test runs for a workspace.")
        int history(@Option(names = "--project", required = true) UUID project) {
            return root.execute("test history", ctx -> ctx.getBean(TestingService.class).history(project));
        }

    }

    @Command(name = "playbook", mixinStandardHelpOptions = true,
            description = "Manage approved, manual-only testing knowledge and tester outcomes.")
    private static final class PlaybookCommands extends Group {
        PlaybookCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "draft-note", mixinStandardHelpOptions = true,
                description = "Create one draft card per section of an imported note version.")
        int draftNote(@Option(names = "--project", required = true) UUID project,
                      @Option(names = "--note", required = true) UUID note,
                      @Option(names = "--module", defaultValue = "xss") String module,
                      @Option(names = "--applicability", defaultValue = "HTML_RESPONSE_OBSERVED")
                      String applicability) {
            return root.execute("playbook draft-note", ctx -> ctx.getBean(PlaybookService.class)
                    .draftFromNote(project, note, module, applicability));
        }

        @Command(name = "list", mixinStandardHelpOptions = true)
        int list(@Option(names = "--project", required = true) UUID project) {
            return root.execute("playbook list", ctx -> ctx.getBean(PlaybookService.class).cards(project));
        }

        @Command(name = "approve", mixinStandardHelpOptions = true)
        int approve(@Option(names = "--project", required = true) UUID project,
                    @Option(names = "--card", required = true) UUID card) {
            return root.execute("playbook approve", ctx -> ctx.getBean(PlaybookService.class).approve(project, card));
        }

        @Command(name = "reject", mixinStandardHelpOptions = true)
        int reject(@Option(names = "--project", required = true) UUID project,
                   @Option(names = "--card", required = true) UUID card) {
            return root.execute("playbook reject", ctx -> ctx.getBean(PlaybookService.class).reject(project, card));
        }

        @Command(name = "retire", mixinStandardHelpOptions = true)
        int retire(@Option(names = "--project", required = true) UUID project,
                   @Option(names = "--card", required = true) UUID card) {
            return root.execute("playbook retire", ctx -> ctx.getBean(PlaybookService.class).retire(project, card));
        }

        @Command(name = "match", mixinStandardHelpOptions = true,
                description = "Match approved cards to already captured endpoint metadata.")
        int match(@Option(names = "--project", required = true) UUID project,
                  @Option(names = "--endpoint", required = true) UUID endpoint,
                  @Option(names = "--module", defaultValue = "xss") String module) {
            return root.execute("playbook match", ctx -> ctx.getBean(PlaybookService.class)
                    .match(project, endpoint, module));
        }

        @Command(name = "result", mixinStandardHelpOptions = true,
                description = "Record a tester-provided outcome for an approved card.")
        int result(@Option(names = "--project", required = true) UUID project,
                   @Option(names = "--endpoint", required = true) UUID endpoint,
                   @Option(names = "--card", required = true) UUID card,
                   @Option(names = "--outcome", required = true) String outcome,
                   @Option(names = "--note", defaultValue = "") String note) {
            return root.execute("playbook result", ctx -> {
                var recorded = ctx.getBean(PlaybookService.class).recordResult(project, endpoint, card, outcome, note);
                try {
                    var delivery = ctx.getBean(MemoryLearningService.class).drain();
                    if (delivery.failed() > 0) {
                        root.output.progress("Testing result saved. Some memory lessons will be retried when HuntAssist runs again.");
                    }
                } catch (RuntimeException failure) {
                    // The committed result and durable queue remain available even if delivery fails.
                    root.output.progress("Testing result saved. Memory delivery will retry when HuntAssist runs again.");
                }
                return recorded;
            });
        }

        @Command(name = "results", mixinStandardHelpOptions = true)
        int results(@Option(names = "--project", required = true) UUID project) {
            return root.execute("playbook results", ctx -> ctx.getBean(PlaybookService.class).results(project));
        }

        @Command(name = "lesson", mixinStandardHelpOptions = true,
                description = "Create an approval-gated lesson revision from a tester result.")
        int lesson(@Option(names = "--project", required = true) UUID project,
                   @Option(names = "--result", required = true) UUID result,
                   @Option(names = "--title", required = true) String title,
                   @Option(names = "--guidance", required = true) String guidance,
                   @Option(names = "--expected", required = true) String expected) {
            return root.execute("playbook lesson", ctx -> ctx.getBean(PlaybookService.class)
                    .draftLesson(project, result, title, guidance, expected));
        }
    }

    @Command(name = "modules", mixinStandardHelpOptions = true, description = "Inspect installed defensive review modules.")
    private static final class ModuleCommands extends Group {
        ModuleCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "list", mixinStandardHelpOptions = true)
        int list() {
            return root.execute("modules list", ctx -> ctx.getBean(ReviewService.class).modules());
        }
    }

    @Command(name = "plan", mixinStandardHelpOptions = true, description = "Generate and audit remediation reviews.")
    private static final class PlanCommands extends Group {
        PlanCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "generate", mixinStandardHelpOptions = true)
        int generate(@Option(names = "--project", required = true) UUID project,
                     @Option(names = "--endpoint", required = true) UUID endpoint,
                     @Option(names = "--module", defaultValue = "xss") String module) {
            return root.execute("plan generate", ctx -> {
                root.output.progress("Preparing remediation review.");
                return ctx.getBean(ReviewService.class).plan(project, endpoint, module);
            });
        }

        @Command(name = "history", mixinStandardHelpOptions = true)
        int history(@Option(names = "--project", required = true) UUID project) {
            return root.execute("plan history", ctx -> ctx.getBean(ReviewService.class).runs(project));
        }
    }

    @Command(name = "coverage", mixinStandardHelpOptions = true, description = "Track defensive review decisions.")
    private static final class CoverageCommands extends Group {
        CoverageCommands(HuntAssistCommand root) { super(root); }

        @Command(name = "list", mixinStandardHelpOptions = true)
        int list(@Option(names = "--project", required = true) UUID project) {
            return root.execute("coverage list", ctx -> ctx.getBean(ReviewService.class).coverage(project));
        }

        @Command(name = "record", mixinStandardHelpOptions = true)
        int record(@Option(names = "--project", required = true) UUID project,
                   @Option(names = "--endpoint", required = true) UUID endpoint,
                   @Option(names = "--module", defaultValue = "xss") String module,
                   @Option(names = "--state", required = true) String state,
                   @Option(names = "--note", defaultValue = "") String note) {
            return root.execute("coverage record", ctx -> ctx.getBean(ReviewService.class)
                    .recordCoverage(project, endpoint, module, state, note));
        }
    }
}
