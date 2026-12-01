package com.carlosrpg.cherry.quicksettings.cluster

/**
 * "Waze on both screens": decides when to send a dual-window app to the cluster, seeing its main
 * screen come up on the centre display. It is sent
 * - when it has come to the front (another app was in front before, or its start screen showed), and
 * - when it has no window on the cluster (it was closed and restarted, possibly without any other
 *   screen showing up in between), unless it was brought back from the drawer since it came to the front.
 * After a send it stays quiet for [quietMs]: the screens that come and go while the windows settle
 * must not count, or it is sent again and again. Sending while its cluster window is there only
 * switches the cluster's view.
 *
 * @param mainActivities package -> class of the activity that shows its map.
 * @param startActivities package -> class of the activity it starts with (a splash screen).
 */
class DualNavTrigger(
    private val mainActivities: Map<String, String>,
    private val startActivities: Map<String, String> = emptyMap(),
    private val quietMs: Long = 10_000L,
) {
    private var lastPackage: String? = null
    private var armed = false
    private var frontSince = Long.MIN_VALUE
    private var quietUntil = Long.MIN_VALUE

    /**
     * The screen now in front as "package/class", at [now] (ms). [clusterWindow]: whether its package has a window on
     * the cluster (null: unknown); [lastBringBack]: when the drawer last brought an app back. True when it should be
     * sent to the cluster.
     */
    fun onFront(
        front: String?, enabled: Boolean, onCluster: String?, clusterWindow: Boolean?, lastBringBack: Long, now: Long,
    ): Boolean {
        if (front == null || now < quietUntil) return false // unknown, or settling after a send
        val pkg = front.substringBefore('/')
        val cls = front.substringAfter('/')
        if (pkg != lastPackage || cls == startActivities[pkg]) {
            armed = pkg in mainActivities
            frontSince = now
        }
        lastPackage = pkg
        if (cls != mainActivities[pkg]) return false
        val missing = clusterWindow == false && lastBringBack < frontSince
        if (!armed && !missing) return false
        armed = false
        if (!enabled || (onCluster != null && onCluster != pkg)) return false
        quietUntil = now + quietMs
        return true
    }
}
