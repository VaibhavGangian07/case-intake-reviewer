package com.caseintake.fixture;

import java.util.List;

/** No recording can be used for a call: none is selected, it does not fit the current input, or it is damaged. */
public class FixtureException extends Exception {

    private final String callId;
    private final List<String> problems;

    public FixtureException(String callId, List<String> problems) {
        this(callId, problems, null);
    }

    public FixtureException(String callId, List<String> problems, Throwable cause) {
        super(callId + ": no usable recording: " + String.join("; ", problems), cause);
        this.callId = callId;
        this.problems = List.copyOf(problems);
    }

    public String callId() {
        return callId;
    }

    public List<String> problems() {
        return problems;
    }
}
