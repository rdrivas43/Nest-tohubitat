# Nest Camera Stream for Hubitat

Stream live video from your Google Nest cameras and doorbells to a **Hubitat Dashboard**, **SharpTools**, or any dashboard that can show a web page.

The Hubitat app talks to Google's Smart Device Management (SDM) API and serves a small WebRTC player page for each camera. Video goes **directly from Google to the browser** showing your dashboard. The hub only handles the short setup handshake, so it adds almost no load.

| | |
|---|---|
| **App version** | 1.6.0 |
| **Driver version** | 1.4.0 |
| **License** | GPL-3.0 |

---

## Contents

1. [Features](#features)
2. [What you need](#what-you-need)
3. [Supported cameras](#supported-cameras)
4. [Step 1 – Google Cloud project](#step-1--google-cloud-project)
5. [Step 2 – Device Access project](#step-2--device-access-project)
6. [Step 3 – Install the code on Hubitat](#step-3--install-the-code-on-hubitat)
7. [Step 4 – Set up the app and sign in to Google](#step-4--set-up-the-app-and-sign-in-to-google)
8. [Step 5 – Add cameras to a Hubitat Dashboard](#step-5--add-cameras-to-a-hubitat-dashboard)
9. [Step 6 – Add cameras to SharpTools](#step-6--add-cameras-to-sharptools)
10. [Other dashboards](#other-dashboards)
11. [Android tablets and kiosk browsers](#android-tablets-and-kiosk-browsers)
12. [Updating](#updating)
13. [Security](#security)
14. [Troubleshooting](#troubleshooting)
15. [Limits and known behaviour](#limits-and-known-behaviour)
16. [Files in this repository](#files-in-this-repository)
17. [Changelog](#changelog)

---

## Features

- Live video (and optional audio) from Nest cameras and doorbells on any dashboard
- One device per camera with ready-made dashboard tile attributes
- Ready-to-paste links for SharpTools Custom Tiles
- Streams pause automatically when the dashboard isn't on screen
- Wired cameras extend their stream seamlessly; battery cameras swap to a fresh stream in the background with no blackout
- "Fill" mode so video covers the tile with no black bars
- Per-camera secret link keys, link regeneration, rate limiting, and a clear warning if Google access expires

## What you need

- A Hubitat Elevation hub (platform 2.3.0 or later)
- A **personal Google account** (Gmail) that is a member of your home in the Google Home app. Google Workspace accounts can't be used with Nest devices.
- Your Nest cameras set up in the **Google Home app**. Legacy Nest accounts must be migrated to a Google account first.
- A one-time **US $5** Google Device Access registration fee
- A public web page for an app home page and privacy policy (free GitHub Pages works – see Step 1, part C)
- About 30 minutes

## Supported cameras

Any camera that offers **WebRTC** streams through the SDM API, including:

- Nest Cam (battery), Nest Cam (wired, 2nd gen), Nest Cam with floodlight
- Nest Doorbell (battery), Nest Doorbell (wired, 2nd gen)
- Older Nest Cam Indoor/Outdoor/IQ cameras **after they have been moved to the Google Home app**

Cameras that only offer RTSP streams (older cameras still in the Nest app) are listed by the app as "RTSP only – not playable". Browsers can't play RTSP.

---

## Step 1 – Google Cloud project

Google's console layout changes from time to time, so labels may differ slightly.

### A. Create the project
1. Go to <https://console.cloud.google.com> and sign in with the Google account that owns your cameras.
2. Click the project picker (top left) → **New Project**. Name it something like `Hubitat Nest` → **Create**.
3. Make sure the new project is selected at the top of the page for every step below.

### B. Enable the Nest API
1. Go to **APIs & Services → Library**.
2. Search for **Smart Device Management API**, open it, and click **Enable**.

### C. Host a home page and privacy policy
Google will not let you publish your sign-in screen (Step 1E) without an app home page and privacy policy link on a domain you control.

The easiest free option is GitHub Pages:
1. Create a public GitHub repository and upload `index.html` and `privacy.html` from this repository. Edit the contact email in `privacy.html` to your own.
2. In the repository go to **Settings → Pages**, set Source to **Deploy from a branch**, branch **main**, folder **/(root)**, and click **Save**.
3. After a minute your pages are at `https://<your-username>.github.io/<repo-name>/` and `.../privacy.html`.

You can also host the two files on any website you own.

### D. Set up the sign-in (consent) screen
1. Open **Google Auth Platform** (older layouts: **APIs & Services → OAuth consent screen**) and click **Get started**.
2. **App name:** anything, e.g. `Nest-Hubitat`. **User support email:** your email.
3. **Audience:** **External**. **Contact email:** your email. Finish.
4. Go to **Branding** and fill in:
   - **Application home page:** your home page link from part C
   - **Application privacy policy link:** your privacy link from part C
   - **Authorized domains:** add `hubitat.com` and the domain of your pages (for GitHub Pages: `<your-username>.github.io`)
   - Click **Save**.

### E. Publish the sign-in screen (important)
1. Go to **Audience** and click **Publish app** → **Confirm**. The status should read **In production**.

> **Why this matters:** while the status is **Testing**, Google ends your connection every **7 days** and you'd have to sign in again each week. In production it stays connected.
>
> If **Publish app** is greyed out, the Branding page is missing the home page or privacy link (hovering over the button shows the reason).
>
> You do **not** need Google's app verification for your own use. You'll just see an "unverified app" warning when you sign in.

If you prefer to stay in Testing for now, go to **Audience → Test users → Add users** and add your own Gmail address, otherwise sign-in is blocked with "Access blocked … has not completed the Google verification process".

### F. Create the OAuth client
1. Go to **Clients** (or **Credentials → Create credentials → OAuth client ID**).
2. **Application type:** **Web application**. Name it anything.
3. Under **Authorized redirect URIs** click **Add URI** and paste exactly:
   ```
   https://cloud.hubitat.com/oauth/stateredirect
   ```
4. Click **Create**. Copy the **Client ID** and **Client Secret** and keep them safe. Google may only show the secret once, so download the JSON if offered.

---

## Step 2 – Device Access project

1. Go to <https://console.nest.google.com/device-access>, accept the terms and pay the one-time **US $5** fee.
2. Click **Create project** and give it a name.
3. When asked for an **OAuth client ID**, paste the **Client ID** from Step 1F.
4. **Events / Pub/Sub:** you can skip or disable this. The app doesn't use it.
5. Open the project and copy the **Project ID** (a long code like `9d7f181e-95b8-...`).

> **Check:** on the project page the **OAuth client ID** row must show the same Client ID you'll enter in Hubitat. If it's empty or different, Google shows **"Can't link to <project name>"** when you sign in. Use the ⋮ menu on that row to add or fix it.

---

## Step 3 – Install the code on Hubitat

### Option A – Hubitat Package Manager
If you use Hubitat Package Manager: **Install → From a URL** and enter:
```
https://raw.githubusercontent.com/rdrivas43/Nest-tohubitat/main/packageManifest.json
```
Then continue at step 5 below (enable OAuth).

### Option B – Manual install
1. **Driver:** in Hubitat go to **Drivers Code → New Driver → Import**, paste:
   ```
   https://raw.githubusercontent.com/rdrivas43/Nest-tohubitat/main/NestCameraStream-Driver.groovy
   ```
   click **Import**, then **Save**.
2. **App:** go to **Apps Code → New App → Import**, paste:
   ```
   https://raw.githubusercontent.com/rdrivas43/Nest-tohubitat/main/NestCameraStream-App.groovy
   ```
   click **Import**, then **Save**.
3. You can also open each `.groovy` file in this repository, copy all of it, and paste it in instead of importing.
4. Install the driver **before** the app – the app creates one device per camera using this driver.
5. **Enable OAuth:** in **Apps Code**, open **Nest Camera Stream**, click **OAuth → Enable OAuth in App → Update**, then **Save**.

---

## Step 4 – Set up the app and sign in to Google

1. Go to **Apps → Add User App → Nest Camera Stream**.
2. **Section 1 – Google credentials:** enter
   - **Device Access Project ID** (Step 2)
   - **OAuth Client ID** and **OAuth Client Secret** (Step 1F)
3. **Section 2 – Authorize:** click **Authorize with Google**.
   - Choose the Google account that owns your cameras.
   - If Google says the app isn't verified, click **Advanced → Go to … (unsafe)**. This is expected for an app you made for yourself.
   - On the Nest permissions screen, **turn on each camera** you want to stream, then allow access.
   - When you see "Connected", close that window and go back to Hubitat.
4. **Section 3 – Cameras:** click **Refresh camera list**, select your cameras, and click **Done**.

The app creates one device per camera, named like **"Front Door Stream"**, using the **Nest Camera Stream** driver.

Each camera device has these attributes:

| Attribute | What it's for |
|---|---|
| `streamTile` | Ready-made tile for a Hubitat Dashboard opened at home (local hub address) |
| `cloudStreamTile` | Ready-made tile for a Hubitat Dashboard opened through the Hubitat cloud / mobile app |
| `localStreamUrl` | Player link on your local network |
| `streamUrl` | Player link through the Hubitat cloud (works anywhere) |
| `sharpToolsUrl` | Cloud link for SharpTools (hides the camera name, fills the tile) |
| `status` | `ok`, `re-authorization needed`, or `not connected` |

---

## Step 5 – Add cameras to a Hubitat Dashboard

1. Check the stream works on its own first: in the app, open a camera's **Local** link in a browser tab. Video should start within a few seconds.
2. Go to **Apps → Hubitat Dashboard**, open your dashboard's settings, tick the new camera devices, and click **Done**.
3. Open the dashboard, click **+** to add a tile:
   - **Device:** the camera device, e.g. "Front Door Stream"
   - **Template:** **Attribute**
   - **Attribute:** `streamTile` (dashboard used at home) or `cloudStreamTile` (dashboard used through the cloud link or mobile app)
4. Click **Add Tile**, then make the tile bigger (for example 4 columns × 2 rows) using its ⋮ / pencil menu.

> Easy Dashboard can't show embedded pages – use a classic Hubitat Dashboard.

---

## Step 6 – Add cameras to SharpTools

SharpTools is an https site, so it must use the **cloud** links.

1. In the Nest Camera Stream app, find section **5. SharpTools** and copy a camera's link (or copy the device's `sharpToolsUrl` attribute).
2. In SharpTools open the menu → **Developer Tools → Custom Tiles → Create URL Tile**.
3. Paste the link, give the tile a name (e.g. "Driveway Camera"), click **Preview** to check the video plays, then **Save**.
4. Repeat for each camera.
5. Open your dashboard → **⋯ → Edit → + → Other → Custom Tile**, pick your camera tiles, then **Done**.
6. Resize each tile: tile **⋯ → Edit → Dimensions** → **Width 4x, Height 2x** works well for Nest's wide-screen video.
7. Click the orange **Save** button. Reload the page to confirm the layout stuck.

---

## Other dashboards

Any dashboard or kiosk app that can show a web page or iframe can use the player links.

Link options you can add to the end of a player link:

| Option | Effect |
|---|---|
| `&fit=cover` | Video fills the whole tile (trims edges) instead of showing black bars |
| `&label=0` | Hides the camera-name overlay |

Tap the 🔇 button in the corner of a tile to turn audio on.

---

## Android tablets and kiosk browsers

Wall-mounted Android tablets running Fully Kiosk Browser (or another kiosk app) work well, with a few settings worth checking.

**Since 1.5.1 the player looks after itself.** Every 5 seconds it checks that new video frames are being drawn on screen (1.5.2+; 1.5.1 only checked that frames were decoded, which missed some Android freezes). If the picture freezes for about 15 seconds, or the stream wasn't renewed in time, it opens a fresh stream on its own and briefly shows **"Video stalled – reconnecting…"**. Older versions could stay frozen on the last frame until the browser was fully closed and reopened.

Recommended Fully Kiosk settings on each tablet (swipe in from the left edge of the screen → **Settings**, or use Fully's Remote Admin page at `http://<tablet-ip>:2323` if it is turned on):

| Setting | Where | Why |
|---|---|---|
| **Autoplay Videos** – on | Web Content Settings | Lets the stream start without a tap |
| **Keep Screen On** – on | Device Management | Stops Android from pausing the page (optional if the screen never sleeps) |
| **Auto Reload on Screen On** – on | Web Auto Reload | Extra safety net if a screen does sleep |

After updating the app, force-close the kiosk browser once and reopen it so the tablet loads the new player.

---

## Updating

1. Update the driver and app code (Package Manager **Update**, or **Import** again in Drivers Code / Apps Code).
2. Open the Nest Camera Stream app and click **Done**. This refreshes the camera devices and their tile attributes.
3. If release notes say links changed, copy the new links into your SharpTools tiles.
4. Reload any wall tablets (force-close the kiosk browser and reopen it) so they pick up the new player.

Earlier releases are kept in the [`archive/`](archive/) folder (for example `archive/v1.5.0/`). To roll back, paste that version's code into Apps Code / Drivers Code and click **Save**.

---

## Security

- **Every player link contains secret keys.** Anyone with a link can watch that camera. Don't post links publicly.
- Each camera has its **own key**, so one leaked link only exposes one camera.
- If a link is exposed, open the app and click **Regenerate all viewer links** (in the **Security** section). All old links stop working; paste the new ones into your dashboards.
- The Google sign-in callback only accepts a sign-in started from the app page (one-time code).
- Each camera is limited to 5 new streams per minute, and the app to 10 Google commands per minute overall (Google's own limits), which also protects you if a link leaks.
- Uninstalling the app revokes its access to your Google account.
- **Local** links use plain `http` on your home network, which is normal for home hubs. Use the **cloud** links outside your home.

---

## Troubleshooting

| What you see | Cause | Fix |
|---|---|---|
| **"OAuth is not enabled for this app"** in the app | OAuth not switched on | Apps Code → Nest Camera Stream → **OAuth → Enable OAuth in App** → Save |
| **"Can't link to <project name>"** when signing in | Device Access project has no OAuth Client ID, or a different one | Step 2: add/fix the **OAuth client ID** on the Device Access project so it matches the one in Hubitat |
| **"Access blocked: … has not completed the Google verification process"** (Error 403: access_denied) | Sign-in screen is in Testing and your account isn't a test user | Publish the app (Step 1E), or add your Gmail under **Audience → Test users** |
| **"Google hasn't verified this app"** | Normal for a personal app | Click **Advanced → Go to …** |
| Sign-in error mentioning **redirect_uri_mismatch** | Redirect URI missing or mistyped | Step 1F: the redirect URI must be exactly `https://cloud.hubitat.com/oauth/stateredirect` |
| No cameras after **Refresh camera list** | Cameras weren't turned on during Google sign-in | Click **Re-authorize with Google** and switch each camera on |
| Camera listed as **"RTSP only – not playable"** | Older camera still in the Nest app | Move it to the Google Home app, then **Refresh camera list** |
| Tile says **"Camera not found"** | Camera unselected in the app, or an old link/key | Select the camera in the app and click Done; use the current link from the app |
| Tile says **"Google authorization expired – re-authorize in the Hubitat app"** | Google access expired or was revoked (Testing mode 7-day limit, password change, access removed) | Open the app → **Re-authorize with Google**. Publish the app (Step 1E) to stop weekly expiry |
| `{"error":true,"type":"java.lang.Exception","message":"An unexpected error occurred."}` after Google sign-in, with `Character.xor()` in the Hubitat logs | Bug in app 1.4.0–1.4.1 | Update the app to 1.4.2 or later and sign in again |
| Link shows `<token>invalid_token` | The link's Hubitat access token is no longer valid (old link, or app 1.4.0–1.4.3 after regenerating links) | Update the app to 1.4.4+, click **Done**, and copy fresh links from the app |
| A link shows `{"error":true,...,"An unexpected error occurred."}` | The link was rejected (usually an old link without `&key=`), and app versions before 1.6.0 crashed instead of showing "Camera not found" | Update to 1.6.0+ and copy the current link from the app |
| Tile says **"Google rate limit – retrying in a minute"**, or the log shows `429: Rate limited for the ExecuteDeviceCommand API` | Google's sandbox limits: about 10 commands per minute for your whole account, and 100 per hour per camera. Every screen showing a camera uses commands | Usually clears by itself within a minute. Show each camera on fewer screens at once, and update to 1.5.0+ |
| Tile says **"Link out of date"** | The links were regenerated, or the camera was unselected | Copy the current link from the app. The tile stops calling the hub until the page is reopened or refocused |
| Tile says **"Camera offline"** | Google reports the camera isn't available for streaming | Check the camera's power and Wi-Fi in the Google Home app |
| Tile is **blank on a Hubitat cloud dashboard** | Using the local link on an https page | Use the `cloudStreamTile` attribute |
| **Black bars** around the video | Tile shape doesn't match the 16:9 video | Use `&fit=cover` (SharpTools links include it) or size tiles 4×2 |
| Tile shows **code instead of video** | Easy Dashboard doesn't render embedded pages | Use a classic Hubitat Dashboard |
| **"Paused"** on a tile | The dashboard tab was hidden | It resumes automatically when the dashboard is visible |
| Video **freezes on one frame** (often on Android tablets) and only comes back after fully closing the browser | The tablet's browser stopped decoding video or missed the stream renewal, while the connection still looked fine | Update to 1.5.2+, which detects the freeze and reconnects within about 20 seconds. See [Android tablets and kiosk browsers](#android-tablets-and-kiosk-browsers) |
| Tile briefly shows **"Video stalled – reconnecting…"** | The 1.5.1+ watchdog caught a frozen picture and is opening a fresh stream | Nothing to do if it recovers. If it happens constantly, check the tablet's Wi-Fi signal |

Turn on **Debug logging** in the app's Options section and check **Logs** in Hubitat for details.

---

## Limits and known behaviour

- Google limits each stream to 5 minutes. The player extends wired cameras in place; battery cameras get a new stream opened in the background just before expiry, so video continues without a blackout.
- Leaving a **battery** camera on screen all day drains its battery faster. Streams stop whenever the dashboard isn't visible.
- If a picture freezes, the player (1.5.1+) reconnects after about 15 seconds without new frames. Each reconnect uses one Google command.
- Each viewer opens its own stream. Several tablets showing the same camera means several streams.
- Google's free (sandbox) tier limits commands to roughly **10 per minute for your whole account** and **100 per hour per camera**. Each screen showing a camera uses about one command to start and one every ~4.5 minutes to keep it going (battery cameras: a new stream instead). A few screens and a few cameras fit comfortably; many screens showing the same cameras all day can hit the limit, and you'll see "Google rate limit – retrying in a minute".
- Google's connection can still end if you change your Google password, remove the app's access, or don't use it for about 6 months. The app's `status` attribute changes to `re-authorization needed` – you can use it in a Rule Machine rule to send yourself a notification.

---

## Files in this repository

| File | Purpose |
|---|---|
| `NestCameraStream-App.groovy` | Hubitat app (Apps Code) |
| `NestCameraStream-Driver.groovy` | Hubitat driver for the per-camera devices (Drivers Code) |
| `packageManifest.json` | Hubitat Package Manager manifest |
| `index.html` | App home page (used by Google's sign-in screen) |
| `privacy.html` | Privacy policy (used by Google's sign-in screen) |
| `README.md` | This guide |
| `archive/` | Previous releases, one folder per version, for rolling back |

---

## Changelog

**App**
- **1.6.0** – Fixes rejected links showing "An unexpected error occurred", links breaking after the first **Done**, devices being deleted when Google returns no cameras, and expired tokens being reused. Stays under Google's rate limits by itself, remembers cameras that can't extend, no longer depends on the tablet's clock, and has no black flash on renewal. Clearer error messages, a confirmation before regenerating links, and debug logging that turns itself off after 30 minutes.
- **1.5.2** – Fixes the picture freezing on Android tablets (Fully Kiosk) while the stream keeps running: each renewed stream gets a fresh video element, and the watchdog checks frames actually drawn on screen.
- **1.5.1** – Fixes frozen video on Android tablets (Fully Kiosk) after the screen sleeps: the player now notices when frames stop and reconnects by itself.
- **1.5.0** – Uses fewer Google commands to avoid "429 Rate limited": no stop command, 60-second grace when a screen sleeps, later extends, proper back-off.
- **1.4.4** – Fixed every link returning `invalid_token` after "Regenerate all viewer links".
- **1.4.3** – Logs the reason a camera link is rejected.
- **1.4.2** – Fixed "An unexpected error occurred" when signing in to Google and when opening camera links (1.4.0/1.4.1 bug).
- **1.4.1** – Shorter one-time sign-in code.
- **1.4.0** – Security: per-camera secret view keys, "Regenerate all viewer links" button, one-time code on the Google sign-in callback, HTML escaping, per-camera stream rate limit, generic error messages, no-referrer, Google access revoked on uninstall.
- **1.3.0** – Fixed leaked/duplicate connections on reconnect; seamless stream renewal; always tries to extend streams; safer token storage; clear "re-authorize" warnings.
- **1.2.0** – `fit=cover` option to remove black bars.
- **1.1.0** – SharpTools support and `label=0` option.
- **1.0.0** – First release.

**Driver**
- **1.4.0** – `status` is now a pick list in Rule Machine, no redundant refresh on install, fewer state writes, and a log warning if the app is missing.
- **1.3.0** – Added `status` attribute.
- **1.1.0** – Added `sharpToolsUrl` attribute.
- **1.0.0** – First release.

---

## License

GPL-3.0 – see [LICENSE](LICENSE).

Nest and Google Home are trademarks of Google LLC. This project is not affiliated with or endorsed by Google or Hubitat.
