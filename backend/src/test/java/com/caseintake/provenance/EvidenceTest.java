package com.caseintake.provenance;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static com.caseintake.provenance.QuoteLocatorTest.locator;
import static org.assertj.core.api.Assertions.assertThat;

class EvidenceTest {

    private final QuoteLocator locator = locator(
            "She developed a rash on 4 March. The rash resolved by 7 March. No other medication.");

    @Test
    void allQuotesLocatedMeansGroundedAndGivesOneSpanEach() {
        Evidence evidence = locator.locateAll(List.of("developed a rash", "resolved by 7 March"), Optional.empty());
        assertThat(evidence.isFullyGrounded()).isTrue();
        assertThat(evidence.problem()).isEmpty();
        assertThat(evidence.spans()).extracting(TextSpan::text).containsExactly("developed a rash", "resolved by 7 March");
    }

    @Test
    void oneQuoteNotInTheDocumentMakesAFieldUngroundedWithAReason() {
        Evidence evidence = locator.locateAll(List.of("developed a rash", "was admitted overnight"), Optional.empty());
        assertThat(evidence.isFullyGrounded()).isFalse();
        assertThat(evidence.hasAnyLocated()).isTrue();         // still enough for a criterion
        assertThat(evidence.unlocated()).hasSize(1);
        assertThat(evidence.problem()).contains(
                "Unverified evidence: quote \"was admitted overnight\": the quote does not occur in the document");
    }

    @Test
    void noQuotesIsNeitherGroundedNorEstablished() {
        Evidence evidence = locator.locateAll(List.of(), Optional.empty());
        assertThat(evidence.isFullyGrounded()).isFalse();
        assertThat(evidence.hasAnyLocated()).isFalse();
        assertThat(evidence.problem()).contains("no supporting quote was given");
    }

    @Test
    void quotesThatResolveToTheSameSpanAreRecordedOnce() {
        Evidence evidence = locator.locateAll(List.of("No other medication", "no other medication."), Optional.empty());
        assertThat(evidence.isFullyGrounded()).isTrue();
        assertThat(evidence.spans()).hasSize(1);
    }

    @Test
    void tooShortQuoteIsReported() {
        Evidence evidence = locator.locateAll(List.of("No"), Optional.empty());
        assertThat(evidence.problem()).hasValueSatisfying(p -> assertThat(p).contains("shorter than 3 characters"));
    }
}
