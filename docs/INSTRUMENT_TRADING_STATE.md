# Instrument halt and no-trade classification

The domain distinguishes exchange event timestamps from local observation timestamps.

- `HALTED` requires a verified explicit provider status and a fresh status observation.
- `NO_TRADES` means a fresh activity metric explicitly reports zero trade count or zero traded volume. It is not proof of an official halt.
- `TRADING` requires positive reported activity and no contradictory metric.
- `STALE`, `INSUFFICIENT_DATA`, `INACTIVE_OR_UNKNOWN`, and `INCONSISTENT` preserve uncertainty instead of manufacturing zeroes.
- `eventTime` is the last exchange activity event when supplied.
- `activityObservedAt` is the local receipt/observation time for current activity metrics.
- `statusObservedAt` is the local receipt/observation time for provider status.
- Receipt timestamps are never copied into `eventTime`.
- Future timestamps and contradictory positive-count/zero-volume evidence are inconsistent.
- The classifier is pure domain logic; callers provide assessment time and freshness threshold.

## TSETMC adapter

`TsetmcTradingStatusProvider` reads the already catalogued
`ClosingPrice/GetClosingPriceInfo/{insCode}` response and returns a separate
provider-neutral trading assessment. It does not force a missing last-trade
timestamp into a price snapshot and does not invent an exchange event time.
The current activity count is freshness-checked using the response receipt
time, kept separately as `activityObservedAt`.

The parser preserves both `cEtaval` and `cEtavalTitle`. The intentionally
narrow mapper recognizes only matching pairs `A` + `مجاز` as ACTIVE and
`IS` + `ممنوع-متوقف` as HALTED, based on captured community endpoint
examples. Code/title disagreement, missing fields, and all other codes remain
UNKNOWN. This is not a complete official status dictionary.

When a status field is present, response receipt time is recorded as
`statusObservedAt`. It marks when this client observed the status, not when
the exchange changed it. Last-trade date/time remains independent and may be
absent for a halted instrument. The adapter still requires at least one usable
price field because it reuses the strict closing-price response parser.

No live TSETMC connectivity is claimed.

## Status-code evidence and limits

- `A ` / `مجاز`: https://github.com/BabakEslami/tse-market-data/blob/main/examples/GetClosingPriceInfo.json
- `IS` / `ممنوع-متوقف`: https://github.com/BabakEslami/tse-market-data/blob/main/ENDPOINTS.md

These are community-maintained endpoint examples, not an official complete
TSETMC status dictionary. No live endpoint verification is claimed.
