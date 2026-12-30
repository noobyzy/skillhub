## Purpose

Let authenticated marketplace users describe a task in their preferred language and discover specific skill versions that they can install from the active registry.

## ADDED Requirements

### Requirement: Read-only task endpoint

The registry SHALL accept `POST /api/v1/skills/discover` for a natural-language task. The service SHALL use existing namespace resolution, ApiResponse envelopes, session CSRF protection and authenticated search quotas. Retrieval SHALL consider all metadata languages.

#### Scenario: Request options

- **WHEN** a caller submits a task
- **THEN** the trimmed `task` is 1–1000 characters, `limit` is an integer from 1 to 20 (default 8), and `topK` is an integer from 10 to 500 (default 100)
- **AND** `cursor`, `namespace`, `source` (`all` by default, `platform`, `github`) and `locale` are optional. The request locale supplies the explanation language if `locale` is omitted.

#### Scenario: Access and validation

- **WHEN** a caller is anonymous, uses a registry token without READ, submits invalid input, or exceeds the search quota
- **THEN** the corresponding response is 401, 403, 400 or 429 with the standard error envelope

#### Scenario: Successful discovery

- **WHEN** a session or READ token submits a valid request
- **THEN** `data.items` contains at most `limit` items in server order with `namespace`, `slug`, `latestVersion`, `displayName`, `summary`, `source`, contiguous one-based `rank`, `matchType` (`exact`, `lexical`, `semantic`, `hybrid`) and localized `fitReason`
- **AND** a reason names a field only when that field matched. A successful page with no matches returns 200 with `items: []`.

#### Scenario: Continue beyond the first model batch

- **WHEN** a page leaves unprocessed candidates in the ranked window
- **THEN** the registry returns `nextCursor` even if `items` is empty. Web, DSH and CLI may continue with the same task, identity, filters and window. Each response ranks its own items from one, and the same ordered window does not emit a version twice while advancing.
- **AND** the registry rechecks eligibility before model input and final projection. A cursor with changed query identity, settings or an altered candidate order returns 400 and the caller can restart from the first page.

### Requirement: Market eligibility and version identity

Each recall channel SHALL apply current namespace, source, membership, publication, moderation and download readiness before limiting candidates. Projection SHALL recheck eligibility of the exact selected published version. Market discovery SHALL exclude PRIVATE even for the author and preserve the existing archived-namespace membership rule.

#### Scenario: Visibility and stale indexes

- **WHEN** a nonmember queries a restricted skill, an author queries a PRIVATE skill, or an indexed version is hidden, withdrawn or no longer download-ready before projection
- **THEN** neither the result nor its explanation is returned

#### Scenario: Coordinate collision

- **WHEN** multiple eligible namespaces publish the same slug
- **THEN** exact coordinate or whole-slug hits precede other matches and each eligible namespace retains its own pinned result

### Requirement: Optional semantic recall

When a language direction misses the lexical gate, validation deployments SHALL support independent lexical and semantic recall with shared eligibility, exact matches first, stable reciprocal-rank fusion and a generation-specific threshold fixed on the development set. Selecting semantic mode SHALL require a ready generation and working provider.

#### Scenario: Semantic-only match

- **WHEN** an eligible published version has no lexical match and its current generation vector meets the threshold
- **THEN** it can appear with a semantic explanation

#### Scenario: Optional task examples in semantic recall

- **WHEN** an administrator enables task-example indexing and a currently installable version declares task examples in its `SKILL.md` frontmatter
- **THEN** the registry includes bounded examples from that version in the semantic passage, indexes them under a distinct generation and checks the current passage before using its vector
- **AND** skills without valid examples remain indexable, examples stay out of ordinary keyword search, and market eligibility governs indexing and results

#### Scenario: Optional task-to-candidate relevance filter

- **WHEN** vector discovery has an explicitly configured local relevance filter, the service SHALL score a bounded shortlist of eligible versions against the complete task before applying the user's limit. The development-calibrated pair score replaces the embedding similarity cutoff in this mode.
- **THEN** exact coordinates and whole slugs retain priority. Accepted candidates retain fused order. Before returning them the service SHALL recheck the pinned versions' eligibility, including membership. Failure or incomplete scores from the configured filter yield retryable 503.

#### Scenario: Optional model-based recommendation

- **WHEN** a validation instance enables the local recommendation model and the task does not exactly match a skill slug or coordinate
- **THEN** the registry sends a bounded shortlist of currently eligible version descriptions and excerpts, with the complete task, to a model that evaluates the requested action, input and deliverable
- **AND** a valid response may select zero, one or multiple distinct candidate IDs. The registry returns them in recall order with evidence from those versions after the final eligibility check
- **AND** invalid quotes are discarded independently. Malformed envelopes, entirely invalid nonempty selections or unavailable inference yield retryable 503. A valid empty selection yields 200 with an empty list

#### Scenario: Optional three-stage retrieval

- **WHEN** vector discovery and evidence selection are enabled and an operator opts into reranking
- **THEN** the registry SHALL send the task and at most the first 100 eligible fused names and summaries for reranking, excluding exact lookups
- **AND** use a complete indexed response to order that window by descending score with stable ties and no score cutoff. Keep any remaining tail in fusion order
- **AND** recheck pinned eligibility before each model and at delivery, select from up to 20 entries in ranked order, and bind continuations to the ordered list and ranking mode
- **AND** unavailable or malformed reranking SHALL yield retryable 503

#### Scenario: Provider failure

- **WHEN** the selected generation is unready, inference fails or the response has invalid dimensions
- **THEN** discovery returns retryable 503 and the consumers offer ordinary user-initiated search

#### Scenario: Model data boundary

- **WHEN** an administrator enables external inference
- **THEN** configuration discloses that tasks and discoverable index fields go to the specified endpoint, secrets remain server-side and indexing excludes PRIVATE text
- **AND** with no endpoint configured no inference request is made

### Requirement: Consistent consumers

Web, DSH and CLI SHALL submit the full task and render the returned order and pinned versions. Browsing SHALL have no installation side effects.

#### Scenario: Explicit Web submission

- **WHEN** a user selects task search, explicitly submits a task and then changes source or identity
- **THEN** the market passes the current source, clears obsolete results and ignores stale responses. The task stays in page memory and the catalog remains browsable.
- **AND** login, pending, empty, error/retry and success states are distinguishable. Results lead to the existing detail and install flows.
- **AND** switching search modes does not submit a request. The default mode is keyword search. Task mode shows a sign-in action to guests and a task input to signed-in users.

#### Scenario: DSH selection and history

- **WHEN** the host calls `astron_skillhub_discover` and the user selects the second result
- **THEN** the existing confirmation displays its fixed version and scope; cancellation leaves the installation unchanged
- **AND** host credentials stay outside the tool arguments, registry/account changes invalidate old references, and reopened keyword and discovery history checks the current account

#### Scenario: CLI output

- **WHEN** `discover <task>` receives the existing registry/token options or `--limit`, `--locale`, `--namespace`, `--source`, `--json`
- **THEN** text includes rank, coordinate, version, summary and explanation, JSON uses `{ok:true,items:[...]}`, empty success exits zero and HTTP errors use the existing failure path

### Requirement: Release evaluation

Release SHALL require at least eight Hit@5 successes among ten held-out tasks in each of zh→zh, zh→en, en→zh and en→en, empty results for unanswerable cases, multiple plausible candidates for ambiguous cases, permission isolation and equal ordered coordinates across clients.

#### Scenario: Insufficient cross-language coverage

- **WHEN** any one direction falls short even if the overall average passes
- **THEN** discovery stays restricted to verification environments and further tuning uses development data followed by a newly frozen holdout

#### Scenario: Frozen public calibration

- **WHEN** a validation instance selects a calibration artifact
- **THEN** its raw provider generation must match, its two means must have the configured dimension, and its digest identifies a distinct index generation; queries and passages use the same script grouping and transformation
- **AND** calibration export uses only current, published, download-ready public versions in publicly visible namespaces, and produces no artifact for a missing group or incomplete raw backfill
- **AND** rollback to the original deployment uses its original means, threshold and index generation

### Requirement: Explicit task strategies

#### Scenario: Selecting a strategy
- **WHEN** a reader omits mode or chooses direct
- **THEN** the registry SHALL use the existing single-task pipeline without planning.
- **WHEN** a reader chooses auto or manual
- **THEN** only auto SHALL call the planner. Manual uses ordered nonempty lines. Each response SHALL identify all steps and the verified associations of visible results, including uncovered steps. A single invalid association cannot erase independent verified matches.

### Requirement: Provider administration

#### Scenario: Configuring models
- **WHEN** a super administrator saves a provider on the homepage
- **THEN** the registry SHALL persist its base URL, write-only key, model, concurrency and timeout independently of the other provider. Changed embedding spaces SHALL never mix. Ordinary users SHALL have no read or write access to settings.

### Requirement: Cross-step skill assignment

#### Scenario: Multiple steps share a candidate
- **WHEN** planned search finds one version supporting multiple actions
- **THEN** each supported step SHALL have a separate validated fit score and excerpt from the current selection call. The Web SHALL display one full card per pinned version and provide keyboard-accessible references and step evidence on other matches.
- **AND** the registry SHALL compute a primary assignment favoring close specialist alternatives while permitting stronger shared matches, and an exact minimum cover of all matched steps in the loaded results. Neither choice triggers installation.

#### Scenario: Continuing the assignment
- **WHEN** a reader loads another page including an empty page
- **THEN** the registry SHALL assign over the complete verified prefix without extra planning, embedding or selection calls for assignment. The Web SHALL retain unmatched steps, update both summaries and keep previous versions reachable.
- **AND** mismatched, expired or evicted planned cursors SHALL require a restart. Direct search keeps its existing contract.

### Requirement: Automatic discovery progress and timeouts

#### Scenario: Reading a running search
- **WHEN** the marketplace submits the first automatic page
- **THEN** it SHALL show the actual current backend phase and elapsed time, and show the generated subtasks before selection completes. Progress SHALL share the original request without additional model calls.
- **AND** a successful response SHALL replace progress with the verified results. Interrupted or failed streams SHALL support retry. Dismissing the panel SHALL stop client-side consumption.

#### Scenario: Existing clients and administrator settings
- **WHEN** the client omits progress, requests another page or uses manual or direct search
- **THEN** the registry SHALL retain the existing JSON contract.
- **WHEN** there is no saved LLM override or the administrator resets to defaults
- **THEN** each LLM call SHALL default to 60 seconds. Explicit timeouts SHALL survive restart and the embedding default SHALL remain 30 seconds.

### Requirement: Optional hard filters and version details
The service SHALL apply caller constraints before recall and return a fixed version-specific projection with labels, declared metadata, evaluation and download information.

#### Scenario: Mixed capability criteria
- **WHEN** a reader selects a category and a specialty in another category
- **THEN** either match qualifies once, subject to all other constraints and access checks in each mode

#### Scenario: Unknowns and continuations
- **WHEN** a required signal is missing
- **THEN** the version is excluded from that search and missing signals remain null or empty on unconstrained reads
- **WHEN** a reader changes criteria between pages
- **THEN** the continuation is rejected, except for equivalent set order or repetition

#### Scenario: Storage policy
- **WHEN** a package is temporary or storage location disclosure is disabled
- **THEN** the version download API remains available with null obsUri

#### Scenario: Multiple operating system ranges
- **WHEN** market or any task mode selects either or both ranges in `filters.os`
- **THEN** the service SHALL take the union of the selected ranges before recall cutoffs, pagination and version rechecks, preserving all visibility, status and other filters on both branches
- **AND** `supportedOs` SHALL require all selected systems on the nonUniversal branch while retaining all selected universal versions
- **AND** omitting ranges SHALL include unclassified versions, while explicitly selecting both SHALL exclude them
- **AND** both arrays SHALL normalize duplicates and order, treating legacy range strings as singletons for cache keys and continuations
- **AND** null, empty, unknown or non-string items, missing nonUniversal for `supportedOs`, scalar `supportedOs` or all six distinct systems SHALL produce HTTP 400 identifying the field

#### Scenario: Complete system declaration
- **WHEN** the service returns a task result with or without system constraints
- **THEN** `evaluation.supportedOs` SHALL contain the pinned version's entire normalized declaration, including systems not requested
- **AND** an invalid or missing declaration SHALL return an empty list and null coverage and fail explicit coverage filters
