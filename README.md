# Diecast Garage

A personal Android app for a 1:64 die-cast collection (Hot Wheels, Matchbox, Maisto and others).
Photograph one or more cars; Claude identifies each one; you confirm, edit or skip each car; it goes into a
"virtual garage" stored on the phone. On demand, Claude estimates what the garage is worth from public sales data.

## How identification works

1. The photo is turned upright, scaled to 1568 px on the long side and sent to **Claude Sonnet 5.5**, which
   returns JSON listing every car: brand, casting name, series, year, colour, notes, a confidence
   (`high` / `medium` / `low` / `unidentified`) and a box around the car.
2. Every car Sonnet marks `low` or `unidentified` is cropped out of the full-resolution photo and sent to
   **Claude Opus 5.5** with Sonnet's guess as a hint. Opus's answer replaces Sonnet's when it is at least as
   confident. If Sonnet finds no cars at all, or its answer is unusable, Opus scans the whole photo.
   This step can be turned off in Settings.
3. Each car is shown on its own screen, with Skip and Add pinned at the bottom (crop, confidence, who identified it, editable fields):
   **Add to garage**, **Skip** or **Stop**.

Requests also turn on Anthropic's server-side refusal fallback (`fallbacks: "default"`), so a request a safety
classifier declines is retried automatically on another model.

**Cost (your Anthropic account):** about $0.01–0.03 per photo with Sonnet, plus about $0.02–0.04 for each
car sent to Opus. The app shows an estimate after each scan.

## The garage

Grid of cards with the cropped photo, model, brand, year, series, colour and notes. Search box (matches
any of those fields), brand filter chips, tap a card to edit or delete it. Everything (database and photos)
is in the app's private storage. Uninstalling the app deletes it.

## Garage value

Tap **Update values** in the summary card above the grid. The app values every car that is new, was edited,
or was last valued more than 90 days ago, assuming each car is **loose and in very good condition**, in USD.
Nothing is valued automatically when you add a car, so you control when you spend money. A confirmation shows
how many cars will be valued and a rough cost before anything is sent.

1. **Quick estimate** for each car with Claude Sonnet 5.5, from the saved identification only (no photo),
   25 cars per request: about **$0.002 per car**. Claude also flags cars that might be worth more
   (Treasure Hunts, Super Treasure Hunts, Red Line Club and other premium releases, early Redlines, rare versions).
2. **Web check** for flagged cars and any car estimated at or above a threshold ($5 by default):
   Claude uses Anthropic's web search tool to look up recent sold prices (eBay sold listings, hobbyDB,
   collector price guides) and returns a low–high range with the pages it used: about **$0.05–0.10 per car**.

For a 200-car garage where about 30 cars get the web check, a full run costs roughly $2–4. Later runs only
cover new, edited or stale cars. **Re-value all** refreshes everything except values you set yourself.

The summary card shows the total range, how many cars are valued and when. Each card shows its range
(`est.` = quick estimate, `sales` = web check, `set by you` = manual). Sort by value from the sort menu.
Open a car to see the note and source links, or to type your own value. Values you type are never overwritten.
Editing a car's identification marks it for re-valuing.

In **Settings → Valuation** you can turn the web check off (estimates only) or change the threshold ($3–$20).

Caveats: version matters (the same casting can be $1 or $30 depending on colour, wheels or Treasure Hunt status),
so values are only as good as the identification and notes. Very common or obscure cars may have few sales,
giving a wide range or an estimate only. Treat the total as a guide, not an appraisal.

## Getting a Claude API key

The app calls the Claude API with your own key, and you pay Anthropic per scan. A Claude.ai subscription
(Free, Pro or Max) does **not** include API access: the API is billed separately, as prepaid credit.

1. **Create a Console account.** Go to <https://console.anthropic.com> and sign up (or sign in with Google).
   This is the Claude Developer Platform, separate from the claude.ai chat app, though you can use the same email.
2. **Add credit.** Open **Settings → Billing** and buy credit (the minimum purchase is small, e.g. $5).
   At roughly $0.01–0.07 per photo, $5 covers well over a hundred scans. Leave auto-reload off if you
   want a hard cap; when the credit runs out, scans fail with a billing error until you top up.
3. **Optional: set a spend limit.** Under **Settings → Limits** you can set a monthly spend limit for the
   organization, so a bug or a lot of scanning can't run up a bill.
4. **Create the key.** Open **Settings → API keys → Create key**, name it e.g. `diecast-garage-phone`, and copy it.
   It starts with `sk-ant-` and is shown **only once**. If you lose it, create a new one.
5. **Put it in the app.** On the phone open Diecast Garage → gear icon (**Settings**) → paste the key →
   **Save key**. The settings screen then shows only the last 4 characters.

Good practice:
- Paste the key only into the app. Don't email it, put it in chat, or commit it to a repository.
- The app stores it with EncryptedSharedPreferences (Android Keystore) and sends it only to `api.anthropic.com`.
- If the key leaks or the phone is lost, delete the key in the Console (**Settings → API keys**) and create a new one.
- To see what scans cost, check **Usage** and **Cost** in the Console. The app also shows an estimate after each scan.

Without a key, **Demo scan** uses a canned answer so you can try the confirm/save flow for free.

## Install on the phone

You need a debug APK (Android 8.0 or newer). APKs are not committed to this repository: build one
(see **Build** below, output `app/build/outputs/apk/debug/app-debug.apk`) or use the copy saved as
`DiecastGarage-debug.apk` in the project folder on the build PC.

**Option A: copy the file**
1. Copy `DiecastGarage-debug.apk` to the phone (USB cable, Google Drive, or email it to yourself).
2. Open it on the phone from Files / Downloads.
3. When Android asks, allow "Install unknown apps" for that app (Files, Drive or Chrome), then tap **Install**.
   Play Protect may warn that the app is from an unknown developer; choose **Install anyway**.

**Option B: USB with adb**
1. On the phone: Settings → About phone → tap **Build number** 7 times, then Settings → System →
   Developer options → turn on **USB debugging**.
2. Connect the cable, accept the "Allow USB debugging" prompt on the phone, then on the PC:
   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r C:\Claude\DiecastGarage\DiecastGarage-debug.apk
   ```

Updating later: install the new APK over the old one (same signing key on this PC keeps the garage data).

## Tips for good scans

- Plain, contrasting background, cars side by side and not touching, shot from above at an angle.
- Carded cars: get the card front in focus. The card text helps with series and year.
- For a stubborn car, photograph its base (casting name and year are often printed there).

## Build

```powershell
$env:JAVA_HOME = "C:\Program Files\jdk-23.0.2"
.\gradlew.bat assembleDebug testDebugUnitTest
```
Gradle 8.10.2, AGP 8.7.3, Kotlin 2.0.21, compileSdk 35, minSdk 26. Main libraries: Anthropic Java SDK 3.17.0,
Jetpack Compose (Material 3), Room, androidx.security-crypto, Coil.

`CarIdentifierTest` and `GarageValuerTest` run the real SDK against a local fake API (OkHttp MockWebServer) with
canned replies. They check the Sonnet → Opus flow, the estimate → web-check flow (including a paused search turn
and cited sources), the request shapes and the cost estimates without a key. The Room schemas are exported
to `app/schemas` (v2 adds the value columns; existing garages are migrated in place).

## Code map

- `scan/CarIdentifier.kt`: prompts, JSON schema, the Sonnet → Opus logic, cost estimate.
- `valuation/GarageValuer.kt`: quick estimates in batches, then web-search checks; sources and cost.
- `scan/PhotoTools.kt`: EXIF rotation, scaling, cropping, saving crops.
- `data/Car.kt`: Room database. `data/SettingsStore.kt`: encrypted key storage.
- `MainViewModel.kt`: scan / review state. `ui/`: Compose screens and dialogs.
