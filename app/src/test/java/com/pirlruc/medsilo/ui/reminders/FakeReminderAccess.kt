package com.pirlruc.medsilo.ui.reminders

/** A [ReminderAccessPort] with every system fact as a switch, and counters for the calls the settings make. */
internal class FakeReminderAccess(
    override var sdk: Int = 36,
    var on: Boolean = true,
    var granted: Boolean = true,
    var exact: Boolean = true,
    var wasAsked: Boolean = false,
) : ReminderAccessPort {
    var rearms = 0
    var channelsPrepared = 0

    override fun notificationsOn(): Boolean = on

    override fun permissionGranted(): Boolean = granted

    override fun exactAllowed(): Boolean = exact

    override fun asked(): Boolean = wasAsked

    override fun markAsked() {
        wasAsked = true
    }

    override fun prepareChannels() {
        channelsPrepared += 1
    }

    override fun rearm() {
        rearms += 1
    }
}
