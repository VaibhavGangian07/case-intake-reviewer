package com.caseintake.provenance;

import com.caseintake.provenance.QuoteLocation.Located;
import com.caseintake.provenance.QuoteLocation.NotLocated;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The located quotes of one field or one eligibility criterion, and the two rules the pipeline applies to them.
 *
 * <ul>
 *   <li>An extracted <b>field</b> is grounded only when it has at least one quote and every quote was located
 *       ({@link #isFullyGrounded}). A quote the document does not contain means the model's evidence is not the
 *       document's, so the field becomes {@code unknown}, with {@link #problem()} as its note.</li>
 *   <li>A <b>criterion</b> marked present is established when at least one of its quotes was located
 *       ({@link #hasAnyLocated}).</li>
 * </ul>
 */
public record Evidence(List<QuoteLocation> locations) {

    public Evidence {
        locations = List.copyOf(locations);
    }

    public boolean isFullyGrounded() {
        return !locations.isEmpty() && locations.stream().allMatch(Located.class::isInstance);
    }

    public boolean hasAnyLocated() {
        return locations.stream().anyMatch(Located.class::isInstance);
    }

    /** The provenance to record: the located spans in quote order, each span once. */
    public List<TextSpan> spans() {
        List<TextSpan> spans = new ArrayList<>();
        for (QuoteLocation location : locations) {
            if (location instanceof Located located && !spans.contains(located.span())) {
                spans.add(located.span());
            }
        }
        return spans;
    }

    public List<NotLocated> unlocated() {
        return locations.stream().filter(NotLocated.class::isInstance).map(NotLocated.class::cast).toList();
    }

    /** Why the evidence is not grounded, for the field's note; empty when it is. */
    public Optional<String> problem() {
        if (locations.isEmpty()) {
            return Optional.of("no supporting quote was given");
        }
        List<String> problems = unlocated().stream()
                .map(n -> "quote \"" + n.quote() + "\": " + n.reason().description())
                .toList();
        return problems.isEmpty() ? Optional.empty() : Optional.of("Unverified evidence: " + String.join("; ", problems));
    }
}
