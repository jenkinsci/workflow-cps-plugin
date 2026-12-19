/*
 * The MIT License
 *
 * Copyright 2016 CloudBees, Inc.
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

import java.io.IOException;
import jenkins.model.menu.Group;
import jenkins.model.menu.Semantic;
import jenkins.model.menu.event.Event;
import jenkins.model.menu.event.LinkEvent;
import org.kohsuke.stapler.interceptor.RequirePOST;

/**
 * Allows a running flow to be paused or unpaused.
 */
public class PauseUnpauseAction extends RunningFlowAction {

    static final String URL = "pause";

    private final CpsFlowExecution execution;

    PauseUnpauseAction(CpsFlowExecution execution) {
        this.execution = execution;
    }

    @Override
    public String getUrlName() {
        return URL;
    }

    @Override
    public String getIconFileName() {
        if (execution.isPaused()) {
            return "symbol-play-outline plugin-ionicons-api";
        }
        return "symbol-pause-outline plugin-ionicons-api";
    }

    @Override
    public String getDisplayName() {
        if (execution.isPaused()) {
            return Messages.PauseUnpauseAction_Resume();
        }
        return Messages.PauseUnpauseAction_Pause();
    }

    @Override
    public Group getGroup() {
        if (execution.isPaused()) {
            return Group.FIRST_IN_APP_BAR;
        }
        return Group.FIRST_IN_MENU;
    }

    @Override
    public Semantic getSemantic() {
        if (execution.isPaused()) {
            return Semantic.BUILD;
        }
        return null;
    }

    @Override
    public Event getEvent() {
        return LinkEvent.of(URL + "/toggle", LinkEvent.LinkEventType.POST);
    }

    @RequirePOST
    public void doToggle() throws IOException {
        execution.pause(!execution.isPaused());
    }
}
