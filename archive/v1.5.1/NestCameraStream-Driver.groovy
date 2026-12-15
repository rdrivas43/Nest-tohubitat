/**
 *  Nest Camera Stream (child device)
 *  https://github.com/rdrivas43/Nest-tohubitat
 *  License: GPL-3.0
 *
 *  Version: 1.3.0
 *  Changelog:
 *    1.3.0 (2026-12-13) - Added status attribute (ok / re-authorization needed / not connected).
 *    1.1.0 (2026-12-13) - Added sharpToolsUrl attribute (cloud link for SharpTools Custom Tiles).
 *    1.0.0 (2026-12-13) - Initial release: stream URL and dashboard tile attributes.
 *
 *  Created by the "Nest Camera Stream" app, one per selected camera.
 *  Add the "streamTile" attribute to a Hubitat Dashboard as an Attribute tile
 *  (use "cloudStreamTile" for dashboards viewed away from home).
 */
import groovy.transform.Field

@Field static final String DRIVER_VERSION = "1.3.0"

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
        attribute "status", "string"           // ok / re-authorization needed / not connected
    }
}

def installed() { refresh() }
def updated()   { refresh() }

def refresh() {
    state.driverVersion = DRIVER_VERSION
    parent?.refreshChild(device)
}
