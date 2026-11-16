package ca.yorku.eecs3311.huntassist.testing;

import java.util.List;

/** A bug family proposes typed tests; the application owns scope, execution and persistence. */
public interface TestingModule {
    TestingService.ModuleInfo info();
    Proposal propose(Input input);
    TestingService.Probe baseline();

    record Input(String url, String parameter, String location, String contextHint, boolean stored) {
        public Input(String url, String parameter, String location, String contextHint) {
            this(url, parameter, location, contextHint, false);
        }
    }
    record Proposal(String plannerStatus, int memoryRevision,
                    List<TestingService.KnowledgeRef> references, List<TestingService.Probe> probes,
                    List<String> warnings) {}
}
