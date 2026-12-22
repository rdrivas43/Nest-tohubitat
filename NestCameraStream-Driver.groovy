/**
 *  Nest Camera Stream (child device)
 *  https://github.com/rdrivas43/Nest-tohubitat
 *  License: GPL-3.0
 *
 *  Version: 1.4.0
 *  Changelog:
 *    1.4.0 (2026-12-22) - status is now an enum (pick list in Rule Machine); no redundant refresh on
 *                         install (the app fills in the device itself); version moved from state to
 *                         device data and written only when it changes; warns if the app is missing.
 *    1.3.0 (2026-12-13) - Added status attribute (ok / re-authorization needed / not connected).
 *    1.1.0 (2026-12-13) - Added sharpToolsUrl attribute (cloud link for SharpTools Custom Tiles).
 *    1.0.0 (2026-12-13) - Initial release: stream URL and dashboard tile attributes.
 *
 *  Created by the "Nest Camera Stream" app, one per selected camera.
 *  Add the "streamTile" attribute to a Hubitat Dashboard as an Attribute tile
 *  (use "cloudStreamTile" for dashboards viewed away from home).
 */
import groovy.transform.Field

@Field static final String DRIVER_VERSION = "1.4.0"

metadata {
    definition(name: "Nest Camera Stream", namespace: "rdr", author: "RDR",
               importUrl: "https://raw.githubusercontent.com/rdrivas43/Nest-tohubitat/main/NestCameraStream-Driver.groovy") {
        capability "Actuator"
        capability "Refresh"

        attribute "streamTile", "string"       // iframe HTML, local hub URL
        attribute "cloudStreamTile", "string"  // iframe HTML, Hubitat cloud URL
        attribute "localStreamUrl", "string"
        attribute "streamUrl", "string"        // cloud URL
        attribute "sharpToolsUrl", "string"    // cloud URL for SharpTools Custom Tiles
        // Set by the app; values must match its setChildStatus() calls exactly
        attribute "status", "enum", ["ok", "re-authorization needed", "not connected"]
    }
}

// The app sets every attribute right after creating the device, so no refresh is needed here
void installed() { updateVersion() }
void updated()   { refresh() }

void refresh() {
    updateVersion()
    if (!parent) {
        log.warn "${device.displayName}: Nest Camera Stream app not found, cannot refresh"
        return
    }
    parent.refreshChild(device)
}

private void updateVersion() {
    if (device.getDataValue("driverVersion") == DRIVER_VERSION) return
    device.updateDataValue("driverVersion", DRIVER_VERSION)
    state.remove("driverVersion")   // left over from 1.3.0 and earlier
}
