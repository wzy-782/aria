package com.aria.probe;

import java.io.PrintWriter;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

/**
 * Minimal JUnit 5 Platform runner for standalone {@code javac}/{@code java} execution.
 */
public final class ProbeJUnitRunner {
    private ProbeJUnitRunner() {}

    public static void main(String[] args) {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(PathARecipeProbeTest.class))
                .build();
        Launcher launcher = LauncherFactory.create();
        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        launcher.registerTestExecutionListeners(listener);
        launcher.execute(request);

        TestExecutionSummary summary = listener.getSummary();
        summary.printTo(new PrintWriter(System.out, true));
        for (TestExecutionSummary.Failure failure : summary.getFailures()) {
            System.err.println("FAILURE: " + failure.getTestIdentifier().getDisplayName());
            failure.getException().printStackTrace(System.err);
        }
        if (summary.getTestsFoundCount() == 0 || summary.getTotalFailureCount() > 0) {
            System.exit(1);
        }
    }
}
