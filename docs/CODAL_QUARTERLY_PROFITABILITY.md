# Codal quarterly profitability and CAN SLIM C

## Retrieval contract

- Query the Codal disclosure search endpoint for the selected symbol with `LetterType=6`, `Childs=false` and ascending page numbers.
- Read at most 20 search pages and stop after finding nine distinct quarter-end filings. Nine source statements are needed to calculate eight standalone quarters: the oldest report is the cumulative baseline for the first displayed quarter.
- The period is taken from the Jalali date after "منتهی به" in the filing title, never from publication date. Only Jalali quarter ends in months 03, 06, 09 and 12 are currently recognized.
- For each filing, read the income-statement sheet (`sheetId=1`) through the existing validated Codal document client.
- Extract cumulative revenue, operating profit, net profit, reported EPS, weighted-average shares and the statement amount unit when present.

## Quarter calculations

- Q1 standalone amounts equal the Q1 cumulative amount.
- Q2, Q3 and Q4 standalone revenue / operating profit / net profit are current cumulative amount minus the previous cumulative period, only when both statements disclose the same explicit unit.
- Cumulative EPS is not subtracted. For Q2-Q4, standalone EPS is calculated from standalone net profit divided by the derived quarter weighted-average share count. The latter is calculated from the cumulative weighted-average share counts: `currentAverage × quarterNumber − previousAverage × (quarterNumber − 1)`. The statement unit is converted to Rial before computing EPS.
- Missing prior periods, unit changes, absent share counts, non-positive share counts and absent source values remain unknown; they are not replaced with zero or estimated.
- The UI displays the latest eight standalone quarters. The extra oldest filing is retained only as a cumulative baseline.

## CAN SLIM boundary

The current implementation evaluates only the quarterly earnings-growth component (C). It compares the latest standalone EPS with the same quarter one year earlier. The C threshold passes at growth of 25% or more when both comparable standalone EPS values can be calculated; eight consecutive quarters are not a prerequisite for this criterion. Eight displayed quarters provide trend context, while the additional oldest filing is a cumulative baseline. Missing or non-comparable values remain unknown. This does not claim that the full CAN SLIM framework has passed.

## Verification

The JVM tests use deterministic Codal search pages and statement-sheet fixtures. They cover pagination, eight-quarter retrieval plus the baseline report, Persian date digits, period filtering, cumulative-to-quarter conversion, weighted-average-share EPS derivation, growth comparisons, unit changes and missing data. These tests do not establish live Codal availability; a separate live/device smoke test is required.
