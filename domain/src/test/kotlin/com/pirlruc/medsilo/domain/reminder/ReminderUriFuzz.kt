package com.pirlruc.medsilo.domain.reminder

/**
 * Jazzer entry for the notification links, which any app on the device may send. Parsing may not throw, and a link that
 * parses must be exactly the link the app itself would write for those parts.
 */
class ReminderUriFuzz {
    companion object {
        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val text = data.toString(Charsets.UTF_8)
            val parsed = ReminderUris.parse(text) ?: return
            val again = when (parsed) {
                is ReminderUri.Open -> {
                    check(parsed.alias.length <= Alias.MAX_LENGTH) { "alias too long" }
                    ReminderUris.open(parsed.alias, parsed.notifId)
                }
                is ReminderUri.Action -> {
                    check(parsed.alias.length <= Alias.MAX_LENGTH) { "alias too long" }
                    ReminderUris.action(parsed.alias, parsed.slot, parsed.verb)
                }
            }
            check(again == text) { "link not canonical" }
        }
    }
}
