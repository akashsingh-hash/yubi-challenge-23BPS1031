# AI Assistance Log

Tools: Antigravity (Gemini 4 Hydrogen) for code generation; Claude for planning and review.

## Entry 1: Borrower timezone assumption
- When: 4 Dec, design stage
- AI suggestion: Antigravity assumed the `started_at` offset is the borrower's local offset.
- Problem: A server or dialler may send a different offset, so the calling-hours rule could give a wrong result.
- Fix: Added an explicit `borrower_timezone` field; missing or invalid values go to REVIEW.
- Verification: Pending (R1 tests in Step 3).