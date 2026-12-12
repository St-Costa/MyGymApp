package com.mygymapp.data.scale

/**
 * Scale link transitions (ISM-21). The manager checks acceptsScaleConnect BEFORE
 * opening a GATT, ignores callbacks from retired GATTs, and only publishes
 * SERVICES_READY after a successful CCCD acknowledgement. Discovery and
 * subscription share a 30-second connection deadline.
 */

/** Every event that can move the scale link. */
enum class ScaleLinkEvent {    START_SCAN,
    STOP_SCAN,
    SCAN_TIMEOUT,
    SCAN_FAILED,
    CONNECT_REQUEST,
    GATT_CONNECTED,
    SERVICES_READY,
    SERVICES_FAILED,
    GATT_DISCONNECTED,
    DISCONNECT_REQUEST,
    CONNECT_TIMEOUT,
    SUBSCRIPTION_FAILED,
}

fun acceptsScaleConnect(state: ScaleConnectionState): Boolean =
    state == ScaleConnectionState.DISCONNECTED || state == ScaleConnectionState.SCANNING

/**
 * Pure transition table. Unlisted combinations keep the current state:
 * `START_SCAN`/`CONNECT_REQUEST` outside their origin states are ignored,
 * `GATT_CONNECTED` only triggers service discovery (a side effect, no state
 * change). Manager failures close the GATT immediately and reduce
 * `GATT_DISCONNECTED`; a connection deadline also releases CONNECTING.
 */
fun reduceScaleLink(state: ScaleConnectionState, event: ScaleLinkEvent): ScaleConnectionState =
    when (event) {
        ScaleLinkEvent.GATT_DISCONNECTED,
        ScaleLinkEvent.CONNECT_TIMEOUT,
        ScaleLinkEvent.SUBSCRIPTION_FAILED -> ScaleConnectionState.DISCONNECTED
        ScaleLinkEvent.START_SCAN ->
            if (state == ScaleConnectionState.DISCONNECTED) ScaleConnectionState.SCANNING else state
        ScaleLinkEvent.STOP_SCAN, ScaleLinkEvent.SCAN_TIMEOUT, ScaleLinkEvent.SCAN_FAILED ->
            if (state == ScaleConnectionState.SCANNING) ScaleConnectionState.DISCONNECTED else state
        ScaleLinkEvent.CONNECT_REQUEST ->
            if (acceptsScaleConnect(state)) {
                ScaleConnectionState.CONNECTING
            } else {
                state
            }
        ScaleLinkEvent.SERVICES_READY -> ScaleConnectionState.CONNECTED
        ScaleLinkEvent.GATT_CONNECTED,
        ScaleLinkEvent.SERVICES_FAILED,
        ScaleLinkEvent.DISCONNECT_REQUEST,
        -> state
    }

/**
 * Frame merge for the notify path: weight and body-composition arrive in
 * separate packets (commands `0x10`/`0x11`), each carrying only its own
 * fields. A present field always wins; stability is meaningful only on
 * weight frames, so a composition frame never flips it.
 */
fun ScaleReading.mergedWith(previous: ScaleReading?): ScaleReading = ScaleReading(
    weightKg = weightKg ?: previous?.weightKg,
    weightStable = if (weightKg != null) weightStable else (previous?.weightStable ?: false),
    impedanceOhm = impedanceOhm ?: previous?.impedanceOhm,
    displayUnit = displayUnit ?: previous?.displayUnit,
)

/**
 * Mirrors `maybeSaveWeighIn`'s entry guards: non-positive impedance is
 * partial contact, not a measurement, and without a tail-averaged weight
 * there is nothing to persist. Everything downstream (composition math,
 * profile/history/ledger writes, auto-disconnect push) runs only past this.
 */
fun shouldSaveWeighIn(impedanceOhm: Int, averageWeightKg: Double?): Boolean =
    impedanceOhm > 0 && averageWeightKg != null

/**
 * Weigh-in completeness (second sweep): a connected scale counts as "you can
 * step off" only once weight *and* impedance have both arrived — the two
 * notify packets (`0x10`/`0x11`) land separately and the merged reading holds
 * the latest of each. Shared by the Heart screen banner and the debug icon so
 * they can't disagree.
 */
fun ScaleReading?.isWeighInComplete(): Boolean =
    this?.weightKg != null && this.impedanceOhm != null
