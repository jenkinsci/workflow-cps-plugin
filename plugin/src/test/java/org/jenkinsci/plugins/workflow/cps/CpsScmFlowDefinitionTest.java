/*
 * The MIT License
 *
 * Copyright 2015 Jesse Glick.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package org.jenkinsci.plugins.workflow.cps;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Functions;
import hudson.model.Item;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Result;
import hudson.model.Run;
import hudson.model.StringParameterDefinition;
import hudson.model.StringParameterValue;
import hudson.plugins.git.BranchSpec;
import hudson.plugins.git.GitSCM;
import hudson.plugins.git.SubmoduleConfig;
import hudson.plugins.git.UserRemoteConfig;
import hudson.plugins.git.extensions.GitSCMExtension;
import hudson.scm.ChangeLogSet;
import hudson.scm.SCM;
import hudson.scm.SCMDescriptor;
import hudson.triggers.SCMTrigger;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import jenkins.model.Jenkins;
import jenkins.plugins.git.AbstractGitSCMSource;
import jenkins.plugins.git.GitSampleRepoRule;
import jenkins.plugins.git.GitStep;
import jenkins.scm.api.SCMFile;
import jenkins.scm.api.SCMFileSystem;
import jenkins.scm.api.SCMHead;
import jenkins.scm.api.SCMRevision;
import jenkins.scm.api.SCMRevisionAction;
import jenkins.scm.api.SCMSource;
import jenkins.scm.api.SCMSourceDescriptor;
import jenkins.scm.impl.mock.MockSCMHead;
import jenkins.scm.impl.mock.MockSCMRevision;
import jenkins.scm.impl.mock.MockSCMSource;
import org.jenkinsci.plugins.workflow.TestDurabilityHintProvider;
import org.jenkinsci.plugins.workflow.actions.WorkspaceAction;
import org.jenkinsci.plugins.workflow.flow.FlowDurabilityHint;
import org.jenkinsci.plugins.workflow.graph.FlowGraphWalker;
import org.jenkinsci.plugins.workflow.graph.FlowNode;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.Assert;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.BuildWatcher;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.SingleFileSCM;
import org.jvnet.hudson.test.TestExtension;

public class CpsScmFlowDefinitionTest {

    @ClassRule
    public static BuildWatcher buildWatcher = new BuildWatcher();

    @Rule
    public JenkinsRule r = new JenkinsRule();

    @Rule
    public GitSampleRepoRule sampleRepo = new GitSampleRepoRule();

    @Rule
    public GitSampleRepoRule invalidRepo = new GitSampleRepoRule();

    @Test
    public void configRoundtrip() throws Exception {
        sampleRepo.init();
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition def =
                new CpsScmFlowDefinition(new GitStep(sampleRepo.toString()).createSCM(), "Jenkinsfile");
        def.setLightweight(true);
        p.setDefinition(def);
        r.configRoundtrip(p);
        def = (CpsScmFlowDefinition) p.getDefinition();
        assertEquals("Jenkinsfile", def.getScriptPath());
        assertTrue(def.isLightweight());
        assertEquals(GitSCM.class, def.getScm().getClass());
    }

    @Test
    public void basics() throws Exception {
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition def =
                new CpsScmFlowDefinition(new SingleFileSCM("flow.groovy", "echo 'hello from SCM'"), "flow.groovy");
        def.setLightweight(false); // currently the default, but just to be clear that we do rely on that in this test
        p.setDefinition(def);
        WorkflowRun b = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        // TODO currently the log text is in Run.log, but not on FlowStartNode/LogAction,
        // so not visible from Workflow Steps etc.
        r.assertLogContains("hello from SCM", b);
        r.assertLogContains("Staging flow.groovy", b);
        r.assertLogNotContains("Retrying after 10 seconds", b);
        FlowGraphWalker w = new FlowGraphWalker(b.getExecution());
        int workspaces = 0;
        for (FlowNode n : w) {
            if (n.getAction(WorkspaceAction.class) != null) {
                workspaces++;
            }
        }
        assertEquals(1, workspaces);
    }

    @Test
    public void changelogAndPolling() throws Exception {
        sampleRepo.init();
        sampleRepo.write("flow.groovy", "echo 'version one'");
        sampleRepo.git("add", "flow.groovy");
        sampleRepo.git("commit", "--message=init");
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        p.addTrigger(new SCMTrigger("")); // no schedule, use notifyCommit only
        CpsScmFlowDefinition def =
                new CpsScmFlowDefinition(new GitStep(sampleRepo.toString()).createSCM(), "flow.groovy");
        def.setLightweight(false);
        p.setDefinition(def);
        WorkflowRun b = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("Cloning the remote Git repository", b);
        r.assertLogContains("version one", b);
        r.assertLogNotContains("Retrying after 10 seconds", b);
        sampleRepo.write("flow.groovy", "echo 'version two'");
        sampleRepo.git("add", "flow.groovy");
        sampleRepo.git("commit", "--message=next");
        sampleRepo.notifyCommit(r);
        b = p.getLastBuild();
        assertEquals(2, b.number);
        r.assertLogContains("Fetching changes from the remote Git repository", b);
        r.assertLogContains("version two", b);
        r.assertLogNotContains("Retrying after 10 seconds", b);
        List<ChangeLogSet<? extends ChangeLogSet.Entry>> changeSets = b.getChangeSets();
        assertEquals(1, changeSets.size());
        ChangeLogSet<? extends ChangeLogSet.Entry> changeSet = changeSets.get(0);
        assertEquals(b, changeSet.getRun());
        assertEquals("git", changeSet.getKind());
        Iterator<? extends ChangeLogSet.Entry> iterator = changeSet.iterator();
        assertTrue(iterator.hasNext());
        ChangeLogSet.Entry entry = iterator.next();
        assertEquals("[flow.groovy]", entry.getAffectedPaths().toString());
        assertFalse(iterator.hasNext());
    }

    @Issue("JENKINS-29881")
    @Test
    public void emptyChangeLogEmptyChangeSets() throws Exception {
        sampleRepo.init();
        sampleRepo.write("flow.groovy", "echo 'version one'");
        sampleRepo.git("add", "flow.groovy");
        sampleRepo.git("commit", "--message=init");
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition def =
                new CpsScmFlowDefinition(new GitStep(sampleRepo.toString()).createSCM(), "flow.groovy");
        def.setLightweight(false);
        p.setDefinition(def);
        WorkflowRun b = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("Cloning the remote Git repository", b);
        r.assertLogContains("version one", b);
        r.assertLogNotContains("Retrying after 10 seconds", b);
        b = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        assertEquals(2, b.number);
        List<ChangeLogSet<? extends ChangeLogSet.Entry>> changeSets = b.getChangeSets();
        assertEquals(Collections.emptyList(), changeSets);
    }

    @Issue({"JENKINS-33273", "JENKINS-63305"})
    @Test
    public void lightweight() throws Exception {
        sampleRepo.init();
        sampleRepo.write("flow.groovy", "echo 'version one'");
        sampleRepo.git("add", "flow.groovy");
        sampleRepo.git("commit", "--message=init");
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        GitStep step = new GitStep(sampleRepo.toString());
        CpsScmFlowDefinition def = new CpsScmFlowDefinition(step.createSCM(), "flow.groovy");
        def.setLightweight(true);
        TestDurabilityHintProvider provider =
                Jenkins.get().getExtensionList(TestDurabilityHintProvider.class).get(0);
        provider.registerHint("p", FlowDurabilityHint.PERFORMANCE_OPTIMIZED);
        p.setDefinition(def);
        WorkflowRun b = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        Assert.assertEquals(
                FlowDurabilityHint.PERFORMANCE_OPTIMIZED, b.getExecution().getDurabilityHint());
        r.assertLogNotContains("Cloning the remote Git repository", b);
        r.assertLogNotContains("Retrying after 10 seconds", b);
        r.assertLogContains("Obtained flow.groovy from git " + sampleRepo, b);
        r.assertLogContains("version one", b);
    }

    @Issue("JENKINS-42971")
    @Test
    public void lightweight_branch_parametrised() throws Exception {
        sampleRepo.init();
        sampleRepo.git("checkout", "-b", "master2");
        sampleRepo.write("flow.groovy", "echo 'version one'");
        sampleRepo.git("add", "flow.groovy");
        sampleRepo.git("commit", "--message=init");
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        p.addProperty(new ParametersDefinitionProperty(new StringParameterDefinition("BRANCH", "")));
        GitSCM scm = new GitSCM(
                GitSCM.createRepoList(sampleRepo.toString(), null),
                Collections.singletonList(new BranchSpec("${BRANCH}")),
                null,
                null,
                Collections.emptyList());

        CpsScmFlowDefinition def = new CpsScmFlowDefinition(scm, "flow.groovy");
        def.setLightweight(true);
        p.setDefinition(def);

        r.assertBuildStatusSuccess(
                p.scheduleBuild2(0, new ParametersAction(new StringParameterValue("BRANCH", "master2"))));
    }

    @Issue("JENKINS-59425")
    @Test
    public void missingFile() throws Exception {
        sampleRepo.init();
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        GitStep step = new GitStep(sampleRepo.toString());
        CpsScmFlowDefinition def = new CpsScmFlowDefinition(step.createSCM(), "flow.groovy");
        def.setLightweight(true);
        p.setDefinition(def);
        WorkflowRun b = r.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0));
        r.assertLogNotContains("Cloning the remote Git repository", b);
        r.assertLogNotContains("Retrying after 10 seconds", b);
        r.assertLogContains("Unable to find flow.groovy from git " + sampleRepo, b);
    }

    @Issue("JENKINS-39194")
    @Test
    public void retry() throws Exception {
        // We use an un-initialized repo here to test retry
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        GitStep step = new GitStep(invalidRepo.toString());
        CpsScmFlowDefinition def = new CpsScmFlowDefinition(step.createSCM(), "flow.groovy");
        def.setLightweight(false);
        p.setDefinition(def);
        r.jenkins.setScmCheckoutRetryCount(1);
        WorkflowRun b = r.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0));
        r.assertLogContains("Could not read from remote repository", b);
        r.assertLogContains("Retrying after 10 seconds", b);
    }

    @Issue("JENKINS-28447")
    @Test
    public void usingParameter() throws Exception {
        sampleRepo.init();
        sampleRepo.write("flow.groovy", "echo 'version one'");
        sampleRepo.git("add", "flow.groovy");
        sampleRepo.git("commit", "--message=one");
        sampleRepo.git("tag", "one");
        sampleRepo.write("flow.groovy", "echo 'version two'");
        sampleRepo.git("commit", "--all", "--message=two");
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition def = new CpsScmFlowDefinition(
                new GitSCM(
                        List.of(new UserRemoteConfig(sampleRepo.fileUrl(), null, null, null)),
                        List.of(new BranchSpec("${VERSION}")),
                        false,
                        Collections.<SubmoduleConfig>emptyList(),
                        null,
                        null,
                        Collections.<GitSCMExtension>emptyList()),
                "flow.groovy");
        def.setLightweight(false); // TODO SCMFileSystem.of cannot pick up build parameters
        p.setDefinition(def);
        p.addProperty(new ParametersDefinitionProperty(new StringParameterDefinition("VERSION", "master")));
        r.assertLogContains("version two", r.assertBuildStatusSuccess(p.scheduleBuild2(0)));
        r.assertLogContains(
                "version one",
                r.assertBuildStatusSuccess(
                        p.scheduleBuild2(0, new ParametersAction(new StringParameterValue("VERSION", "one")))));
    }

    @Issue("JENKINS-42836")
    @Test
    public void usingParameterInScriptPath() throws Exception {
        sampleRepo.init();
        sampleRepo.write("flow.groovy", "echo 'version one'");
        sampleRepo.git("add", "flow.groovy");
        sampleRepo.write("otherFlow.groovy", "echo 'version two'");
        sampleRepo.git("add", "otherFlow.groovy");
        sampleRepo.git("commit", "--all", "--message=commits");
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition def = new CpsScmFlowDefinition(
                new GitSCM(
                        List.of(new UserRemoteConfig(sampleRepo.fileUrl(), null, null, null)),
                        List.of(new BranchSpec("master")),
                        false,
                        Collections.<SubmoduleConfig>emptyList(),
                        null,
                        null,
                        Collections.<GitSCMExtension>emptyList()),
                "${SCRIPT_PATH}");

        p.setDefinition(def);
        p.addProperty(new ParametersDefinitionProperty(new StringParameterDefinition("SCRIPT_PATH", "flow.groovy")));
        r.assertLogContains("version one", r.assertBuildStatusSuccess(p.scheduleBuild2(0)));
        r.assertLogContains(
                "version two",
                r.assertBuildStatusSuccess(p.scheduleBuild2(
                        0, new ParametersAction(new StringParameterValue("SCRIPT_PATH", "otherFlow.groovy")))));
    }

    @Issue("SECURITY-2595")
    @Test
    public void scriptPathSymlinksCannotEscapeCheckoutDirectory() throws Exception {
        // On Windows, the symlink is treated as a regular file,
        // so there is no vulnerability, but the error message is different.
        assumeFalse(Functions.isWindows());
        sampleRepo.init();
        Path secrets = Paths.get(sampleRepo.getRoot().getPath(), "Jenkinsfile");
        Files.createSymbolicLink(secrets, Paths.get(r.jenkins.getRootDir() + "/secrets/master.key"));
        sampleRepo.git("add", ".");
        sampleRepo.git("commit", "-m", "init");

        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        GitStep step = new GitStep(sampleRepo.toString());
        p.setDefinition(new CpsScmFlowDefinition(step.createSCM(), "Jenkinsfile"));
        WorkflowRun b = r.buildAndAssertStatus(Result.FAILURE, p);
        assertThat(b.getExecution(), nullValue());
        r.assertLogContains("Jenkinsfile references a file that is not inside " + r.jenkins.getWorkspaceFor(p), b);
    }

    @Test
    public void lightweightAttachesSCMRevisionAction() throws Exception {
        String expectedHash = "0123456789abcdef0123456789abcdef01234567";
        AbstractGitSCMSource.SCMRevisionImpl expectedRevision =
                new AbstractGitSCMSource.SCMRevisionImpl(new SCMHead("main"), expectedHash);
        RevisionSingleFileSCM scm =
                new RevisionSingleFileSCM("flow.groovy", "echo 'hello lightweight'", expectedRevision);
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition def = new CpsScmFlowDefinition(scm, "flow.groovy");
        def.setLightweight(true);
        p.setDefinition(def);

        WorkflowRun b = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("Obtained flow.groovy from " + scm.getKey(), b);
        r.assertLogContains("hello lightweight", b);

        assertThat(b.getActions(SCMRevisionAction.class), hasSize(1));
        SCMRevisionAction action = b.getAction(SCMRevisionAction.class);
        assertThat(action, notNullValue());
        assertThat(action.getRevision(), is(expectedRevision));
        assertThat(action.getSourceId(), is(scm.getKey()));

        String restJson = r.getJSON(
                        "job/p/" + b.getNumber() + "/api/json?tree=actions[_class,revision[hash,head[name]]]")
                .getContentAsString();
        assertThat(restJson, containsString("jenkins.scm.api.SCMRevisionAction"));
        assertThat(restJson, containsString(expectedHash));
        assertThat(restJson, containsString("main"));

        r.jenkins.reload();
        WorkflowJob reloadedJob = r.jenkins.getItemByFullName("p", WorkflowJob.class);
        assertThat(reloadedJob, notNullValue());
        WorkflowRun reloadedRun = reloadedJob.getBuildByNumber(b.getNumber());
        assertThat(reloadedRun, notNullValue());
        assertThat(reloadedRun.getActions(SCMRevisionAction.class), hasSize(1));
        assertThat(reloadedRun.getAction(SCMRevisionAction.class).getRevision(), is(expectedRevision));
    }

    @Test
    public void heavyweightAttachesSCMRevisionAction() throws Exception {
        MockSCMRevision expectedRevision = new MockSCMRevision(new MockSCMHead("main"), "789fed654cba");
        RevisionSingleFileSCM scm =
                new RevisionSingleFileSCM("flow.groovy", "echo 'hello heavyweight'", expectedRevision);
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition def = new CpsScmFlowDefinition(scm, "flow.groovy");
        def.setLightweight(false);
        p.setDefinition(def);

        WorkflowRun b = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("hello heavyweight", b);

        assertThat(b.getActions(SCMRevisionAction.class), hasSize(1));
        SCMRevisionAction action = b.getAction(SCMRevisionAction.class);
        assertThat(action, notNullValue());
        assertThat(action.getRevision(), is(expectedRevision));
        assertThat(action.getSourceId(), is(scm.getKey()));

        r.jenkins.reload();
        WorkflowJob reloadedJob = r.jenkins.getItemByFullName("p", WorkflowJob.class);
        assertThat(reloadedJob, notNullValue());
        WorkflowRun reloadedRun = reloadedJob.getBuildByNumber(b.getNumber());
        assertThat(reloadedRun, notNullValue());
        assertThat(reloadedRun.getActions(SCMRevisionAction.class), hasSize(1));
        assertThat(reloadedRun.getAction(SCMRevisionAction.class).getRevision(), is(expectedRevision));
    }

    @Test
    public void unsupportedScmDoesNotAttachSCMRevisionAction() throws Exception {
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");
        CpsScmFlowDefinition lightweightDef =
                new CpsScmFlowDefinition(new SingleFileSCM("flow.groovy", "echo 'fallback'"), "flow.groovy");
        lightweightDef.setLightweight(true);
        p.setDefinition(lightweightDef);

        WorkflowRun b1 = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("Lightweight checkout support not available, falling back to full checkout.", b1);
        r.assertLogContains("fallback", b1);
        assertThat(b1.getActions(SCMRevisionAction.class), empty());

        CpsScmFlowDefinition heavyweightDef =
                new CpsScmFlowDefinition(new SingleFileSCM("flow.groovy", "echo 'heavyweight'"), "flow.groovy");
        heavyweightDef.setLightweight(false);
        p.setDefinition(heavyweightDef);

        WorkflowRun b2 = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("heavyweight", b2);
        assertThat(b2.getActions(SCMRevisionAction.class), empty());
    }

    @Test
    public void nullRevisionFromFileSystemDoesNotAttachSCMRevisionAction() throws Exception {
        RevisionSingleFileSCM scm = new RevisionSingleFileSCM("flow.groovy", "echo 'no rev'", null);
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");

        CpsScmFlowDefinition lightweightDef = new CpsScmFlowDefinition(scm, "flow.groovy");
        lightweightDef.setLightweight(true);
        p.setDefinition(lightweightDef);
        WorkflowRun b1 = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("no rev", b1);
        assertThat(b1.getActions(SCMRevisionAction.class), empty());

        CpsScmFlowDefinition heavyweightDef = new CpsScmFlowDefinition(scm, "flow.groovy");
        heavyweightDef.setLightweight(false);
        p.setDefinition(heavyweightDef);
        WorkflowRun b2 = r.assertBuildStatusSuccess(p.scheduleBuild2(0));
        r.assertLogContains("no rev", b2);
        assertThat(b2.getActions(SCMRevisionAction.class), empty());
    }

    @Test
    public void preExistingSCMRevisionActionIsNotDuplicated() throws Exception {
        MockSCMRevision resolvedRevision = new MockSCMRevision(new MockSCMHead("main"), "resolved-hash");
        MockSCMRevision preExistingRevision = new MockSCMRevision(new MockSCMHead("main"), "pre-existing-hash");
        SCMSource preExistingSource =
                new MockSCMSource("ctrl", "repo", Collections.emptyList()).withId("pre-existing-source");

        RevisionSingleFileSCM scm = new RevisionSingleFileSCM("flow.groovy", "echo 'dedup'", resolvedRevision);
        WorkflowJob p = r.jenkins.createProject(WorkflowJob.class, "p");

        CpsScmFlowDefinition lightweightDef = new CpsScmFlowDefinition(scm, "flow.groovy");
        lightweightDef.setLightweight(true);
        p.setDefinition(lightweightDef);
        WorkflowRun b1 = r.assertBuildStatusSuccess(
                p.scheduleBuild2(0, new SCMRevisionAction(preExistingSource, preExistingRevision)));
        assertThat(b1.getActions(SCMRevisionAction.class), hasSize(1));
        assertThat(b1.getAction(SCMRevisionAction.class).getRevision(), is(preExistingRevision));
        assertThat(b1.getAction(SCMRevisionAction.class).getSourceId(), is("pre-existing-source"));

        CpsScmFlowDefinition heavyweightDef = new CpsScmFlowDefinition(scm, "flow.groovy");
        heavyweightDef.setLightweight(false);
        p.setDefinition(heavyweightDef);
        WorkflowRun b2 = r.assertBuildStatusSuccess(
                p.scheduleBuild2(0, new SCMRevisionAction(preExistingSource, preExistingRevision)));
        assertThat(b2.getActions(SCMRevisionAction.class), hasSize(1));
        assertThat(b2.getAction(SCMRevisionAction.class).getRevision(), is(preExistingRevision));
        assertThat(b2.getAction(SCMRevisionAction.class).getSourceId(), is("pre-existing-source"));
    }

    private static final class RevisionSingleFileSCM extends SingleFileSCM {
        private final String scriptPath;
        private final String scriptContent;
        private final SCMRevision revision;

        RevisionSingleFileSCM(String scriptPath, String scriptContent, @CheckForNull SCMRevision revision)
                throws IOException {
            super(scriptPath, scriptContent);
            this.scriptPath = scriptPath;
            this.scriptContent = scriptContent;
            this.revision = revision;
        }
    }

    @TestExtension
    public static final class RevisionSingleFileSCMFileSystemBuilder extends SCMFileSystem.Builder {

        @Override
        public boolean supports(SCM source) {
            return source instanceof RevisionSingleFileSCM;
        }

        @Override
        public boolean supports(SCMSource source) {
            return false;
        }

        @Override
        protected boolean supportsDescriptor(SCMDescriptor descriptor) {
            return false;
        }

        @Override
        protected boolean supportsDescriptor(SCMSourceDescriptor descriptor) {
            return false;
        }

        @Override
        public SCMFileSystem build(Item owner, SCM scm, @CheckForNull SCMRevision rev, @CheckForNull Run<?, ?> build) {
            if (!(scm instanceof RevisionSingleFileSCM)) {
                return null;
            }
            RevisionSingleFileSCM rscm = (RevisionSingleFileSCM) scm;
            SCMRevision effectiveRev = rev != null ? rev : rscm.revision;
            return new SCMFileSystem(effectiveRev) {
                @Override
                public long lastModified() {
                    return 0L;
                }

                @NonNull
                @Override
                public SCMFile getRoot() {
                    return new SingleFileSCMFile(rscm.scriptPath, rscm.scriptContent);
                }
            };
        }

        @Override
        public SCMFileSystem build(Item owner, SCM scm, @CheckForNull SCMRevision rev) {
            return build(owner, scm, rev, null);
        }

        @Override
        public SCMFileSystem build(SCMSource source, SCMHead head, @CheckForNull SCMRevision rev) {
            return null;
        }
    }

    private static final class SingleFileSCMFile extends SCMFile {
        private final String targetPath;
        private final String targetContent;

        SingleFileSCMFile(String targetPath, String targetContent) {
            this.targetPath = targetPath;
            this.targetContent = targetContent;
        }

        private SingleFileSCMFile(SCMFile parent, String name, String targetPath, String targetContent) {
            super(parent, name);
            this.targetPath = targetPath;
            this.targetContent = targetContent;
        }

        @NonNull
        @Override
        protected SCMFile newChild(@NonNull String name, boolean assumeIsDirectory) {
            return new SingleFileSCMFile(this, name, targetPath, targetContent);
        }

        @NonNull
        @Override
        public Iterable<SCMFile> children() {
            return Collections.emptyList();
        }

        @Override
        public long lastModified() {
            return 0L;
        }

        @NonNull
        @Override
        protected Type type() {
            if (isRoot()) {
                return Type.DIRECTORY;
            }
            return targetPath.equals(getPath()) ? Type.REGULAR_FILE : Type.NONEXISTENT;
        }

        @NonNull
        @Override
        public InputStream content() throws IOException {
            if (targetPath.equals(getPath())) {
                return new ByteArrayInputStream(targetContent.getBytes(StandardCharsets.UTF_8));
            }
            throw new FileNotFoundException(getPath());
        }
    }
}
