# Codal API integration

The integration uses the public endpoints observed on Codal's own search service. These are reverse-engineered web endpoints, not a versioned public developer API; response fields and access policy can change.

## Search and reference data

- Filing search: `https://search.codal.ir/api/search/v2/q`
- Company catalog: `https://search.codal.ir/api/search/v1/companies`
- Disclosure categories: `https://search.codal.ir/api/search/v1/categories`
- Industry groups: `https://search.codal.ir/api/search/v1/IndustryGroup`
- Auditors: `https://search.codal.ir/api/search/v1/auditors`
- Financial years: `https://search.codal.ir/api/search/v1/financialYears?Symbol={symbol}`

All search-service requests send `Accept: application/json`. The client validates the exact HTTPS host and endpoint allowlist, limits response size, serializes requests, and opens a cooldown after HTTP 429. Do not retry rate-limit responses aggressively.

## Filing documents

A search result's `Url` or `LetterSerial` is used to resolve:
- HTML/report page: `https://www.codal.ir/Reports/Decision.aspx?LetterSerial={serial}`
- PDF: `https://www.codal.ir/DownloadFile.aspx?hs={serial}&ft=1005&let={letterType}`
- Excel: `https://excel.codal.ir/service/Excel/GetAll/{serial}/0`
- Attachments: `https://www.codal.ir/Reports/Attachment.aspx?LetterSerial={serial}`

The URL builder encodes opaque serials and rejects blank, whitespace-containing, or control-character input. Document HTML and sheet payloads are handled separately from search JSON. Excel may be HTML-wrapped for newer reports and binary for older reports; do not assume one workbook encoding.

## Operational constraints

- Codal may return XML when JSON content negotiation is missing or ignored.
- Search endpoints may return HTTP 429; a cooldown is safer than immediate retries.
- Some networks outside Iran may not reach Codal. A network failure is not an empty result.
- Cache reference catalogs for longer than filing search results; avoid repeatedly downloading the company catalog.
- Live Codal access is not part of deterministic CI tests. Tests use captured-shape fixtures and fake transports.
- The current Android gateway runs requests on a worker thread and posts callbacks to the main thread.
