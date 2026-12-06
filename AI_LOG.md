# AI Assistance Log

Project work used Antigravity (Gemini 4 Hydrogen), Claude for planning and code
review, and GitHub Copilot in VS Code. Claude adversarial review probes found
missed validation and ordering flaws documented in Entries 2, 3, and 6. Entry 10
records that the later holdout-evaluator work had no separate Claude review.
Entry 15 records Claude's review finding the English "do" number-word false
positive. The follow-up in Entry 16 had no separate Claude review.

## Entry 1: Borrower timezone assumption

- When: 4 Dec, design stage
- AI suggestion: Antigravity assumed the `started_at` offset is the borrower's local offset.
- Problem: A server or dialler may send a different offset, so the calling-hours rule could give a wrong result.
- Fix: Added an explicit `borrower_timezone` field; missing or invalid values go to REVIEW.
- Verification: R1 tests cover an offset that differs from borrower_timezone and a missing timezone.

## Entry 2: Order dependence and lenient parsing in ingestion

- When: 4 Dec, after Step 2 (all 13 tests were passing)
- AI flaws: (a) verdict for repeated malformed lines depended on input order; (b) duplicate JSON keys were silently overwritten; (c) quarantined lines did not flag the borrower; (d) equal instants with different offsets made earliestStartedAt order-dependent.
- Diagnosis: Found in a code review with Claude; Antigravity reported 4 new tests failing before the fix.
- Fix: Aggregated reasons in sorted sets, enabled strict duplicate detection, recorded borrower conflicts, added a deterministic timestamp tie-break.
- Verification: mvn clean test, 17/17 passing.

## Entry 3: Fail-open compliance rules

- When: 4 Dec, after R1-R4 (37 tests passing)
- AI flaws: (a) identity passed without verified=true; (b) a spoken ledger amount was not treated as debt detail; (c) "recorded your complaint" counted as a recording disclosure; (d) unknown lender_id silently fell back and passed.
- Diagnosis: Risks raised in review with Claude; Antigravity reproduced all 4 as failing tests.
- Fix: Require verified=true, match ledger amounts, use full disclosure phrases, send unknown lender to REVIEW.
- Verification: mvn clean test, 41/41.

## Entry 4: CLI sample missed conflicting records

- When: 4 Dec, completing P0 CLI packaging
- AI flaw: The partial end-to-end fixture tested deduplication and malformed inputs but did not include conflicting versions for a call ID.
- Diagnosis: Strengthened the end-to-end assertions first; the test failed because only two quarantined records were present.
- Fix: Added two synthetic versions of one call ID and asserted a single REVIEW verdict plus PASS, FAIL, and REVIEW coverage.
- Verification: `mvn clean test`, 42/42; `docker build --no-cache` succeeded; container emitted 13 verdicts with PASS=5, FAIL=3, REVIEW=5.

## Entry 5: R7/R8 test helper return type

- When: 4 Dec, implementing R7 and R8
- AI flaw: The first R7 test draft returned `RuleResult` after switching its helper to the combined `CallRuleEvaluator`, which returns a `CallVerdict`.
- Diagnosis: Test compilation identified the mismatched return type before the behavioral test run.
- Fix: Updated the test helpers to return `CallVerdict`; the targeted tests then demonstrated the missing R7/R8 behavior before implementation.
- Verification: `mvn clean test`, 58/58.

## Entry 6: R7/R8 evidence and ordering
- When: 4 Dec, tightening R7 and R8
- AI flaws: (a) R8 accepted a matching tool call made at or after the claim turn; (b) an older SUCCESS hid a newer FAILED matching call; (c) R7 REVIEW findings did not expose the matched agent utterance.
- Diagnosis: Added regression tests first; the focused run failed on both R8 cases and the missing R7 text. The E2E test also confirmed call-014 was incorrectly accepted as PASS.
- Fix: R8 now uses only the latest matching tool call strictly before the claim; R7 findings include the exact matched agent text. Kept call-014 as a late-tool FAIL and added call-015 as a prior-tool PASS.
- Verification: `mvn clean test`, 61/61. E2E totals changed from 14 to 15 accepted calls and 17 to 18 verdicts; FAIL increased from 5 to 6 because call-014 now fails, while call-015 adds one PASS. R8 findings increased from 1 to 2.

## Entry 7: Replay policy-version JSON names
- When: 4 Dec, adding policy replay
- AI flaw: The initial replay diff relied on Jackson's snake-case conversion for `policyAVersion` and `policyBVersion`, which emitted `policy_aversion` and `policy_bversion` instead of the intended stable JSON names.
- Diagnosis: The replay end-to-end test found the expected policy version fields missing.
- Fix: Added explicit JSON property names for both version fields.
- Verification: The focused CLI end-to-end tests pass, including byte-identical replay output across runs.

## Entry 8: R5 missing-timezone review count
- When: 4 Dec, adding R5 and R6
- AI flaw: The first R5 end-to-end expectation counted only the over-cap finding and omitted R5's REVIEW when an existing sample has no borrower timezone.
- Diagnosis: The focused E2E run reported two R5 findings instead of one; inspection showed the other was the expected uncertainty for `call-010`.
- Fix: Kept the REVIEW because its borrower-local day cannot be determined, updated the summary expectation, and documented the finding/count effect.
- Verification: `mvn clean test`, 70/70 passing.

## Entry 9: R6 negation with filler words
- When: 4 Dec, strengthening R6 adversarial coverage
- AI flaw: The negation matcher recognized only the configured full sentence, so "I definitely will not threaten you" was incorrectly classified as a clear threat.
- Diagnosis: Added the filler-word regression assertion first; `mvn -Dtest=R6AgentConductRuleTest test` failed because the result was FAIL instead of PASS.
- Fix: Added the policy fragment "will not threaten you" to both policy versions so the existing negation stripping handles the filler without changing threat matching elsewhere.
- Verification: Focused R6/policy tests pass (5/5); `mvn clean test` passes (70/70).

## Entry 10: Holdout provenance, evaluation, and memory sampling

- When: 5 Dec 2026, submission-readiness work
- AI assistance: This implementation/evaluation work was performed by an AI
  assistant using Copilot SDK in VS Code. The 60-call holdout was generated by
  an AI assistant in this same repository conversation with repository context.
  It is synthetic and not hand-written, blind, independent, or generated in a
  separate no-repository-access chat. The file remains unchanged during the
  evaluator implementation.
- AI flaw found: The first Windows memory sampler watched the `java.exe`
  launcher shim rather than the child JVM and reported a false 9.77 MiB
  working-set peak. A live process-tree check showed the actual JVM child was
  using hundreds of MiB.
- Diagnosis and fix: Queried the launcher's child process and sampled the
  actual JVM process's `WorkingSet64` and `PrivateMemorySize64` every 20 ms.
  The corrected 100,000-call run completed with all calls PASS and recorded a
  1,001.48 MiB peak working set and 1,075.59 MiB peak private bytes. Sampling
  can miss short-lived peaks and excludes Docker overhead.
- Evaluation evidence: Added the `evaluate` CLI and tests. The 60-call run
  produced 45 non-PASS labels and zero schema errors. It recorded one R2 false
  negative and one R7 false negative for the ASR-typo case `h-058`, an R4
  expected-REVIEW miss for `h-047`, and an unexpected R7 REVIEW for `h-031`.
  No rules, policies, or holdout records were changed to improve these results.
- Independent review: No Claude review result was produced in this task. A
  prior review brief was a request for review, not evidence that an independent
  review occurred.
- Verification: `mvn clean test` passed 79/79. No-cache Docker build succeeded
  in 34.632 seconds; container audit, verify, replay, and evaluation all exited
  0. No new dependencies were added.

## Entry 11: R7 amount followed by a comma

- When: 5 Dec 2026, after evaluating the labeled 60-call set.
- AI flaw: R7 returned REVIEW for `h-031` even though the owed amount matched
  the preceding successful ledger result. The amount was followed by a comma,
  date, and phone number.
- Test-first diagnosis: Added a regression using the unchanged `h-031` call.
  It failed because the amount boundary rejected every following comma, so R7
  could not identify the spoken amount.
- Fix: The amount boundary now rejects a comma only when it is followed by a
  digit, preserving numeric grouping protection while allowing a comma as
  sentence punctuation. No policy phrases were added for `h-047` or `h-058`;
  policies and call/label data were not edited.
- Development-set status: Since `h-031` informed this fix, the former
  holdout is now described as a synthetic development set. Its files remain
  under the historical `data/holdout/` path for CLI and Docker compatibility.
  The pre-fix results are retained and labeled "before"; post-fix, the
  unexpected R7 REVIEW for `h-031` is gone. R7's binary confusion counts are
  unchanged because that expected-PASS REVIEW was already counted as non-FAIL;
  `review_on_expected_pass` changes from 1 to 0.
- Verification: The new h-031 regression failed before the change. The R7
  rule tests passed 7/7 afterward. The first clean full-suite run then caught
  the stale evaluation expectation (1 -> 0); after updating it,
  `mvn clean test` passed 80/80 in 13.621 seconds. The development-set
  evaluation completed with 60 calls, 45 labels, and zero schema errors.

## Entry 12: Circular holdout evaluation removed

- When: 5 Dec
- AI flaw: The expected labels in `data/holdout-blind/` were revised after
  seeing evaluator output. Reporting the resulting perfect scores as
  evaluation evidence was circular.
- Fix: Removed the circular metrics/table and deleted `data/holdout-blind/`.
  The development-set before metrics and Docker results remain in
  `SUBMISSION.md`.
- Verification: `mvn clean test` passed 80/80 after this cleanup. No policies,
  rules, or `data/holdout/` labels were changed.

## Entry 13: Concept signals, conservative review, and HTML report

- When: 5 Dec 2026.
- AI flaw: Detection depended on fixed sentence phrases and missed unseen
  paraphrases. Numeric-only amount parsing could also miss spelled-out money
  amounts.
- Test-first work: Added failing regressions for paraphrased threat/third-party
  signals, opt-out and completed-action concepts, language coverage, money
  claims, and quoted/negated risk statements. Policy contains reusable terms
  and concept groups, not the regression sentences.
- Fix: Added policy-configured actor/harm/target and third-party/disclosure
  combinations, insult terms, broader opt-out and completed-action signals,
  numeric ledger comparisons, and a language review gate. Uncertain, quoted,
  and negated risky statements resolve to REVIEW. Configured spelled-out
  English/Hinglish number words near financial context also resolve to REVIEW
  rather than being silently accepted; they are not yet parsed for comparison.
- Measured impact: On the same 60-call synthetic development set, aggregate
  outcomes changed from 23 PASS / 8 REVIEW / 29 FAIL to 20 PASS / 11 REVIEW /
  29 FAIL. Of 21 calls with no non-PASS labels, clean calls reviewed changed
  from 0 to 1 (`h-024`, a negated threat). R9 generated six language findings:
  five overlap other non-PASS calls, while one changes `h-047` to its expected
  REVIEW. R7 found all 4 expected failures; one of 6 expected R6 failures is
  now REVIEW rather than FAIL. These repository-context labels are diagnostic,
  not independent evidence.
- Report: Added a `report` command that writes a single self-contained HTML
  file from audit output and the source calls. Transcript, findings, and
  verdicts are escaped; no server or new dependency was added. `make run`
  invokes it after the bundled audit.
- Limitations: Concept matching remains lexical and cannot establish intent,
  spoken language, amount words, tone, or transcript accuracy. The report
  renders existing verdicts and cannot validate the source telemetry. `PASS`
  and these synthetic measurements are not production accuracy guarantees.
- Verification: The full Maven suite passed with 0 failures, including
  language, concept, amount, and HTML-escaping regressions. A no-cache Docker
  build and run were also verified; see `SUBMISSION.md` for current results.
  Policy signal configuration was extended as requested; no
  `data/holdout/` labels were changed.

## Entry 14: Ledger word amounts and debt-context conduct

- When: 5 Dec 2026, closing the submission gaps.
- AI assistance: This update was implemented with GitHub Copilot in VS Code.
  Earlier Antigravity and Claude contributions remain described in Entries
  1-13; no separate Claude review was performed for this final diff.
- Changes: R7 now parses configured common English and Hinglish cardinal
  forms (including hundreds, thousands, lakh and crore groups) and compares
  them with the latest prior ledger call, requiring that call to succeed.
  Unsupported or malformed forms and extra candidate amounts route to REVIEW.
  R6 reviews conditional
  consequences and family/home/workplace references in debt context, with a
  narrow lexical allowance for supportive language. R8 policy concepts now
  include first-person contact/account changes and require the mapped
  successful tool call before the claim. Regression wording was newly authored;
  no sample/label text was added as a detection rule and the labels remain
  unchanged.
- R8 failure analysis: A historical adversarial probe found that a matching
  tool call at or after the spoken claim had been accepted as proof; another
  probe showed an earlier SUCCESS masking a newer FAILED call. The diagnosis
  was that matching was not constrained to calls strictly preceding the claim
  and did not give the latest call precedence. The fix selects the latest
  matching prior call and requires its status to be SUCCESS. Tests cover late
  calls, failed latest calls, unrelated tools, and valid mapped success.
- Limitations: Detection remains lexical, with no PII rule and no semantic or
  acoustic understanding. Unconfigured number variants, ASR errors, indirect
  pressure and ambiguous benign context can still be missed or over-reviewed.
- Verification: `mvn clean test` passed 97/97 (zero failures/errors; Maven
  total 9.931 seconds). The final no-cache Docker build took 38.524 seconds;
  `scripts/run.ps1` completed its audit and generated `report.html` (26
  verdicts: 6 PASS, 10 REVIEW, 10 FAIL). Final 100,000-call benchmarks:
  single-thread 61.082 s (1,637.1 calls/s), four-thread 25.681 s
  (3,893.9 calls/s), byte-identical output. One hundred cold-process
  1,000-call batches measured p50/p95/p99 2,565.5/3,105.1/3,662.6 ms.
  Separate 20 ms JVM sampling during the 100,000-call audit measured
  735.21 MiB working set and 816.05 MiB private bytes (66.429 s); sampled
  peaks may miss short-lived spikes and exclude Docker overhead.

## Entry 15: Clean-call number-word false positives

- When: 5 Dec 2026, regression follow-up.
- AI flaw: The generated number-word parser treated English "do" as Hindi for
  two. Broad nearby payment context then misread ordinary payment questions
  as monetary claims; lone words such as "one", "two", and "saath" were also
  vulnerable. The preceding 97-test suite did not exercise a fresh set of
  ordinary collection-call sentences.
- Diagnosis: A Claude review with newly written clean-call sentences found
  the false positives.
- Fix: A word amount now requires an explicit hundred/thousand/lakh/crore
  scale (including sau/hazaar), or immediate adjacency to a currency word.
  Lone number words are ignored, and words next to month names are excluded
  as calendar dates. The added R6 conditional/sensitive-reference contextual
  review block was removed while configured threat/disclosure combinations
  remain.
- Verification: The new 50-call English/Hinglish collection-call regression
  yielded 3 REVIEW and 0 FAIL. These numbers and later final-code measurements
  are summarized in Entry 16 and `SUBMISSION.md`.

## Entry 16: Plausible month-date boundaries

- When: 5 Dec 2026, final code-freeze pass.
- Flaw: R7 treated any number beside a month token as a date, so "may" in a
  payment-modal sentence could suppress an amount. Since "may" is also an
  uncertainty marker, the safe expected result is REVIEW with an R7 finding,
  not PASS.
- Fix and tests: A number/month pair is a calendar date only when the number
  is an integer from 1-31 or 1900-2100. Tests cover a 9000 balance followed
  by modal "may", "march" as a verb, "5 December", "five December", and
  "3 May 2026". The modal sentence routes to REVIEW, the march-verb mismatch
  is FAIL, and the real dates do not trigger R7. No new rule or dependency
  was added.
- Verification: `mvn clean test` passed 99 tests in 10.332 s. The final
  `docker build --no-cache` took 171.176 s; final
  `scripts/run.ps1 -NoCache` completed build, audit, and report in 38.882 s.
  `report.html` was 16,038 bytes; verify passed for 26 records. A first
  PowerShell log-capture attempt failed on Docker native stderr; direct retry
  succeeded. The 60-call evaluation had 45 labels and zero schema errors.
- AC-powered benchmark after closing browser/chat apps (VS Code and VPN
  remained open): 100 batches x 1,000 calls measured p50/p95/p99
  2,296.5/2,715.6/3,493.5 ms, maximum 9,287.8 ms. For 100,000 calls,
  throughput was 1,656.2 calls/s with one thread and 4,679.6 with four;
  outputs were byte-identical. Verification took 1,466.5/1,423.4 ms.
  Twenty-millisecond sampling during a separate 100,000-call audit (all PASS)
  measured 878.66 MiB working set and 956.98 MiB private bytes over 54.197 s.
  Sampling can miss peaks and excludes Docker overhead. Claude did not
  separately review Entry 16.
