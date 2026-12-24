# Unified market data assembly

## Scope
The data module provides provider-neutral contracts for normalized observations,
historical candles, and daily natural/legal client activity. These are adapter
boundaries, not a claim that every TSETMC feed is currently connected.

## Contract
- Snapshot observations must belong to one instrument and have unique metric names.
- Future or inconsistent receive times are rejected.
- Valid observations outside the configured freshness window retain their values
  and event times but become STALE.
- MISSING, INVALID, and STALE remain distinct; missing is never filled with zero.
- Empty or structurally inconsistent snapshots fail explicitly.

## TSETMC daily-candle adapter
`TsetmcCandleHistoryProvider` implements `CandleHistoryProvider` using the
strict daily parser and raw transport boundary. It accepts ONE_DAY only,
validates InsCode, filters by requested time-window overlap, and propagates
transport/parser failures. Daily history is unadjusted; corporate actions,
halts, and zero placeholders require downstream validation before returns.

## TSETMC closing-price snapshot adapter
`TsetmcMarketSnapshotProvider` maps parsed closingPriceInfo fields into typed
observations. Missing optional fields remain MISSING. A valid provider event
timestamp is required from finalLastDate and lastHEven; it is never fabricated.
Freshness is applied by the shared assembler. This adapter does not prove live
endpoint availability.

## TSETMC client-type history adapter
`TsetmcClientTypeHistoryProvider` implements `ClientTypeHistoryProvider`.
Its date range is inclusive. Natural/legal buy/sell volumes, values and counts
are preserved as typed values; net values are derived as buy value minus sell
value. Empty in-range history is a valid empty success. Malformed payloads,
duplicate dates, instrument mismatches and transport failures remain explicit
failures. This adapter does not calculate retail-flow scores or change
Hunter/Aper weights. Live availability and freshness require deployment smoke
tests.

## TSETMC instrument search adapter
`TsetmcInstrumentSearchProvider` maps the strict `instrumentSearch` parser
into a provider-neutral instrument directory result. Search text is trimmed,
blank queries are rejected before transport, optional ISIN/market labels remain
null when absent, and empty successful results remain distinct from failures.
This adapter is a search boundary only; it does not claim live availability or
perform fuzzy matching/ranking.

## Current limitations
Adapters cover only explicitly parsed and tested schemas. Production live
connectivity, provider field semantics and freshness must be verified in the
deployment environment. The current repository does not yet configure an
Android HTTP stack, background scheduling, retry policy or cache.

## Strategy isolation
This layer does not calculate Hunter, Aper, exit suitability, or retail
ownership scores. It cannot change their weights or rankings.

## TSETMC best-limits raw feed
`TsetmcBestLimitsProvider` fetches and validates the raw `bestLimits` updates
for a requested instrument and retains that instrument identity in the result.
The response receipt timestamp is transport metadata only. The feed is not
presented as a complete order-book snapshot: no verified monotonic sequence or
baseline snapshot is available in this adapter, so it must not be passed to the
sequence-aware order-book reconstructor or used to publish trusted queue depth.
