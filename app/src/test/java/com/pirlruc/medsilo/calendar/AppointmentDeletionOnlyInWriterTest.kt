package com.pirlruc.medsilo.calendar

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** L2 guard: `appointment_event` rows go with an appointment only through [CalendarWriter], which removes the calendar event first. */
class AppointmentDeletionOnlyInWriterTest {
    @Test
    fun onlyTheWriterAndTheDatabaseDeclarationNameTheAppointmentDeletion() {
        val files = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(files.size > 50)
        val users = files.filter { file -> file.readLines().any { "appointmentDeletion()" in it } }.map { it.name }.sorted()
        assertEquals(listOf("CalendarWriter.kt", "MedsiloDatabase.kt"), users)
    }
}
