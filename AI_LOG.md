# AI Assistance Log

Tools: Antigravity (Gemini 4 Hydrogen) for code generation; Claude for planning and review.

## Entry 1: Borrower timezone assumption
- When: 4 Dec, design stage
- AI suggestion: Antigravity assumed the `started_at` offset is the borrower's local offset.
- Problem: A server or dialler may send a different offset, so the calling-hours rule could give a wrong result.
- Fix: Added an explicit `borrower_timezone` field; missing or invalid values go to REVIEW.
- Verification: Pending (R1 tests in Step 3).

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

Tools: Antigravity (Gemini 4 Hydrogen) and GitHub Copilot (Agent mode) for code generation; Claude for planning and review.