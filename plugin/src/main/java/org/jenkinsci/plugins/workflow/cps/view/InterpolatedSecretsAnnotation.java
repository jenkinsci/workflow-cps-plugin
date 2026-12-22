package org.jenkinsci.plugins.workflow.cps.view;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Run;
import java.util.List;
import jenkins.model.annotations.Annotation;
import jenkins.model.annotations.AnnotationFactory;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Shows the steps that may have interpolated secrets insecurely on the overview of the new build page.
 */
@Restricted(NoExternalUse.class)
public class InterpolatedSecretsAnnotation extends Annotation {

    private final InterpolatedSecretsAction action;

    InterpolatedSecretsAnnotation(@NonNull Run<?, ?> run, @NonNull InterpolatedSecretsAction action) {
        super(run);
        this.action = action;
    }

    public InterpolatedSecretsAction getAction() {
        return action;
    }

    @NonNull
    @Override
    public String getDisplayName() {
        return Messages.InterpolatedSecretsAnnotation_DisplayName(
                action.getWarnings().size());
    }

    @Extension
    public static final class Factory extends AnnotationFactory<Run> {
        @Override
        public Class<Run> type() {
            return Run.class;
        }

        @NonNull
        @Override
        public List<? extends Annotation> createFor(@NonNull Run target) {
            InterpolatedSecretsAction action = target.getAction(InterpolatedSecretsAction.class);
            if (action == null || !action.hasWarnings()) {
                return List.of();
            }
            return List.of(new InterpolatedSecretsAnnotation(target, action));
        }
    }
}
