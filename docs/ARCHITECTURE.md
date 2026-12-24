# Architecture — Bourse-only

## Product boundary
The application contains one product surface for now: the Bourse home screen. Keyhan and all other legacy pages are out of scope and must not be copied into this repository.

## Runtime direction
Android-first application. Keep the presentation layer thin and isolate market logic in testable modules. The initial implementation must not depend on a live data provider to run unit tests.

## Logical modules
- **presentation** — Persian RTL screens, navigation limited to Bourse workflows, view state.
- **application** — use cases/orchestration; no provider-specific parsing.
- **domain** — market entities, value objects, data-quality rules, indicators, scoring contracts and risk rules.
- **data** — provider adapters, parsers, normalization, cache and repositories.
- **analytics** — technical, money-flow, fundamental, market-regime and risk calculations.
- **backtest** — point-in-time datasets, execution simulator, metrics and experiment reports.

These are logical boundaries first; physical Gradle/module separation may be introduced when it reduces coupling rather than adding ceremony.

## Data contract
Every observation should expose:
- instrument identifier
- value and unit
- event time and received time
- source/provider
- validity/freshness state
- optional reason when unavailable

Unavailable, stale, malformed and zero are distinct states. Never coerce unavailable data to zero.

## Strategy safety
- Existing Hunter/Aper rules are baseline references, not silently replaceable behavior.
- Experimental scores are isolated from production ranking until validation and explicit acceptance.
- Exit assessment and retail-ownership analytics remain independent of Hunter ranking unless a separately approved design says otherwise.
- All scoring components must expose inputs and an explanation.

## Testing layers
- deterministic unit tests for calculations
- contract tests for provider adapters using fixtures
- integration tests for repository/use-case flows
- backtest regression tests with fixed datasets
- UI smoke tests for the Bourse screen
