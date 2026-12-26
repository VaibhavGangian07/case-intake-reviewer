# Case Intake Reviewer

Reads adverse-event reports, extracts the fields of a catalog with a language model, and lets a reviewer check
every value against its quote in the document.

- **Pipeline** (Java 21, Spring Boot): sends each document to the model, checks the answer against the catalog
  and the document, and writes `out/<DOCUMENT_ID>.json`. Every model exchange is recorded in `fixtures/`, so the
  outputs can be rebuilt without a key.
- **API** (same Spring Boot application): read-only REST endpoints over the committed outputs.
- **Review UI** (React 19, TypeScript): the document and its fields side by side, with each value's evidence
  highlighted in the text.

## Start the application (no API key)

Requirements: **Java 21** and **Node.js 22.12 or later** (with npm), and bash (Linux, macOS, or Git Bash/WSL on
Windows).

```bash
./start.sh
```

Then open **http://localhost:8080**. Stop with **Ctrl+C**.

`start.sh` builds what is missing (`npm ci` and the UI build, then the backend JAR with the Maven wrapper) and starts
the backend in `serve` mode, which serves the API at `/api` and the built UI at `/`. It reads the committed `out/`,
`out-meta/`, `catalog/`, `documents/` and `fixtures/`: it runs no extraction and calls no model, and it removes
`GEMINI_API_KEY` from the server's environment. The first run downloads the npm and Maven dependencies (network
needed once); later starts reuse the builds. Another port: `PORT=9090 ./start.sh`. If the port is taken, the server
stops with "Port … was already in use".

## Rebuild `out/` from the recordings (no API key, no network)

```bash
./replay.sh                       # with the committed catalog
./replay.sh path/to/catalog.json  # the same recordings against another catalog
```

Strict replay: every document is answered from its selected recording in `fixtures/`, checked against the catalog
and the document text, and written to `out/` and `out-meta/`. A document without a usable recording (none selected,
the recording changed, or the document changed since it was recorded) fails the run with a message naming it; replay
never falls back to the model. Exit status: 0 all replayed, 1 a document failed, 2 usage or setup error.

With another catalog, the committed catalog file is not touched. Every recorded value is checked against the given
catalog: a value it rejects (an option it no longer has, a pattern, range or type it no longer allows) and a field
the recordings do not cover (one added to the catalog) come out `unknown` with a note that says why, a field it no
longer has is left out, and every other value stays exactly as recorded. Both runs rewrite `out/` and `out-meta/`;
`git restore out out-meta` returns to the committed outputs.

## Reproduce the evaluated outputs

Two different things can be reproduced, and only the first is exact:

| | Offline replay | Live extraction |
|---|---|---|
| Needs | Java 21 and bash; no key, no network after the first build | a Gemini API key and network |
| Reads | the selected recordings in `fixtures/` | the documents, sent to the model |
| Result | the committed `out/` and `out-meta/`, file for file | new answers, which can differ from the committed ones from run to run |

**Offline replay, deterministic:**

```bash
./replay.sh
python tools/check.py --catalog catalog/field_catalog.json --answers answers --out out --docs documents
git status --short out out-meta   # empty: replay rewrote the committed files byte for byte
```

The checker prints 64 / 64 and 62 of 62 extracted fields grounded for the committed recordings.

**Live extraction, a new sample from the model:** set the key as described below, then record a new answer for
every document into a separate copy of the repository, so the committed recordings and outputs stay as they are:

```bash
export GEMINI_API_KEY=...            # PowerShell: $env:GEMINI_API_KEY = '...'
java -jar backend/target/case-intake.jar pipeline --mode=refresh --include-stretch --root=/path/to/copy
python tools/check.py --catalog catalog/field_catalog.json --answers answers --out /path/to/copy/out --docs documents
```

`--root` must hold copies of `documents/`, `catalog/` and `fixtures/`. A live run adds new attempt files and moves
`selected.json` in that root only. Its score can differ from the committed one: see "Model-output variability" in
NOTES.md.

## Run the extraction with a key

The pipeline needs a Gemini API key only when it calls the model. The key is read from the `GEMINI_API_KEY`
environment variable; it is never read from a file by the application, never logged, and removed from every recorded
exchange.

```bash
export GEMINI_API_KEY=...            # PowerShell: $env:GEMINI_API_KEY = '...'
./mvnw -q -pl backend -am package -DskipTests
java -jar backend/target/case-intake.jar pipeline --mode=record-missing
```

On Windows, `run-pipeline.ps1` reads the key from a git-ignored `.env` file (copy `.env.example`) and passes it
to the same command: `powershell -ExecutionPolicy Bypass -File .\run-pipeline.ps1 --mode=record-missing`.

One JAR, two commands:

| Command | What it does |
|---|---|
| `serve` (default) | The read-only API (and the UI when started by `start.sh`). Never calls the model. |
| `pipeline` | Extraction: documents and catalog in, `out/`, `out-meta/` and `fixtures/` out. |

Pipeline modes:

| Mode | Calls the model | Use |
|---|---|---|
| `--mode=replay` (default) | never | Rebuild `out/` from `fixtures/`. Needs no key and no network. |
| `--mode=record-missing` | only for documents without a usable recording | Add new documents; reuse the rest. |
| `--mode=refresh` | for every selected document | Record new answers, e.g. after a prompt change. |

Other options: `--only=D01,D04`, `--include-stretch`, `--catalog=PATH`, `--root=PATH`, `--help`. Recording never
overwrites an attempt: each call is a new `fixtures/<ID>/extract/attempt-NNNN.json`, and `selected.json` moves to
it only when the answer passes every check. Requests are rate-limited, a daily token budget applies and retries are
bounded; the numbers are in `backend/src/main/resources/application.yml` and can be overridden with
`--app.llm.*=VALUE`.

A selected document that has no `.txt` version is never sent to the model: its output is `unsupported_format` in
`flags` and no cases, in every mode. Among the supplied documents only the stretch S03 (an image-only PDF) is like
this, so it is written only with `--include-stretch` or `--only=S03`. The stretch documents S01, S02 and S04 are
recorded like the core ones, and `replay.sh` replays all twelve (`--include-stretch`). The UI lists S03 by its file
name and explains that it has no text to review.

## Provider, model and stack

| Part | Choice |
|---|---|
| Model | Google **Gemini `gemini-helium`** (`app.llm.model` in `application.yml`), through the Gemini Interactions API (`v1beta/interactions`), with a JSON response schema generated from the catalog, `thinking_level: minimal` and at most 16,384 output tokens. The selected recordings and the committed outputs come from one complete run of this model with the committed prompt (fingerprint `f487acb0…`); NOTES.md has the evaluation. Another model is a configuration change (`--app.llm.model=NAME`); it must accept `thinking_level: minimal`. |
| Backend | Java 21, Spring Boot 3.5.16, Jackson, the JDK HTTP client; Maven wrapper |
| UI | React 19, TypeScript 5.9, Vite 8; Vitest and Testing Library; no component library |
| Node.js | 22.12 or later |

Main components (`backend/src/main/java/com/caseintake/`):

- `catalog/`: loads the catalog and validates values against it (mirrors the checker's rules).
- `extraction/`: builds the prompt and response schema from the catalog, parses the model's answer, and assembles
  cases (only when the four case criteria are present and quoted) and fields.
- `provenance/`: finds each quote in the document and computes its code-point offsets.
- `llm/`: the provider interface, the Gemini provider, rate limiting, token budget and retries.
- `fixture/`: recording, selection and strict replay of model exchanges.
- `pipeline/`: the `pipeline` command. `api/`: the read-only API.
- `frontend/src/`: the review UI.

## API

| Endpoint | Returns |
|---|---|
| `GET /api/health` | status, catalog version, document count |
| `GET /api/catalog` | the catalog file, as is |
| `GET /api/documents` | each document's id, title, case count, flags and output status, and whether it has a text version |
| `GET /api/documents/{id}` | the text (null for a document without a text version, such as S03), the output exactly as committed, and its status: `valid`, `invalid` (with each problem), `malformed` or `missing`; the last run's status; recording drift |
| `GET /api/duplicates` | `out/duplicates.json` as written (`valid`, `missing` or `malformed`), and for each group the best-matching cases of each pair of its documents, whether the current outputs still meet the duplicate rules, and how every catalog field compares |

The API is read-only. The stretch item "review actions" (accept, reject or edit a field over
`PATCH /api/documents/{id}/cases/{caseIndex}/fields/{fieldId}`) is not implemented; see NOTES.md.

Every pipeline run ends by comparing all outputs in `out/` and writing `out/duplicates.json`
(`schema/duplicates.schema.json`), without a model call. Documents are grouped when their cases have the same patient,
the same suspect drug and the same reaction, judged on the catalog's `patient`, `drug` and `event` sections
(`app.duplicates.*` in `application.yml`); see NOTES.md for the rules.

In the UI, a highlighted quote in the text selects its field, and these keys work outside text boxes: `j` / `k` next
and previous field, `]` / `[` next and previous quote, `.` / `,` next and previous case, `Esc` clears the selection,
`?` lists the shortcuts. Duplicate groups are listed in the sidebar and open side by side.

Provenance `start` and `end` count Unicode code points, as in the output schema; the UI converts them to JavaScript
string indexes before highlighting.

## Tests and builds

```bash
./mvnw test                          # backend: unit and integration tests, offline, no key
cd frontend && npm ci && npm test    # UI tests (mocked API)
cd frontend && npx tsc --noEmit      # type check
cd frontend && npm run build         # production UI in frontend/dist
./mvnw -pl backend -am package       # backend/target/case-intake.jar
python tools/check.py --catalog catalog/field_catalog.json --answers answers --out out --docs documents
```

For UI development with hot reload, run the backend (`java -jar backend/target/case-intake.jar`) and
`cd frontend && npm run dev`, then open http://localhost:5173. Vite forwards `/api` to `BACKEND_URL`
(default `http://127.0.0.1:8080`), a setting read only by the dev server, never by browser code.

`NOTES.md` has the evaluation, the decisions and the known limitations.
