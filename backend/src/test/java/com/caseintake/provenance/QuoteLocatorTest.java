package com.caseintake.provenance;

import com.caseintake.provenance.QuoteLocation.Located;
import com.caseintake.provenance.QuoteLocation.MatchKind;
import com.caseintake.provenance.QuoteLocation.NotLocated;
import com.caseintake.provenance.QuoteLocation.Reason;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class QuoteLocatorTest {

    @Nested
    class Exact {
        final QuoteLocator locator = locator("Dear Colleague,\n\nMrs M.K., a 54-year-old woman, took amoxicillin.");

        @Test
        void findsTheQuoteAndReturnsTheDocumentsOwnText() {
            Located located = located(locator.locate("54-year-old woman"));
            assertThat(located.kind()).isEqualTo(MatchKind.EXACT);
            assertThat(located.span()).isEqualTo(new TextSpan(29, 46, "54-year-old woman"));
            assertThat(located.occurrences()).isEqualTo(1);
            assertThat(locator.document().slice(29, 46)).isEqualTo("54-year-old woman");
        }

        @Test
        void exactMatchIsPreferredOverANormalizedOne() {
            QuoteLocator l = locator("Rash first. Then RASH again.");
            Located located = located(l.locate("RASH"));
            assertThat(located.kind()).isEqualTo(MatchKind.EXACT);
            assertThat(located.span().start()).isEqualTo(17);
        }
    }

    @Nested
    class Normalized {

        @Test
        void collapsesWhitespaceAndLineBreaks() {
            QuoteLocator l = locator("swelling of the\n   lips and\tperiorbital area");
            Located located = located(l.locate("swelling of the lips and periorbital area"));
            assertThat(located.kind()).isEqualTo(MatchKind.NORMALIZED);
            assertThat(located.span().text()).isEqualTo("swelling of the\n   lips and\tperiorbital area");
            assertThat(located.span().start()).isZero();
        }

        @Test
        void ignoresCase() {
            Located located = located(locator("Amoxicillin was stopped.").locate("amoxicillin WAS stopped"));
            assertThat(located.kind()).isEqualTo(MatchKind.NORMALIZED);
            assertThat(located.span().text()).isEqualTo("Amoxicillin was stopped");
        }

        @Test
        void treatsDashesAlikeIncludingEnDashEmDashAndMinus() {
            QuoteLocator l = locator("dose 15–20 mg, ALT 3×ULN — repeat; temp −2 C");
            assertThat(located(l.locate("15-20 mg")).span().text()).isEqualTo("15–20 mg");
            assertThat(located(l.locate("ULN - repeat")).span().text()).isEqualTo("ULN — repeat");
            assertThat(located(l.locate("temp -2 C")).span().text()).isEqualTo("temp −2 C");
        }

        @Test
        void treatsCurlyAndStraightQuotationMarksAlike() {
            QuoteLocator l = locator("the patient’s mother said “it itched”.");
            assertThat(located(l.locate("patient's mother")).span().text()).isEqualTo("patient’s mother");
            assertThat(located(l.locate("said \"it itched\"")).span().text()).isEqualTo("said “it itched”");
        }

        @Test
        void ignoresTrailingDotsAndOuterSpacesOfTheQuote() {
            QuoteLocator l = locator("She was discharged home, well");
            Located located = located(l.locate("  she was discharged home...  "));
            assertThat(located.span().text()).isEqualTo("She was discharged home");
        }

        @Test
        void treatsNoBreakSpaceAsWhitespaceLikePython() {
            Located located = located(locator("500\u00A0mg twice daily").locate("500 mg twice"));
            assertThat(located.span().text()).isEqualTo("500\u00A0mg twice");
        }

        @Test
        void foldsCaseBeyondSimpleLowerCase() {
            Located located = located(locator("Straße 5, Kelvin \u212A unit").locate("STRASSE 5"));
            assertThat(located.span().text()).isEqualTo("Straße 5");
        }

        @Test
        void neverMatchesFuzzily() {
            QuoteLocator l = locator("maculopapular rash on the trunk");
            assertThat(l.locate("maculo-papular rash")).isInstanceOf(NotLocated.class);
            assertThat(l.locate("maculopapular rashes")).isInstanceOf(NotLocated.class);
            assertThat(l.locate("rash on trunk")).isInstanceOf(NotLocated.class);
        }
    }

    @Nested
    class UnicodeOffsets {

        @Test
        void offsetsAreCodePointsAfterEmoji() {
            QuoteLocator l = locator("😀😀 Patient reported 🩺 a rash on day 3");
            TextSpan span = located(l.locate("a rash on day 3")).span();
            assertThat(span.start()).isEqualTo(22);              // UTF-16 index would be 25
            assertThat(l.document().text().indexOf("a rash")).isEqualTo(25);
            assertThat(span.end() - span.start()).isEqualTo("a rash on day 3".length());
            assertThat(l.document().slice(span.start(), span.end())).isEqualTo("a rash on day 3");
        }

        @Test
        void quoteContainingEmojiAndNormalizedMatchAfterSupplementaryCharacters() {
            QuoteLocator l = locator("𝐁old 𝐓ext: itching 😖 started\nTuesday");
            TextSpan exact = located(l.locate("itching 😖 started")).span();
            assertThat(l.document().slice(exact.start(), exact.end())).isEqualTo("itching 😖 started");
            TextSpan fallback = located(l.locate("ITCHING 😖 STARTED TUESDAY")).span();
            assertThat(fallback.text()).isEqualTo("itching 😖 started\nTuesday");
            assertThat(l.document().slice(fallback.start(), fallback.end())).isEqualTo(fallback.text());
        }

        @Test
        void combiningAccentsAreKeptInTheSpan() {
            QuoteLocator l = locator("Re\u0301sume\u0301 of events: fever");
            TextSpan span = located(l.locate("re\u0301sume\u0301 of events")).span();
            // 18 code points: each combining accent counts as one, as in Python.
            assertThat(span).isEqualTo(new TextSpan(0, 18, "Re\u0301sume\u0301 of events"));
        }
    }

    @Nested
    class NotFound {
        final QuoteLocator locator = locator("Mrs M.K. took amoxicillin.");

        @Test
        void missingQuote() {
            assertThat(notLocated(locator.locate("took penicillin")).reason()).isEqualTo(Reason.NOT_FOUND);
        }

        @Test
        void emptyOrBlankQuote() {
            assertThat(notLocated(locator.locate(null)).reason()).isEqualTo(Reason.EMPTY);
            assertThat(notLocated(locator.locate("   ")).reason()).isEqualTo(Reason.EMPTY);
        }

        @Test
        void quoteTooShortForTheChecker() {
            assertThat(notLocated(locator.locate("MK")).reason()).isEqualTo(Reason.TOO_SHORT);
            assertThat(notLocated(locator.locate("M..")).reason()).isEqualTo(Reason.TOO_SHORT);
            assertThat(locator.locate("Mrs")).isInstanceOf(Located.class);
        }
    }

    @Nested
    class DuplicateOccurrences {
        // "amoxicillin" occurs three times; each patient is identified once.
        final String text = "Patient one, Mr A.B., took amoxicillin and had a rash.\n"
                + "Unrelated note about amoxicillin stock.\n"
                + "Patient two, Ms C.D., also took amoxicillin; she had a rash too.";
        final QuoteLocator locator = locator(text);

        @Test
        void withoutAnAnchorTheEarliestOccurrenceWins() {
            Located located = located(locator.locate("amoxicillin"));
            assertThat(located.occurrences()).isEqualTo(3);
            assertThat(located.span().start()).isEqualTo(text.indexOf("amoxicillin"));
        }

        @Test
        void theOccurrenceNearestTheIdentityAnchorWins() {
            Optional<TextSpan> second = locator.identityAnchor("Ms C.D.");
            assertThat(second).isPresent();
            assertThat(located(locator.locate("amoxicillin", second)).span().start())
                    .isEqualTo(text.lastIndexOf("amoxicillin"));
            assertThat(located(locator.locate("had a rash", second)).span().start())
                    .isEqualTo(text.lastIndexOf("had a rash"));

            Optional<TextSpan> first = locator.identityAnchor("Mr A.B.");
            assertThat(located(locator.locate("amoxicillin", first)).span().start())
                    .isEqualTo(text.indexOf("amoxicillin"));
        }

        @Test
        void anAnchorBeforeOrAfterTheQuoteBothCount() {
            QuoteLocator l = locator("rash here. ANCHOR-X. far away text text text text rash there.");
            Optional<TextSpan> anchor = l.identityAnchor("ANCHOR-X");
            assertThat(located(l.locate("rash", anchor)).span().start()).isZero();
        }

        @Test
        void equalDistanceGoesToTheEarlierOccurrence() {
            QuoteLocator l = locator("fever [ID-Q] fever");
            Optional<TextSpan> anchor = l.identityAnchor("[ID-Q]");
            assertThat(located(l.locate("fever", anchor)).span().start()).isZero();
        }

        @Test
        void anIdentityQuoteThatOccursTwiceCannotAnchor() {
            assertThat(locator.identityAnchor("Patient")).isEmpty();
            assertThat(locator.identityAnchor("Nobody here")).isEmpty();
        }

        @Test
        void overlappingOccurrencesAreAllCounted() {
            assertThat(located(locator("ha ha ha ha").locate("ha ha")).occurrences()).isEqualTo(3);
        }

        @Test
        void normalizedDuplicatesUseTheAnchorToo() {
            QuoteLocator l = locator("Mild RASH on day one, noted in passing.\nPatient Z.Y.:\nmild  Rash again");
            Optional<TextSpan> anchor = l.identityAnchor("Patient Z.Y.");
            Located located = located(l.locate("mild rash", anchor));
            assertThat(located.kind()).isEqualTo(MatchKind.NORMALIZED);
            assertThat(located.occurrences()).isEqualTo(2);
            assertThat(located.span().text()).isEqualTo("mild  Rash");
        }
    }

    static QuoteLocator locator(String text) {
        return new QuoteLocator(DocumentText.of(text));
    }

    static Located located(QuoteLocation location) {
        assertThat(location).isInstanceOf(Located.class);
        return (Located) location;
    }

    static NotLocated notLocated(QuoteLocation location) {
        assertThat(location).isInstanceOf(NotLocated.class);
        return (NotLocated) location;
    }
}
