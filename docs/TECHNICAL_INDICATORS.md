# Technical indicator engine

The domain exposes deterministic, pure calculations for ordered historical data:

- EMA uses an initial simple-average seed and exponential smoothing.
- RSI uses Wilder smoothing and returns a bounded 0–100 oscillator.
- MACD uses the conventional fast/slow EMA line and EMA signal line, returning the histogram.
- Bollinger Bands use population standard deviation over the requested close window.
- ATR uses Wilder smoothing and requires one prior close beyond the requested period.
- OBV accumulates volume according to close-to-close direction, with unchanged closes contributing zero.
- VWAP uses volume-weighted typical price over the most recent candle window.

Inputs are oldest-to-newest. Insufficient, non-finite, non-positive, or structurally inconsistent inputs return unavailable (null), never a fabricated zero. OBV requires matching close and volume arrays; VWAP rejects mixed instruments, mixed intervals, overlapping candles, and windows with no traded volume.

These are foundational calculations only. Hunter now displays RSI-14, EMA-20 and VWAP-20 as supplemental diagnostics for each independently fetched intraday interval when the available candle count satisfies each indicator's warm-up requirement. They do not affect Hunter weights, score or candidate selection. For the requested 3-hour/3-session and 1-hour/2-session windows, long-period indicators may legitimately remain unavailable because there are too few bars; the UI must show that rather than fabricate values. Existing Hunter scoring remains unchanged pending parity review and out-of-sample validation.
