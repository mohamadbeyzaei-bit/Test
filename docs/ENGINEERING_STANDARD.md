# Engineering Standard

This project adopts safety-critical engineering practices proportionate to a financial decision-support product. It is not represented as NASA-certified or safety-certified software.

## 1. Requirements traceability
Every user-visible capability must have:
- a unique requirement identifier
- rationale and assumptions
- implementation owner/module
- unit, integration and acceptance tests
- known limitations

## 2. Fail-safe behavior
- Missing, stale, invalid and zero values are distinct.
- A failed provider must never silently become a zero or a successful empty response.
- If a required input is unavailable, dependent calculations return an explicit unavailable result.
- UI must show source and last update time for material market data.

## 3. Determinism and numerical integrity
- Use decimal arithmetic for prices, money, fees and accounting quantities.
- Use explicit rounding modes and documented precision at boundaries.
- Indicator implementations must define warm-up periods, null behavior and input ordering.
- Same version + same input snapshot must produce the same output.

## 4. Time and point-in-time correctness
- Store event time and ingestion time separately.
- Use exchange-local trading calendars and explicit time zones.
- Backtests may only consume information available at the simulated decision time.
- Corporate actions, suspensions, price limits and execution constraints must be modeled.

## 5. Change control
- Baseline strategies are immutable reference implementations.
- Experimental algorithms run in shadow mode until reviewed and validated.
- Every material change requires tests and a recorded rationale.
- No production strategy weights are changed implicitly.

## 6. Verification
- Unit, property, contract, integration and regression tests are required as appropriate.
- Test boundary cases, malformed payloads, missing fields, stale data, market holidays and partial sessions.
- Backtest metrics must include costs and out-of-sample evaluation.
- Performance claims require reproducible experiment artifacts.

## 7. Security and operations
- No credentials in source control.
- Least-privilege CI permissions.
- Dependency versions are explicit; dependency updates are reviewed.
- Logs must be structured and must not expose secrets or personal data.
- Provider outages, rate limits and retries must be observable and bounded.

## 8. Release gates
A release cannot be called production-ready until CI, data-provider contracts, security review, operational monitoring, Android smoke tests and backtest validation pass.
