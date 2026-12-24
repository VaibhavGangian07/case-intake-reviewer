package com.caseintake.fixture;

/**
 * The content of {@code selected.json}: which attempt of a call was accepted, so replay uses that one. Written
 * only after the attempt's answer passed the whole pipeline. The attempt's hash detects a recording changed after
 * it was selected.
 *
 * @param attempt       the attempt's file name, e.g. {@code attempt-0002.json}
 * @param attemptSha256 SHA-256 of that file's bytes
 */
public record SelectedPointer(String callId, String attempt, String attemptSha256, String provider, String model,
                              String contractVersion, String documentSha256) {
}
