package com.pirlruc.medsilo.ui.records

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.data.AttachResult
import com.pirlruc.medsilo.data.RecordRepository
import com.pirlruc.medsilo.data.SaveResult
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordQuery
import java.io.InputStream
import kotlinx.coroutines.flow.Flow

/** What the records screens read and write. [RepositoryRecords] is the production one; tests pass fakes. */
interface RecordsData {
    fun observeRecords(query: RecordQuery): Flow<List<MedicalRecord>>

    fun observeRecord(id: String): Flow<MedicalRecord?>

    fun observeTags(): Flow<List<String>>

    suspend fun save(id: String?, draft: RecordDraft): SaveResult

    suspend fun deleteRecord(id: String): Boolean

    suspend fun attach(recordId: String, source: ImportSource): AttachResult

    suspend fun removeAttachment(id: String): Boolean

    /** Blocking; call it from an IO dispatcher. */
    fun openStream(info: AttachmentInfo): InputStream?

    suspend fun openPdf(info: AttachmentInfo): ParcelFileDescriptor?
}

/** Forwards every call to the open person's [RecordRepository]. */
class RepositoryRecords(private val repository: RecordRepository) : RecordsData {
    override fun observeRecords(query: RecordQuery): Flow<List<MedicalRecord>> = repository.observeRecords(query)

    override fun observeRecord(id: String): Flow<MedicalRecord?> = repository.observeRecord(id)

    override fun observeTags(): Flow<List<String>> = repository.observeTags()

    override suspend fun save(id: String?, draft: RecordDraft): SaveResult = repository.save(id, draft)

    override suspend fun deleteRecord(id: String): Boolean = repository.deleteRecord(id)

    override suspend fun attach(recordId: String, source: ImportSource): AttachResult = repository.attach(recordId, source)

    override suspend fun removeAttachment(id: String): Boolean = repository.removeAttachment(id)

    override fun openStream(info: AttachmentInfo): InputStream? = repository.openStream(info)

    override suspend fun openPdf(info: AttachmentInfo): ParcelFileDescriptor? = repository.openPdf(info)
}

/**
 * Everything the records screens need while one person's database is open. [key] is the repository
 * instance: it changes on every unlock and person switch, and the screens' state holders go with it.
 */
class RecordsSession(
    val key: Any,
    val data: RecordsData,
    val importer: (Uri) -> ImportSource,
    val capture: CaptureFiles,
    val thumbnails: ThumbnailCache,
)

/** The open session, or null while the records are locked. */
fun AppContainer.recordsSession(): RecordsSession? {
    val repository = try {
        records
    } catch (_: IllegalStateException) {
        return null
    }
    return RecordsSession(repository, RepositoryRecords(repository), contentImporter::fromUri, captureFiles, thumbnails)
}
