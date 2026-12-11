package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationValidator

/** What a notification action does. [token] is the last segment of an action link. */
enum class ActionVerb(val token: String) {
    TAKEN("taken"),
    SKIPPED("skip"),
    SNOOZE("snooze"),
}

/** A parsed notification link. */
sealed interface ReminderUri {
    /** Opens the app from notification [notifId] of person [alias]. */
    data class Open(val alias: String, val notifId: Int) : ReminderUri

    /** Runs [verb] for [slot] of person [alias]. */
    data class Action(val alias: String, val slot: DoseSlot, val verb: ActionVerb) : ReminderUri
}

/**
 * The two private link forms used as PendingIntent data: `medsilo-open://<alias>/<notifId>` and
 * `medsilo-action://<alias>/<scheduleId>/<epochDay>/<minute>/<verb>`. [parse] is total and strict: anything with another
 * scheme, a query, a fragment, an extra or missing segment, a non-canonical number, an alias that is not 1 to 32
 * lower-case hex characters, or an unknown verb is rejected with null.
 */
object ReminderUris {
    private const val OPEN = "medsilo-open://"
    private const val ACTION = "medsilo-action://"
    private const val MAX_NOTIF_DIGITS = 9
    private const val ACTION_SEGMENTS = 5

    /** The open link, or null when [alias] or [notifId] is invalid. */
    fun open(alias: String, notifId: Int): String? = if (Alias.isValid(alias) &&
        notifId >= 0 &&
        notifId.toString().length <= MAX_NOTIF_DIGITS
    ) {
        "$OPEN$alias/$notifId"
    } else {
        null
    }

    /** The action link, or null when a part is invalid. */
    fun action(alias: String, slot: DoseSlot, verb: ActionVerb): String? = if (Alias.isValid(alias) &&
        Wire.slotValid(slot)
    ) {
        "$ACTION$alias/${slot.scheduleId}/${slot.epochDay}/${slot.minute}/${verb.token}"
    } else {
        null
    }

    /** The link [text] stands for, or null. */
    fun parse(text: String?): ReminderUri? = when {
        text == null || text.length > MAX_LENGTH -> null
        text.startsWith(OPEN) -> parseOpen(text.removePrefix(OPEN))
        text.startsWith(ACTION) -> parseAction(text.removePrefix(ACTION))
        else -> null
    }

    private fun parseOpen(rest: String): ReminderUri? {
        val parts = rest.split('/')
        val id = parts.getOrNull(1)?.takeIf { it.length <= MAX_NOTIF_DIGITS }?.let { Wire.int(it, 0..Int.MAX_VALUE) }
        return if (parts.size == 2 && Alias.isValid(parts[0]) && id != null) ReminderUri.Open(parts[0], id) else null
    }

    private fun parseAction(rest: String): ReminderUri? {
        val parts = rest.split('/')
        if (parts.size != ACTION_SEGMENTS || !Alias.isValid(parts[0]) || !MedicationValidator.isUuid(parts[1])) return null
        val slot = Wire.slot(parts[1], parts[2], parts[3])
        val verb = ActionVerb.entries.firstOrNull { it.token == parts[4] }
        return if (slot != null && verb != null) ReminderUri.Action(parts[0], slot, verb) else null
    }

    private const val MAX_LENGTH = 160
}
