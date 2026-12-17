package com.pirlruc.medsilo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.pirlruc.medsilo.calendar.CalendarServices
import com.pirlruc.medsilo.calendar.CalendarWriter
import com.pirlruc.medsilo.calendar.CleanupHost
import com.pirlruc.medsilo.calendar.PersonCalendarCleanup
import com.pirlruc.medsilo.data.AppointmentRepository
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
import com.pirlruc.medsilo.data.files.PersonLeftovers
import com.pirlruc.medsilo.data.files.StorageDirs
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.HealthConnectReader
import com.pirlruc.medsilo.data.health.HealthReaderPort
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.security.CredentialKeys
import com.pirlruc.medsilo.data.security.KeystoreBiometricCipherSource
import com.pirlruc.medsilo.data.security.PosixSync
import com.pirlruc.medsilo.data.security.PrefsFileSync
import com.pirlruc.medsilo.data.security.PrefsSlotStore
import com.pirlruc.medsilo.data.security.SecurePreferences
import com.pirlruc.medsilo.data.security.StorageSync
import com.pirlruc.medsilo.data.security.commitObserved
import com.pirlruc.medsilo.domain.export.ics.IcsWriter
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
import com.pirlruc.medsilo.export.ExportFiles
import com.pirlruc.medsilo.export.IcsExport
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

/** Opens one person's encrypted database file with the unwrapped SQLCipher key. The opener must register [guard] as a Room callback. */
internal typealias DatabaseOpener = (fileName: String, passphrase: ByteArray, guard: RoomDatabase.Callback) -> MedsiloDatabase

/**
 * Refuses to create a database where attachments already exist. A database that is only a header (its pages still in a lost
 * write-ahead log) looks new to Room, so Room creates the tables; the create transaction then rolls back and the open fails.
 */
internal class CreateGuard(private val hasAttachments: () -> Boolean) : RoomDatabase.Callback() {
    /** True once Room found no schema and began creating one. */
    @Volatile
    var created: Boolean = false
        private set

    override fun onCreate(db: SupportSQLiteDatabase) {
        created = true
        check(!hasAttachments()) { "A new database cannot own existing attachments." }
    }
}

/** Why [AppContainer.createPerson] did or did not add a person. */
sealed interface PersonCreation {
    /** The person was added: key slot and registry row are written and synced. */
    data class Created(val person: PersonRecord) : PersonCreation

    /** The name is empty, too long, or the same as another person's or the owner's, in any language of the app. */
    data object NameRefused : PersonCreation

    /** The name was fine but storage failed. Memory is as it was; after a power loss storage may still hold the new values, so the person can appear at the next start. */
    data object StorageFailed : PersonCreation
}

/**
 * The production Room builder for one person's database. [helperFactory] is SQLCipher's in the app; [guard] is registered as a
 * Room callback, which is what stops a header-only database from being filled with tables over existing attachments.
 */
internal fun medsiloDatabase(
    context: Context,
    fileName: String,
    helperFactory: SupportSQLiteOpenHelper.Factory,
    guard: RoomDatabase.Callback,
): MedsiloDatabase = Room.databaseBuilder(context, MedsiloDatabase::class.java, fileName)
    .openHelperFactory(helperFactory)
    .addCallback(guard)
    .build()

/** One opened database's vault and the repositories built on it. They share the vault, so one lock cancels them all. */
internal class OpenVault(
    val vault: Vault,
    val scope: CoroutineScope,
    val personId: String,
    val records: RecordRepository,
    val readings: ReadingRepository,
    val medications: MedicationRepository,
    val appointments: AppointmentRepository,
    val calendarWriter: CalendarWriter,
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

    /** Delete: the directories that held the person's files are on storage. */
    FILES_SYNCED,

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
    internal val calendar: CalendarServices = CalendarServices.production(application),
    private val storageSync: StorageSync = PosixSync,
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

    /** A cancelled session and the person it belonged to (null when none was open), kept until it has finished. Only a person's own are joined at delete. */
    private class Retired(val personId: String?, val job: Job)

    private val retired = java.util.concurrent.CopyOnWriteArrayList<Retired>()

    /** Published by one write per session and cleared on close, so a reader never sees repositories of two sessions. */
    @Volatile
    private var openVault: OpenVault? = null

    /**
     * People whose delete reached the key removal and has not removed the row. Memory only: after a restart the key slot and
     * the registry decide again. A key removal that answers false may still be on storage, so such a person is unavailable.
     */
    private val deleting: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Removes a person's calendar events before [deletePerson]. It is never part of that delete: it reads the named file
     * read-only, runs in the vault's scope under a timeout and answers with what it did.
     */
    internal val personCleanup = PersonCalendarCleanup(
        object : CleanupHost {
            override fun ready(id: String): Boolean {
                val ready = peopleState() as? PeopleState.Ready
                return ready != null && id != PersonRegistry.DEFAULT_ID && PersonRegistry.contains(ready.rows, id) && keyring.isOpen()
            }

            override fun scope(): CoroutineScope = this@AppContainer.scope()

            override fun retiredJobs(id: String): List<Job> = retiredFor(id)

            override fun openWriter(id: String): CalendarWriter? = openVault?.takeIf { it.personId == id }?.calendarWriter

            override fun databaseFile(id: String): File = File(databaseDirectory(), PersonRegistry.fileName(id))

            override fun recordsIntact(id: String): Boolean = this@AppContainer.recordsIntact(id)

            override fun personKeyCopy(id: String): ByteArray? = this@AppContainer.personKeyCopy(id)
        },
        calendar.reader,
        calendar.port,
        calendar.permission,
        calendar.hook,
    )

    /** Owner of the encrypted attachment files. Works while the database is closed; it needs only a key copy. */
    val attachmentStore = AttachmentStore(storage, ::personKeyCopy, Build.VERSION.SDK_INT >= HEIF_API, sync = storageSync)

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

    /** The only owner of `cache/export/`: plaintext files that wait for another app. Swept at start, on activity start, at unlock and at close. */
    val exportFiles = ExportFiles(application, storage.export)

    /** The `.ics` path for the appointment screens: the warning, then the file. */
    val icsExport = IcsExport(exportFiles, IcsWriter(System::currentTimeMillis))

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
    constructor(application: Application) : this(application, PosixSync)

    /** The same wiring with the storage sync replaced, so a test can see which file and directory setup forces to storage. */
    internal constructor(application: Application, storageSync: StorageSync) : this(
        application,
        SecurePreferences.open(application, CredentialKeys.FILE),
        { fileName, passphrase, guard -> medsiloDatabase(application, fileName, SupportOpenHelperFactory(passphrase), guard) },
        PrefsFileSync(File(application.dataDir, "shared_prefs"), CredentialKeys.FILE, storageSync)::sync,
        BiometricMasterWrap(KeystoreBiometricCipherSource()),
        storageSync = storageSync,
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
    fun people(): List<PersonRecord> = peopleOf(peopleState())

    /** [people] for a registry read the caller already holds, so one decision never rests on two reads. */
    private fun peopleOf(state: PeopleState): List<PersonRecord> = listOf(PersonRegistry.owner()) + when (state) {
        is PeopleState.Ready -> state.rows
        PeopleState.Missing -> emptyList()
        PeopleState.Unreadable -> peopleStore.keyedIds().mapIndexed { index, id ->
            PersonRecord(id, PersonRegistry.fileName(id), application.getString(R.string.home_person_numbered, index + 1))
        }
    }

    /**
     * True when the person's key slot exists and their delete has not started. A row without a slot, or a person whose delete
     * reached the key removal and was not finished, is unavailable and can only be deleted: a key removal that answered false
     * may still have reached storage, so memory alone cannot say the key is safe.
     */
    fun isAvailable(id: String): Boolean = id !in deleting && keyring.hasPerson(id)

    /**
     * Adds a person while unlocked and the registry is readable: one commit holds the key slot and the row, then the file and
     * its directory are synced. The answer says why nothing was created: [PersonCreation.NameRefused] for the name alone,
     * [PersonCreation.StorageFailed] for anything else. A failed commit leaves memory as it was and the store puts its old
     * values back (see [Keyring.addPerson]); storage then holds the old or the new values, and the answer is
     * [PersonCreation.StorageFailed]. The id is random and proven free of rows, key slots, database files and attachment directories.
     */
    @Synchronized
    fun createPerson(name: String): PersonCreation {
        val ready = peopleState() as? PeopleState.Ready
        val label = PersonNames.normalize(name)
        if (label == null || ready != null && nameTaken(label, ready.rows)) return PersonCreation.NameRefused
        if (ready == null || !keyring.isOpen() || installState() != InstallState.READY) return PersonCreation.StorageFailed
        val id = PersonIds.fresh(random) { taken(it, ready.rows) }
        val record = PersonRecord(id, PersonRegistry.fileName(id), label)
        val bytes = PeopleCodec.encode(ready.rows + record)?.toByteArray(Charsets.UTF_8) ?: return PersonCreation.StorageFailed
        return if (keyring.addPerson(id, bytes)) PersonCreation.Created(record) else PersonCreation.StorageFailed
    }

    private fun nameTaken(label: String, rows: List<PersonRecord>): Boolean =
        rows.any { PersonNames.same(it.label, label) } || PersonRegistry.OWNER_LABELS.any { PersonNames.same(it, label) }

    private fun taken(id: String, rows: List<PersonRecord>): Boolean =
        rows.any { it.id == id } || keyring.hasPerson(id) || databaseFiles(id).any { it.exists() } || attachmentStore.hasDirectory(id)

    /**
     * Deletes a non-owner person while the registry is readable. Order matters so a crash leaves a visible, finishable row:
     * leave the person (which ends their session, and only theirs), join every coroutine that was working for them, drop the
     * key slot (durable), remove reminder state, delete the attachment files and the database files, sync the directories that held
     * them, then the registry row. Safe to
     * repeat. The join runs outside the monitor, because a coroutine may be waiting in [personKeyCopy]. The open person's
     * own session is never touched.
     */
    fun deletePerson(id: String): Boolean {
        if (!leaveForDelete(id)) return false
        afterStep(PersonStep.LEFT)
        runBlocking { retiredFor(id).forEach { it.join() } }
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
    private fun finishDelete(id: String): Boolean = !isInUse(id) &&
        retiredFor(id).all { it.isCompleted } &&
        markDeleting(id) &&
        listOf<Pair<PersonStep, () -> Boolean>>(
            PersonStep.KEY_REMOVED to { keyring.removePerson(id) },
            PersonStep.REMINDERS_REMOVED to { reminders.removePerson(id) },
            PersonStep.ATTACHMENTS_REMOVED to { attachmentStore.wipe(id) },
            PersonStep.DATABASE_REMOVED to { deleteDatabaseFiles(id) },
            PersonStep.FILES_SYNCED to { databaseDirectory().let { !it.exists() || storageSync.directory(it) } },
            PersonStep.ROW_REMOVED to { peopleStore.remove(id) },
        ).all { (step, run) -> run().also { done -> if (done) afterStep(step) } }
            .also { finished -> if (finished) deleting.remove(id) }

    /** Pins [id] as unavailable from the key removal until the row is removed; always true so it can sit in the step chain. */
    private fun markDeleting(id: String): Boolean {
        deleting.add(id)
        return true
    }

    /**
     * True when [id] was opened again between leaving them and the key removal. Their files must not go from under a
     * session; the delete is then repeated. A session that was opened and left again meanwhile is caught by the check on
     * [retiredFor] in [finishDelete]: its work is not finished, so nothing may still write for this person.
     */
    private fun isInUse(id: String): Boolean = personSelection.id == id || openVault?.personId == id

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
     * While the app is blocked only the temporary files go (camera photos and decrypted PDFs are not records, credentials or
     * attachments); no attachment is swept and nothing is pruned. People's files go only when the registry is readable and
     * the app is not blocked, and reminder state is pruned under the same condition.
     */
    fun startupSweep() {
        sweepExports()
        val ready = peopleState() as? PeopleState.Ready
        val registered = ready?.takeUnless { installState().blocked }?.rows?.map { it.id }?.toSet()?.plus(PersonRegistry.DEFAULT_ID)
        bestEffort { attachmentStore.startupSweep(registered, keyring::hasPerson, System.currentTimeMillis()) }
        bestEffort { sweepOrphanDatabases() }
        if (registered != null) reminders.pruneAsync(registered)
    }

    /**
     * Removes database files of a person who has no registry row and no key slot (a delete that lost its files to a power cut).
     * Under the monitor of create and delete, and only when the registry reads cleanly and the app is not blocked. The owner,
     * the selected person and the open person are never touched.
     */
    @Synchronized
    private fun sweepOrphanDatabases() {
        val ready = peopleState() as? PeopleState.Ready
        if (ready == null || installState().blocked) return
        val registered = ready.rows.map { it.id }.toSet() + PersonRegistry.DEFAULT_ID
        val keep = setOf(personSelection.id, openVault?.personId)
        val orphans = databaseDirectory().listFiles().orEmpty().mapNotNull { orphanDatabaseId(it.name) }.toSet()
            .filter { it !in keep && PersonLeftovers.removable(it, registered, keyring::hasPerson) }
        orphans.forEach { SQLiteDatabase.deleteDatabase(File(databaseDirectory(), PersonRegistry.fileName(it))) }
        // Best effort: the sweep runs again at the next start.
        if (orphans.isNotEmpty()) storageSync.directory(databaseDirectory())
    }

    /** The person id of a `medsilo-<16 hex>.db` file or one of its journals, or null for any other name. */
    private fun orphanDatabaseId(name: String): String? = ORPHAN_DATABASE.matchEntire(name)?.groupValues?.get(1)

    /**
     * Deletes plaintext export files that are too old, on IO and best effort. It needs no key and no unlocked state, so it
     * also runs while the app is blocked; the activity calls it on every start and the session calls it at unlock.
     */
    fun sweepExports() {
        bestEffort { exportFiles.sweep() }
    }

    /** Housekeeping that is retried at the next start or unlock, so a failure here only leaves files for that run. */
    private fun bestEffort(block: () -> Unit) {
        scope().launch { runIgnoringFailure(block) }
    }

    /** Suspends until every coroutine now running in the vault (sweeps, imports) has finished. */
    internal suspend fun joinVault() {
        vaultJob.children.toList().forEach { it.join() }
    }

    private fun scope(): CoroutineScope = CoroutineScope(vaultJob + vaultDispatcher)

    /**
     * Makes [id] the active person and opens their database when unlocked. The lock stays as it is. The stored choice is
     * written only after the open succeeded. False when the person is unknown, their records are not intact, or the open or
     * the write failed: then nothing has changed, the person who was open is open again and selecting [id] again retries.
     */
    @Synchronized
    fun switchPerson(id: String): Boolean {
        if (!PersonRegistry.contains(people(), id) || !isAvailable(id) || !recordsIntact(id)) return false
        if (id == personSelection.id) return database != null || !keyring.isOpen() || openOrClose()
        val previous = personSelection.id
        val wasOpen = database != null
        val switched = changePerson(id, wasOpen)
        if (!switched) restoreAfterFailedSwitch(previous, wasOpen)
        return switched
    }

    /** Closes the open person, selects [id], opens them when unlocked, and only then stores the choice. */
    private fun changePerson(id: String, wasOpen: Boolean): Boolean {
        closeDatabaseHandle()
        personSelection.id = id
        val opened = !(wasOpen || keyring.isOpen()) || openOrClose()
        return opened && credentials.edit().putString(ACTIVE_PERSON, id).commitObserved()
    }

    /** Puts the selection back and reopens the person who was open, so a refused tap leaves the screen as it was. */
    private fun restoreAfterFailedSwitch(previous: String, wasOpen: Boolean) {
        closeDatabaseHandle()
        personSelection.id = previous
        if (wasOpen) openOrClose()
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
     * Opens the database of the active person. When their records cannot be opened safely (see [recordsIntact]), or their
     * file will not open at all, it falls back, in memory only, to the next person who has a key and intact records: the
     * owner, then the others. The stored choice is never changed, and a person whose open failed is not written to. It throws
     * the last failure when no one opens, with the selection as it was, and throws while locked.
     */
    @Synchronized
    fun openDatabase() {
        if (database != null) return
        check(!installState().blocked) { "This install is blocked." }
        val chosen = personSelection.id
        val candidates = (listOf(chosen, PersonRegistry.DEFAULT_ID) + people().map { it.id }).distinct()
            .filter { isAvailable(it) && recordsIntact(it) }
        var failure: Exception? = null
        for (id in candidates) {
            personSelection.id = id
            try {
                openSelected()
                return
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                closeDatabaseHandle()
                failure = error
            }
        }
        personSelection.id = chosen
        throw failure ?: IllegalStateException("Database key is unavailable.")
    }

    /**
     * False when opening [id]'s database would replace records with an empty file: the file is missing or empty while
     * attachments exist, or the file is missing or empty while a write-ahead log still holds data. A new person has neither.
     * A file that is only a header, with its log lost, is caught when the open creates tables ([CreateGuard]).
     */
    internal fun recordsIntact(id: String): Boolean {
        val file = File(databaseDirectory(), PersonRegistry.fileName(id))
        val noRecords = !file.isFile || file.length() == 0L
        val strayLog = noRecords && File(file.path + "-wal").length() > 0L
        return !(noRecords && attachmentStore.hasCiphertext(id)) && !strayLog
    }

    private fun openSelected() {
        val id = personSelection.id
        check(recordsIntact(id)) { "The records cannot be opened safely." }
        val key = keyring.personKey(id) ?: error("Database key is unavailable.")
        val file = File(databaseDirectory(), PersonRegistry.fileName(id))
        val fresh = !file.isFile || file.length() == 0L
        val guard = CreateGuard { attachmentStore.hasCiphertext(id) }
        val db = openChecked(key, guard)
        passphrase = key
        database = db
        val repository = PersonProfileRepository(db.personProfileDao())
        profileRepository = repository
        // One read decides both the label and whether it may be stored: with an unreadable registry a label is a made-up
        // "Person N" and never goes into a database. The owner's label is a constant.
        val state = peopleState()
        val active = peopleOf(state).first { it.id == id }
        if (state is PeopleState.Ready || id == PersonRegistry.DEFAULT_ID) runBlocking { repository.ensure(active.id, active.label) }
        val vaultScope = scope()
        val vault = Vault(vaultScope)
        val records = RecordRepository(db, attachmentStore, DecryptedPdf(storage.view), active.id, vault)
        val personId = active.id
        val medications = MedicationRepository(db, vault, onChanged = { repository -> reminders.publish(personId, repository) })
        val writer = CalendarWriter(db, vault, calendar.port, calendar.permission, calendar.labels, calendar.hook)
        openVault = OpenVault(
            vault,
            vaultScope,
            personId,
            records,
            ReadingRepository(db, vault),
            medications,
            AppointmentRepository(db, vault),
            writer,
        )
        // A database that was missing, empty or just created has nothing to compare with: its attachments are never taken for orphans.
        if (!fresh && !guard.created) vaultScope.launch { runIgnoringFailure { records.sweep() } }
        vaultScope.launch { runIgnoringFailure { exportFiles.sweepOnIo() } }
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

    private fun openChecked(key: ByteArray, guard: CreateGuard): MedsiloDatabase {
        var opened: MedsiloDatabase? = null
        try {
            return opener(databaseFileName(), key, guard).also {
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

    /** Cancel the vault now and start a fresh one. The cancelled job is kept, tagged with [personId], so a delete can join it. */
    private fun retireVault(personId: String?) {
        val old = vaultJob
        old.cancel()
        vaultJob = SupervisorJob()
        retired.removeAll { it.job.isCompleted }
        retired += Retired(personId, old)
    }

    /** Cancelled sessions of [id] that may still be running. Sessions of other people are not waited for. */
    private fun retiredFor(id: String): List<Job> = retired.filter { it.personId == id }.map { it.job }

    private fun closeDatabaseHandle() {
        retireVault(openVault?.personId)
        // Plaintext exports never outlive the session that made them (lock-eviction, switch, delete-leave).
        runIgnoringFailure { exportFiles.wipeAll() }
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
        val ORPHAN_DATABASE = Regex("medsilo-([0-9a-f]{16})\\.db(-journal|-wal|-shm)?")
        const val HEIF_API = Build.VERSION_CODES.P
    }
}
