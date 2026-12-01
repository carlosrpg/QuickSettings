package com.carlosrpg.cherry.quicksettings.cluster

/**
 * "Waze on both screens": decides when to send a dual-window app to the cluster. Once each time it
 * comes to the front, so a bring-back from the drawer while it stays in front is left alone; and
 * only once its main screen is the activity in front (on a cold start its splash screen comes first,
 * and a send then merges both windows into one on the centre display). Sending again when its windows
 * are already in place is harmless (nothing moves), so it does not depend on knowing whether the app
 * is still on the cluster: it may have been closed and reopened without this app hearing of it.
 *
 * @param mainActivities package -> class of the activity that shows its map.
 */
class DualNavTrigger(private val mainActivities: Map<String, String>) {
    private var lastPackage: String? = null
    private var armed = false

    /** The activity now in front as "package/class"; true when its package should be sent to the cluster. */
    fun onFront(front: String?, enabled: Boolean, onCluster: String?): Boolean {
        if (front == null) return false // unknown (no usage access): keep the last one
        val pkg = front.substringBefore('/')
        if (pkg != lastPackage) armed = pkg in mainActivities
        lastPackage = pkg
        if (!armed || front.substringAfter('/') != mainActivities[pkg]) return false
        armed = false
        return enabled && (onCluster == null || onCluster == pkg)
    }
}
