/**
 *  Nest Camera Stream for Hubitat
 *  https://github.com/rdrivas43/Nest-tohubitat
 *  License: GPL-3.0
 *
 *  Version: 1.6.0
 *  Changelog:
 *    1.6.0 (2026-12-21) - Fix: rejected links crashed with "An unexpected error occurred" instead
 *                         of showing "Camera not found" (String.takeRight isn't in Groovy 2.4).
 *                         Fix: links shown before the first "Done" stopped working after it.
 *                         Fix: an empty camera list from Google no longer deletes devices.
 *                         Fix: unticking/re-ticking a camera before "Done" keeps its link.
 *                         Fix: expired Google token could be reused; retries once on 401.
 *                         App stays under Google's limits itself (5 new streams/min per camera,
 *                         10 commands/min overall).
 *                         Player: remembers cameras that can't extend, renewal no longer depends
 *                         on the tablet's clock, no black flash on renewal, keeps the current
 *                         stream if a renewal fails, stops retrying on out-of-date links.
 *                         Clearer errors, confirm before regenerating links, debug logging
 *                         turns off after 30 minutes, request timeouts.
 *    1.5.2 (2026-12-15) - Android tablets: fix picture freezing while the stream keeps running.
 *                         Each renewed stream gets a fresh video element, and the watchdog
 *                         now checks frames actually drawn on screen, not just decoded.
 *    1.5.1 (2026-12-14) - Android tablets / Fully Kiosk: stall watchdog reconnects when the
 *                         picture freezes after the screen sleeps; re-arms renewal after
 *                         the device wakes; resumes on focus/pageshow.
 *    1.5.0 (2026-12-13) - Fewer Google API commands to avoid "429 Rate limited": no Stop
 *                         command, 60 s grace when the screen is hidden, later extends,
 *                         proper back-off on Google rate limits.
 *    1.4.4 (2026-12-13) - Fix "invalid_token" on all links after "Regenerate all viewer links"
 *                         (new access token wasn't saved). Issues a fresh token once on update.
 *    1.4.3 (2026-12-13) - Logs why a camera link is rejected; sturdier key comparison.
 *    1.4.2 (2026-12-13) - Fix "An unexpected error occurred" on Google sign-in and on camera
 *                         links (MissingMethodException: Character.xor in key check).
 *    1.4.1 (2026-12-13) - Fix "Request Header Fields Too Large" when authorizing with Google
 *                         (shorter one-time sign-in code in the callback URL).
 *    1.4.0 (2026-12-13) - Security: per-camera secret view keys (old links stop working),
 *                         "Regenerate all viewer links" button, one-time nonce on the Google
 *                         OAuth callback, HTML escaping everywhere, per-camera stream rate
 *                         limit, generic errors to browsers, no-referrer, revoke Google
 *                         access on uninstall.
 *    1.3.0 (2026-12-13) - Fix leaked/duplicate WebRTC connections on reconnect; seamless
 *                         stream renewal (new stream opens before old one closes);
 *                         always try ExtendWebRtcStream (removed unreliable battery guess);
 *                         token stored in atomicState + refresh throttle for concurrent tiles;
 *                         clear "re-authorize" warning in app, tiles and device status.
 *    1.2.0 (2026-12-13) - "fit=cover" option so video fills the tile with no black bars;
 *                         SharpTools links use it by default.
 *    1.1.0 (2026-12-13) - SharpTools support: ready-to-paste Custom Tile URLs in the app,
 *                         "label=0" option to hide the camera name overlay,
 *                         sharpToolsUrl attribute on camera devices.
 *    1.0.0 (2026-12-13) - Initial release: Google SDM OAuth, camera discovery,
 *                         WebRTC player page, dashboard tile child devices.
 *
 *  Connects to Google's Smart Device Management (SDM) API and serves a small
 *  WebRTC player page for each selected Nest camera, so the live view can be
 *  embedded in a dashboard (Hubitat Dashboard tile, Easy Dashboard, SharpTools,
 *  or anything that can show a URL / iframe).
 *
 *  How it works:
 *    - The browser showing the dashboard opens the player page served by this app.
 *    - The page creates a WebRTC offer and posts it back to this app.
 *    - The app forwards it to Google (GenerateWebRtcStream) and returns the answer.
 *    - Video flows straight from Google to the browser; the hub never touches it.
 *    - Streams last 5 minutes; the page extends them (wired cams) or reconnects.
 *
 *  Requirements:
 *    - Google Device Access project (one-time US$5 registration)
 *    - Google Cloud OAuth client (Web application) with redirect URI:
 *        https://cloud.hubitat.com/oauth/stateredirect
 *    - Smart Device Management API enabled in that Google Cloud project
 *    - OAuth enabled for this app in Hubitat (Apps Code > OAuth > Enable)
 *    - The "Nest Camera Stream" driver installed (for dashboard tile devices)
 *
 *  Supports cameras that report WEB_RTC in supportedProtocols (current Nest Cams,
 *  Nest Doorbells, Floodlight cam, and legacy cams moved to the Google Home app).
 *  RTSP-only cameras are listed but can't play in a browser.
 */

import groovy.json.JsonOutput
import groovy.transform.Field
import java.util.concurrent.ConcurrentHashMap

@Field static final String APP_VERSION = "1.6.0"
@Field static final String SDM_BASE  = "https://smartdevicemanagement.googleapis.com"
@Field static final String TOKEN_URI  = "https://oauth2.googleapis.com/token"
@Field static final String REDIRECT   = "https://cloud.hubitat.com/oauth/stateredirect"
@Field static final String SDM_SCOPE  = "https://www.googleapis.com/auth/sdm.service"
@Field static final String CMD_PREFIX = "sdm.devices.commands.CameraLiveStream."
@Field static final String CHILD_DRIVER = "Nest Camera Stream"
@Field static final String NAMESPACE  = "rdr"
// Google's sandbox limits: https://developers.google.com/nest/device-access/project/limits
@Field static final int MAX_STREAMS_PER_MIN  = 5           // new streams, per camera
@Field static final int MAX_COMMANDS_PER_MIN = 10          // all commands, all cameras
@Field static final int HTTP_TIMEOUT = 20                  // seconds
@Field static ConcurrentHashMap<String, List> callLog = new ConcurrentHashMap<>()

definition(
    name: "Nest Camera Stream",
    namespace: NAMESPACE,
    author: "RDR",
    description: "Live Nest camera video (WebRTC) for Hubitat and other dashboards",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: "",
    oauth: true,
    singleInstance: true,
    importUrl: "https://raw.githubusercontent.com/rdrivas43/Nest-tohubitat/main/NestCameraStream-App.groovy"
)

preferences {
    page(name: "mainPage")
}

mappings {
    path("/handleAuth") { action: [GET: "handleAuth"] }
    path("/player")     { action: [GET: "renderPlayer"] }
    path("/stream")     { action: [POST: "apiGenerate"] }
    path("/extend")     { action: [POST: "apiExtend"] }
    path("/stop")       { action: [POST: "apiStop"] }
}

/* ------------------------------------------------------------------ */
/*  Setup page                                                         */
/* ------------------------------------------------------------------ */

def mainPage() {
    if (!state.accessToken) {
        try {
            state.accessToken = createAccessToken()
            state.tokenRepaired = true   // already fresh – don't replace it on the first Done
        } catch (e) {
            return dynamicPage(name: "mainPage", title: "Nest Camera Stream", install: false, uninstall: true) {
                section {
                    paragraph "<b>OAuth is not enabled for this app.</b> Go to <i>Apps Code</i>, open " +
                              "<i>Nest Camera Stream</i>, click <i>OAuth</i>, then <i>Enable OAuth in App</i>, " +
                              "save, and reopen this page."
                }
            }
        }
    }

    dynamicPage(name: "mainPage", title: "Nest Camera Stream", install: true, uninstall: true) {
        section("1. Google credentials") {
            input "projectId", "text", title: "Device Access Project ID", required: true, submitOnChange: true
            input "clientId", "text", title: "OAuth Client ID", required: true, submitOnChange: true
            input "clientSecret", "password", title: "OAuth Client Secret", required: true, submitOnChange: true
            paragraph "<small>Your Google OAuth client must list this redirect URI:<br><code>${REDIRECT}</code></small>"
        }

        if (projectId && clientId && clientSecret) {
            section("2. Authorize") {
                if (state.refreshToken && atomicState.authError) {
                    paragraph "<span style='color:red'>✖ ${esc(atomicState.authError)}</span>"
                } else if (state.refreshToken) {
                    paragraph "<span style='color:green'>✔ Connected to Google</span>"
                } else {
                    paragraph "Not connected yet."
                }
                href url: authUrl(), style: "external", required: false,
                     title: state.refreshToken ? "Re-authorize with Google" : "Authorize with Google",
                     description: "Opens Google sign-in; pick your cameras on the Nest permissions screen."
            }
        }

        if (state.refreshToken) {
            section("3. Cameras") {
                input "discover", "button", title: "Refresh camera list"
                if (state.discoverError) paragraph "<span style='color:red'>${esc(state.discoverError)}</span>"

                Map cams = state.cameras ?: [:]
                if (!cams) {
                    paragraph "No cameras found yet. Tap <i>Refresh camera list</i>."
                } else {
                    Map options = cams.collectEntries { id, c ->
                        [(id): c.webrtc ? c.label : "${c.label} (RTSP only – not playable)".toString()]
                    }
                    input "selectedCameras", "enum", title: "Cameras to stream",
                          options: options, multiple: true, required: false, submitOnChange: true
                }
            }

            if (selectedCameras) {
                ensureViewKeys()
                section("4. Dashboard links") {
                    paragraph "Each camera also gets a device (driver <i>${CHILD_DRIVER}</i>) with a " +
                              "<b>streamTile</b> attribute you can add to a Hubitat Dashboard as an " +
                              "<i>Attribute</i> tile. Or paste a URL below into any dashboard that shows web pages."
                    selectedCameras.each { id ->
                        def c = state.cameras?.get(id)
                        if (!c) return
                        paragraph "<b>${esc(c.label)}</b><br>" +
                                  "<small>Local: <a href='${playerUrl(id, false)}' target='_blank'>${playerUrl(id, false)}</a><br>" +
                                  "Cloud: <a href='${playerUrl(id, true)}' target='_blank'>${playerUrl(id, true)}</a></small>"
                    }
                    paragraph "<small>Anyone with one of these links can view the camera. Treat them like passwords.</small>"
                }

                section("5. SharpTools") {
                    paragraph "In SharpTools: <i>Custom Tiles → New → URL</i>, paste the link for a camera, save, " +
                              "then add that Custom Tile to your dashboard. SharpTools runs on https, so it must use " +
                              "these cloud links (local hub links won't load there)."
                    selectedCameras.each { id ->
                        def c = state.cameras?.get(id)
                        if (!c || !c.webrtc) return
                        paragraph "<b>${esc(c.label)}</b><br><small><code style='user-select:all;word-break:break-all'>${sharpToolsUrl(id)}</code></small>"
                    }
                }
            }
        }

        if (state.refreshToken && selectedCameras) {
            section("Security") {
                paragraph "<small>Every link includes a secret key. If a link was shared or exposed, regenerate: " +
                          "all old links stop working and you'll need to paste the new ones into your dashboards.</small>"
                if (((state.confirmRegen ?: 0) as long) > now() - 120000L) {
                    paragraph "<b>Regenerate all links?</b> Every link you've already pasted into a dashboard will stop working."
                    input "regenConfirm", "button", title: "Yes, regenerate"
                    input "regenCancel", "button", title: "Cancel"
                } else {
                    input "regenLinks", "button", title: "Regenerate all viewer links"
                }
            }
        }

        section("Options") {
            input "tileHeight", "number", title: "Tile iframe height (px, blank = fill tile)", required: false
            input "logEnable", "bool", title: "Debug logging (turns off after 30 minutes)", defaultValue: false
        }

        section {
            paragraph "<small>Nest Camera Stream app v${APP_VERSION}</small>"
        }
    }
}

def appButtonHandler(btn) {
    if (btn == "discover") discoverCameras()
    if (btn == "regenLinks") state.confirmRegen = now()
    if (btn == "regenCancel") state.remove("confirmRegen")
    if (btn == "regenConfirm") {
        state.remove("confirmRegen")
        regenerateLinks()
    }
}

/* ------------------------------------------------------------------ */
/*  Lifecycle                                                          */
/* ------------------------------------------------------------------ */

def installed() { initialize() }

def updated() {
    unschedule()
    initialize()
}

def uninstalled() {
    if (state.refreshToken) {
        try {
            httpPost([uri: "https://oauth2.googleapis.com/revoke",
                      requestContentType: "application/x-www-form-urlencoded",
                      timeout: HTTP_TIMEOUT,
                      body: [token: state.refreshToken]]) { }
            log.info "Revoked Google access"
        } catch (e) { log.warn "Couldn't revoke Google access: ${errText(e)}" }
    }
    getChildDevices().each { deleteChildDevice(it.deviceNetworkId) }
}

def initialize() {
    state.version = APP_VERSION
    // 1.4.0–1.4.3 could save a stale access token after "Regenerate all viewer links",
    // leaving every link with an invalid_token. Issue a fresh one once.
    if (!state.tokenRepaired) {
        try {
            state.accessToken = createAccessToken()
            state.tokenRepaired = true
            log.info "Nest Camera Stream: issued a fresh access token – copy the new links into any external dashboards"
        } catch (e) { log.error "Couldn't create access token – is OAuth enabled for this app? ${e.message}" }
    }
    ensureViewKeys(true)
    state.remove("confirmRegen")
    log.info "Nest Camera Stream app v${APP_VERSION} initialized"
    syncChildDevices()
    setChildStatus(atomicState.authError ? "re-authorization needed" : (state.refreshToken ? "ok" : "not connected"))
    if (state.refreshToken) runEvery30Minutes("refreshGoogleToken")
    if (logEnable) runIn(1800, "logsOff")
}

def logsOff() {
    app.updateSetting("logEnable", [value: "false", type: "bool"])
    log.info "Nest Camera Stream: debug logging turned off"
}

private void syncChildDevices() {
    List wanted = (selectedCameras ?: []).findAll { state.cameras?.get(it) }
    // Only remove devices the user deselected. A camera that's merely missing from
    // Google's list keeps its device, so dashboards and rules survive.
    Set wantedDnis = (selectedCameras ?: []).collect { "nestcam-${it}".toString() } as Set

    getChildDevices().each { d ->
        if (!wantedDnis.contains(d.deviceNetworkId)) {
            logDebug "Removing ${d.displayName}"
            deleteChildDevice(d.deviceNetworkId)
        }
    }

    wanted.each { id ->
        String dni = "nestcam-${id}"
        def d = getChildDevice(dni)
        if (!d) {
            try {
                d = addChildDevice(NAMESPACE, CHILD_DRIVER, dni,
                                   [name: CHILD_DRIVER, label: "${state.cameras[id].label} Stream", isComponent: false])
            } catch (e) {
                log.error "Couldn't create device for ${state.cameras[id].label}. Is the '${CHILD_DRIVER}' driver installed? ${e.message}"
                return
            }
        }
        updateChild(d, id)
    }
}

private void updateChild(d, String id) {
    String cloud = playerUrl(id, true)
    String local = playerUrl(id, false)
    String h = tileHeight ? "${tileHeight}px" : "100%"
    // Hubitat tiles: fill the tile too
    local = "${local}&fit=cover"
    cloud = "${cloud}&fit=cover"
    String tile = "<iframe src='${local}' style='width:100%;height:${h};border:0' allow='autoplay; fullscreen'></iframe>"
    d.sendEvent(name: "streamUrl", value: cloud)
    d.sendEvent(name: "sharpToolsUrl", value: sharpToolsUrl(id))
    d.sendEvent(name: "localStreamUrl", value: local)
    d.sendEvent(name: "streamTile", value: tile)
    d.sendEvent(name: "cloudStreamTile",
                value: "<iframe src='${cloud}' style='width:100%;height:${h};border:0' allow='autoplay; fullscreen'></iframe>")
}

// Called by the child driver's refresh()
def refreshChild(d) {
    String id = d.deviceNetworkId - "nestcam-"
    if (state.cameras?.get(id)) updateChild(d, id)
}

/* ------------------------------------------------------------------ */
/*  Google OAuth                                                       */
/* ------------------------------------------------------------------ */

private String enc(String s) { URLEncoder.encode(s, "UTF-8") }

private String authUrl() {
    // One-time nonce so the callback only accepts sign-ins this page started
    // Kept short: this ends up in the callback URL, and Hubitat's cloud relay
    // rejects oversized requests ("Request Header Fields Too Large").
    if (!state.oauthNonce || (state.oauthNonce as String).length() > 16) {
        state.oauthNonce = UUID.randomUUID().toString().replace("-", "").take(16)
    }
    String st = "${getHubUID()}/apps/${app.id}/handleAuth?access_token=${state.accessToken}&nonce=${state.oauthNonce}"
    return "https://nestservices.google.com/partnerconnections/${projectId}/auth" +
           "?redirect_uri=${enc(REDIRECT)}" +
           "&access_type=offline&prompt=consent" +
           "&client_id=${enc(clientId)}" +
           "&response_type=code" +
           "&scope=${enc(SDM_SCOPE)}" +
           "&state=${enc(st)}"
}

def handleAuth() {
    if (!state.oauthNonce || !params.nonce || !safeEquals(state.oauthNonce as String, params.nonce as String)) {
        log.warn "Rejected OAuth callback with missing/invalid nonce"
        return render(contentType: "text/html", status: 403,
                      data: page("Authorization failed", "This sign-in link is invalid or was already used. Start again from the Hubitat app."))
    }
    state.remove("oauthNonce")
    String code = params.code
    atomicState.lastRefreshAttempt = 0
    if (!code) {
        return render(contentType: "text/html", status: 400,
                      data: page("Authorization failed", "Google didn't return a code: ${params.error ?: 'unknown error'}"))
    }
    try {
        httpPost([uri: TOKEN_URI,
                  requestContentType: "application/x-www-form-urlencoded",
                  contentType: "application/json",
                  timeout: HTTP_TIMEOUT,
                  body: [client_id: clientId, client_secret: clientSecret, code: code,
                         grant_type: "authorization_code", redirect_uri: REDIRECT]]) { resp ->
            saveTokens(resp.data)
        }
    } catch (e) {
        log.error "Token exchange failed: ${errText(e)}"
        return render(contentType: "text/html", status: 500, data: page("Authorization failed", errText(e)))
    }
    discoverCameras()
    runEvery30Minutes("refreshGoogleToken")
    render contentType: "text/html", status: 200,
           data: page("Connected", "Nest Camera Stream is connected to Google. Close this window and go back to the app in Hubitat.")
}

// Access token lives in atomicState: several dashboard tiles can hit the app at
// once, and plain state is only written when each execution ends.
private void saveTokens(data) {
    atomicState.googleAccessToken = data.access_token
    atomicState.googleTokenExpires = now() + ((data.expires_in ?: 3600) as long) * 1000L
    if (data.refresh_token) state.refreshToken = data.refresh_token
    if (atomicState.authError) {
        atomicState.authError = null
        setChildStatus("ok")
        log.info "Google authorization restored"
    }
}

def refreshGoogleToken() {
    if (!state.refreshToken) return
    // Tried in the last 30 s: skip if that gave us a good token, or if Google rejected
    // the authorization (retrying won't help until the user re-authorizes)
    boolean recent = ((atomicState.lastRefreshAttempt ?: 0) as long) > now() - 30000L
    if (recent && (tokenValid(120000L) || atomicState.authError)) return
    atomicState.lastRefreshAttempt = now()
    try {
        httpPost([uri: TOKEN_URI,
                  requestContentType: "application/x-www-form-urlencoded",
                  contentType: "application/json",
                  timeout: HTTP_TIMEOUT,
                  body: [client_id: clientId, client_secret: clientSecret,
                         refresh_token: state.refreshToken, grant_type: "refresh_token"]]) { resp ->
            saveTokens(resp.data)
        }
        logDebug "Google token refreshed"
    } catch (e) {
        String err = errText(e)
        int code = 0
        try { code = (e.response?.status ?: 0) as int } catch (ignored) {}
        if (code == 400 || code == 401) {
            // invalid_grant: refresh token expired (7-day Testing limit) or access revoked
            if (!atomicState.authError) log.error "Google authorization expired – open Nest Camera Stream and click Re-authorize. (${err})"
            atomicState.authError = "Google authorization expired – re-authorize in the Hubitat app"
            setChildStatus("re-authorization needed")
        } else {
            log.warn "Google token refresh failed (will retry): ${err}"
        }
    }
}

private boolean tokenValid(long marginMs) {
    return atomicState.googleAccessToken && now() < ((atomicState.googleTokenExpires ?: 0) as long) - marginMs
}

// Returns null when there's no usable token (never an expired one)
private String googleToken() {
    if (!tokenValid(120000L)) refreshGoogleToken()
    return tokenValid(0L) ? atomicState.googleAccessToken : null
}

private void setChildStatus(String v) {
    getChildDevices().each { it.sendEvent(name: "status", value: v) }
}

/* ------------------------------------------------------------------ */
/*  SDM API                                                            */
/* ------------------------------------------------------------------ */

def discoverCameras() {
    state.remove("discoverError")
    String token = googleToken()
    if (!token) {
        state.discoverError = "Couldn't list devices: ${atomicState.authError ?: 'no Google access token, try again in a minute'}".toString()
        log.error state.discoverError
        return
    }
    try {
        httpGet([uri: SDM_BASE, path: "/v1/enterprises/${projectId}/devices",
                 headers: [Authorization: "Bearer ${token}"],
                 timeout: HTTP_TIMEOUT,
                 contentType: "application/json"]) { resp ->
            Map cams = [:]
            resp.data?.devices?.each { dev ->
                def live = dev.traits?.get("sdm.devices.traits.CameraLiveStream")
                if (!live) return
                String id = dev.name.tokenize("/").last()
                String label = dev.traits?.get("sdm.devices.traits.Info")?.customName ?:
                               dev.parentRelations?.find()?.displayName ?:
                               dev.type.tokenize(".").last().toLowerCase().capitalize()
                List protos = live.supportedProtocols ?: []
                cams[id] = [label: label,
                            name: dev.name,
                            webrtc: protos.contains("WEB_RTC")]
            }
            if (!cams && state.cameras) {
                state.discoverError = "Google returned no cameras, so the previous list was kept. " +
                                      "Re-authorize and tick your cameras on the Nest permissions screen."
                log.warn "Nest Camera Stream: ${state.discoverError}"
                return
            }
            state.cameras = cams
            logDebug "Found cameras: ${cams}"
        }
    } catch (e) {
        state.discoverError = "Couldn't list devices: ${errText(e)}"
        log.error state.discoverError
    }
}

// Never throws. Returns [ok: true, results: Map] or [ok: false, status: int, msg: String].
private Map executeCommand(String id, String cmd, Map cmdParams) {
    if (!takeSlot("all", MAX_COMMANDS_PER_MIN)) {
        return [ok: false, status: 429, msg: "over ${MAX_COMMANDS_PER_MIN} commands/min, not sent"]
    }
    String token = googleToken()
    Map r = sendCommand(token, id, cmd, cmdParams)
    if (r.status == 401 && token) {
        // Rejected early: refresh (unless another request already did) and retry once
        if (atomicState.googleAccessToken == token) atomicState.googleTokenExpires = 0
        String fresh = googleToken()
        if (fresh && fresh != token) r = sendCommand(fresh, id, cmd, cmdParams)
    }
    return r
}

private Map sendCommand(String token, String id, String cmd, Map cmdParams) {
    if (!token) return [ok: false, status: 401, msg: "no valid Google access token"]
    Map out = [ok: false, status: 0, msg: "no response"]
    try {
        httpPost([uri: SDM_BASE, path: "/v1/${state.cameras[id].name}:executeCommand",
                  headers: [Authorization: "Bearer ${token}"],
                  requestContentType: "application/json",
                  contentType: "application/json",
                  timeout: HTTP_TIMEOUT,
                  body: JsonOutput.toJson([command: CMD_PREFIX + cmd, params: cmdParams])]) { resp ->
            out = [ok: true, status: 200, results: (resp.data?.results ?: [:]) as Map]
        }
    } catch (e) {
        out = [ok: false, status: httpStatus(e), msg: errText(e)]
    }
    return out
}

/* ------------------------------------------------------------------ */
/*  Endpoints used by the player page                                  */
/* ------------------------------------------------------------------ */

private Map readBody() {
    try { return (request.body ? parseJson(request.body) : [:]) as Map } catch (e) { return [:] }
}

// Each camera has its own secret view key, required on every request in addition to
// Hubitat's access token. A leaked link exposes one camera only, and keys can be rotated.
private boolean allowed(id, key) {
    String why = null
    String sid = id?.toString()
    String skey = key?.toString()
    List sel = (selectedCameras ?: []).collect { it.toString() }
    Map cams = (state.cameras ?: [:]) as Map
    Map keys = (state.viewKeys ?: [:]) as Map
    String expected = keys[sid]?.toString()
    if (!sid) why = "no device id"
    else if (!skey) why = "link has no key"
    else if (!sel.contains(sid)) why = "camera not selected (${sel.size()} selected)"
    else if (!cams[sid]) why = "camera not in discovered list (${cams.size()} known)"
    else if (!expected) why = "no key stored for this camera (${keys.size()} keys) – open the app and click Done"
    else if (!safeEquals(expected, skey)) why = "key mismatch (link key ${skey.length()} chars) – link is out of date"
    if (why) log.warn "Nest Camera Stream: rejected request for ...${sid ? sid.substring(Math.max(0, sid.length() - 6)) : '?'}: ${why}"
    return why == null
}

private boolean safeEquals(a, b) {
    a = a?.toString(); b = b?.toString()
    if (a == null || b == null) return false
    if (a.length() != b.length()) return false
    int r = 0
    // Explicit int conversion: Hubitat's Groovy has no xor for Character
    for (int i = 0; i < a.length(); i++) r |= (((int) a.charAt(i)) ^ ((int) b.charAt(i)))
    return r == 0
}

private String newSecret() { UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "") }

// Keys of deselected cameras are kept until Done (prune), so an accidental untick in the
// app doesn't break that camera's links. allowed() still rejects deselected cameras.
private void ensureViewKeys(boolean prune = false) {
    List sel = (selectedCameras ?: []).collect { it.toString() }
    Map old = (state.viewKeys ?: [:]) as Map
    Map keys = [:]
    if (!prune) keys.putAll(old)
    sel.each { id -> keys[id] = old[id] ?: newSecret() }
    state.viewKeys = keys
}

def regenerateLinks() {
    state.viewKeys = [:]
    ensureViewKeys()
    try { state.accessToken = createAccessToken() } catch (e) { log.warn "Couldn't rotate Hubitat access token: ${e.message}" }
    callLog.clear()
    getChildDevices().each { d -> String id = d.deviceNetworkId - "nestcam-"; if (state.cameras?.get(id)) updateChild(d, id) }
    log.warn "Nest Camera Stream: all viewer links regenerated – old links no longer work"
}

// Sliding one-minute window. Returns false when the limit is reached.
private boolean takeSlot(String name, int limit) {
    long cutoff = now() - 60000L
    List times = ((callLog.get(name) ?: []) as List).findAll { (it as long) >= cutoff }
    boolean ok = times.size() < limit
    if (ok) times << now()
    callLog.put(name, times)
    return ok
}

// What the browser is told. "code" drives the player's retry behaviour.
private Map publicError(Map r) {
    if (r.status == 429) return [error: "Google rate limit", code: "rate"]
    if (r.status == 401) return [error: atomicState.authError ?: "Google sign-in problem", code: "auth"]
    if (r.status == 403) return [error: "No permission for this camera – re-authorize in the Hubitat app", code: "auth"]
    if (r.msg?.toString()?.toLowerCase()?.contains("not available for streaming")) return [error: "Camera offline", code: "offline"]
    return [error: "Camera unavailable", code: "camera"]
}

private Map linkError() { [error: "Link out of date", code: "link"] }

private def json(Map data, int status = 200) {
    render contentType: "application/json", status: status, data: JsonOutput.toJson(data)
}

def apiGenerate() {
    Map b = readBody()
    if (!allowed(b.device, b.key)) return json(linkError(), 403)
    if (!b.offerSdp || b.offerSdp.toString().length() > 20000) return json([error: "Bad offer", code: "camera"], 400)
    String id = b.device.toString()
    String label = state.cameras[id].label
    if (atomicState.authError) {
        refreshGoogleToken()   // throttled; clears authError if the user re-authorized
        if (atomicState.authError) return json([error: atomicState.authError, code: "auth"], 401)
    }
    if (!takeSlot("stream-${id}".toString(), MAX_STREAMS_PER_MIN)) {
        log.warn "Stream rate limit hit for ${label}"
        return json([error: "Google rate limit", code: "rate"], 429)
    }
    Map r = executeCommand(id, "GenerateWebRtcStream", [offerSdp: b.offerSdp])
    if (!r.ok || !r.results.answerSdp) {
        log.warn "GenerateWebRtcStream failed for ${label}: ${r.msg ?: 'no answer from Google'}"
        return json(publicError(r), r.status == 429 ? 429 : 502)
    }
    logDebug "Stream started for ${label}, expires ${r.results.expiresAt}"
    return json([answerSdp: r.results.answerSdp, mediaSessionId: r.results.mediaSessionId, expiresAt: r.results.expiresAt])
}

def apiExtend() {
    Map b = readBody()
    if (!allowed(b.device, b.key)) return json(linkError(), 403)
    if (!b.mediaSessionId) return json([error: "No session", code: "camera"], 400)
    Map r = executeCommand(b.device.toString(), "ExtendWebRtcStream", [mediaSessionId: b.mediaSessionId])
    if (!r.ok) {
        logDebug "ExtendWebRtcStream failed: ${r.msg}"
        return json(publicError(r), r.status == 429 ? 429 : 502)
    }
    return json([mediaSessionId: r.results.mediaSessionId ?: b.mediaSessionId, expiresAt: r.results.expiresAt])
}

def apiStop() {
    Map b = readBody()
    if (!allowed(b.device, b.key) || !b.mediaSessionId) return json([ok: false], 403)
    Map r = executeCommand(b.device.toString(), "StopWebRtcStream", [mediaSessionId: b.mediaSessionId])
    if (!r.ok) logDebug "StopWebRtcStream failed (stream will expire by itself): ${r.msg}"
    return json([ok: r.ok])
}

/* ------------------------------------------------------------------ */
/*  Player page                                                        */
/* ------------------------------------------------------------------ */

private String playerUrl(String id, boolean cloud) {
    String base = cloud ? getFullApiServerUrl() : getFullLocalApiServerUrl()
    return "${base}/player?device=${id}&key=${state.viewKeys?.get(id)}&access_token=${state.accessToken}"
}

// SharpTools tiles show their own title, so hide ours
private String sharpToolsUrl(String id) {
    return "${playerUrl(id, true)}&label=0&fit=cover"
}

def renderPlayer() {
    String id = params.device
    if (!allowed(id, params.key)) {
        return render(contentType: "text/html", status: 404, data: page("Camera not found", "This camera isn't selected in the Nest Camera Stream app, or this link is out of date. Copy the current link from the app."))
    }
    def cam = state.cameras[id]
    if (!cam.webrtc) {
        return render(contentType: "text/html", status: 200,
                      data: page(cam.label, "This camera only offers RTSP streams, which browsers can't play. " +
                                 "If it's a legacy Nest Cam, moving it to the Google Home app switches it to WebRTC."))
    }
    render contentType: "text/html", status: 200, data: playerHtml(id, cam.label)
}

private String playerHtml(String id, String label) {
    String safeLabel = esc(label)
    return """<!DOCTYPE html>
<html><head>
<meta charset="utf-8">
<meta name="referrer" content="no-referrer">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="generator" content="Nest Camera Stream v${APP_VERSION}">
<title>${safeLabel}</title>
<style>
  html,body{margin:0;height:100%;background:#000;overflow:hidden;font-family:-apple-system,Segoe UI,Roboto,sans-serif}
  video{position:absolute;left:0;top:0;width:100%;height:100%;object-fit:contain;background:#000;display:block}
  #status{position:absolute;left:0;right:0;top:50%;transform:translateY(-50%);text-align:center;color:#bbb;font-size:14px;padding:0 12px;pointer-events:none}
  #bar{position:absolute;left:8px;bottom:8px;right:8px;display:flex;justify-content:space-between;align-items:center;color:#fff;font-size:12px;opacity:.85;pointer-events:none}
  #bar span{background:rgba(0,0,0,.45);padding:3px 7px;border-radius:4px}
  #mute{pointer-events:auto;cursor:pointer;border:0;background:rgba(0,0,0,.45);color:#fff;border-radius:4px;padding:3px 8px;font-size:12px}
  .live:before{content:"";display:inline-block;width:7px;height:7px;border-radius:50%;background:#e53935;margin-right:5px;vertical-align:middle}
</style>
</head><body>
<video id="v" autoplay muted playsinline></video>
<div id="status">Connecting…</div>
<div id="bar"><span id="name">${safeLabel}</span><button id="mute">🔇</button></div>
<script>
(function(){
  const DEVICE = ${JsonOutput.toJson(id)};
  const url = new URL(location.href);
  const token = url.searchParams.get('access_token');
  const KEY = url.searchParams.get('key') || '';
  const base = url.pathname.replace(/\\/player\\/?\$/, '');
  const api = p => base + '/' + p + '?access_token=' + encodeURIComponent(token);

  let video = document.getElementById('v');
  const statusEl = document.getElementById('status');
  const nameEl = document.getElementById('name');
  const muteBtn = document.getElementById('mute');
  if (url.searchParams.get('label') === '0') nameEl.style.visibility = 'hidden';
  // fit=cover fills the tile (crops edges, no black bars); default is contain
  const FIT = url.searchParams.get('fit') === 'cover' ? 'cover' : 'contain';
  video.style.objectFit = FIT;

  // Count frames actually drawn on screen (not just decoded). Android WebView can keep
  // decoding while the picture on screen is frozen, so this is what the watchdog checks.
  function trackFrames(v){
    v.presented = 0;
    if (!v.requestVideoFrameCallback) return;
    const tick = (now, meta) => { v.presented = (meta && meta.presentedFrames) || (v.presented + 1); if (v.isConnected) v.requestVideoFrameCallback(tick); };
    v.requestVideoFrameCallback(tick);
  }
  trackFrames(video);

  // One "session" = one RTCPeerConnection + one Google mediaSessionId.
  // gen increments on every (re)start/pause so stale async work can tell it's obsolete.
  let active = null, gen = 0, renewTimer = null, retryTimer = null, backoff = 3000, connecting = false;
  const LIFE = 300000;       // Google streams last 5 minutes; timed locally so a wrong tablet clock doesn't matter
  let noExtendUntil = 0;     // set when this camera can't extend (battery)
  const jitter = ms => Math.random() * ms;   // keeps several tiles from calling Google at once

  function status(t){ statusEl.textContent = t || ''; statusEl.style.display = t ? 'block' : 'none'; }

  let muted = true;
  muteBtn.onclick = () => { muted = !muted; video.muted = muted; muteBtn.textContent = muted ? '🔇' : '🔊'; };

  async function post(path, body){
    const r = await fetch(api(path), {method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify(body)});
    const j = await r.json().catch(() => ({}));
    if (!r.ok || j.error) {
      const e = new Error(j.error || ('HTTP ' + r.status));
      e.code = j.code || (j.error === 'invalid_token' ? 'link' : '');
      throw e;
    }
    return j;
  }

  function stopSession(s){
    if (!s) return;
    clearTimeout(s.dcTimer);
    try { s.pc.close(); } catch(e){}
    // No StopWebRtcStream call: it counts against Google's command rate limit, and
    // Google ends the session on its own once the connection closes or expires.
    s.session = null;
  }

  // Opens a stream and resolves once video is flowing. Never touches the visible video.
  async function connect(){
    const pc = new RTCPeerConnection({bundlePolicy: 'max-bundle'});
    // Google requires m-lines in this order: audio, video, application
    pc.addTransceiver('audio', {direction: 'recvonly'});
    pc.addTransceiver('video', {direction: 'recvonly'});
    pc.createDataChannel('dataSendChannel');
    const s = {pc, ms: new MediaStream(), session: null, expiresAt: null, endsAt: 0};
    pc.ontrack = ev => s.ms.addTrack(ev.track);
    try {
      await pc.setLocalDescription(await pc.createOffer());
      let sdp = pc.localDescription.sdp;
      if (!/\\n\$/.test(sdp)) sdp += '\\r\\n';
      const r = await post('stream', {device: DEVICE, key: KEY, offerSdp: sdp});
      s.session = r.mediaSessionId;
      s.expiresAt = r.expiresAt;
      s.endsAt = Date.now() + LIFE;
      await pc.setRemoteDescription({type: 'answer', sdp: r.answerSdp});
      await new Promise((resolve, reject) => {
        const t = setTimeout(() => reject(new Error('No video')), 20000);
        const check = () => {
          if (pc.connectionState === 'connected') { clearTimeout(t); resolve(); }
          else if (pc.connectionState === 'failed') { clearTimeout(t); reject(new Error('Connection failed')); }
        };
        pc.addEventListener('connectionstatechange', check);
        check();
      });
      return s;
    } catch(e) {
      stopSession(s);
      throw e;
    }
  }

  // Swap a connected session onto the screen, then retire the old one.
  function attach(s){
    const old = active;
    active = s;
    // Fresh <video> element for every stream: Android WebView can stop drawing a video
    // whose srcObject is swapped. The new element starts underneath the old one, which
    // stays (still playing) until the new one plays, so there's no black flash.
    const oldVideo = video, v = document.createElement('video');
    v.autoplay = true; v.muted = muted; v.playsInline = true; v.setAttribute('playsinline', '');
    v.style.objectFit = FIT;
    oldVideo.before(v);
    video = v;
    trackFrames(v);
    v.srcObject = s.ms;
    v.play().catch(() => {});
    let swapped = false;
    const retire = () => { if (swapped) return; swapped = true; oldVideo.srcObject = null; oldVideo.remove(); stopSession(old); };
    v.addEventListener('playing', retire, {once: true});
    setTimeout(retire, 4000);
    status(''); nameEl.classList.add('live'); backoff = 3000;
    s.pc.addEventListener('connectionstatechange', () => {
      if (active !== s) return;
      const st = s.pc.connectionState;
      if (st === 'failed') reconnect('Connection lost – reconnecting…');
      else if (st === 'disconnected') {
        clearTimeout(s.dcTimer);
        s.dcTimer = setTimeout(() => { if (active === s && s.pc.connectionState !== 'connected') reconnect('Reconnecting…'); }, 8000);
      }
    });
    scheduleRenew(s);
  }

  function scheduleRenew(s, ms){
    clearTimeout(renewTimer);
    renewTimer = setTimeout(() => renew(s), ms || Math.max(5000, s.endsAt - Date.now() - 30000 - jitter(10000)));
  }

  async function renew(s){
    if (active !== s || document.hidden) return;
    // Wired cams: extend in place, no interruption
    if (Date.now() >= noExtendUntil) {
      try {
        const r = await post('extend', {device: DEVICE, key: KEY, mediaSessionId: s.session});
        if (active !== s) return;
        s.session = r.mediaSessionId || s.session;
        // On battery Google can ignore the request, so check that the expiry really moved
        if (Date.parse(r.expiresAt) > Date.parse(s.expiresAt) + 30000) {
          s.expiresAt = r.expiresAt;
          s.endsAt = Date.now() + LIFE;
          scheduleRenew(s);
          return;
        }
        noExtendUntil = Date.now() + 3600000;
      } catch(e) {
        if (active !== s) return;
        if (e.code === 'link') return outdated();
        if (e.code === 'rate') return scheduleRenew(s, 10000 + jitter(3000));
        // Battery cams can't extend: don't waste a command asking again for an hour
        if (e.code === 'camera') noExtendUntil = Date.now() + 3600000;
      }
    }
    // Otherwise open a new stream in the background and swap when it's live (no blackout)
    const myGen = gen;
    try {
      const n = await connect();
      if (myGen !== gen || active !== s || document.hidden) { stopSession(n); return; }
      attach(n);
    } catch(e) {
      if (myGen !== gen || active !== s) return;
      if (e.code === 'link') return outdated();
      // Keep showing the current stream while it lasts; the watchdog reconnects once it ends
      scheduleRenew(s, 10000 + jitter(3000));
    }
  }

  // The key or token was replaced: retrying can't help, so stop asking the hub.
  // (Coming back to the page tries once more.)
  function outdated(){
    pause();
    status('Link out of date – copy the current one from the Hubitat app');
  }

  async function start(){
    const myGen = ++gen;
    clearTimeout(retryTimer); clearTimeout(renewTimer);
    if (document.hidden) return;
    if (!active) { if (!statusEl.textContent) status('Connecting…'); nameEl.classList.remove('live'); }
    connecting = true;
    try {
      const s = await connect();
      if (myGen !== gen || document.hidden) { stopSession(s); return; }
      attach(s);
    } catch(e) {
      if (myGen !== gen) return;
      if (e.code === 'link') return outdated();
      if (e.code === 'rate') {
        // Google's per-minute quota: wait it out instead of making it worse
        status('Google rate limit – retrying in a minute');
        retryTimer = setTimeout(start, 65000 + Math.random() * 15000);
        return;
      }
      status(e.message + ' – retrying');
      retryTimer = setTimeout(start, backoff + jitter(3000));
      backoff = Math.min(backoff * 2, 60000);
    } finally {
      if (myGen === gen) connecting = false;
    }
  }

  function reconnect(msg){
    const old = active;
    active = null;
    stopSession(old);
    video.srcObject = null;
    status(msg); nameEl.classList.remove('live');
    start();
  }

  function pause(){
    gen++;
    connecting = false;
    clearTimeout(renewTimer); clearTimeout(retryTimer);
    const old = active;
    active = null;
    stopSession(old);
    video.srcObject = null;
    status('Paused'); nameEl.classList.remove('live');
  }

  // Don't burn API calls (or battery) when the dashboard isn't visible
  // Keep the stream through short blank/sleep periods (no new Google command on wake);
  // only pause after 60 s hidden.
  let hideTimer = null;
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
      clearTimeout(hideTimer);
      hideTimer = setTimeout(pause, 60000);
    } else {
      clearTimeout(hideTimer);
      if (active && active.pc.connectionState === 'connected') { scheduleRenew(active); return; }
      if (connecting) return;   // a stream is already being opened
      start();
    }
  });
  window.addEventListener('pagehide', pause);

  // Stall watchdog (Android tablets / Fully Kiosk): when the screen sleeps, Android can
  // freeze timers and the video decoder without firing visibilitychange. On wake the
  // connection may still say "connected" while the picture is frozen on the last frame.
  // Every 5 s: if no new frames have been decoded for ~15 s, or the device slept past
  // the stream's expiry, open a fresh stream.
  let lastFrames = -1, lastProgress = Date.now(), lastTick = Date.now();
  async function framesDecoded(s){
    if (video.requestVideoFrameCallback) return video.presented;
    try {
      const stats = await s.pc.getStats();
      let n = null;
      stats.forEach(r => { if (r.type === 'inbound-rtp' && (r.kind === 'video' || r.mediaType === 'video')) n = r.framesDecoded; });
      if (n != null) return n;
    } catch(e){}
    const q = video.getVideoPlaybackQuality ? video.getVideoPlaybackQuality() : null;
    return q ? q.totalVideoFrames : null;
  }
  async function watchdog(){
    const now = Date.now(), slept = now - lastTick > 20000;
    lastTick = now;
    if (document.hidden || connecting || !active) { lastFrames = -1; lastProgress = now; return; }
    const s = active;
    if (s.endsAt < now) { reconnect('Reconnecting…'); return; }
    if (slept) scheduleRenew(s);   // timers were frozen; re-arm renewal from the real clock
    const n = await framesDecoded(s);
    if (active !== s) return;
    if (n == null) return;
    if (n !== lastFrames) { lastFrames = n; lastProgress = now; return; }
    if (video.paused) video.play().catch(() => {});
    if (now - lastProgress > 15000) {
      lastFrames = -1; lastProgress = now;
      reconnect('Video stalled – reconnecting…');
    }
  }
  setInterval(watchdog, 5000);
  // Some Android WebViews fire these instead of visibilitychange on wake
  ['focus', 'pageshow'].forEach(ev => window.addEventListener(ev, () => {
    if (document.hidden) return;
    clearTimeout(hideTimer);
    if (!active && !connecting) { start(); return; }
    lastTick = 0; watchdog();
  }));

  start();
})();
</script>
</body></html>"""
}

/* ------------------------------------------------------------------ */
/*  Helpers                                                            */
/* ------------------------------------------------------------------ */

// title/msg are always escaped – callers may pass Google error text or query params
private String page(String title, String msg) {
    return "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>" +
           "<meta name='referrer' content='no-referrer'>" +
           "<title>${esc(title)}</title></head><body style='font-family:sans-serif;padding:24px'>" +
           "<h2>${esc(title)}</h2><p>${esc(msg)}</p></body></html>"
}

private int httpStatus(e) {
    try { return (e.response?.status ?: 0) as int } catch (ignored) { return 0 }
}

private String errText(e) {
    try {
        def d = e.response?.data
        if (d) {
            def m = d.error?.message ?: d.error_description ?: d.error
            if (m) return "${e.response.status}: ${m}"
        }
    } catch (ignored) {}
    return e.message ?: e.toString()
}

private void logDebug(msg) { if (logEnable) log.debug msg }

private String esc(s) {
    if (s == null) return ""
    return s.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;")
}
