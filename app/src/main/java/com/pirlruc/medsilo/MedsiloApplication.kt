package com.pirlruc.medsilo

import android.app.Application
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.room.Room
import com.pirlruc.medsilo.data.MedicationRepository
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
import com.pirlruc.medsilo.data.security.PrefsFileSync
import com.pirlruc.medsilo.data.security.PrefsSlotStore
import com.pirlruc.medsilo.data.security.SecurePreferences
import com.pirlruc.medsilo.data.security.commitObserved
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.domain.lock.Slots
import com.pirlruc.medsilo.domain.person.InstallState
import com.pirlruc.medsilo.domain.person.PeopleCodec
import com.pirlruc.medsilo.domain.person.PeopleState
import com.pirlruc.medsilo.domain.person.PeopleStore
import com.pirlruc.medsilo.domain.person.PersonIds
import com.pirlruc.medsilo.domain.person.PersonNames
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.domain.person.PersonSelection
import com.pirlruc.medsilo.reminder.ReminderServices
import com.pirlruc.medsilo.ui.lock.BiometricMasterWrap
import com.pirlruc.medsilo.ui.reminders.ReminderAccessPort
import com.pirlruc.medsilo.ui.reminders.SystemReminderAccess
import java.io.File
import java.security.SecureRandom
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

/** Points inside creating and deleting a person where a test may stop the process, to prove every half-way state is safe. */
internal enum class PersonStep {
    /** Delete: the person left, their work was stopped and joined. */
    LEFT,

    /** Delete: the key slot is removed and synced. */
    KEY_REMOVED,

    /** Delete: reminder state is gone. */
    REMINDERS_REMOVED,

    /** Delete: the attachment directory is gone. */
    ATTACHMENTS_REMOVED,

    /** Delete: the database files are gone. */
    DATABASE_REMOVED,

    /** Delete: the registry row is gone. */
    ROW_REMOVED,
}

/** Hand-written composition root. No DI framework. */
class AppContainer internal constructor(
    val application: Application,
    private val credentials: SharedPreferences,
    private val opener: DatabaseOpener,
    private val credentialSync: () -> Boolean,
    internal val biometrics: BiometricMasterWrap? = null,
    private val storage: StorageDirs = StorageDirs.of(application),
    private val vaultDispatcher: CoroutineDispatcher = Dispatchers.IO,
    remindersFactory: (Keyring) -> ReminderServices = { ReminderServices.production(application, it) },
    private val afterStep: (PersonStep) -> Unit = {},
    private val random: SecureRandom = SecureRandom(),
) {
    val personSelection = PersonSelection()
    private val slots = PrefsSlotStore(credentials, credentialSync)
    private val peopleStore = PeopleStore(slots)

    /** Setup is allowed only on a phone with nothing on it, so a damaged credentials file is never written over. */
    val keyring = Keyring(slots, ::lockoutSample, random) { installState() == InstallState.FRESH }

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
        PrefsFileSync(File(application.dataDir, "shared_prefs"), CredentialKeys.FILE)::sync,
        BiometricMasterWrap(KeystoreBiometricCipherSource()),
    )

    fun isDatabaseOpen(): Boolean = database != null

    fun databaseFileName(): String = PersonRegistry.fileName(personSelection.id)

    /**
     * What this install is. [InstallState.OLD_INSTALL] and [InstallState.KEYS_LOST] block the app: nothing unlocks, sweeps,
     * prunes or writes, and the person sees a fixed explanation.
     */
    fun installState(): InstallState {
        val provisioned = keyring.isProvisioned()
        return InstallState.classify(provisioned, slots.present(Slots.PEOPLE), leftovers = !provisioned && hasLeftovers())
    }

    /** Anything an earlier setup could have left: key slots, a database file, or an attachment file. Reads names only. */
    private fun hasLeftovers(): Boolean {
        val keyed = slots.names().any { it.startsWith(VAULT_PREFIX) || it in CREDENTIAL_SLOTS }
        val databases = databaseDirectory().listFiles().orEmpty().any { it.name.startsWith("medsilo") && it.name.endsWith(".db") }
        return keyed || databases || attachmentStore.hasAnyCiphertext()
    }

    /** The registry of people as stored. [PeopleState.Unreadable] makes [people] list slots and refuses add and delete. */
    internal fun peopleState(): PeopleState = peopleStore.read()

    /** True when the registry slot exists but cannot be read: names are replaced by "Person N" and nothing can be added or deleted. */
    fun peopleUnreadable(): Boolean = peopleState() == PeopleState.Unreadable

    /** The owner first, then the registered people. With an unreadable registry, one numbered row per key slot. */
    fun people(): List<PersonRecord> = listOf(PersonRegistry.owner()) + when (val state = peopleState()) {
        is PeopleState.Ready -> state.rows
        PeopleState.Missing -> emptyList()
        PeopleState.Unreadable -> peopleStore.keyedIds().mapIndexed { index, id ->
            PersonRecord(id, PersonRegistry.fileName(id), application.getString(R.string.home_person_numbered, index + 1))
        }
    }

    /** True when the person's key slot exists. A row without one is unavailable and can only be deleted. */
    fun isAvailable(id: String): Boolean = keyring.hasPerson(id)

    /**
     * Adds a person while unlocked and the registry is readable: one commit holds the key slot and the row, then the file and
     * its directory are synced. Null when any step fails; then neither the slot nor the row remains. The id is random and proven
     * free of rows, key slots, database files and attachment directories.
     */
    @Synchronized
    fun createPerson(name: String): PersonRecord? {
        val ready = peopleState() as? PeopleState.Ready
        val label = PersonNames.normalize(name)
        if (ready == null || label == null || !keyring.isOpen() || installState() != InstallState.READY) return null
        if (ready.rows.any { PersonNames.same(it.label, label) }) return null
        val id = PersonIds.fresh(random) { taken(it, ready.rows) }
        val record = PersonRecord(id, PersonRegistry.fileName(id), label)
        val bytes = PeopleCodec.encode(ready.rows + record)?.toByteArray(Charsets.UTF_8) ?: return null
        return record.takeIf { keyring.addPerson(id, bytes) }
    }

    private fun taken(id: String, rows: List<PersonRecord>): Boolean =
        rows.any { it.id == id } || keyring.hasPerson(id) || databaseFiles(id).any { it.exists() } || attachmentStore.hasDirectory(id)

    /**
     * Deletes a non-owner person while the registry is readable. Order matters so a crash leaves a visible, finishable row:
     * leave the person, stop and join every file and database coroutine, drop the key slot and sync, remove reminder state,
     * delete the files and check they are gone, then the registry row. Safe to repeat. The join runs outside the monitor,
     * because a coroutine may be waiting in [personKeyCopy].
     */
    fun deletePerson(id: String): Boolean {
        if (!leaveForDelete(id)) return false
        afterStep(PersonStep.LEFT)
        runBlocking { retireVault().forEach { it.join() } }
        return finishDelete(id)
    }

    @Synchronized
    private fun leaveForDelete(id: String): Boolean {
        val ready = peopleState() as? PeopleState.Ready
        if (id == PersonRegistry.DEFAULT_ID || ready == null || !PersonRegistry.contains(ready.rows, id)) return false
        return id != personSelection.id || switchPerson(PersonRegistry.DEFAULT_ID)
    }

    /**
     * Each step must succeed before the next starts, and a false answer keeps the row visible so the delete can be repeated.
     * Reminder state goes before the registry row, so nothing of this person outlives the visible row.
     */
    @Synchronized
    private fun finishDelete(id: String): Boolean = listOf<Pair<PersonStep, () -> Boolean>>(
        PersonStep.KEY_REMOVED to { keyring.removePerson(id) },
        PersonStep.REMINDERS_REMOVED to { reminders.removePerson(id) },
        PersonStep.ATTACHMENTS_REMOVED to { attachmentStore.wipe(id) },
        PersonStep.DATABASE_REMOVED to { deleteDatabaseFiles(id) },
        PersonStep.ROW_REMOVED to { peopleStore.remove(id) },
    ).all { (step, run) -> run().also { done -> if (done) afterStep(step) } }

    /** Deletes the database and its journal files, and says whether none of them is left. */
    private fun deleteDatabaseFiles(id: String): Boolean {
        application.deleteDatabase(PersonRegistry.fileName(id))
        return databaseFiles(id).none { it.exists() }
    }

    private fun databaseFiles(id: String): List<File> {
        val main = File(databaseDirectory(), PersonRegistry.fileName(id))
        return listOf(main) + DATABASE_SUFFIXES.map { File(main.path + it) }
    }

    /** A copy of person [id]'s key for one file operation, or null while locked. The caller zeroes it. */
    @Synchronized
    internal fun personKeyCopy(id: String): ByteArray? = keyring.personKey(id)

    /**
     * Once per process start, without a key: remove files of unknown people, stale camera temps, and decrypted PDFs.
     * Nothing runs while the app is blocked. People's files go only when the registry is readable, and reminder state is
     * pruned under the same condition.
     */
    fun startupSweep() {
        if (installState().blocked) return
        val registered = (peopleState() as? PeopleState.Ready)?.rows?.map { it.id }?.toSet()?.plus(PersonRegistry.DEFAULT_ID)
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
        openSelected()
        true
    } catch (_: Exception) {
        // The keyring stays open so the other people remain reachable; nothing about the failure is kept or shown.
        closeDatabaseHandle()
        false
    }

    /**
     * Opens the database of the active person. When their records cannot be opened safely (see [recordsIntact]) it falls
     * back, in memory only, to the first person who has a key and intact records: the owner, then the others. It throws
     * when there is none, or while locked.
     */
    @Synchronized
    fun openDatabase() {
        if (database != null) return
        check(!installState().blocked) { "This install is blocked." }
        val id = (listOf(personSelection.id, PersonRegistry.DEFAULT_ID) + people().map { it.id }).distinct()
            .firstOrNull { keyring.hasPerson(it) && recordsIntact(it) }
        personSelection.id = id ?: error("Database key is unavailable.")
        openSelected()
    }

    /**
     * False when opening [id]'s database would replace records with an empty file: the file is missing or empty while
     * attachments exist, or the file is missing while a write-ahead log still holds data. A new person has neither.
     */
    internal fun recordsIntact(id: String): Boolean {
        val file = File(databaseDirectory(), PersonRegistry.fileName(id))
        val noRecords = !file.isFile || file.length() == 0L
        val strayLog = !file.exists() && File(file.path + "-wal").length() > 0L
        return !(noRecords && attachmentStore.hasCiphertext(id)) && !strayLog
    }

    private fun openSelected() {
        val id = personSelection.id
        check(recordsIntact(id)) { "The records cannot be opened safely." }
        val key = keyring.personKey(id) ?: error("Database key is unavailable.")
        val file = File(databaseDirectory(), PersonRegistry.fileName(id))
        val fresh = !file.isFile || file.length() == 0L
        val db = openChecked(key)
        passphrase = key
        database = db
        val repository = PersonProfileRepository(db.personProfileDao())
        profileRepository = repository
        // With an unreadable registry the label is a made-up "Person N": never store it in a database.
        val active = people().first { it.id == id }
        if (!peopleUnreadable()) runBlocking { repository.ensure(active.id, active.label) }
        val vaultScope = scope()
        val vault = Vault(vaultScope)
        val records = RecordRepository(db, attachmentStore, DecryptedPdf(storage.view), active.id, vault)
        val personId = active.id
        val medications = MedicationRepository(db, vault, onChanged = { repository -> reminders.publish(personId, repository) })
        openVault = OpenVault(vault, vaultScope, personId, records, ReadingRepository(db, vault), medications)
        // A database that was missing or empty has nothing to compare with: its attachments are never taken for orphans.
        if (!fresh) vaultScope.launch { runCatching { records.sweep() } }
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
        const val VAULT_PREFIX = "vault."
        val CREDENTIAL_SLOTS = setOf(Slots.PIN, Slots.RECOVERY, Slots.PEOPLE)
        val DATABASE_SUFFIXES = listOf("-journal", "-wal", "-shm")
        const val HEIF_API = Build.VERSION_CODES.P
    }
}
