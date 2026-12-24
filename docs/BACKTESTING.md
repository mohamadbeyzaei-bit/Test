# Backtesting foundation

## Implemented execution contract

`BacktestEngine` is a deterministic, long-only, single-instrument execution
simulator. A strategy receives only candles closed through the current decision
bar. A BUY or SELL signal is scheduled for the next bar's open; it cannot fill
on the bar that generated the signal.

The engine supports:
- Decimal cash, prices, fees and quantities.
- Configurable buy/sell fee rates and slippage in basis points.
- Maximum cash exposure fraction; no leverage or short selling.
- Bar-level buy/sell availability flags for suspensions and one-sided markets.
- Optional lower/upper price limits; slippage-adjusted executions outside the
  permitted band are skipped.
- Closed round-trip trades, mark-to-market open positions, equity curve,
  total return, maximum drawdown and skipped-order count.

## Explicit limitations — not production-grade research yet

The foundation does **not** yet model:
- Corporate actions, dividends, rights issues, splits or adjusted historical
  prices. The caller must provide a consistent point-in-time price series.
- Partial fills, queue priority, order-book depth, market impact or minimum
  order sizes.
- Exchange-specific daily price-limit changes, tick-size rules, settlement,
  taxes and instrument-specific fees beyond the configured rates.
- Portfolio-level capital allocation across multiple instruments.
- Survivorship-bias-free historical universes or point-in-time fundamentals.
- Walk-forward optimization, out-of-sample experiment orchestration or
  reproducible experiment artifact storage.

A backtest must not be used to claim expected profitability until those gaps
are addressed and dated historical fixtures are independently validated.
The simulator is a verification primitive, not a trading recommendation.
