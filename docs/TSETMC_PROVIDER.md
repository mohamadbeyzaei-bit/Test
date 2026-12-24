# TSETMC provider integration

## Scope
The adapter layer includes endpoint construction, a guarded raw HTTP boundary,
a concrete bounded `HttpURLConnection` transport, and strict parsers/providers
for instrument search, instrument metadata, closing-price information, daily
candles, client-type snapshots/history, trading status, and raw best-limits
updates. The Android application module now instantiates the shared guarded
client through `TsetmcAndroidGateway`; this wiring is not proof of live
upstream availability or correct market-data interpretation.

## Routes under evaluation
Base URL: `https://cdn.tsetmc.com/api/`

| Capability | Route |
|---|---|
| Symbol search | `Instrument/GetInstrumentSearch/{query}` |
| Instrument metadata and fundamentals | `Instrument/GetInstrumentInfo/{insCode}` |
| Instrument identity and sector | `Instrument/GetInstrumentIdentity/{insCode}` |
| Latest closing/last price and trading state | `ClosingPrice/GetClosingPriceInfo/{insCode}` |
| Daily chart history | `ClosingPrice/GetChartData/{insCode}/D` |
| Detailed trade tape for intraday OHLCV | `Trade/GetTradeHistory/{insCode}/{yyyyMMdd}/false` |
| Daily closing history | `ClosingPrice/GetClosingPriceDailyList/{insCode}/0` |
| Real/legal client snapshot | `ClientType/GetClientType/{insCode}/1/0` |
| Real/legal client history | `ClientType/GetClientTypeHistory/{insCode}` |
| Best limits | `BestLimits/{insCode}` |
| Historical best-limits updates | `BestLimits/{insCode}/{yyyyMMdd}` |
| Instrument state by day | `MarketData/GetInstrumentState/{insCode}/{yyyyMMdd}` |

Routes and schemas are provisional community-maintained references. A route
being implemented does not guarantee that the upstream service is available.

## Transport behavior
`TsetmcUrlConnectionTransport` performs blocking HTTPS GET requests with
explicit connect/read timeouts, browser-like User-Agent, JSON Accept header,
identity encoding, redirect following disabled, bounded response reads, and
capture time. It preserves HTTP status and content type for `TsetmcRawClient`
to classify. Run it on an IO/background dispatcher, never the Android main
thread. The raw client independently restricts requests to the TSETMC CDN API
host and route prefix.

The Android application module (`:androidApp`) now creates a
`TsetmcAndroidGateway` in its application activity. The gateway dispatches
blocking transport work to a bounded worker pool and posts results to the main
thread. It reuses the tested `:core:data` implementation; it does not create
a second, weaker HTTP path. The Hunter screen now consumes market-watch, daily candles, client-type history,
and batched intraday candles. Remaining Bourse screens and several secondary
feeds still require end-to-end UI wiring and acceptance tests.

## Data interpretation and safety
- In client-type history, `I` denotes حقیقی and `N` denotes حقوقی. Net value
  is buy value minus sell value and remains signed.
- Missing, invalid, stale and actual zero values remain distinct.
- Instrument identity is checked before mapping provider data.
- Daily OHLCV rows are unadjusted. Trading-halt placeholders and corporate
  actions must be handled before return calculations.
- Best-limits rows are raw updates, not a trusted order-book snapshot. The
  feed currently has no verified monotonic sequence or baseline marker;
  do not infer queue depth or feed it to the sequence-aware reducer.
- Provider adapters do not alter Hunter/Aper scoring or ranking.

## Production acceptance gates
1. Build and archive the Android debug APK in CI; keep the JVM test suite and Android lint green.
2. Connect required app screens to typed TSETMC providers; do not expose raw
   unvalidated payloads as market values.
3. Run dated smoke tests (including detailed trade history for intraday bars) from the intended deployment network and record HTTP
   status, content type, response size, and capture time for each required feed.
4. Save sanitized real response fixtures and test parsers against them.
5. Verify field semantics, event timestamps, freshness, halt behavior and
   corporate-action adjustments.
6. If the CDN geo-blocks the deployment network, use a controlled server-side
   relay. Keep relay credentials server-side, never in the APK.

Until all gates pass, the app must not label TSETMC data as live or complete.
