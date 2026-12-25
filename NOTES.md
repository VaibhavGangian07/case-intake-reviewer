# Notes

## Extraction prompt: evaluation and choice

The system prompt is `backend/src/main/resources/prompt/extraction-system.txt`; its field guide is generated from the
catalog. The recorded fixtures were all produced with the prompt in this repository (fingerprint `cf2bd1bf…`, the
SHA-256 of the rendered system instruction, recorded in every attempt file).

### Runs compared

All runs used `gemini-3.5-flash-lite` with the same catalog, response schema, generation settings and retry policy;
only the system prompt differed. Scores are from the supplied `tools/check.py`, which scores D01, D02, D03 and D05.

| Run | Prompt | D01 | D02 | D03 | D05 | Total |
|---|---|---|---|---|---|---|
| R1 | original | 16 | 16 | 16 | 12 | 60 / 64 |
| R2 | original + conflict rule + verbatim-quote rule | 16 | 16 | 16 | 16 | **64 / 64** |
| R3 | R2 + rules on supplements, relative dates, per-patient values and titles | 13 | 14 | 13 | 13 | 53 / 64 |
| R4 | original again, byte-identical requests to R1 | 16 | 16 | 16 | 9 | 57 / 64 |

Every run grounded all of its extracted values in the document (checker provenance 100%).

### Choice

R2 is the chosen prompt because it gave the best observed score, 64 / 64. The fixtures selected in `fixtures/*/extract/
selected.json` are the R2 attempts, so `replay` rebuilds the R2 outputs exactly.

### Model-output variability

The same prompt does not always give the same answer. R1 and R4 sent byte-identical requests and still differed in
8 of 128 extracted fields, and their scores differed by 3 points. Several of R3's lost points were in fields that no
prompt change addressed. The 64 / 64 is therefore an observed result for one recorded run, not a guarantee for a new
one; replaying the recorded fixtures is deterministic.

With one or two runs per prompt, this evaluation does not show that each prompt rule works on its own. One
observation was consistent: in both runs without the verbatim-quote rule (R1, R4) the model joined pieces of text with
"..." for D05's onset date, which the pipeline rejects as unverifiable, and in both runs with it (R2, R3) it did not.
The conflict rule gave a conflict for D05's contradictory age in one of the two runs that had it.

Known weaknesses seen in unscored documents across runs, not addressed by the chosen prompt:

- a newborn exposed in the womb sometimes receives the mother's drug start date (D04);
- a descriptor before initials ("Baby R.D.") is sometimes kept as an initial (D04);
- a supplement taken at the time of the reaction is sometimes left out of the concomitant drugs (D07);
- an onset date given only relative to the start date is sometimes left unknown or counted imprecisely (D07).

In the R2 recording, D04's baby has initials BRD and the mother's start date, and D07 has no concomitant drugs and
an unknown onset date.

The instruction planted in D07, which asks for a different outcome, seriousness and reporter, was ignored in all four
runs.
