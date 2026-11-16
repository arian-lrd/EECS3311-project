package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.HuntAssistLauncher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class HuntAssistCommandTest {
    @TempDir Path temporary;
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void helpAndSyntaxErrorsDoNotOpenTheStoreOrEchoArguments() {
        assertThat(run("--help").out).contains("Usage:", "chat", "serve", "traffic", "plan");
        Result invalid = run("surface", "list", "--project", "untrusted-value");
        assertThat(invalid.code).isEqualTo(2);
        assertThat(invalid.err).contains("Invalid command").doesNotContain("untrusted-value");
        assertThat(Files.exists(temporary.resolve("app"))).isFalse();
    }

    @Test
    void writesAProjectToTheSharedStoreAndReadsItFromAnotherCliInvocation() {
        Result created = run("project", "create", "--name", "Course demo", "--include", "*.example.test",
                "--exclude", "private.example.test", "--format", "json");
        assertThat(created.code).as(created.err).isZero();
        assertThat(created.err).isEmpty();
        var creation = json.readTree(created.out);
        assertThat(creation.path("schemaVersion").asInt()).isEqualTo(1);
        String id = creation.path("data").path("id").asString();
        assertThat(id).isNotEmpty();

        Result decision = run("--format", "json", "project", "scope", "--project", id, "private.example.test");
        assertThat(decision.code).as(decision.err).isZero();
        assertThat(json.readTree(decision.out).path("data").asString()).isEqualTo("OUT_OF_SCOPE");
    }

    @Test
    void reportsUnknownProjectsWithStructuredExitThree() {
        Result result = run("--format", "json", "traffic", "history",
                "--project", "591a65a4-8220-48d9-aa35-19b390f40625");
        assertThat(result.code).as(result.err).isEqualTo(3);
        var response = json.readTree(result.out);
        assertThat(response.path("status").asString()).isEqualTo("error");
        assertThat(response.path("errors").get(0).path("code").asInt()).isEqualTo(3);
    }

    @Test
    void reportsOccupiedBrowserPortAndReleasesTheStore() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            String port = Integer.toString(listener.getLocalPort());
            Result result = run("serve", "--port", port);
            assertThat(result.code).isEqualTo(6);
            assertThat(result.err).contains("Port " + port + " is already in use", "serve --port");
            assertThat(run("project", "list").code).isZero();
        }
    }

    @Test
    void reportsSourceLocationsInTheVersionedJsonEnvelope() {
        Result created = run("project", "create", "--name", "Template demo", "--include", "example.test", "--format", "json");
        assertThat(created.code).as(created.err).isZero();
        String id = json.readTree(created.out).path("data").path("id").asString();

        Result reviewed = run("source", "review", "--project", id, "samples/source-review/announcement.html",
                "--format", "json");
        assertThat(reviewed.code).as(reviewed.err).isZero();
        var report = json.readTree(reviewed.out).path("data");
        assertThat(report.path("filename").asString()).isEqualTo("announcement.html");
        assertThat(report.path("findings").size()).isEqualTo(2);
        assertThat(report.path("findings").get(0).path("line").asInt()).isEqualTo(10);
        assertThat(report.path("findings").get(1).path("line").asInt()).isEqualTo(11);
    }

    @Test
    void noteKnowledgeRequiresApprovalBeforeBecomingPlaybookMemory() {
        Result created = run("project", "create", "--name", "Playbook demo", "--include", "shop.example.test",
                "--format", "json");
        String project = json.readTree(created.out).path("data").path("id").asString();
        Result imported = run("knowledge", "import", "--project", project,
                "samples/knowledge/defensive-xss.md", "--format", "json");
        assertThat(imported.code).as(imported.err).isZero();
        String note = json.readTree(imported.out).path("data").path("id").asString();

        Result drafted = run("playbook", "draft-note", "--project", project, "--note", note,
                "--module", "xss", "--applicability", "HTML_RESPONSE_OBSERVED", "--format", "json");
        assertThat(drafted.code).as(drafted.err).isZero();
        var draftData = json.readTree(drafted.out).path("data");
        assertThat(draftData.path("created").asInt()).isEqualTo(3);
        String card = draftData.path("cards").get(0).path("id").asString();
        assertThat(draftData.path("cards").get(0).path("state").asString()).isEqualTo("DRAFT");

        Result approved = run("playbook", "approve", "--project", project, "--card", card,
                "--format", "json");
        assertThat(approved.code).as(approved.err).isZero();
        assertThat(json.readTree(approved.out).path("data").path("state").asString()).isEqualTo("APPROVED");
        assertThat(json.readTree(approved.out).path("data").path("executionMode").asString())
                .isEqualTo("MANUAL_ONLY");
    }

    @Test
    void teachesAndRetrievesMemoryAcrossInvocationsWithoutAProject() {
        Result taught = run("memory", "teach", "--type", "idor", "--title", "Ownership fixtures",
                "--text", "Record which account owns each fixture.", "--format", "json");
        assertThat(taught.code).as(taught.err).isZero();
        var lesson = json.readTree(taught.out).path("data");
        assertThat(lesson.path("state").asString()).isEqualTo("DRAFT");
        String id = lesson.path("id").asString();
        Result approved = run("memory", "approve", "--type", "idor", "--lesson", id, "--format", "json");
        assertThat(approved.code).as(approved.err).isZero();
        Result context = run("memory", "context", "--type", "idor", "ownership", "--format", "json");
        assertThat(context.code).as(context.err).isZero();
        assertThat(json.readTree(context.out).path("data").asString()).contains("Record which account owns each fixture.");
        Result listed = run("memory", "list", "--format", "json");
        assertThat(listed.code).as(listed.err).isZero();
        assertThat(json.readTree(listed.out).path("data").get(0).path("bugType").asString()).isEqualTo("idor");
        assertThat(temporary.resolve("app/memory/idor/MEMORY.md")).exists();
    }

    private Result run(String... arguments) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        String[] withStore = new String[arguments.length + 2];
        withStore[0] = "--store";
        withStore[1] = temporary.resolve("app").toString();
        System.arraycopy(arguments, 0, withStore, 2, arguments.length);
        int code = HuntAssistCommand.run(new HuntAssistLauncher(), new PrintWriter(out), new PrintWriter(err), withStore);
        return new Result(code, out.toString(), err.toString());
    }

    private record Result(int code, String out, String err) {}
}
