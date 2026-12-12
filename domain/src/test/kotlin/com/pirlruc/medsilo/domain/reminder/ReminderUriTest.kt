package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.ALIAS
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.slot
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.uuid
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReminderUriTest {
    @Test
    fun openLinkRoundTrips() {
        val text = ReminderUris.open(ALIAS, 42)!!
        assertEquals("medsilo-open://$ALIAS/42", text)
        assertEquals(ReminderUri.Open(ALIAS, 42), ReminderUris.parse(text))
        assertNull(ReminderUris.open("BAD", 1))
        assertNull(ReminderUris.open(ALIAS, -1))
        assertNull(ReminderUris.open(ALIAS, 1_000_000_000))
    }

    @Test
    fun actionLinkRoundTripsForEveryVerb() {
        for (verb in ActionVerb.entries) {
            val text = ReminderUris.action(ALIAS, slot(1, 20_000, 480), verb)!!
            assertEquals(ReminderUri.Action(ALIAS, slot(1, 20_000, 480), verb), ReminderUris.parse(text))
        }
        assertEquals("medsilo-action://$ALIAS/${uuid(0xa1)}/20000/480/skip", ReminderUris.action(ALIAS, slot(), ActionVerb.SKIPPED))
        assertNull(ReminderUris.action("BAD", slot(), ActionVerb.TAKEN))
        assertNull(ReminderUris.action(ALIAS, DoseSlot("x", 1, 1), ActionVerb.TAKEN))
    }

    @Test
    fun unknownOrMalformedLinksAreRejected() {
        val u = uuid(0xa1)
        val bad = listOf(
            null, "", "http://x/1", "medsilo-open://", "medsilo-open://$ALIAS", "medsilo-open://$ALIAS/", "medsilo-open://$ALIAS/1/2",
            "medsilo-open://${"a".repeat(33)}/1", "medsilo-open://${ALIAS.uppercase()}/1", "medsilo-open://$ALIAS/+1", "medsilo-open://$ALIAS/01",
            "medsilo-open://$ALIAS/-1", "medsilo-open://$ALIAS/1?x=1", "medsilo-open://$ALIAS/1000000000", "medsilo-open://$ALIAS/99999999999999",
            "MEDSILO-OPEN://$ALIAS/1", "medsilo-action://$ALIAS/$u/1/2", "medsilo-action://$ALIAS/$u/1/2/taken/x", "medsilo-action://$ALIAS/$u/1/2/TAKEN",
            "medsilo-action://$ALIAS/$u/1/2/delete", "medsilo-action://$ALIAS/nope/1/2/taken", "medsilo-action://$ALIAS/$u/1/1440/taken",
            "medsilo-action://$ALIAS/$u/-1/5/taken", "medsilo-action://$ALIAS/$u/1/2/taken#f", "medsilo-action://UP/$u/1/2/taken",
            "medsilo-action://$ALIAS/$u/x/2/taken", "medsilo-action://$ALIAS/$u/1/x/taken", "medsilo-action://" + "a".repeat(400),
        )
        for (text in bad) assertNull(ReminderUris.parse(text), text)
    }
}
