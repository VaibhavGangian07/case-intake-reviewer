package com.caseintake.output;

/**
 * One way an output breaks the contract.
 *
 * @param path    JSON Pointer to the offending place, e.g. {@code /cases/0/fields/patient_age_years/value}
 * @param message what is wrong
 */
public record OutputViolation(String path, String message) {

    @Override
    public String toString() {
        return (path.isEmpty() ? "/" : path) + ": " + message;
    }
}
