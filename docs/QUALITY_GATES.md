# Quality Gates

A phase is not complete merely because code compiles.

## Required gates
1. Formatting and static checks pass.
2. Unit tests cover normal, boundary, missing, stale and malformed inputs.
3. Provider parsing is tested against saved fixtures; network calls are not required for unit tests.
4. No look-ahead leakage in analytics or backtest data access.
5. Backtests include fees, slippage and realistic execution constraints before any performance claim.
6. New strategy output is compared with the frozen baseline on identical data.
7. UI changes remain within the Bourse-only product boundary.
8. CI result is inspected and reported accurately.

## Reporting
For each phase, report:
- files/modules changed
- behavior added
- tests run and exact result
- known limitations
- next phase

Do not label a feature live, accurate or profitable without evidence.
