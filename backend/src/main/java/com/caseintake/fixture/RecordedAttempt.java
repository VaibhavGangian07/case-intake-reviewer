package com.caseintake.fixture;

import com.caseintake.llm.RawExchange;

/**
 * One recorded attempt: the file {@code attempt-NNNN.json} of a call. Immutable once written.
 *
 * @param number   the file's number, 1 for {@code attempt-0001.json}; numbers only grow, across runs
 * @param context  what the attempt was made for
 * @param exchange the raw HTTP exchange, credentials removed
 */
public record RecordedAttempt(int number, CallContext context, RawExchange exchange) {

    public static String fileName(int number) {
        return String.format("attempt-%04d.json", number);
    }

    public String fileName() {
        return fileName(number);
    }
}
