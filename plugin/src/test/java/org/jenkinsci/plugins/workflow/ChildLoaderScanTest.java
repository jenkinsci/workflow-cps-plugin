package org.jenkinsci.plugins.workflow;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;

import java.util.logging.Level;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.cps.CpsFlowExecution;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.After;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.BuildWatcher;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LoggerRule;

public class ChildLoaderScanTest {

    private static final String SKIPPED = "no child class loaders expected from ";
    private static final String SCANNED = "scanning for child class loaders from ";

    @ClassRule
    public static BuildWatcher buildWatcher = new BuildWatcher();

    @Rule
    public JenkinsRule j = new JenkinsRule();

    @Rule
    public LoggerRule logger =
            new LoggerRule().record(CpsFlowExecution.class, Level.FINER).capture(1000);

    @After
    public void resetProperty() {
        CpsFlowExecution.ALWAYS_CLEAN_UP_CHILD_LOADERS = false;
    }

    @Test
    public void plainBuildSkipsScan() throws Exception {
        run("echo 'hello'", true);
        assertThat(awaitDecision(), startsWith(SKIPPED));
    }

    @Test
    public void templateEngineBuildScans() throws Exception {
        run(
                "echo new groovy.text.SimpleTemplateEngine().createTemplate('Hello $name').make([name: 'world']).toString()",
                false);
        assertThat(awaitDecision(), startsWith(SCANNED));
        assertThat(logger.getMessages(), hasItem(startsWith("cleaning up child classloader ")));
    }

    @Test
    public void classLoaderArgumentScans() throws Exception {
        run("echo new GroovyShell(this.class.classLoader).evaluate('1 + 1').toString()", false);
        assertThat(awaitDecision(), startsWith(SCANNED));
    }

    @Test
    public void shellWithoutClassLoaderSkipsScan() throws Exception {
        run("echo new GroovyShell(new Binding()).evaluate('1 + 1').toString()", false);
        assertThat(awaitDecision(), startsWith(SKIPPED));
    }

    @Test
    public void propertyRestoresScanForEveryBuild() throws Exception {
        CpsFlowExecution.ALWAYS_CLEAN_UP_CHILD_LOADERS = true;
        run("echo 'hello'", true);
        assertThat(awaitDecision(), startsWith(SCANNED));
    }

    // cleanUpHeap can run after the build is reported complete
    private String awaitDecision() throws InterruptedException {
        for (int i = 0; i < 300; i++) {
            for (String m : logger.getMessages()) {
                if (m.startsWith(SKIPPED) || m.startsWith(SCANNED)) {
                    return m;
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("cleanUpHeap did not run: " + logger.getMessages());
    }

    private void run(String script, boolean sandbox) throws Exception {
        WorkflowJob p = j.createProject(WorkflowJob.class);
        p.setDefinition(new CpsFlowDefinition(script, sandbox));
        j.buildAndAssertSuccess(p);
    }
}
