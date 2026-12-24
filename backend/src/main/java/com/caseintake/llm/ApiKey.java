package com.caseintake.llm;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * An API key read from the environment. It is never written anywhere: {@link #toString()} hides it, and
 * {@link #redact} removes it from any text before that text is logged or kept.
 */
public final class ApiKey {

    private static final String REDACTED = "<REDACTED>";

    private final String value;

    private ApiKey(String value) {
        this.value = value;
    }

    /** Reads the key from the process environment. */
    public static ApiKey fromEnvironment(String variable) {
        return fromEnvironment(variable, System::getenv);
    }

    /**
     * Reads the key with the given lookup, so tests need no real environment.
     *
     * @throws IllegalStateException if the variable is unset or blank; the message names the variable only
     */
    public static ApiKey fromEnvironment(String variable, UnaryOperator<String> environment) {
        String value = environment.apply(variable);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("The environment variable " + variable + " is not set. Set it to the API key"
                    + " to call the model, or run from recorded fixtures.");
        }
        return new ApiKey(value.strip());
    }

    /** The key itself, for the request header only. */
    public String value() {
        return value;
    }

    /** The text with every occurrence of the key replaced. */
    public String redact(String text) {
        return text == null ? null : text.replace(value, REDACTED);
    }

    @Override
    public String toString() {
        return REDACTED;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ApiKey other && other.value.equals(value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }
}
