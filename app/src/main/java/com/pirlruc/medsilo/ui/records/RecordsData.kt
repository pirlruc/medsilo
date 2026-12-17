package com.pirlruc.medsilo.ui.records

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.AttachResult
import com.pirlruc.medsilo.data.LabReviewSave
import com.pirlruc.medsilo.data.LabSaveResult
import com.pirlruc.medsilo.data.RecordRepository
import com.pirlruc.medsilo.data.SaveResult
import com.pirlruc.medsilo.data.TrendableAnalyte
import com.pirlruc.medsilo.data.VisitSaveResult
import com.pirlruc.medsilo.data.csv.CsvFileReader
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.PdfRendererPages
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.HealthReaderPort
import com.pirlruc.medsilo.data.ocr.LabScanner
import com.pirlruc.medsilo.data.ocr.MlKitTextRecognizer
import com.pirlruc.medsilo.data.ocr.PageRasterizer
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.ui.appointments.AppointmentClock
import com.pirlruc.medsilo.ui.appointments.AppointmentsData
import com.pirlruc.medsilo.ui.appointments.RepositoryAppointments
import com.pirlruc.medsilo.ui.appointments.SystemAppointmentClock
import com.pirlruc.medsilo.ui.appointments.WriterCalendar
import com.pirlruc.medsilo.ui.medication.MedicationData
import com.pirlruc.medsilo.ui.medication.RepositoryMedication
import com.pirlruc.medsilo.ui.readings.ReadingsData
import com.pirlruc.medsilo.ui.readings.RepositoryReadings
import com.pirlruc.medsilo.ui.reminders.ReminderAccessPort
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.Flow

/** What the records screens read and write. [RepositoryRecords] is the production one; tests pass fakes. */
interface RecordsData {
    fun observeRecords(query: RecordQuery): Flow<List<MedicalRecord>>

    fun observeRecord(id: String): Flow<MedicalRecord?>

    fun observeTags(): Flow<List<String>>

    suspend fun save(id: String?, draft: RecordDraft): SaveResult

    /** Creates a record from [draft] linked to [appointmentId]; the record is kept even when the link cannot be made. */
    suspend fun saveFromAppointment(draft: RecordDraft, appointmentId: String): VisitSaveResult

    suspend fun deleteRecord(id: String): Boolean

    suspend fun attach(recordId: String, source: ImportSource): AttachResult

    suspend fun removeAttachment(id: String): Boolean

    /** Blocking; call it from an IO dispatcher. */
    fun openStream(info: AttachmentInfo): InputStream?

    suspend fun openPdf(info: AttachmentInfo): ParcelFileDescriptor?

    /** Confirmed lab results of a record by display order. */
    fun observeLabResults(recordId: String): Flow<List<LabResult>>

    /** Analytes that have confirmed results, by catalogue order. */
    fun observeTrendable(): Flow<List<TrendableAnalyte>>

    /** The trend of one analyte over every confirmed result; null for an id the catalogue does not know. */
    fun observeTrend(analyteId: String): Flow<Trend?>

    /** Saves a lab review in one transaction; anything but `Saved` wrote nothing. */
    suspend fun saveLabReview(request: LabReviewSave): LabSaveResult

    /** Runs [block] as a vault child that a lock, person switch, or the caller's cancellation cancels. */
    suspend fun <T> inVaultCancellable(block: suspend () -> T): T

    /** Runs [action] once, off the main thread, when the vault closes or the handle is disposed. It must not block. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle
}

/** Forwards every call to the open person's [RecordRepository]. */
class RepositoryRecords(private val repository: RecordRepository) : RecordsData {
    override fun observeRecords(query: RecordQuery): Flow<List<MedicalRecord>> = repository.observeRecords(query)

    override fun observeRecord(id: String): Flow<MedicalRecord?> = repository.observeRecord(id)

    override fun observeTags(): Flow<List<String>> = repository.observeTags()

    override suspend fun save(id: String?, draft: RecordDraft): SaveResult = repository.save(id, draft)

    override suspend fun saveFromAppointment(draft: RecordDraft, appointmentId: String): VisitSaveResult =
        repository.saveFromAppointment(draft, appointmentId)

    override suspend fun deleteRecord(id: String): Boolean = repository.deleteRecord(id)

    override suspend fun attach(recordId: String, source: ImportSource): AttachResult = repository.attach(recordId, source)

    override suspend fun removeAttachment(id: String): Boolean = repository.removeAttachment(id)

    override fun openStream(info: AttachmentInfo): InputStream? = repository.openStream(info)

    override suspend fun openPdf(info: AttachmentInfo): ParcelFileDescriptor? = repository.openPdf(info)

    override fun observeLabResults(recordId: String): Flow<List<LabResult>> = repository.observeLabResults(recordId)

    override fun observeTrendable(): Flow<List<TrendableAnalyte>> = repository.observeTrendable()

    override fun observeTrend(analyteId: String): Flow<Trend?> = repository.observeTrend(analyteId)

    override suspend fun saveLabReview(request: LabReviewSave): LabSaveResult = repository.saveLabReview(request)

    override suspend fun <T> inVaultCancellable(block: suspend () -> T): T = repository.inVaultCancellable(block)

    override fun onVaultClosed(action: () -> Unit): DisposableHandle = repository.onVaultClosed(action)
}

/**
 * Everything the records screens need while one person's database is open. [key] is the repository
 * instance: it changes on every unlock and person switch, and the screens' state holders go with it.
 */
class RecordsSession(
    val key: Any,
    /** The person whose database is open, from the same [AppContainer.openVault] read as [data]. Titles come from it. */
    val personId: String,
    val data: RecordsData,
    val importer: (Uri) -> ImportSource,
    val capture: CaptureFiles,
    val thumbnails: ThumbnailCache,
    /** Reads lab values from an attachment. Built from the same repository as [data], so a switch cannot mix them. */
    val scanner: LabScanner,
    /** The readings of the same session. Built from the same [AppContainer.openVault] read as [data]. */
    val readings: ReadingsData,
    /** Health Connect, read-only. App-scoped: it holds no person state. */
    val health: HealthReaderPort,
    /** Reads one picked CSV file. App-scoped. */
    val csvFiles: CsvFileReader,
    /** Medicines, schedules, doses and stock of the same session, from the same [AppContainer.openVault] read as [data]. */
    val medications: MedicationData,
    /** Reminder permission state and the engine's re-arm. App-scoped: it holds no person state. */
    val reminderAccess: ReminderAccessPort,
    /** Appointments of the same session, from the same [AppContainer.openVault] read as [data]. */
    val appointments: AppointmentsData,
    /** Decides upcoming and past; the device clock outside tests. */
    val appointmentClock: AppointmentClock = SystemAppointmentClock(),
)

/** The open session, or null while the records are locked. */
fun AppContainer.recordsSession(): RecordsSession? {
    val open = openVault() ?: return null
    val repository = open.records
    val data = RepositoryRecords(repository)
    val rasterizer = PageRasterizer(data, Dispatchers.IO) { PdfRendererPages.open(it, Dispatchers.IO.limitedParallelism(1)) }
    val scanner = LabScanner(data, rasterizer, MlKitTextRecognizer(), ocrPermit)
    return RecordsSession(
        repository, open.personId, data, contentImporter::fromUri, captureFiles, thumbnails, scanner,
        RepositoryReadings(
            open.readings,
        ),
        healthReader, csvFiles,
        RepositoryMedication(
            open.medications,
        ),
        reminderAccess,
        RepositoryAppointments(
            open.appointments,
            open.calendarWriter,
            WriterCalendar(open.appointments, open.calendarWriter, calendar.port, calendar.labels, icsExport, open.scope, open.vault),
        ),
    )
}

/** The title for [personId]: the owner is "Me", the others use their label. Unknown ids read as the owner, as the home list does. */
fun AppContainer.personTitle(personId: String): String {
    val label = people().firstOrNull { it.id == personId && it.id != PersonRegistry.DEFAULT_ID }?.label
    return label ?: application.getString(R.string.person_me)
}
