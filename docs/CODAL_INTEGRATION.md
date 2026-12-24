# Codal integration boundary

## Status

C0 provider-neutral contracts and C1 search adapter are implemented. The search
adapter targets the observed Codal v2/q endpoint and explicitly requests JSON.
The endpoint is undocumented and can change; this is not an official API or a
claim of live connectivity.

## Search adapter

- Endpoint: `https://search.codal.ir/api/search/v2/q`
- Sends `Accept: application/json` and a browser-like User-Agent.
- Supports symbol, page, letter type, and Jalali date range filters.
- Parses `Letters` strictly. A malformed row invalidates the response rather
  than being silently dropped.
- Persian and Arabic digits in publication dates are normalized to ASCII.
- A successful empty `Letters` array remains distinct from transport failure.
- Only the exact HTTPS search host and v2/q route are allowed.
- Requests are serialized, paced, and a 429 response opens a local cooldown.

## Filing sheet retrieval

- Filing URLs are accepted only on HTTPS `codal.ir` hosts and subdomains.
- `CodalDocumentUrl.sheet` adds or replaces the `sheetId` query parameter
  after validating the report URL.
- `CodalDocumentClient` enforces response-size limits and classifies HTTP,
  timeout, and transport failures.
- `CodalStatementSheetParser` extracts the balanced JavaScript
  `var datasource = {...}` object, parses the requested sheet's
  `tables[].cells[]`, and preserves row/column coordinates and raw cell text.
- Numeric extraction is label-driven. Persian/Arabic digits, separators,
  decimal values, Unicode minus, and parenthesized negatives are normalized.
- Missing labels or nonnumeric cells remain null; they are never converted to
  zero. No assumptions are made about units, currency, audit status or periods.
- The parser is covered by offline fixtures. A live Codal response fixture is
  still required before claiming production compatibility.

The Android gateway supplies the concrete HTTPS transport and runs requests
away from the UI thread. Redirect destinations are checked at every hop. No
credentials or proxy secrets belong in the APK.

## Verification limitation

The current development environment has not established a reliable live
response from Codal. Endpoint fields and the embedded datasource shape are
based on inspected application behavior and deterministic offline fixtures,
not a dated smoke test against Codal. Before enabling automatic statement
analytics in production, run a one-request smoke test from the intended
Iran-based deployment network and compare sanitized real responses.

## Data-quality boundaries

Financial statement parsing remains separate from ratio calculations. Missing
statement lines, periods, units or audit metadata must never be treated as
zero. Codal-derived analytics remain independent of Hunter/Aper weights and
ranking. Accuracy is a read-only reference; all changes belong in
Sarmayehyar-NEW.
