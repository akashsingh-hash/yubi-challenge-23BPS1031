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