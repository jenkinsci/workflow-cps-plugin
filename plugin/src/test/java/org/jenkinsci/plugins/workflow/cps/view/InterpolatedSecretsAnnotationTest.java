package org.jenkinsci.plugins.workflow.cps.view;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.domains.Domain;
import hudson.Functions;
import hudson.util.Secret;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class InterpolatedSecretsAnnotationTest {

    private static final String NEW_BUILD_PAGE_DEFAULT = "new-build-page.flag.defaultValue";

    private static final String LEGACY_SUMMARY =
            "The following steps that have been detected may have insecure interpolation of sensitive variables";

    private JenkinsRule r;

    @BeforeEach
    void beforeEach(JenkinsRule rule) throws Exception {
        r = rule;
        CredentialsProvider.lookupStores(r.jenkins)
                .iterator()
                .next()
                .addCredentials(
                        Domain.global(),
                        new StringCredentialsImpl(
                                CredentialsScope.GLOBAL, "secret", "sample", Secret.fromString("s3cr3t")));
    }

    @AfterEach
    void afterEach() {
        System.clearProperty(NEW_BUILD_PAGE_DEFAULT);
    }

    @Test
    void newBuildPageShowsAnnotation() throws Exception {
        WorkflowRun b = buildInterpolatingSecret();
        System.setProperty(NEW_BUILD_PAGE_DEFAULT, "true");

        String page = buildPage(b);

        assertThat(page, containsString("app-annotations"));
        assertThat(page, containsString("1 step may have interpolated secrets insecurely"));
        assertThat(page, not(containsString(LEGACY_SUMMARY)));
    }

    @Test
    void classicBuildPageShowsWarningsInTheSummary() throws Exception {
        WorkflowRun b = buildInterpolatingSecret();

        String page = buildPage(b);

        assertThat(page, containsString(LEGACY_SUMMARY));
        assertThat(page, not(containsString("app-annotations")));
    }

    @Test
    void newBuildPageWithoutInterpolationShowsNoAnnotation() throws Exception {
        WorkflowJob p = r.createProject(WorkflowJob.class);
        p.setDefinition(new CpsFlowDefinition("echo 'nothing secret'", true));
        WorkflowRun b = r.buildAndAssertSuccess(p);
        System.setProperty(NEW_BUILD_PAGE_DEFAULT, "true");

        assertThat(buildPage(b), not(containsString("app-annotations")));
    }

    private WorkflowRun buildInterpolatingSecret() throws Exception {
        WorkflowJob p = r.createProject(WorkflowJob.class);
        p.setDefinition(new CpsFlowDefinition(
                "node { withCredentials([string(credentialsId: 'secret', variable: 'SECRET')]) { " + shellStep()
                        + " \"echo $SECRET\" } }",
                true));
        return r.buildAndAssertSuccess(p);
    }

    private String buildPage(WorkflowRun b) throws Exception {
        try (JenkinsRule.WebClient wc = r.createWebClient().withJavaScriptEnabled(false)) {
            return wc.getPage(b).getWebResponse().getContentAsString();
        }
    }

    private static String shellStep() {
        return Functions.isWindows() ? "bat" : "sh";
    }
}
