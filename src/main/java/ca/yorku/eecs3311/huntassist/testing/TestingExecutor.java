package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;

import java.net.URI;
import java.util.Map;
import java.util.function.Predicate;

/** Bug-specific execution port. New families can use other engines without changing the workflow. */
public interface TestingExecutor {
    String moduleId();
    /** Pure preflight validation. Implementations must not contact the target here. */
    default void validate(TestingService.Plan plan, TestingService.Probe probe) {}
    TestingService.ProbeOutcome execute(TestingService.Plan plan, TestingService.Probe probe,
                                        Map<String,String> sessionHeaders, Predicate<URI> allowed);

    default TestingService.ProbeOutcome execute(TestingService.Plan plan, TestingService.Probe probe,
                                                EphemeralBrowserSession session, Predicate<URI> allowed) {
        return execute(plan, probe, session == null ? Map.of() : session.headers(), allowed);
    }
}
