# Accuracy → Native Kotlin integration

This repository combines the Native Android platform from Sarmayehyar-NEW with the auditable evaluation rules from Sarmayehyar-Accuracy.

## Native implementation added

- `AccuracySignalEvaluator` is a pure Kotlin domain engine; it does not depend on Android, network access, a server, or UI state.
- It evaluates only explicitly supplied daily OHLC observations.
- A candle touching both take-profit and stop-loss is marked ambiguous; daily data is never used to invent intraday ordering.
- Missing prices remain pending; expired signals are not silently counted as losses.
- IRR and IRT prices are never mixed.
- Observations before the signal date are ignored.
- Duplicate signal IDs and duplicate symbol/date observations are rejected.
- Win rate uses only decided wins and losses; pending, ambiguous, and expired records remain separate.

## Existing Native platform

The Android app, TSETMC/Codal gateways, Hunter, Aper, market screens, portfolio screens, domain indicators and data providers are sourced from the NEW full-platform branch. Accuracy's evaluation engine is now available in the shared Kotlin domain module for integration with signal capture and persistence.

## Remaining integration work

The current change adds the deterministic Kotlin evaluation engine and tests. It does **not** claim that Accuracy's full local ledger UI, JSON backup/restore, automatic signal capture for every strategy, or all legacy web screens have already been ported. Those require wiring the evaluator to the app's signal lifecycle and adding persistent local storage plus Compose screens. The original repositories remain read-only.
