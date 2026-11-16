package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.evidence.EvidenceService;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class TestingServiceTest {
    @TempDir Path temporary;
    private MemoryService memory;
    private TestingService service;
    private JdbcTemplate database;
    private final UUID project=UUID.randomUUID();
    private final AtomicInteger executions=new AtomicInteger();
    private String outcome="EXECUTION_OBSERVED";
    private boolean baselineProof;
    private static final JsonMapper JSON=JsonMapper.builder().findAndAddModules().build();

    @BeforeEach void setup() throws Exception {
        memory=new MemoryService(temporary.toRealPath().resolve("memory").toString());
        importKnowledge("HTML reflection and DOM innerHTML", "Map HTML reflections", "Locate reflected HTML and DOM sinks.");
        var dataSource=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        database=new JdbcTemplate(dataSource);
        database.execute("create table projects(id UUID primary key)");
        database.update("insert into projects(id) values (?)",project);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V7__active_testing.sql")).execute(dataSource);
        ProjectService projects=mock(ProjectService.class);
        when(projects.require(project)).thenReturn(new ProjectService.Project(project,"Lab",List.of("127.0.0.1"),List.of(),"",Instant.now()));
        when(projects.isInScope(eq(project),anyString())).thenAnswer(call -> call.getArgument(1).equals("127.0.0.1"));
        TestingExecutor fake=new TestingExecutor() {
            public String moduleId(){return "xss";}
            public TestingService.ProbeOutcome execute(TestingService.Plan plan,TestingService.Probe probe,Map<String,String> headers,java.util.function.Predicate<URI> allowed){
                executions.incrementAndGet();
                return new TestingService.ProbeOutcome(probe.id(),probe.title(),plan.url(),probe.id().equals("baseline")?"REFLECTION_ONLY":outcome,
                        200,true,probe.id().equals("baseline")?baselineProof:outcome.equals("EXECUTION_OBSERVED"),"bounded response","bounded DOM",0,1,List.of());
            }
        };
        service=new TestingService(projects,mock(EvidenceService.class),memory,List.of(fake),database,List.of(new XssTestingModule(memory,"")));
    }
    private void importKnowledge(String source,String title,String steps) {
        var bundle=new MemoryService.Bundle(1,"xss",List.of(new MemoryService.SourceInput("note","Note","","","",source,List.of())),
                List.of(new MemoryService.MethodInput("method",title,List.of("HTML page"),List.of(),List.of(steps),List.of(),List.of(),List.of("note"))));
        memory.importBundle(new ByteArrayInputStream(JSON.writeValueAsBytes(bundle)));
    }
    private TestingService.Plan plan() { return service.plan(project,"xss","http://127.0.0.1:8787/reflect?q=hello","q","QUERY","HTML",null); }

    @Test void planningReadsMemoryWithoutExecutingAndSavesExactPlan() {
        var plan=plan();
        assertThat(executions.get()).isZero();
        assertThat(plan.references()).extracting(TestingService.KnowledgeRef::id).contains("method");
        assertThat(plan.probes()).extracting(TestingService.Probe::id).allMatch(id -> id.startsWith("memory-html-script-"));
        assertThat(plan.probes()).allMatch(probe -> probe.origin().equals("BUILT_IN_FALLBACK")
                && !probe.recipeSpec().isBlank() && probe.recipeFingerprint().matches("[0-9a-f]{64}"));
        assertThat(plan.plannerStatus()).isEqualTo("MEMORY_RULES_MODEL_DISABLED");
        assertThat(service.show(project,plan.id())).isEqualTo(plan);
    }

    @Test void modelPartialPlanWithNoExecutableProbesPersistsButCannotCreateARun() {
        ProjectService projects=mock(ProjectService.class);
        when(projects.require(project)).thenReturn(new ProjectService.Project(project,"Lab",List.of("127.0.0.1"),List.of(),"",Instant.now()));
        when(projects.isInScope(eq(project),anyString())).thenAnswer(call -> call.getArgument(1).equals("127.0.0.1"));
        AtomicInteger attemptedExecutions=new AtomicInteger();
        TestingExecutor executor=new TestingExecutor() {
            public String moduleId(){return "xss";}
            public TestingService.ProbeOutcome execute(TestingService.Plan plan,TestingService.Probe probe,
                                                       Map<String,String> headers,java.util.function.Predicate<URI> allowed) {
                attemptedExecutions.incrementAndGet();
                throw new AssertionError("A zero-probe plan must not reach the executor.");
            }
        };
        TestingModule unsupportedOnly=new TestingModule() {
            public TestingService.ModuleInfo info(){
                return new TestingService.ModuleInfo("xss","XSS browser tests","Test module");
            }
            public Proposal propose(Input input){
                return new Proposal("MODEL_PARTIAL",memory.read("xss").revision(),List.of(),List.of(),
                        List.of("Technique method requires a stored multi-step workflow and was not compiled."));
            }
            public TestingService.Probe baseline(){
                return new TestingService.Probe("baseline","Harmless marker baseline","BASELINE","huntassist-{{NONCE}}",
                        "Compare plain reflection before interpreting executable probes.",List.of(),
                        "BUILT_IN_BASELINE","","");
            }
        };
        var partialService=new TestingService(projects,mock(EvidenceService.class),memory,List.of(executor),database,List.of(unsupportedOnly));

        var plan=partialService.plan(project,"xss","http://127.0.0.1:8787/reflect?q=hello","q","QUERY","HTML",null);

        assertThat(plan.plannerStatus()).isEqualTo("MODEL_PARTIAL");
        assertThat(plan.probes()).isEmpty();
        assertThat(plan.maxRequests()).isZero();
        assertThat(plan.warnings()).anyMatch(warning -> warning.contains("stored multi-step workflow"));
        assertThat(partialService.show(project,plan.id())).isEqualTo(plan);
        assertThat(database.queryForObject("select count(*) from testing_plan where id = ?",Integer.class,plan.id())).isOne();

        assertThatThrownBy(() -> partialService.run(project,plan.id(),Map.of()))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("only unsupported techniques")
                .hasMessageContaining("cannot be run");
        assertThat(attemptedExecutions.get()).isZero();
        assertThat(database.queryForObject("select count(*) from testing_run where plan_id = ?",Integer.class,plan.id())).isZero();
    }
    @Test void outcomesPersistAndDraftLessonsDoNotInvalidateAnUnchangedPlan() {
        var plan=plan();
        var run=service.run(project,plan.id(),Map.of("Authorization","Bearer private-session"));
        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.outcomes()).hasSize(plan.probes().size()+1);
        assertThat(service.result(project,run.id())).isEqualTo(run);
        assertThat(run.lessonId()).isNotBlank();
        assertThat(memory.read("xss").lessons()).allMatch(l -> l.state().equals("DRAFT"));
        assertThat(memory.context("xss","")).doesNotContain("Candidate lesson from an actual browser test");
        assertThat(JSON.writeValueAsString(service.history(project))).doesNotContain("private-session");
        assertThat(service.run(project,plan.id(),Map.of()).status()).isEqualTo("COMPLETED");
        memory.decideLesson("xss",run.lessonId(),"approve");
        int before=executions.get();
        assertThatThrownBy(() -> service.run(project,plan.id(),Map.of())).isInstanceOf(AppException.class).hasMessageContaining("memory changed");
        assertThat(executions.get()).isEqualTo(before);
    }
    @Test void missingOutOfScopeAndAmbiguousTargetsNeverExecute() {
        assertThatThrownBy(() -> service.plan(project,"xss","http://outside.test/?q=hi","q","QUERY","AUTO",null)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> service.plan(project,"xss","http://127.0.0.1/?q=one&%71=two","q","QUERY","AUTO",null)).hasMessageContaining("exactly once");
        assertThatThrownBy(() -> service.plan(project,"xss","http://127.0.0.1/","q","QUERY","AUTO",null)).hasMessageContaining("exactly once");
        var plan=plan();
        assertThatThrownBy(() -> service.run(project,plan.id(),Map.of("Host","other"))).isInstanceOf(AppException.class);
        assertThat(executions.get()).isZero();
        assertThatThrownBy(() -> service.show(project,UUID.randomUUID())).isInstanceOf(AppException.class);
    }
    @Test void changedSourcesInvalidatePlanAndBrowserErrorsAreNotSuccess() {
        var stale=plan();
        importKnowledge("Changed HTML source", "Map HTML reflections", "Locate reflected HTML.");
        assertThatThrownBy(() -> service.run(project,stale.id(),Map.of())).hasMessageContaining("memory changed");
        outcome="ERROR";
        var run=service.run(project,plan().id(),Map.of());
        assertThat(run.status()).isEqualTo("INCOMPLETE");
        assertThat(run.warnings()).isNotEmpty();
    }
    @Test void mutationChangesOnlyTheChosenInput() {
        URI url=URI.create("http://127.0.0.1:8787/reflect?keep=a%2Bb&q=hello&tail=%20#view");
        assertThat(TestingService.mutate(url,"q","QUERY","<marker a='b'>").toASCIIString())
                .isEqualTo("http://127.0.0.1:8787/reflect?keep=a%2Bb&q=%3Cmarker%20a%3D%27b%27%3E&tail=%20#view");
        assertThat(TestingService.mutate(url,"","FRAGMENT","hello world").toASCIIString())
                .isEqualTo("http://127.0.0.1:8787/reflect?keep=a%2Bb&q=hello&tail=%20#hello%20world");
    }
    @Test void teachingChangesAvailableTestsOnlyAfterApproval() {
        var module=new XssTestingModule(memory,"");
        var input=new TestingModule.Input("http://127.0.0.1/?q=x","q","QUERY","ATTRIBUTE");
        assertThat(module.propose(input).probes()).isEmpty();
        var lesson=memory.teach("xss","Quoted attribute context","Inspect user input inside an HTML attribute.","");
        assertThat(module.propose(input).probes()).isEmpty();
        memory.decideLesson("xss",lesson.id(),"approve");
        assertThat(module.propose(input).probes()).hasSize(3);
        memory.decideLesson("xss",lesson.id(),"retire");
        assertThat(module.propose(input).probes()).isEmpty();
    }

    @Test void interruptedRunRecoveryPreservesEvidenceAndDeliversOneDraft() {
        var plan=plan();
        var original=service.run(project,plan.id(),Map.of());
        var persisted=new TestingService.Run(original.id(),project,plan.id(),"RUNNING",original.startedAt(),null,
                original.outcomes(),"",List.of());
        database.update("update testing_run set status = 'INTERRUPTED', run_json = ?, memory_pending = TRUE where id = ?",
                JSON.writeValueAsString(persisted),original.id());
        int before=memory.read("xss").lessons().size();
        service.retryLessons();
        var recovered=service.result(project,original.id());
        assertThat(recovered.status()).isEqualTo("INTERRUPTED");
        assertThat(recovered.outcomes()).isEqualTo(original.outcomes());
        var lesson=memory.read("xss").lessons().stream().filter(l -> l.id().equals(recovered.lessonId())).findFirst().orElseThrow();
        assertThat(lesson.text()).contains("Status: INTERRUPTED");
        assertThat(lesson.state()).isEqualTo("DRAFT");
        service.retryLessons();
        assertThat(memory.read("xss").lessons()).hasSize(before+1);
        assertThat(database.queryForObject("select memory_pending from testing_run where id = ?",Boolean.class,original.id())).isFalse();
    }

    @Test void blockedCoverageIsReportedAsIncomplete() {
        outcome="BLOCKED";
        var run=service.run(project,plan().id(),Map.of());
        assertThat(run.status()).isEqualTo("INCOMPLETE");
        assertThat(run.warnings()).anyMatch(w -> w.contains("blocked requests"));
    }

    @Test void unexpectedBaselineExecutionStopsBeforeProbes() {
        baselineProof=true;
        var run=service.run(project,plan().id(),Map.of());
        assertThat(run.status()).isEqualTo("INCOMPLETE");
        assertThat(run.outcomes()).hasSize(1);
        assertThat(executions.get()).isEqualTo(1);
        assertThat(run.warnings()).anyMatch(w -> w.contains("baseline unexpectedly"));
        assertThat(run.lessonId()).isBlank();
    }

    @Test void modelRecipesUseOriginalNotesAndInvalidCodeFallsBackWithoutTargetSecrets() throws Exception {
        importKnowledge("Original note marker: close </select> then try <svg/onload=proof>.",
                "Map HTML reflections", "Use the select parser boundary recorded in the original note.");
        var storedLesson=memory.teach("xss","Stored viewer workflow",
                "Submit a value, then inspect it later in a separate viewer role.","");
        memory.decideLesson("xss",storedLesson.id(),"approve");
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var body=new java.util.concurrent.atomic.AtomicReference<String>();
        var selection=new java.util.concurrent.atomic.AtomicReference<>("""
                {"recipes":[{"id":"select-svg","title":"Select boundary from the notes",
                "targetContext":"SELECT_OPTION","boundary":"CLOSE_SELECT","carrier":"SVG_ONLOAD",
                "syntax":"SLASH","encoding":"STANDARD","inputLocation":"QUERY",
                "referenceIds":["method"],"rationale":"The cited original note records this parser transition."}],
                "unsupported":[]}
                """);
        server.createContext("/api/chat",exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            byte[] response=JSON.writeValueAsBytes(Map.of("message",Map.of("content",selection.get())));
            exchange.sendResponseHeaders(200,response.length);
            exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            var module=new XssTestingModule(memory,"test-model",URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/api/chat"));
            var input=new TestingModule.Input("http://127.0.0.1/?q=private-query-value","q","QUERY","SELECT_OPTION");
            var chosen=module.propose(input);
            assertThat(chosen.plannerStatus()).isEqualTo("MODEL_COMPILED");
            assertThat(chosen.probes()).singleElement().satisfies(probe -> {
                assertThat(probe.id()).startsWith("memory-select-svg-");
                assertThat(probe.origin()).isEqualTo("MODEL_COMPILED");
                assertThat(probe.payloadTemplate()).startsWith("</select><svg/onload=");
            });
            assertThat(body.get()).contains("Original note marker", "</select>", "<svg/onload=proof>")
                    .doesNotContain("private-query-value", "http://127.0.0.1/?q=");

            selection.set("""
                    {"recipes":[{"id":"select-svg","title":"Select boundary from the notes",
                    "targetContext":"SELECT_OPTION","boundary":"CLOSE_SELECT","carrier":"SVG_ONLOAD",
                    "syntax":"SLASH","encoding":"STANDARD","inputLocation":"QUERY",
                    "referenceIds":["method"],"rationale":"Supported recipe."}],
                    "unsupported":[{"referenceId":"%s","reason":"STORED_MULTI_STEP",
                    "explanation":"A stored workflow requires a later viewer and is not automated."}]}
                    """.formatted(storedLesson.id()));
            // Use a fresh planner so this branch exercises the new model response rather than the
            // deliberately cached, already-validated recipe above.
            module=new XssTestingModule(memory,"test-model",URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/api/chat"));
            var partial=module.propose(input);
            assertThat(partial.plannerStatus()).isEqualTo("MODEL_PARTIAL");
            assertThat(partial.warnings()).anyMatch(warning -> warning.contains("STORED_MULTI_STEP"));
            assertThat(partial.references()).extracting(TestingService.KnowledgeRef::id)
                    .containsExactlyInAnyOrder("method",storedLesson.id());

            for (String invalid:List.of(
                    "{\"recipes\":[{\"id\":\"bad\",\"title\":\"Bad\",\"targetContext\":\"SELECT_OPTION\",\"boundary\":\"CLOSE_SELECT\",\"carrier\":\"SVG_ONLOAD\",\"syntax\":\"SLASH\",\"encoding\":\"STANDARD\",\"inputLocation\":\"QUERY\",\"referenceIds\":[\"invented\"],\"rationale\":\"Bad\"}],\"unsupported\":[]}",
                    "{\"recipes\":[{\"id\":\"bad\",\"title\":\"Bad\",\"targetContext\":\"SELECT_OPTION\",\"boundary\":\"CLOSE_SELECT\",\"carrier\":\"SVG_ONLOAD\",\"syntax\":\"SLASH\",\"encoding\":\"STANDARD\",\"inputLocation\":\"QUERY\",\"referenceIds\":[\"method\"],\"rationale\":\"Bad\",\"payload\":\"<script>bad()</script>\"}],\"unsupported\":[]}",
                    "{\"recipes\":[],\"unsupported\":[],\"command\":\"bad\"}")) {
                selection.set(invalid);
                module=new XssTestingModule(memory,"test-model",URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/api/chat"));
                var fallback=module.propose(input);
                assertThat(fallback.plannerStatus()).isEqualTo("MEMORY_RULES_MODEL_INVALID");
                assertThat(fallback.probes()).isNotEmpty().allMatch(probe -> probe.origin().equals("BUILT_IN_FALLBACK"));
            }
        } finally { server.stop(0); }
    }
}
