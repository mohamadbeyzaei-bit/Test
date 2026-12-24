# Codal service inventory (stage C1)

Target branch: `rebuild/bourse-only`  
Reference repository: `Sarmayehyar-Accuracy` (read-only)

## Scope and evidence

This inventory is based on the Codal call sites in the current NEW and Accuracy
web assets and the Kotlin provider code. It distinguishes endpoints observed in
the application from capabilities that still need a real response fixture.
No undocumented endpoint is treated as verified merely because the public
website exists.

## Observed request families

| Family | Observed request | Purpose in the application | Current NEW handling |
|---|---|---|---|
| Disclosure search | `https://search.codal.ir/api/search/v2/q` | Search filings by symbol and page | Routed to `CodalRawClient`; Kotlin parser/adapter exist |
| Statement search | Same search endpoint with `LetterType=6`, `Childs=false`, `PageNumber`, `search=true` | Find annual/interim financial statement filings | Search transport exists; UI still parses the response independently |
| Filing detail / statement sheet | Absolute or relative `Url` returned by search, on `codal.ir` or a subdomain; sheet selection appended as `sheetId=<id>` | Read report page and sheet data | Routed to `CodalDocumentClient`; no normalized Kotlin sheet parser/model yet |
| Public report list | `https://www.codal.ir/ReportList.aspx?search&Symbol=...&LetterType=6&Length=...` | Open Codal's public report list in browser | Link only; not a native data service |
| User-imported workbook | User selects an `.xlsx` file from device storage | Update the fund portfolio report | Local file import; not a Codal API download |

## Existing consumer behavior found in both repositories

- The stock detail screen links to the public report list.
- Profit history searches up to five pages of statement filings, classifies
  periods from Persian report titles, then reads `sheetId=1` and extracts
  net profit from the embedded `datasource.sheets[].tables[].cells[]` structure.
- The latest balance sheet reads `sheetId=0` and extracts total assets.
- Fundamental analysis searches up to three pages for the latest annual filing,
  then requests every sheet ID declared by its `FIELDS` mapping and extracts
  financial line items for ratios.
- Interim analysis searches statement filings and reads `sheetId=1`.
- The accuracy/COSMOS extension also reads recent disclosure titles for news
  sentiment. This is a separate consumer of the general disclosure search.

## Important boundaries

1. The currently observed search route is an undocumented/reverse-engineered
   interface, not a published stable Codal API contract.
2. The report URL and sheet HTML/data format must be captured from a successful
   live response before the Kotlin parser is declared production-ready.
3. No dedicated PDF/XLSX download API was established by the inspected call
   sites. The current workbook flow is a user-selected local file. Do not
   invent a download endpoint.
4. Missing financial cells, periods, units, audit status or comparative
   columns must remain unknown/null; they must never be silently converted to
   zero.
5. Search, filing retrieval, statement parsing and ratio calculation must be
   independently testable. Codal-derived values must not change Hunter/Aper
   ranking weights.
6. All implementation changes belong in Sarmayehyar-NEW. Accuracy is
   read-only and must not receive commits or configuration changes.

## Implementation sequence

- C1 (current): inventory observed request families and compare consumers.
- C2: validate live search contract and Kotlin parser against a sanitized,
  dated fixture; route every search consumer through the Kotlin adapter.
- C3: implement typed filing-detail and sheet retrieval, including URL
  validation, response limits and deterministic fake-transport tests.
- C4: implement normalized financial statement rows with period, unit,
  currency, audit/comparative metadata and filing provenance, only where the
  source actually supplies those fields.
- C5: move profit history, interim analysis and fundamentals to the typed
  repository; preserve existing UI behavior.
- C6: verify with a fresh APK and an on-device search for فولاد before claiming
  end-to-end completion.

## Current verification

The latest known CI run (#146) passed the domain/data compile-and-test job and
Android debug APK assembly. The optional live Codal smoke test timed out from
the GitHub runner before receiving an HTTP response. That is an external
connectivity failure, not proof of a Kotlin parser failure or proof of live
connectivity. Device verification is still required.
