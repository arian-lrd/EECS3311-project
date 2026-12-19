package ca.yorku.eecs3311.huntassist;

import ca.yorku.eecs3311.huntassist.adapter.persistence.ProjectStoreLock;
import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.presentation.cli.HuntAssistCommand;
import ca.yorku.eecs3311.huntassist.presentation.cli.EvalSession;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.PortInUseException;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.PrintWriter;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.function.Function;

@SpringBootApplication
public class HuntAssistLauncher {
    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--eval-session")) {
            int code = EvalSession.run(new HuntAssistLauncher(),
                    new InputStreamReader(System.in, StandardCharsets.UTF_8),
                    new PrintWriter(System.out, true, StandardCharsets.UTF_8),
                    new PrintWriter(System.err, true, StandardCharsets.UTF_8));
            if (code != 0) System.exit(code);
            return;
        }
        String[] effectiveArgs = defaultToChat(args);
        int code = HuntAssistCommand.run(new HuntAssistLauncher(), new PrintWriter(System.out, true),
                new PrintWriter(System.err, true), effectiveArgs);
        if (code != 0) {
            System.exit(code);
        }
    }

    static String[] defaultToChat(String[] args) {
        if (args.length == 0) return new String[] {"chat"};
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if (argument.equals("--help") || argument.equals("-h")
                    || argument.equals("--version") || argument.equals("-V")) return args;
            if (argument.equals("--store") || argument.equals("--format")) {
                if (++index >= args.length) return args;
                continue;
            }
            if (argument.startsWith("--store=") || argument.startsWith("--format=")) continue;
            return args;
        }
        String[] effective = java.util.Arrays.copyOf(args, args.length + 1);
        effective[args.length] = "chat";
        return effective;
    }

    public <T> T runWithStore(Path directory, boolean web, int port,
                              Function<ConfigurableApplicationContext, T> workflow) {
        try (ProjectStoreLock lock = ProjectStoreLock.acquire(directory);
             ConfigurableApplicationContext context = start(lock.directory(), web, port)) {
            return workflow.apply(context);
        } catch (java.io.IOException e) {
            throw new AppException(AppException.Code.FAILED, "The local project store could not be closed cleanly.");
        }
    }

    private ConfigurableApplicationContext start(Path directory, boolean web, int port) {
        String jdbcUrl = "jdbc:h2:file:" + directory.resolve("huntassist").toString().replace(java.io.File.separatorChar, '/')
                + ";TRACE_LEVEL_FILE=0";
        try {
            return new SpringApplicationBuilder(HuntAssistLauncher.class)
                    .web(web ? WebApplicationType.SERVLET : WebApplicationType.NONE)
                    .registerShutdownHook(false)
                    .run("--spring.datasource.url=" + jdbcUrl,
                            "--huntassist.memory-root=" + directory.resolve("memory"),
                            "--huntassist.ollama.model=" + localModel(directory, System.getenv("HUNTASSIST_OLLAMA_MODEL")),
                            "--spring.datasource.username=sa",
                            "--spring.flyway.enabled=true",
                            "--server.address=127.0.0.1",
                            "--server.port=" + port,
                            "--logging.level.root=OFF");
        } catch (RuntimeException failure) {
            if (web) {
                for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                    if (cause instanceof PortInUseException busy) {
                        throw AppException.conflict("Port " + busy.getPort()
                                + " is already in use. Choose another port with serve --port <port>.");
                    }
                }
            }
            throw failure;
        }
    }

    static String localModel(Path directory, String environment) {
        String model = environment;
        if (model == null) {
            Path file = directory.resolve("settings.properties");
            if (!java.nio.file.Files.exists(file)) return "";
            try (var input = java.nio.file.Files.newInputStream(file)) {
                if (java.nio.file.Files.size(file) > 8192) throw AppException.invalid("Local settings are too large.");
                var settings = new java.util.Properties();
                settings.load(input);
                model = settings.getProperty("ollama.model", "");
            } catch (java.io.IOException invalid) {
                throw AppException.invalid("The local settings file could not be read.");
            }
        }
        model = model.strip();
        if (!model.isEmpty() && !model.matches("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,99}"))
            throw AppException.invalid("Choose a valid local model name in settings.properties.");
        return model;
    }
}
