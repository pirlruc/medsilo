package com.pirlruc.medsilo

import android.app.Application
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.room.Room
import com.pirlruc.medsilo.data.MedicationRepository
import com.pirlruc.medsilo.data.PersonDirectory
import com.pirlruc.medsilo.data.PersonProfileRepository
import com.pirlruc.medsilo.data.ReadingRepository
import com.pirlruc.medsilo.data.RecordRepository
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.csv.ContentResolverCsvFileReader
import com.pirlruc.medsilo.data.csv.CsvFileReader
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ContentImporter
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.StorageDirs
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.HealthConnectReader
import com.pirlruc.medsilo.data.health.HealthReaderPort
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.security.CredentialKeys
import com.pirlruc.medsilo.data.security.KeystoreBiometricCipherSource
import com.pirlruc.medsilo.data.security.PrefsSlotStore
import com.pirlruc.medsilo.data.security.SecurePreferences
import com.pirlruc.medsilo.data.security.commitObserved
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.domain.person.PersonSelection
import com.pirlruc.medsilo.reminder.ReminderServices
import com.pirlruc.medsilo.ui.lock.BiometricMasterWrap
import com.pirlruc.medsilo.ui.reminders.ReminderAccessPort
import com.pirlruc.medsilo.ui.reminders.SystemReminderAccess
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

class MedsiloApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        System.loadLibrary("sqlcipher")
        container = AppContainer(this)
        container.startupSweep()
        // Alarms do not survive a force stop, and an exact-alarm revoke kills the process: every start re-arms, off the main thread.
        container.reminders.rearmAsync()
    }
}

/** Opens one person's encrypted database file with the unwrapped SQLCipher key. */
internal typealias DatabaseOpener = (fileName: String, passphrase: ByteArray) -> MedsiloDatabase

/** One opened database's vault and the repositories built on it. They share the vault, so one lock cancels them all. */
internal class OpenVault(
    val vault: Vault,
    val scope: CoroutineScope,
    val personId: String,
    val records: RecordRepository,
    val readings: ReadingRepository,
    val medications: MedicationRepository,
)

/** Hand-written composition root. No DI framework. */
class AppContainer internal constructor(
    val application: Application,
    private val credentials: SharedPreferences,
    private val opener: DatabaseOpener,
    internal val biometrics: BiometricMasterWrap? = null,
    private val storage: StorageDirs = StorageDirs.of(application),
    private val vaultDispatcher: CoroutineDispatcher = Dispatchers.IO,
    remindersFactory: (Keyring) -> ReminderServices = { ReminderServices.production(application, it) },
) {
    val personSelection = PersonSelection()
    val keyring = Keyring(PrefsSlotStore(credentials), ::lockoutSample)

    /** The reminder engine: alarms, notifications and the Keystore file under one monitor. It outlives locks and owns no decrypted state. */
    internal val reminders: ReminderServices = remindersFactory(keyring)

    @Volatile
    private var database: MedsiloDatabase? = null

    @Volatile
    private var profileRepository: PersonProfileRepository? = null

    /**
     * Parent of every file or database coroutine the records layer starts. Cancelled on lock and on person
     * switch, and joined before a person is deleted. A fresh job replaces it afterwards.
     */
    @Volatile
    internal var vaultJob: Job = SupervisorJob()
        private set

    /**
     * The one page bitmap the OCR pipeline may keep alive in this process. It spans sessions on purpose: an ML Kit task
     * outlives a cancelled scan, and a re-unlock may start the next scan while the old task still runs.
     */
    internal val ocrPermit = Semaphore(1)

    private val retired = java.util.concurrent.CopyOnWriteArrayList<Job>()

    /** Published by one write per session and cleared on close, so a reader never sees repositories of two sessions. */
    @Volatile
    private var openVault: OpenVault? = null

    /** Owner of the encrypted attachment files. Works while the database is closed; it needs only a key copy. */
    val attachmentStore = AttachmentStore(storage, ::personKeyCopy, Build.VERSION.SDK_INT >= HEIF_API)

    /** Picker results to import sources. */
    val contentImporter = ContentImporter(application.contentResolver)

    /** Health Connect, read-only; app-scoped, no person state. */
    internal val healthReader: HealthReaderPort by lazy { HealthConnectReader(application) }

    /** Reminder permission state for the settings rows and the Today note; app-wide, it holds no person state. */
    internal val reminderAccess: ReminderAccessPort by lazy { SystemReminderAccess(application, reminders::rearmAsync) }

    /** Reads one picked CSV file; app-scoped like [contentImporter]. */
    val csvFiles: CsvFileReader = ContentResolverCsvFileReader(application.contentResolver)

    /** Camera temp files and the FileProvider grant behind them. */
    val captureFiles = CaptureFiles(application, storage.capture)

    /** Decoded thumbnails, in memory only; emptied on lock and on person switch. */
    val thumbnails = ThumbnailCache()

    /** SQLCipher keeps this array while the database is open. It is zeroed only after close(). */
    private var passphrase: ByteArray? = null

    val profiles: PersonProfileRepository
        get() = profileRepository ?: error("Records are locked until PIN or recovery unwraps the database key.")

    /** Records, tags, and attachments of the active person. Locked until the database is open. */
    val records: RecordRepository
        get() = openVault?.records ?: error("Records are locked until PIN or recovery unwraps the database key.")

    /**
     * The open person's vault and both repositories, or null while locked. Read it once per use: it is replaced as a
     * whole on unlock and person switch, so its repositories always belong to the same session.
     */
    internal fun openVault(): OpenVault? = openVault

    init {
        val saved = credentials.getString(ACTIVE_PERSON, null)
        if (!saved.isNullOrBlank() && PersonRegistry.contains(people(), saved)) {
            personSelection.id = saved
        }
        reminders.queueListener = ::drainOpenVault
    }

    /** Production wiring: Keystore prefs and SQLCipher-backed Room. */
    constructor(application: Application) : this(
        application,
        SecurePreferences.open(application, CredentialKeys.FILE),
        { fileName, passphrase ->
            Room.databaseBuilder(application, MedsiloDatabase::class.java, fileName)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .build()
        },
        BiometricMasterWrap(KeystoreBiometricCipherSource()),
    )

    fun isDatabaseOpen(): Boolean = database != null

    fun databaseFileName(): String = PersonRegistry.fileName(personSelection.id)

    fun people(): List<PersonRecord> = directory().read()

    /** True when the person's key slot exists. A row without one is unavailable and can only be deleted. */
    fun isAvailable(id: String): Boolean = keyring.hasPerson(id)

    /** Adds a person while unlocked: key slot first, then the registry line; the slot is rolled back if that write fails. */
    @Synchronized
    fun createPerson(name: String): PersonRecord? {
        val record = if (keyring.isOpen()) directory().prepare(name) else null
        if (record == null || !keyring.addPerson(record.id)) return null
        attachmentStore.wipe(record.id)
        if (!directory().append(record)) {
            keyring.removePerson(record.id)
            return null
        }
        return record
    }

    /**
     * Deletes a non-owner person. Order matters so a crash leaves a visible, finishable row: leave the
     * person, stop and join every file and database coroutine, drop the key slot, delete the files and
     * the database, then the registry row. Safe to repeat. The join runs outside the monitor, because a
     * coroutine may be waiting in [personKeyCopy].
     */
    fun deletePerson(id: String): Boolean {
        if (!leaveForDelete(id)) return false
        runBlocking { retireVault().forEach { it.join() } }
        return finishDelete(id)
    }

    @Synchronized
    private fun leaveForDelete(id: String): Boolean {
        if (id == PersonRegistry.DEFAULT_ID || !PersonRegistry.contains(people(), id)) return false
        return id != personSelection.id || switchPerson(PersonRegistry.DEFAULT_ID)
    }

    @Synchronized
    private fun finishDelete(id: String): Boolean {
        if (!keyring.removePerson(id)) return false
        // Reminder state goes before the registry row, so a recreate with the same id cannot meet leftovers. False keeps
        // the row visible and the delete retryable.
        if (!reminders.removePerson(id)) return false
        attachmentStore.wipe(id)
        application.deleteDatabase(PersonRegistry.fileName(id))
        return directory().remove(id)
    }

    /** A copy of person [id]'s key for one file operation, or null while locked. The caller zeroes it. */
    @Synchronized
    internal fun personKeyCopy(id: String): ByteArray? = keyring.personKey(id)

    /** Once per process start, without a key: remove files of unknown people, stale camera temps, and decrypted PDFs. */
    fun startupSweep() {
        val registered = directory().readOrNull()?.map { it.id }?.toSet()
        bestEffort { attachmentStore.startupSweep(registered, keyring::hasPerson, System.currentTimeMillis()) }
        if (registered != null) reminders.pruneAsync(registered)
    }

    /** Housekeeping that is retried at the next start or unlock, so a failure here only leaves files for that run. */
    private fun bestEffort(block: () -> Unit) {
        scope().launch { runCatching(block) }
    }

    /** Suspends until every coroutine now running in the vault (sweeps, imports) has finished. */
    internal suspend fun joinVault() {
        vaultJob.children.toList().forEach { it.join() }
    }

    private fun scope(): CoroutineScope = CoroutineScope(vaultJob + vaultDispatcher)

    /**
     * Makes [id] the active person and opens their database when unlocked. The lock stays as it is. False when the
     * person is unknown, or when the database could not be opened: then it is closed and selecting the same person again retries.
     */
    @Synchronized
    fun switchPerson(id: String): Boolean {
        if (!PersonRegistry.contains(people(), id) || !keyring.hasPerson(id)) return false
        if (id == personSelection.id) return database != null || !keyring.isOpen() || openOrClose()
        val wasOpen = database != null
        closeDatabaseHandle()
        personSelection.id = id
        if (!credentials.edit().putString(ACTIVE_PERSON, id).commitObserved()) return false
        return !(wasOpen || keyring.isOpen()) || openOrClose()
    }

    /** True when the database opened. Any failure (a migration, a damaged file) ends closed instead of crashing the caller. */
    private fun openOrClose(): Boolean = try {
        openDatabase()
        true
    } catch (_: Exception) {
        // The keyring stays open so the other people remain reachable; nothing about the failure is kept or shown.
        closeDatabaseHandle()
        false
    }

    @Synchronized
    fun openDatabase() {
        if (database != null) return
        val key = keyring.personKey(personSelection.id) ?: error("Database key is unavailable.")
        val db = openChecked(key)
        passphrase = key
        database = db
        val repository = PersonProfileRepository(db.personProfileDao())
        profileRepository = repository
        val active = people().first { it.id == personSelection.id }
        runBlocking { repository.ensure(active.id, active.label) }
        val vaultScope = scope()
        val vault = Vault(vaultScope)
        val records = RecordRepository(db, attachmentStore, DecryptedPdf(storage.view), active.id, vault)
        val personId = active.id
        val medications = MedicationRepository(db, vault, onChanged = { repository -> reminders.publish(personId, repository) })
        openVault = OpenVault(vault, vaultScope, personId, records, ReadingRepository(db, vault), medications)
        vaultScope.launch { runCatching { records.sweep() } }
        vaultScope.launch { syncReminders(personId, medications, publish = true) }
    }

    /**
     * Applies the person's queued notification outcomes, then (on open) publishes their rules. Runs as a child of the
     * session's vault with the repository and id captured, so a lock or switch cancels it. A failure leaves the queue and
     * the previous rules as they were; the next open tries again.
     */
    private suspend fun syncReminders(personId: String, medications: MedicationRepository, publish: Boolean): Boolean = try {
        reminders.drain(personId, medications)
        !publish || reminders.publish(personId, medications)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    /** After an outcome was queued for [personId]: when that person's vault is open, drain it so Today updates at once. */
    private fun drainOpenVault(personId: String) {
        val open = openVault ?: return
        if (open.personId == personId) open.scope.launch { syncReminders(personId, open.medications, publish = false) }
    }

    private fun openChecked(key: ByteArray): MedsiloDatabase {
        var opened: MedsiloDatabase? = null
        try {
            return opener(databaseFileName(), key).also {
                opened = it
                it.openHelper.writableDatabase
            }
        } catch (error: Exception) {
            opened?.close()
            key.fill(0)
            throw error
        }
    }

    /** Close the database, then zero the passphrase array. Never the other way round. */
    @Synchronized
    fun closeDatabase() {
        closeDatabaseHandle()
    }

    /** Cancel the vault now and start a fresh one. The cancelled jobs are returned (and kept) so a delete can join them. */
    private fun retireVault(): List<Job> {
        val old = vaultJob
        old.cancel()
        vaultJob = SupervisorJob()
        retired.removeAll { it.isCompleted }
        retired += old
        return retired.toList()
    }

    private fun closeDatabaseHandle() {
        retireVault()
        thumbnails.clear()
        val db = database
        database = null
        profileRepository = null
        openVault = null
        db?.close()
        passphrase?.fill(0)
        passphrase = null
    }

    private fun directory(): PersonDirectory = PersonDirectory(databaseDirectory())

    private fun lockoutSample(): LockoutSample = LockoutSample(
        wallMs = System.currentTimeMillis(),
        elapsedMs = SystemClock.elapsedRealtime(),
        bootCount = Settings.Global.getInt(application.contentResolver, Settings.Global.BOOT_COUNT, 0),
    )

    private fun databaseDirectory(): File {
        val path = application.getDatabasePath(PersonRegistry.DEFAULT_FILE)
        return path.parentFile ?: application.filesDir
    }

    private companion object {
        const val ACTIVE_PERSON = "active_person"
        const val HEIF_API = Build.VERSION_CODES.P
    }
}
