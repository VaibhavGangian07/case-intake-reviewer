package com.caseintake.extraction;

import java.util.List;

/**
 * Java's verdict on one model candidate: whether it is a case, and why. Kept for the run's metadata and for
 * reviewers; the output itself only carries the cases and a flag per rejected candidate.
 *
 * @param candidateIndex position in the model's candidates list
 * @param caseIndex      position in the output's cases, or -1 when the candidate is not a case
 */
public record CandidateDecision(int candidateIndex, String label, int caseIndex, List<CriterionCheck> checks) {

    public CandidateDecision {
        checks = List.copyOf(checks);
    }

    public boolean isCase() {
        return caseIndex >= 0;
    }

    public List<CriterionCheck> failed() {
        return checks.stream().filter(c -> !c.met()).toList();
    }

    /**
     * One criterion, checked: met only when the model says present and at least one of its quotes is in the
     * document.
     *
     * @param explanation why it is not met; empty when it is
     */
    public record CriterionCheck(Criterion criterion, CriterionStatus modelStatus, boolean met, String explanation) {
    }
}
