package com.pirlruc.medsilo.export

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.export.ExportDestination
import com.pirlruc.medsilo.domain.export.PlainExportWarning
import com.pirlruc.medsilo.domain.export.ics.IcsWriter
import kotlinx.coroutines.CoroutineScope

/**
 * The `.ics` path the appointment screens use: [warning] says exactly what leaves (show it and wait for Continue),
 * then [export] writes the file and starts its 15-minute timer. The text is built once from the appointment's own
 * opt-ins and labels, so the warning and the file always agree. It takes no person name.
 */
class IcsExport(private val files: ExportFiles, private val writer: IcsWriter) {
    /** The warning for sharing [appointment] as a file: destination share, with the exact lines that leave. */
    fun warning(appointment: Appointment, labels: EventLabels): PlainExportWarning = PlainExportWarning(
        destination = ExportDestination.SHARE,
        preview = EventText.of(appointment, labels).lines(),
    )

    /**
     * Writes the file for [appointment]. Call only after the person accepted [warning]. The timer runs in [timerScope],
     * the open session's scope, so it stops when the session ends.
     * @throws IllegalArgumentException when the appointment is cancelled.
     */
    fun export(appointment: Appointment, labels: EventLabels, timerScope: CoroutineScope): ExportFiles.Export =
        files.write(ExportName.EVENT, writer.write(appointment, EventText.of(appointment, labels)), timerScope)
}
