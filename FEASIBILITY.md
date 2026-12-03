# Diecast Garage: feasibility and proposed approach

> **Decision (2026-12-03):** the user chose Claude Sonnet 5.5 as the default, with cars Sonnet cannot identify (or rates low confidence) re-checked automatically by Claude Opus 5.5. See README.md for the built app.

**Short answer: yes, this is feasible as a personal app.** The hard part is identifying the cars. Of the three options, a vision LLM (Claude) is the only one that can find several cars in one photo *and* name the casting, brand and colour in one step. The camera, garage list, search and delete parts are routine Android work.

## Identification options compared

| | A. Claude vision API (recommended) | B. Google Lens / reverse image search | C. ML Kit on-device detection + per-crop ID |
|---|---|---|---|
| What it does | One call per photo returns JSON for every car: brand, casting name, likely series/year, colour, confidence, bounding box | Finds web pages with similar images; you guess the name from page titles | Free on-device boxes around "objects"; still needs A or B to name each crop |
| Multi-car photos | Yes, natively (one call) | No: one image at a time; would need cropping first | Boxes only; the default model tracks at most 5 objects |
| Accuracy on 1:64 castings | Good for brand + casting name on well-known castings (it knows the Hot Wheels / Matchbox / Maisto catalogues and reads base or card text when visible); series/year is a best guess with a confidence; can be wrong on rare or obscure variants, hence the confirm/edit step | Hit-and-miss: works for popular carded cars with eBay listings, weak for loose cars; results are unstructured | Detection is OK on a plain background, poor on cluttered shelves; adds no identification on its own |
| Public API? | Yes (Anthropic API) | **No public Google Lens API.** Closest: Google Cloud Vision "web detection" (needs a Google Cloud project with billing) or third-party scrapers like SerpApi (paid monthly plan) | Yes, free, works offline |
| Cost per scan | Claude Opus 5.5 (best accuracy): about **$0.03 to $0.06** per photo (about 3K input tokens for the image and prompt at $4/M, plus 1 to 2K output tokens at $20/M). Claude Sonnet 5.5: about half that. Claude Haiku 5.5: well under $0.01 but less accurate. 100 scans on Opus is roughly $3 to $6 | Cloud Vision: about $0.0035 per image after 1,000 free per month; SerpApi: from about $75/month | Free |
| Key needed | Anthropic API key (prepaid credit at console.anthropic.com, separate from a Claude.ai subscription) | Google Cloud key with billing, or a SerpApi key | None |

## Recommendation

**Option A, Claude vision, with Claude Opus 5.5 as the default model** (switchable to Sonnet 5.5 or Haiku 5.5 in Settings if you want cheaper scans).

- One photo leads to one API call. Claude returns a list of cars, each with brand, casting/model name, series, year, colour, notes, a confidence level and an approximate box. The app crops each car from the photo using the box (with padding), then shows a confirm dialog per car: **Accept / Edit / Skip**.
- The API key is typed into the app's Settings screen and stored only on the phone (encrypted with the Android Keystore). It never goes through this chat or any server other than Anthropic's API.
- ML Kit is not needed: Claude's boxes are good enough for thumbnail crops, and you see each crop before it is saved. I can add ML Kit later if crops come out poorly.
- Optional later: a "look it up online" toggle that lets Claude use Anthropic's web-search tool for series/year details (about $0.01 extra per search plus tokens). Off by default.

## App plan (Kotlin, no publishing)

- Folder `C:\Claude\DiecastGarage`, same toolchain as the GoComics reader (Gradle 8.10.2, AGP 8.7.3, Kotlin 2.0.21, SDK 35, minSdk 26).
- Photo: the system camera (or pick from the gallery), downsized to about 1568 px on the long side before upload (keeps cost down without losing detail).
- Identification: the official Anthropic Java SDK (works from Kotlin) with structured JSON output.
- Garage: Room (SQLite) database on the phone; grid of cars with crop thumbnail, model, brand, series and notes; search box; brand filter; tap to edit or delete.
- Deliverable: a debug APK you sideload, plus install steps.

## What I need from you

1. **OK to use the Claude API (a paid service, roughly $0.03 to $0.06 per scan on Opus 5.5)?** Or prefer another option.
2. Later, only if you want me to test identification from the PC: an Anthropic API key set as an environment variable on this PC (never pasted into chat), and a sample photo of a few cars. Without a key I will still build the app and test the flow with a canned sample response; you then type your key into the app's Settings.
