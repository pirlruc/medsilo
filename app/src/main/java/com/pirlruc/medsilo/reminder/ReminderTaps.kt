package com.pirlruc.medsilo.reminder

import android.content.Intent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Aliases from reminder taps on their way to the lock view model. The activity reads only the `alias` extra of an intent
 * (no other extra, not the data); the newest alias waits here until something collects it, and the lock view model
 * decides whether it may be acted on (only after unlock).
 */
internal class ReminderTaps {
    private val channel = Channel<String>(Channel.CONFLATED)

    /** Each offered alias once, newest first if several arrived before collection. */
    val aliases: Flow<String> = channel.receiveAsFlow()

    /** Takes the `alias` extra of [intent], when it has one. */
    fun offer(intent: Intent?) {
        intent?.getStringExtra(ReminderIntents.EXTRA_ALIAS)?.let { channel.trySend(it) }
    }
}
