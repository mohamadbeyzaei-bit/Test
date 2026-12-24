# Sarmayehyar NEW

A clean, modular rebuild of the **Bourse** home screen of Sarmayehyar.

## Scope

Included:
- Iranian stock-market overview
- Stock Hunter and Aper
- Market data and data-quality controls
- Technical, money-flow, fundamental, industry and market-regime analysis
- Risk, exit assessment and portfolio decision support
- Point-in-time next-open backtest engine (foundation; full market realism and out-of-sample validation pending)
- Persian RTL Android-first interface

Explicitly excluded for now:
- Keyhan
- All other legacy pages and unrelated sections

## Engineering principles

1. Never treat missing or stale data as a real zero.
2. Every market value must carry source, timestamp and quality/freshness metadata.
3. Keep data acquisition, normalization, indicators, scoring, strategy and UI separate.
4. Preserve baseline strategy behavior; new models run in shadow/experimental mode until validated.
5. No look-ahead bias; include fees, slippage, suspensions, price limits and realistic execution assumptions in backtests.
6. Do not claim predictive accuracy without out-of-sample evidence.
7. No secrets or API credentials in source control.
8. Each phase must pass tests before the next phase is considered complete.

## Roadmap

- [ ] P0 — Architecture, repository conventions, CI and test foundation
- [ ] P1 — Market-data contracts, adapters, normalization and freshness
- [ ] P2 — Technical-analysis engine
- [ ] P3 — Money-flow and ownership analytics
- [ ] P4 — Fundamental-data engine and filings (Codal contract boundary implemented; live adapter pending)
- [ ] P5 — Market regime, industry strength and macro context
- [ ] P6 — Risk, exit assessment and position sizing
- [ ] P7 — Explainable decision/ranking engine
- [ ] P8 — Backtesting, walk-forward and out-of-sample validation
- [ ] P9 — Bourse-only UI integration and Android packaging

## Status

Active development on `rebuild/bourse-only`. Implemented capabilities and remaining release gates are tracked in the roadmap and `docs/QUALITY_GATES.md`. No legacy application pages are imported.
