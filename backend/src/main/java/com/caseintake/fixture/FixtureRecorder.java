package com.caseintake.fixture;

import com.caseintake.llm.AttemptListener;
import com.caseintake.llm.CallAttempt;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.RawExchange;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Records every attempt of the live executor into the {@link FixtureStore}: the raw exchange is written as soon
 * as it exists, before decoding, so failed, rejected and undecodable answers are kept too. It also remembers which
 * recorded attempt the executor accepted, so the caller can select it once the whole pipeline accepted it.
 *
 * <p>Register a call with {@link #begin} before running it. An exchange of a call that was not begun, or one that
 * cannot be written, ends the call with an exception: an unrecorded answer is never used.
 */
public final class FixtureRecorder implements AttemptListener {

    private final FixtureStore store;
    private final Map<String, CallState> calls = new HashMap<>();

    private static final class CallState {
        final CallContext context;
        final Map<Integer, Integer> fileByAttempt = new HashMap<>();
        final List<Integer> recorded = new ArrayList<>();
        Integer succeeded;

        CallState(CallContext context) {
            this.context = context;
        }
    }

    public FixtureRecorder(FixtureStore store) {
        this.store = store;
    }

    /** Starts recording a call with this context; forgets any earlier run of the same call. */
    public synchronized void begin(CallContext context) {
        calls.put(context.callId(), new CallState(context));
    }

    @Override
    public synchronized void exchangeCompleted(String callId, int attempt, ModelRequest request, RawExchange exchange) {
        CallState state = calls.get(callId);
        if (state == null) {
            throw new IllegalStateException(callId + ": exchange of a call that was not begun; it is not used");
        }
        try {
            RecordedAttempt recorded = store.append(state.context, exchange);
            state.fileByAttempt.put(attempt, recorded.number());
            state.recorded.add(recorded.number());
        } catch (IOException e) {
            throw new UncheckedIOException(callId + ": the exchange could not be recorded; it is not used", e);
        }
    }

    @Override
    public synchronized void attemptEnded(CallAttempt attempt) {
        CallState state = calls.get(attempt.callId());
        if (state != null && attempt.outcome() == CallAttempt.Outcome.SUCCEEDED) {
            state.succeeded = state.fileByAttempt.get(attempt.number());
        }
    }

    /** The recorded attempt the executor accepted in the current run of the call, if any. */
    public synchronized Optional<Integer> succeeded(String callId) {
        CallState state = calls.get(callId);
        return state == null ? Optional.empty() : Optional.ofNullable(state.succeeded);
    }

    /** The attempt numbers recorded in the current run of the call, in order. */
    public synchronized List<Integer> recorded(String callId) {
        CallState state = calls.get(callId);
        return state == null ? List.of() : List.copyOf(state.recorded);
    }
}
