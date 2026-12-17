package com.pirlruc.medsilo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.ImportResult
import com.pirlruc.medsilo.data.ReadingImport
import com.pirlruc.medsilo.data.ReadingSaveResult
import com.pirlruc.medsilo.data.files.FileFixtures
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.StorageDirs
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.security.KeystoreAesGcmPreferences
import com.pirlruc.medsilo.data.security.PrefsSlotStore
import com.pirlruc.medsilo.data.security.StorageSync
import com.pirlruc.medsilo.domain.lock.AesGcmAead
import com.pirlruc.medsilo.domain.lock.Slots
import com.pirlruc.medsilo.domain.lock.Unlock
import com.pirlruc.medsilo.domain.person.InstallState
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.reminder.FakeAlarms
import com.pirlruc.medsilo.reminder.FakePresenter
import com.pirlruc.medsilo.reminder.ReadResult
import com.pirlruc.medsilo.reminder.ReminderRig
import com.pirlruc.medsilo.reminder.ReminderStore
import com.pirlruc.medsilo.ui.home.ContainerPeople
import com.pirlruc.medsilo.ui.home.HomeEvent
import com.pirlruc.medsilo.ui.home.HomeViewModel
import com.pirlruc.medsilo.ui.records.recordsSession
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppContainerTest {
    private lateinit var application: Application
    private lateinit var prefs: SharedPreferences
    private lateinit var credentialFile: File
    private val aead = AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
    private var commitFails = false
    private var commitsToPass = 0
    private var syncOk = true
    private val events = mutableListOf<String>()
    private val failDirs = mutableSetOf<File>()
    private val recordingSync = object : StorageSync {
        override fun file(file: File): Boolean = true

        override fun directory(directory: File): Boolean {
            events += "dir:${directory.name}"
            // Like PosixSync, a path that does not exist cannot be synced.
            return directory.exists() && directory !in failDirs
        }
    }
    private var stopAt: PersonStep? = null
    private val opened = mutableListOf<Pair<String, ByteArray>>()
    private val databases = mutableListOf<MedsiloDatabase>()
    private var failOpen = false
    private val failFiles = mutableSetOf<String>()
    private val failAfterOpen = mutableSetOf<String>()
    private var onDisk = false
    private val recovery = "ABCD-1234-EFGH-5678"

    // The reminder engine the container is built with: software-encrypted prefs, recording alarms and notifications.
    private val reminderPrefs: SharedPreferences by lazy { ReminderRig.prefs(application) }
    private val presenter = FakePresenter()
    private var failReminderCommits = false
    private val commitSeen = mutableListOf<Boolean>()
    private var engineNow = 20_000L * 86_400_000L + 8 * 3_600_000L + 60_000L
    private lateinit var keyringOf: (String) -> Boolean
    private var watched = ""

    private val flakyReminderPrefs: SharedPreferences by lazy {
        object : SharedPreferences by reminderPrefs {
            override fun edit(): SharedPreferences.Editor {
                val inner = reminderPrefs.edit()
                return object : SharedPreferences.Editor by inner {
                    override fun commit(): Boolean {
                        commitSeen += keyringOf(watched)
                        return !failReminderCommits && inner.commit()
                    }
                }
            }
        }
    }

    private fun engine(hasPerson: (String) -> Boolean) = ReminderRig.services(application, hasPerson, FakeAlarms(), presenter, flakyReminderPrefs, clock = { engineNow }).also { keyringOf = hasPerson }

    private fun reminderState() = (ReminderStore.read(reminderPrefs) as ReadResult.Ok).snapshot

    private val storage: StorageDirs by lazy { FileFixtures.dirs(File(application.noBackupFilesDir, "t${System.nanoTime()}")) }

    private val directory: File get() = checkNotNull(application.getDatabasePath(PersonRegistry.DEFAULT_FILE).parentFile)

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        val raw = application.getSharedPreferences("container-test", Context.MODE_PRIVATE)
        raw.edit().clear().commit()
        credentialFile = File(File(application.dataDir, "shared_prefs"), "container-test.xml")
        // Like production: sealed values, and a commit that fails after the platform changed its memory.
        prefs = KeystoreAesGcmPreferences(failingCommits(raw), aead)
        directory.mkdirs()
    }

    private fun failingCommits(real: SharedPreferences): SharedPreferences = object : SharedPreferences by real {
        override fun edit(): SharedPreferences.Editor {
            val inner = real.edit()
            return object : SharedPreferences.Editor by inner {
                override fun commit(): Boolean {
                    val written = inner.commit()
                    if (commitFails && commitsToPass > 0) {
                        commitsToPass--
                        return written
                    }
                    return written && !commitFails
                }
            }
        }
    }

    @After
    fun tearDown() {
        databases.forEach { runIgnoringFailure { it.close() } }
        // The export sweep makes FileProvider URIs, and FileProvider caches its roots statically.
        com.pirlruc.medsilo.ui.records.resetFileProviderRoots()
    }

    private fun container(dispatcher: CoroutineDispatcher = Dispatchers.IO, over: SharedPreferences = prefs, random: java.security.SecureRandom = java.security.SecureRandom(), afterStepHook: (PersonStep) -> Unit = {}, calendar: com.pirlruc.medsilo.calendar.CalendarServices? = null): AppContainer = AppContainer(application, over, { fileName, passphrase, guard ->
        opened += fileName to passphrase
        if (failOpen || fileName in failFiles) error("not a database")
        val builder = if (onDisk) {
            Room.databaseBuilder(application, MedsiloDatabase::class.java, fileName)
        } else {
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java)
        }
        if (fileName in failAfterOpen) builder.addCallback(DropProfileTable)
        builder.addCallback(guard).allowMainThreadQueries().build().also { databases += it }
    }, credentialSync = {
        events += "creds"
        syncOk
    }, storage = storage, vaultDispatcher = dispatcher, remindersFactory = { keyring -> engine(keyring::hasPerson) }, afterStep = { step ->
        events += step.name
        if (step == stopAt) throw Killed()
        afterStepHook(step)
    }, random = random, calendar = calendar ?: com.pirlruc.medsilo.calendar.CalendarServices.production(application), storageSync = recordingSync)

    private class Killed : RuntimeException()

    private fun unlocked(dispatcher: CoroutineDispatcher = Dispatchers.IO): AppContainer = container(dispatcher).also { assertTrue(it.keyring.provision("1234", recovery)) }

    private fun AppContainer.add(name: String): PersonRecord = (createPerson(name) as PersonCreation.Created).person

    /** A new process over the same files: a fresh container, unlocked with the PIN. */
    private fun restarted(dispatcher: CoroutineDispatcher = Dispatchers.Unconfined): AppContainer = container(dispatcher).also {
        assertEquals(com.pirlruc.medsilo.domain.lock.Unlock.Ok, it.keyring.unlockWithPin("1234"))
    }

    private fun dbFile(id: String): File = File(directory, PersonRegistry.fileName(id))

    private fun attachment(id: String, name: String = "123e4567-e89b-42d3-a456-426614174000.bin"): File = File(storage.attachments, "$id/$name").also { FileFixtures.write(it, "x") }

    @Test
    fun startsLockedOnTheOwnerAndRefusesProfilesUntilOpen() {
        val container = container()
        assertFalse(container.isDatabaseOpen())
        assertEquals("medsilo.db", container.databaseFileName())
        assertEquals(listOf("default"), container.people().map { it.id })
        assertTrue(runCatching { container.profiles }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun openUsesThePersonKeyAndCloseZeroesItAfterwards() = runBlocking {
        val container = unlocked()
        container.openDatabase()
        container.openDatabase()
        assertEquals(1, opened.size)
        val (file, key) = opened.single()
        assertEquals("medsilo.db", file)
        assertEquals(32, key.size)
        assertTrue(container.isDatabaseOpen())
        assertEquals("Me", container.profiles.ensure("default", "ignored").displayName)
        container.closeDatabase()
        assertFalse(container.isDatabaseOpen())
        assertTrue(key.all { it == 0.toByte() })
        container.closeDatabase()
    }

    @Test
    fun openFailureClosesAndZeroesTheKeyAndRethrows() {
        val container = unlocked()
        failOpen = true
        assertTrue(runCatching { container.openDatabase() }.exceptionOrNull() is IllegalStateException)
        assertFalse(container.isDatabaseOpen())
        assertTrue(opened.single().second.all { it == 0.toByte() })
    }

    @Test
    fun openWhileLockedFails() {
        val error = runCatching { container().openDatabase() }.exceptionOrNull()
        assertEquals("Database key is unavailable.", error?.message)
    }

    @Test
    fun unreadableDatabaseClosesTheHandleAndRethrows() {
        val container = AppContainer(application, prefs, { _, _, _ ->
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java)
                .openHelperFactory(WrongKeyFactory)
                .build()
        }, credentialSync = { true })
        container.keyring.provision("1234", recovery)
        val error = runCatching { container.openDatabase() }.exceptionOrNull()
        assertEquals("file is not a database", error?.message)
        assertFalse(container.isDatabaseOpen())
    }

    @Test
    fun createPersonNeedsAnOpenKeyringAndARandomIdThatNeverShowsTheName() {
        val locked = container()
        assertEquals(PersonCreation.StorageFailed, locked.createPerson("Anna"))
        val container = unlocked()
        val anna = container.add("Anna")
        assertEquals("Anna", anna.label)
        assertTrue(Regex("[0-9a-f]{16}").matches(anna.id))
        assertEquals("medsilo-${anna.id}.db", anna.fileName)
        assertTrue(container.isAvailable(anna.id))
        assertEquals(listOf("default", anna.id), container.people().map { it.id })
        assertEquals(PersonCreation.NameRefused, container.createPerson("Anna"))
        assertEquals(PersonCreation.NameRefused, container.createPerson("ANNA"))
        assertEquals(PersonCreation.NameRefused, container.createPerson("  "))
        assertEquals(PersonCreation.NameRefused, container.createPerson("x".repeat(61)))
        assertEquals("Ana Maria", container.add("Ana\nMaria").label)
        assertEquals("李雷", container.add("李雷").label)
        assertEquals("!!!", container.add("!!!").label)
    }

    @Test
    fun aFailedCommitLeavesNoPersonInMemoryOrOnDisk() {
        val container = unlocked()
        val before = container.people()
        commitFails = true
        assertEquals(PersonCreation.StorageFailed, container.createPerson("Bob"))
        commitFails = false
        assertEquals(before, container.people())
        assertEquals(before, restarted().people())
        assertEquals(setOf("lock.pin", "lock.recovery", "vault.default", "lock.people"), PrefsSlotStore(prefs) { true }.names())
        assertTrue(container.createPerson("Bob") is PersonCreation.Created)
    }

    @Test
    fun aFailedSyncLeavesNoPersonInMemoryOrOnDisk() {
        val container = unlocked()
        val before = container.people()
        syncOk = false
        assertEquals(PersonCreation.StorageFailed, container.createPerson("Bob"))
        syncOk = true
        assertEquals(before, container.people())
        assertEquals(before, restarted().people())
        assertEquals(setOf("lock.pin", "lock.recovery", "vault.default", "lock.people"), PrefsSlotStore(prefs) { true }.names())
    }

    @Test
    fun theSameNameAfterADeleteGetsAnotherId() {
        val container = unlocked()
        val first = container.add("Maria")
        assertTrue(container.deletePerson(first.id))
        val second = container.add("Maria")
        assertNotEquals(first.id, second.id)
        assertFalse(restarted().isAvailable(first.id))
    }

    @Test
    fun aDrawnIdThatIsAlreadyInUseIsDrawnAgain() {
        val draws = ArrayDeque((1..6).map { n -> ByteArray(8) { n.toByte() } } + ByteArray(8) { 0x77 })
        val scripted = object : java.security.SecureRandom() {
            override fun nextBytes(bytes: ByteArray) {
                // Only the 8 bytes of an id are scripted; keys and nonces stay random.
                if (bytes.size == 8 && draws.isNotEmpty()) draws.removeFirst().copyInto(bytes) else super.nextBytes(bytes)
            }
        }
        val container = container(random = scripted)
        assertTrue(container.keyring.provision("1234", recovery))
        // One id per kind of use: database file, write-ahead log, empty directory, ciphertext, key slot, key slot with a row.
        dbFile("0101010101010101").writeText("x")
        File(dbFile("0202020202020202").path + "-wal").writeText("x")
        File(storage.attachments, "0303030303030303").mkdirs()
        attachment("0404040404040404")
        val slots = PrefsSlotStore(prefs) { true }
        assertTrue(slots.commit(mapOf("vault.0505050505050505" to byteArrayOf(1))))
        val row = PersonRecord("0606060606060606", PersonRegistry.fileName("0606060606060606"), "Earlier")
        assertTrue(container.keyring.addPerson(row.id, checkNotNull(com.pirlruc.medsilo.domain.person.PeopleCodec.encode(listOf(row))).toByteArray()))
        val created = container.add("Maria")
        assertEquals("7777777777777777", created.id)
        assertTrue(draws.isEmpty())
    }

    @Test
    fun switchingPeopleStaysUnlockedAndUsesSeparateKeysAndFiles() {
        val container = unlocked()
        container.openDatabase()
        val anna = container.add("Anna")
        assertFalse(container.switchPerson("ghost"))
        assertTrue(container.switchPerson("default"))
        assertTrue(container.switchPerson(anna.id))
        assertEquals("medsilo-${anna.id}.db", container.databaseFileName())
        assertTrue(container.keyring.isOpen())
        assertTrue(container.isDatabaseOpen())
        assertEquals(listOf("medsilo.db", "medsilo-${anna.id}.db"), opened.map { it.first })
        assertEquals(anna.id, runBlocking { container.profiles.ensure(anna.id, "x") }.id)
        assertEquals("Anna", runBlocking { container.profiles.ensure(anna.id, "x") }.displayName)
    }

    @Test
    fun aPersonWhoseFileWillNotOpenLeavesThePreviousPersonOpenAndTheChoiceUnchanged() {
        val container = unlocked()
        container.openDatabase()
        val anna = container.add("Anna")
        failFiles += anna.fileName
        assertFalse(container.switchPerson(anna.id))
        // The failed open was cleaned up (its key zeroed), and the owner is open again as before the tap.
        assertEquals(listOf("medsilo.db", anna.fileName, "medsilo.db"), opened.map { it.first })
        assertTrue(opened[1].second.all { it == 0.toByte() })
        assertTrue(container.isDatabaseOpen())
        assertEquals("default", container.openVault()?.personId)
        assertEquals("default", container.personSelection.id)
        assertEquals(null, prefs.getString("active_person", null))
        assertTrue(container.switchPerson("default"))
        assertTrue(container.isDatabaseOpen())
    }

    @Test
    fun selectingTheSamePersonAgainRetriesAFailedOpen() {
        val container = unlocked()
        container.openDatabase()
        val anna = container.add("Anna")
        failFiles += anna.fileName
        assertFalse(container.switchPerson(anna.id))
        assertFalse(container.switchPerson(anna.id))
        failFiles.clear()
        assertTrue(container.switchPerson(anna.id))
        assertTrue(container.isDatabaseOpen())
        assertTrue(container.switchPerson(anna.id))
        val reopened = listOf("medsilo.db", anna.fileName)
        assertEquals(reopened + reopened + reopened, opened.map { it.first })
    }

    @Test
    fun switchWhileLockedOnlyRecordsTheSelection() {
        val container = unlocked()
        val anna = container.add("Anna")
        container.keyring.close()
        assertTrue(container.switchPerson(anna.id))
        assertFalse(container.isDatabaseOpen())
        assertEquals(anna.id, container.personSelection.id)
    }

    @Test
    fun theActivePersonSurvivesAProcessRestart() {
        val first = unlocked()
        val anna = first.add("Anna")
        first.switchPerson(anna.id)
        assertEquals(anna.id, container().personSelection.id)
        prefs.edit().putString("active_person", "ghost").commit()
        assertEquals("default", container().personSelection.id)
        prefs.edit().putString("active_person", " ").commit()
        assertEquals("default", container().personSelection.id)
    }

    @Test
    fun deleteRemovesTheKeyTheDatabaseFilesAndTheRowAndLeavesTheOwnerOpen() {
        onDisk = true
        val container = unlocked()
        val anna = container.add("Anna")
        container.switchPerson(anna.id)
        val files = listOf("", "-wal", "-shm", "-journal").map { File(directory, anna.fileName + it) }
        files.forEach { if (!it.exists()) it.writeText("x") }
        attachment(anna.id)
        assertTrue(container.deletePerson(anna.id))
        assertFalse(container.keyring.hasPerson(anna.id))
        files.forEach { assertFalse(it.name, it.exists()) }
        assertFalse(File(storage.attachments, anna.id).exists())
        assertEquals(listOf("default"), container.people().map { it.id })
        assertEquals("default", container.personSelection.id)
        assertTrue(container.isDatabaseOpen())
        assertTrue(container.keyring.isOpen())
    }

    @Test
    fun deleteRefusesTheOwnerAndUnknownIdsAndSurvivesAMissingKey() {
        val container = unlocked()
        val anna = container.add("Anna")
        assertFalse(container.deletePerson("default"))
        assertFalse(container.deletePerson("ghost"))
        container.keyring.removePerson(anna.id)
        assertFalse(container.isAvailable(anna.id))
        assertFalse(container.switchPerson(anna.id))
        assertTrue(container.deletePerson(anna.id))
        assertEquals(listOf("default"), container.people().map { it.id })
    }

    @Test
    fun deleteFailsWhenTheOwnerCannotBeReopened() {
        val container = unlocked()
        val anna = container.add("Anna")
        container.switchPerson(anna.id)
        failFiles += "medsilo.db"
        assertFalse(container.deletePerson(anna.id))
        assertTrue(container.keyring.hasPerson(anna.id))
        assertEquals(listOf("default", anna.id), container.people().map { it.id })
    }

    @Test
    fun recordsAreLockedUntilTheDatabaseOpensAndGoAgainOnClose() {
        val container = unlocked()
        assertTrue(runCatching { container.records }.exceptionOrNull() is IllegalStateException)
        container.openDatabase()
        assertNotNull(container.records)
        val bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
        container.thumbnails["a"] = bitmap
        container.closeDatabase()
        assertNull(container.thumbnails["a"])
        assertTrue(runCatching { container.records }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun theOpenVaultPublishesBothRepositoriesOnOneVaultAndRetiresThemTogether() = runBlocking {
        val container = unlocked()
        assertNull(container.openVault())
        container.openDatabase()
        val open = checkNotNull(container.openVault())
        assertSame(open.records, container.records)
        val session = checkNotNull(container.recordsSession())
        assertSame(open.records, session.key)
        val draft = ReadingDraft(ReadingKind.WEIGHT, Instant.now().minusSeconds(60), 0, "70", null, "kg", null, null)
        assertTrue(session.readings.saveManual(null, draft) is ReadingSaveResult.Saved)
        val appointmentDraft = com.pirlruc.medsilo.domain.appointment.AppointmentDraft(
            com.pirlruc.medsilo.domain.appointment.AppointmentTime.AllDay(java.time.LocalDate.of(2026, 5, 4), java.time.ZoneId.of("UTC")),
        )
        assertTrue(open.appointments.create(appointmentDraft) is com.pirlruc.medsilo.data.AppointmentSaveResult.Saved)
        assertEquals(1, open.appointments.observeList().first().size)
        assertEquals(1, session.readings.observeWindow(ReadingKind.WEIGHT, 0, Long.MAX_VALUE).first().readings.size)
        var closed = 0
        session.readings.onVaultClosed { closed++ }
        container.closeDatabase()
        assertNull(container.openVault())
        assertNull(container.recordsSession())
        assertEquals(ReadingSaveResult.Locked, open.readings.saveManual(null, draft))
        assertEquals(com.pirlruc.medsilo.data.AppointmentSaveResult.Locked, open.appointments.create(appointmentDraft))
        assertEquals(ImportResult.Locked, open.readings.saveImport(ReadingImport(ReadingSource.CSV_METER, emptyList())))
        container.openDatabase()
        assertNotSame(open, container.openVault())
        assertNotSame(open.vault, checkNotNull(container.openVault()).vault)
    }

    @Test
    fun theOpenVaultHasACalendarWriterThatIsOffUntilTheTogglesTurnedOnAndRetiresWithTheVault() = runBlocking {
        val container = unlocked()
        container.openDatabase()
        val open = checkNotNull(container.openVault())
        assertFalse(open.calendarWriter.observeDirectMode().first())
        assertEquals(com.pirlruc.medsilo.calendar.CalendarResult.Done, open.calendarWriter.setDirectEnabled(true))
        container.closeDatabase()
        assertEquals(com.pirlruc.medsilo.calendar.CalendarResult.Locked, open.calendarWriter.setDirectEnabled(false))
    }

    @Test
    fun thePersonCleanupSkipsAPersonWithoutAFileAndAnUnknownOne() = runBlocking {
        val container = unlocked()
        val person = container.add("Maria")
        val missing = container.personCleanup.run(person.id)
        assertEquals(com.pirlruc.medsilo.calendar.SkipReason.NO_FILE, (missing as com.pirlruc.medsilo.calendar.CleanupResult.Skipped).reason)
        val unknown = container.personCleanup.run("ghost") as com.pirlruc.medsilo.calendar.CleanupResult.Skipped
        assertEquals(com.pirlruc.medsilo.calendar.SkipReason.NOT_READY, unknown.reason)
        val owner = container.personCleanup.run("default") as com.pirlruc.medsilo.calendar.CleanupResult.Skipped
        assertEquals(com.pirlruc.medsilo.calendar.SkipReason.NOT_READY, owner.reason)
    }

    @Test
    fun theSessionEndingDuringTheCleanupGivesCancelledKeepsThePersonAndALaterDeleteWorks() = runBlocking {
        onDisk = true
        val reached = kotlinx.coroutines.CompletableDeferred<Unit>()
        var pause = true
        val services = com.pirlruc.medsilo.calendar.CalendarServices(
            port = com.pirlruc.medsilo.calendar.FakeCalendarPort(),
            permission = com.pirlruc.medsilo.calendar.CalendarPermission { true },
            reader = com.pirlruc.medsilo.calendar.PersonDatabaseReader { _, _ -> com.pirlruc.medsilo.calendar.PersonLinks(true, emptyList()) },
            hook = com.pirlruc.medsilo.calendar.CalendarHook { point ->
                if (pause && point == com.pirlruc.medsilo.calendar.CalendarPoints.CLEANUP_READ) {
                    reached.complete(Unit)
                    awaitCancellation()
                }
            },
            labels = { com.pirlruc.medsilo.domain.appointment.EventLabels("t", "p") },
        )
        val container = container(calendar = services).also { assertTrue(it.keyring.provision("1234", recovery)) }
        val anna = container.add("Anna")
        container.switchPerson(anna.id)
        val files = listOf("", "-wal", "-shm", "-journal").map { File(directory, anna.fileName + it) }
        files.forEach { if (!it.exists()) it.writeText("x") }
        val cleanup = CoroutineScope(Dispatchers.Default).async { container.personCleanup.run(anna.id) }
        reached.await()
        // Exactly what the lock's 15-minute eviction runs.
        container.closeDatabase()
        container.keyring.close()
        val result = cleanup.await()
        assertTrue(result is com.pirlruc.medsilo.calendar.CleanupResult.Cancelled)
        assertTrue(File(directory, anna.fileName).isFile)
        assertTrue(container.people().any { it.id == anna.id })
        // After the unlock the delete the user tries again goes through.
        pause = false
        assertEquals(com.pirlruc.medsilo.domain.lock.Unlock.Ok, container.keyring.unlockWithPin("1234"))
        assertTrue(container.keyring.hasPerson(anna.id))
        result.quiesced?.resume()
        val again = container.personCleanup.run(anna.id)
        assertFalse(again is com.pirlruc.medsilo.calendar.CleanupResult.Cancelled)
        assertTrue(container.deletePerson(anna.id))
        assertEquals(listOf("default"), container.people().map { it.id })
    }

    @Test
    fun keyCopiesAreIndependentAndLockedKeyringGivesNone() {
        val container = unlocked()
        val first = checkNotNull(container.personKeyCopy("default"))
        first.fill(0)
        assertTrue(checkNotNull(container.personKeyCopy("default")).any { it != 0.toByte() })
        container.keyring.close()
        assertNull(container.personKeyCopy("default"))
    }

    @Test
    fun unlockSweepsOrphanFilesOfTheOpenedPerson() {
        onDisk = true
        val container = unlocked(Dispatchers.Unconfined)
        existingDatabase(container, "default")
        val orphan = attachment("default")
        container.openDatabase()
        runBlocking { container.joinVault() }
        assertFalse(orphan.exists())
    }

    /** Gives [id] a real database with its tables, as an earlier session leaves it, and closes it again. */
    private fun existingDatabase(container: AppContainer, id: String) {
        assertTrue(container.switchPerson(id))
        runBlocking { container.joinVault() }
        container.closeDatabase()
        assertTrue(dbFile(id).length() > 0L)
    }

    @Test
    fun startupSweepWipesUnregisteredPeopleWithoutAKeySlotButNeverTheOwnerOrSlottedOnes() {
        val container = unlocked(Dispatchers.Unconfined)
        val anna = container.add("Anna")
        // A row without its key slot is visible; a key slot without its row is kept too, only a stranger with neither goes.
        val slotOnly = container.add("Slot only")
        assertTrue(com.pirlruc.medsilo.domain.person.PeopleStore(PrefsSlotStore(prefs) { true }).remove(slotOnly.id))
        listOf("stranger", anna.id, slotOnly.id, "default").forEach { attachment(it) }
        FileFixtures.write(File(storage.view, "plain.pdf"), "x")
        container.startupSweep()
        runBlocking { container.joinVault() }
        assertFalse(File(storage.attachments, "stranger").exists())
        assertFalse(File(storage.view, "plain.pdf").exists())
        assertTrue(File(storage.attachments, "${anna.id}/123e4567-e89b-42d3-a456-426614174000.bin").exists())
        assertTrue(File(storage.attachments, "${slotOnly.id}/123e4567-e89b-42d3-a456-426614174000.bin").exists())
        assertTrue(File(storage.attachments, "default/123e4567-e89b-42d3-a456-426614174000.bin").exists())
    }

    private fun exportFolder(name: String, ageMs: Long): File = File(storage.export, name).also {
        FileFixtures.write(File(it, "event.ics"), "BEGIN:VCALENDAR")
        it.setLastModified(System.currentTimeMillis() - ageMs)
    }

    @Test
    fun startupSweepRemovesExpiredExportsEvenWhileBlockedAndKeepsFreshOnes() {
        val container = unlocked(Dispatchers.Unconfined)
        val slots = PrefsSlotStore(prefs) { true }
        // No people slot is an old install: blocked, so nothing but temporary files may be touched.
        slots.commit(mapOf(Slots.PEOPLE to null))
        assertTrue(container.installState().blocked)
        val stale = exportFolder("stale", 16 * 60_000L)
        val future = exportFolder("future", -60 * 60_000L)
        val fresh = exportFolder("fresh", 60_000L)
        container.startupSweep()
        runBlocking { container.joinVault() }
        assertFalse(stale.exists())
        assertFalse(future.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun theActivityStartSweepRemovesExpiredExports() {
        val container = container(Dispatchers.Unconfined)
        val stale = exportFolder("stale", 20 * 60_000L)
        val fresh = exportFolder("fresh", 1_000L)
        container.sweepExports()
        runBlocking { container.joinVault() }
        assertFalse(stale.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun unlockSweepsExpiredExportsButLeavesFreshOnes() {
        val container = unlocked(Dispatchers.Unconfined)
        val stale = exportFolder("stale", 16 * 60_000L)
        val fresh = exportFolder("fresh", 60_000L)
        container.openDatabase()
        runBlocking { container.joinVault() }
        assertFalse(stale.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun everyEndOfASessionWipesAllExportsFreshOnesIncluded() {
        val container = unlocked(Dispatchers.Unconfined)
        val anna = container.add("Anna")
        container.openDatabase()
        val first = exportFolder("one", 1_000L)
        container.switchPerson(anna.id)
        assertFalse("a person switch ends the session", first.exists())
        val second = exportFolder("two", 1_000L)
        container.closeDatabase()
        assertFalse("a lock ends the session", second.exists())
        val third = exportFolder("three", 1_000L)
        assertTrue(container.deletePerson(anna.id))
        assertFalse("a delete leaves the person and closes the session", third.exists())
    }

    @Test
    fun aMissingOrUnreadableRegistryWipesNoPeopleButStillClearsViewScratch() {
        val container = unlocked(Dispatchers.Unconfined)
        val slots = PrefsSlotStore(prefs) { true }
        val good = checkNotNull(slots.read(Slots.PEOPLE))
        listOf("missing", "garbage", "cut", "empty").forEach { mode ->
            when (mode) {
                "missing" -> slots.commit(mapOf(Slots.PEOPLE to null))
                "garbage" -> slots.commit(mapOf(Slots.PEOPLE to "not a registry".toByteArray()))
                "cut" -> slots.commit(mapOf(Slots.PEOPLE to "medsilo.people.v1\nP|0123".toByteArray()))
                else -> slots.commit(mapOf(Slots.PEOPLE to ByteArray(0)))
            }
            val stranger = attachment("stranger")
            FileFixtures.write(File(storage.view, "plain.pdf"), "x")
            // The missing slot also makes this an old install, which sweeps nothing at all.
            container.startupSweep()
            runBlocking { container.joinVault() }
            assertTrue(mode, stranger.exists())
            if (mode != "missing") assertFalse(mode, File(storage.view, "plain.pdf").exists())
        }
        slots.commit(mapOf(Slots.PEOPLE to good))
    }

    @Test
    fun aNewPersonNeverMeetsAStaleDirectoryBecauseTheIdIsProvenFree() {
        val container = unlocked()
        val before = (1..5).map { container.add("P$it").id }
        before.forEach { assertFalse(File(storage.attachments, it).exists()) }
        assertEquals(before.size, before.toSet().size)
    }

    @Test
    fun deletingAPersonStopsTheirImportAndRemovesTheirFiles() {
        val container = unlocked()
        val anna = container.add("Anna")
        container.switchPerson(anna.id)
        val id = (runBlocking { container.records.save(null, RecordDraft("R", 20_000)) } as com.pirlruc.medsilo.data.SaveResult.Saved).id
        val started = CountDownLatch(1)
        val released = CountDownLatch(1)
        var first = true
        val source = ImportSource(null, null) {
            FileFixtures.Hooked(FileFixtures.pdf(200_000).inputStream()) {
                if (first) {
                    first = false
                    started.countDown()
                    released.await()
                }
            }
        }
        val repository = container.records
        val call = CoroutineScope(Dispatchers.Default).async { runCatching { repository.attach(id, source) } }
        // Child of the job that deletePerson cancels: its cancellation, not a timer, lets the blocked read go on.
        CoroutineScope(container.vaultJob + Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                released.countDown()
            }
        }
        started.await()
        assertTrue(container.deletePerson(anna.id))
        assertTrue(runBlocking { call.await() }.exceptionOrNull() is CancellationException)
        assertFalse(File(storage.attachments, anna.id).exists())
        assertEquals(listOf("default"), container.people().map { it.id })
        assertTrue(container.isDatabaseOpen())
    }

    @Test
    fun peopleSourceDelegatesToTheContainer() {
        val container = unlocked()
        val source = com.pirlruc.medsilo.ui.home.ContainerPeople(container)
        assertEquals("default", source.activeId())
        val anna = (source.create("Anna") as PersonCreation.Created).person
        assertEquals(listOf("default", anna.id), source.people().map { it.id })
        assertTrue(source.available(anna.id))
        assertFalse(source.unreadable())
        assertNull(source.openId())
        assertTrue(source.switchTo(anna.id))
        assertEquals(anna.id, source.activeId())
        assertEquals(anna.id, source.openId())
        container.closeDatabase()
        assertNull(source.openId())
        assertTrue(source.delete(anna.id))
        assertEquals(listOf("default"), source.people().map { it.id })
    }

    // Stopping after every step of create and delete, then starting again

    private fun resetWorld() {
        prefs.edit().clear().commit()
        directory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        storage.attachments.deleteRecursively()
        ReminderStore.clear(reminderPrefs)
    }

    @Test
    fun stoppingAfterEveryDeleteStepLeavesStateThatTheNextStartCanFinish() {
        PersonStep.entries.forEach { stop ->
            resetWorld()
            val container = unlocked(Dispatchers.Unconfined)
            val owner = attachment("default")
            dbFile("default").writeText("owner")
            val person = container.add("Maria")
            val personFiles = listOf(dbFile(person.id), File(dbFile(person.id).path + "-wal"))
            personFiles.forEach { it.writeText("x") }
            val bin = attachment(person.id)
            stopAt = stop
            assertTrue(stop.name, runCatching { container.deletePerson(person.id) }.exceptionOrNull() is Killed)
            stopAt = null

            val next = restarted()
            val rowStays = person.id in next.people().map { it.id }
            val anythingLeft = bin.exists() || personFiles.any { it.exists() } || next.keyring.hasPerson(person.id)
            // VISIBLE: whatever the person left on the phone belongs to a row the list shows, so the delete can be finished.
            assertTrue("$stop: files of a hidden person", rowStays || !anythingLeft)
            // GONE: once the key is removed it does not come back.
            if (stop.ordinal >= PersonStep.KEY_REMOVED.ordinal) assertFalse(stop.name, next.keyring.hasPerson(person.id))
            // Nothing else is touched by a start.
            next.startupSweep()
            runBlocking { next.joinVault() }
            assertTrue(stop.name, owner.exists())
            assertTrue(stop.name, dbFile("default").exists())
            assertEquals(stop.name, stop.ordinal < PersonStep.ATTACHMENTS_REMOVED.ordinal, bin.exists())
            if (rowStays) {
                assertTrue(stop.name, next.deletePerson(person.id))
            }
            assertFalse(stop.name, bin.exists())
            assertTrue(stop.name, personFiles.none { it.exists() })
            assertEquals(stop.name, listOf("default"), next.people().map { it.id })
            assertFalse(stop.name, next.keyring.hasPerson(person.id))
            assertTrue(stop.name, next.keyring.hasPerson("default"))
        }
    }

    @Test
    fun deleteSyncsTheFoldersInOrderBeforeTheRowGoes() {
        val container = unlocked(Dispatchers.Unconfined)
        val person = container.add("Maria")
        attachment(person.id)
        dbFile(person.id).writeText("x")
        events.clear()
        assertTrue(container.deletePerson(person.id))
        assertEquals(
            listOf(
                "LEFT", "creds", "KEY_REMOVED", "REMINDERS_REMOVED", "dir:${person.id}", "dir:attachments", "ATTACHMENTS_REMOVED",
                "DATABASE_REMOVED", "dir:databases", "FILES_SYNCED", "creds", "ROW_REMOVED",
            ),
            events,
        )
    }

    @Test
    fun aFailedFolderSyncKeepsTheRowAsFinishDeleteAndARepeatFinishes() {
        listOf(directory, storage.attachments).forEach { failing ->
            val container = unlocked(Dispatchers.Unconfined)
            val person = container.add("Maria")
            attachment(person.id)
            dbFile(person.id).writeText("x")
            failDirs += failing
            assertFalse(failing.name, container.deletePerson(person.id))
            assertTrue(failing.name, person.id in container.people().map { it.id })
            assertFalse(failing.name, container.keyring.hasPerson(person.id))
            failDirs.clear()
            assertTrue(failing.name, container.deletePerson(person.id))
            assertEquals(failing.name, listOf("default"), container.people().map { it.id })
            assertFalse(failing.name, dbFile(person.id).exists())
            resetWorld()
        }
    }

    private val orphanId = "0123456789abcdef"

    private fun orphanFiles(id: String = orphanId): List<File> = listOf(dbFile(id), File(dbFile(id).path + "-wal"), File(dbFile(id).path + "-journal")).onEach { it.writeText("x") }

    private fun sweptContainer(mutate: () -> Unit = {}): AppContainer = restarted().also {
        mutate()
        events.clear()
        it.startupSweep()
        runBlocking { it.joinVault() }
    }

    @Test
    fun theStartupSweepRemovesAnOrphanDatabaseAndSyncsTheFolder() {
        unlocked(Dispatchers.Unconfined)
        val orphan = orphanFiles()
        val other = listOf("medsilo-foo.db", "other.db", "medsilo-$orphanId.txt").map { File(directory, it).also { file -> file.writeText("x") } }
        dbFile("default").writeText("owner")
        sweptContainer()
        assertTrue(orphan.none { it.exists() })
        assertTrue(other.all { it.exists() })
        assertTrue(dbFile("default").exists())
        assertTrue("dir:databases" in events)
    }

    @Test
    fun theStartupSweepKeepsADatabaseWithARowAKeySlotOrAnOpenOrSelectedPerson() {
        val container = unlocked(Dispatchers.Unconfined)
        val withRow = container.add("Anna")
        val slotOnly = container.add("Slot only")
        val rowOnly = container.add("Row only")
        val selected = container.add("Selected")
        assertTrue(container.switchPerson(selected.id))
        assertTrue(container.keyring.removePerson(rowOnly.id))
        val store = com.pirlruc.medsilo.domain.person.PeopleStore(PrefsSlotStore(prefs) { true })
        assertTrue(store.remove(slotOnly.id))
        assertTrue(store.remove(selected.id))
        assertTrue(container.keyring.removePerson(selected.id))
        val kept = listOf(withRow.id, slotOnly.id, rowOnly.id, selected.id).flatMap { orphanFiles(it) }
        events.clear()
        container.startupSweep()
        runBlocking { container.joinVault() }
        assertTrue(kept.all { it.exists() })
        assertFalse("dir:databases" in events)
    }

    @Test
    fun theStartupSweepRemovesNothingWhileTheRegistryIsUnreadableMissingOrTheAppIsBlocked() {
        unlocked(Dispatchers.Unconfined)
        val orphan = orphanFiles()
        breakRegistry()
        sweptContainer()
        assertTrue("unreadable", orphan.all { it.exists() })
        assertTrue(PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PEOPLE to null)))
        sweptContainer()
        assertTrue("missing", orphan.all { it.exists() })
    }

    @Test
    fun theStartupSweepRemovesNothingWhileTheAppIsBlockedEvenWithAReadableRegistry() {
        unlocked(Dispatchers.Unconfined)
        val orphan = orphanFiles()
        // The registry stays readable, so only the blocked check can stop the sweep.
        val swept = sweptContainer { assertTrue(PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PIN to null))) }
        assertTrue(swept.peopleState() is com.pirlruc.medsilo.domain.person.PeopleState.Ready)
        assertTrue("blocked", orphan.all { it.exists() })
    }

    @Test
    fun aKillAfterCreateKeepsThePersonWithKeyAndRowAndNoLeftovers() {
        val container = unlocked()
        val person = container.add("Maria")
        val next = restarted()
        assertEquals(listOf("default", person.id), next.people().map { it.id })
        assertTrue(next.isAvailable(person.id))
        assertEquals("Maria", next.people().last().label)
        assertFalse(File(storage.attachments, person.id).exists())
        assertFalse(dbFile(person.id).exists())
    }

    @Test
    fun aFailedFileDeleteKeepsTheRowAndRepeatingFinishesIt() {
        val container = unlocked()
        val person = container.add("Maria")
        val bin = attachment(person.id)
        val dir = bin.parentFile!!
        dir.setWritable(false)
        try {
            assertFalse(container.deletePerson(person.id))
        } finally {
            dir.setWritable(true)
        }
        assertTrue(person.id in container.people().map { it.id })
        assertFalse(container.isAvailable(person.id))
        assertTrue(bin.exists())
        assertTrue(container.deletePerson(person.id))
        assertEquals(listOf("default"), container.people().map { it.id })
        assertFalse(dir.exists())
    }

    @Test
    fun aFailedFsyncAfterTheKeyRemovalKeepsEverythingElse() {
        val container = unlocked()
        val person = container.add("Maria")
        val bin = attachment(person.id)
        syncOk = false
        assertFalse(container.deletePerson(person.id))
        syncOk = true
        assertTrue(bin.exists())
        assertTrue(person.id in container.people().map { it.id })
        assertTrue(container.deletePerson(person.id))
        assertFalse(bin.exists())
    }

    @Test
    fun aKeyRemovalThatAnswersFalseLeavesThePersonUnavailableUntilTheDeleteFinishes() {
        val container = unlocked()
        val person = container.add("Maria")
        syncOk = false
        assertFalse(container.deletePerson(person.id))
        syncOk = true
        assertTrue(person.id in container.people().map { it.id })
        assertFalse(container.isAvailable(person.id))
        assertFalse(container.switchPerson(person.id))
        assertTrue(container.deletePerson(person.id))
        assertEquals(listOf("default"), container.people().map { it.id })
        assertFalse(container.isAvailable(person.id))
    }

    @Test
    fun aPersonWhoseDeleteStartedIsNotOpenedByTheFallbackAndAProcessRestartDecidesFromStorage() {
        val container = unlocked()
        val person = container.add("Maria")
        syncOk = false
        assertFalse(container.deletePerson(person.id))
        syncOk = true
        // A restart forgets the pin; the key slot (still stored here) decides, so the person is available again.
        val next = restarted()
        assertTrue(next.isAvailable(person.id))
        assertTrue(next.deletePerson(person.id))
        assertFalse(next.keyring.hasPerson(person.id))
    }

    @Test
    fun aMissingDatabasesFolderDoesNotBlockTheDeleteForever() {
        var gone = false
        val container = container(afterStepHook = { step ->
            // The folder disappears after the database files were removed, before the folder sync.
            if (step == PersonStep.DATABASE_REMOVED) gone = directory.deleteRecursively()
        }).also { assertTrue(it.keyring.provision("1234", recovery)) }
        val person = container.add("Maria")
        assertTrue(container.deletePerson(person.id))
        assertTrue(gone)
        assertEquals(listOf("default"), container.people().map { it.id })
    }

    @Test
    fun aFailedRowRemovalLeavesAVisibleRowAndNoFiles() {
        val container = unlocked()
        val person = container.add("Maria")
        val bin = attachment(person.id)
        commitFails = true
        commitsToPass = 1
        assertFalse(container.deletePerson(person.id))
        commitFails = false
        assertTrue(person.id in container.people().map { it.id })
        assertFalse(bin.exists())
        assertTrue(person.id in restarted().people().map { it.id })
        assertTrue(container.deletePerson(person.id))
    }

    // Never open an empty database over existing attachments

    private val binName = "123e4567-e89b-42d3-a456-426614174000.bin"

    private fun filesOf(vararg roots: File): Map<String, String> = roots.flatMap { root ->
        root.walkTopDown().filter { it.isFile }.map { it.path to java.util.Arrays.hashCode(it.readBytes()).toString() }.toList()
    }.toMap()

    @Test
    fun aMissingOrEmptyDatabaseWithAttachmentsIsNeverOpenedOrSwept() {
        listOf("default", "person").forEach { who ->
            listOf("missing", "empty").forEach { mode ->
                resetWorld()
                val container = unlocked(Dispatchers.Unconfined)
                val id = if (who == "default") "default" else container.add("Maria").id
                val bin = attachment(id)
                if (mode == "empty") dbFile(id).writeText("")
                val before = filesOf(storage.attachments, directory)
                opened.clear()
                val outcome = runCatching { container.switchPerson(id) }
                assertEquals("$who $mode", false, outcome.getOrNull())
                assertTrue("$who $mode", opened.isEmpty())
                assertFalse(container.isDatabaseOpen())
                runBlocking { container.joinVault() }
                assertTrue("$who $mode", bin.exists())
                assertEquals("$who $mode", before, filesOf(storage.attachments, directory))
            }
        }
    }

    @Test
    fun aMissingDatabaseWithANonEmptyWriteAheadLogIsNeverOpened() {
        val container = unlocked(Dispatchers.Unconfined)
        File(dbFile("default").path + "-wal").writeText("pages")
        assertFalse(container.recordsIntact("default"))
        assertTrue(runCatching { container.openDatabase() }.isFailure)
        assertTrue(opened.isEmpty())
        File(dbFile("default").path + "-wal").writeText("")
        assertTrue(container.recordsIntact("default"))
        dbFile("default").writeText("db")
        File(dbFile("default").path + "-wal").writeText("pages")
        assertTrue(container.recordsIntact("default"))
    }

    @Test
    fun aBrandNewPersonOpensAndHisLeftoverPartFileIsNotSwept() {
        val container = unlocked(Dispatchers.Unconfined)
        val person = container.add("Maria")
        val part = File(storage.attachments, "${person.id}/.123e4567-e89b-42d3-a456-426614174000.part")
        FileFixtures.write(part, "half")
        assertTrue(container.recordsIntact(person.id))
        assertTrue(container.switchPerson(person.id))
        runBlocking { container.joinVault() }
        assertTrue(part.exists())
        assertTrue(container.isDatabaseOpen())
    }

    @Test
    fun anExistingDatabaseStillSweepsItsOrphans() {
        onDisk = true
        val container = unlocked(Dispatchers.Unconfined)
        existingDatabase(container, "default")
        val orphan = attachment("default", binName)
        container.openDatabase()
        runBlocking { container.joinVault() }
        assertFalse(orphan.exists())
    }

    @Test
    fun unlockFallsBackInMemoryToAnotherPersonAndNeverWritesTheChoice() {
        val container = unlocked(Dispatchers.Unconfined)
        val person = container.add("Maria")
        dbFile(person.id).writeText("db")
        attachment("default")
        container.keyring.close()
        assertEquals(Unlock.Ok, container.keyring.unlockWithPin("1234"))
        val before = filesOf(storage.attachments, directory)
        container.openDatabase()
        assertEquals(person.id, container.personSelection.id)
        assertEquals(person.fileName, opened.last().first)
        assertEquals("default", prefs.getString("active_person", "default"))
        assertEquals(before, filesOf(storage.attachments, directory))
        assertTrue(restarted().personSelection.id == "default")
    }

    @Test
    fun theActivePersonIsTriedFirstThenTheOwner() {
        val container = unlocked(Dispatchers.Unconfined)
        val a = container.add("A")
        val b = container.add("B")
        container.switchPerson(b.id)
        container.closeDatabase()
        attachment(b.id)
        container.openDatabase()
        assertEquals("default", container.personSelection.id)
        attachment("default")
        container.closeDatabase()
        container.openDatabase()
        assertEquals(a.id, container.personSelection.id)
    }

    @Test
    fun noPersonWithIntactRecordsFailsTheUnlockAsToday() {
        val container = unlocked(Dispatchers.Unconfined)
        attachment("default")
        val error = runCatching { container.openDatabase() }.exceptionOrNull()
        assertEquals("Database key is unavailable.", error?.message)
        assertFalse(container.isDatabaseOpen())
        assertTrue(opened.isEmpty())
    }

    // Unreadable registry

    private fun breakRegistry(bytes: ByteArray = "garbage".toByteArray()) {
        assertTrue(PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PEOPLE to bytes)))
    }

    @Test
    fun anUnreadableRegistryListsEveryKeySlotAsANumberedPersonAndTheyOpen() {
        val container = unlocked(Dispatchers.Unconfined)
        val ids = listOf("Maria", "João Silva", "李雷").map { container.add(it).id }.sorted()
        breakRegistry()
        val again = restarted()
        assertTrue(again.peopleUnreadable())
        assertEquals(listOf("default") + ids, again.people().map { it.id })
        assertEquals(listOf("Me", "Person 1", "Person 2", "Person 3"), again.people().map { it.label })
        ids.forEach { id ->
            assertTrue(again.isAvailable(id))
            assertTrue(again.switchPerson(id))
            assertTrue(again.isDatabaseOpen())
        }
        // Not one profile row was written for a made-up name.
        assertEquals(0, runBlocking { databases.last().personProfileDao().count() })
    }

    @Test
    fun anUnreadableRegistryRefusesAddAndDeleteAndWritesNothing() {
        val container = unlocked(Dispatchers.Unconfined)
        val maria = container.add("Maria")
        attachment(maria.id)
        breakRegistry()
        val again = restarted()
        FileFixtures.write(File(storage.attachments, "stranger/a.bin"), "x")
        val before = filesOf(storage.attachments, directory, credentialFile)
        assertEquals(PersonCreation.StorageFailed, again.createPerson("Bob"))
        assertFalse(again.deletePerson(maria.id))
        again.startupSweep()
        runBlocking { again.joinVault() }
        again.reminders.awaitIdle()
        assertTrue(File(storage.attachments, "stranger/a.bin").exists())
        assertTrue(attachment(maria.id, binName).exists())
        assertEquals(before, filesOf(storage.attachments, directory, credentialFile))
        assertTrue(again.keyring.hasPerson(maria.id))
        assertEquals(InstallState.READY, again.installState())
    }

    @Test
    fun anUnreadableRegistryNeverPrunesReminderState() {
        val container = unlocked(Dispatchers.Unconfined)
        container.add("Maria")
        val rules = com.pirlruc.medsilo.domain.reminder.ReminderRules(
            listOf(com.pirlruc.medsilo.domain.reminder.PersonRules("0123456789abcdef0123456789abcdef", "ghost", emptyList(), emptyList(), emptySet())),
        )
        assertTrue(ReminderStore.write(reminderPrefs, rules = rules))
        listOf("garbage".toByteArray(), ByteArray(0), byteArrayOf(0xC3.toByte())).forEach { bytes ->
            breakRegistry(bytes)
            val again = restarted()
            again.startupSweep()
            again.reminders.awaitIdle()
            assertEquals(1, reminderState().rules.persons.size)
        }
    }

    // Install states

    private fun literalOldInstall(): Map<String, String> {
        // What 0.5.0 left: the three slots and a person slot, the plaintext registry, two databases and one attachment.
        val container = container()
        assertTrue(container.keyring.provision("1234", recovery))
        assertTrue(container.keyring.addPerson("anna", "medsilo.people.v1\nP|0123456789abcdef|Anna\n".toByteArray()))
        assertTrue(PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PEOPLE to null)))
        File(directory, "medsilo-people.txt").writeText("default|medsilo.db|Me\nanna|medsilo-anna.db|Anna\n")
        dbFile("default").writeText("owner records")
        File(directory, "medsilo-anna.db").writeText("anna records")
        FileFixtures.write(File(storage.attachments, "anna/$binName"), "ciphertext")
        FileFixtures.write(File(storage.attachments, "default/$binName"), "ciphertext")
        prefs.edit().putString("active_person", "anna").commit()
        return filesOf(storage.attachments, directory, credentialFile)
    }

    @Test
    fun aSetUpAppWithoutTheRegistrySlotIsAnOldInstallAndNothingChanges() {
        val before = literalOldInstall()
        val fresh = container(Dispatchers.Unconfined)
        assertEquals(InstallState.OLD_INSTALL, fresh.installState())
        fresh.startupSweep()
        runBlocking { fresh.joinVault() }
        assertEquals(PersonCreation.StorageFailed, fresh.createPerson("Maria"))
        assertFalse(fresh.keyring.provision("4321", recovery))
        assertTrue(runCatching { fresh.openDatabase() }.isFailure)
        assertTrue(opened.isEmpty())
        assertEquals(before, filesOf(storage.attachments, directory, credentialFile))
    }

    @Test
    fun anUnlockedKeyringStillCannotOpenADatabaseOnABlockedInstall() {
        literalOldInstall()
        val old = container(Dispatchers.Unconfined)
        assertEquals(Unlock.Ok, old.keyring.unlockWithPin("1234"))
        val error = runCatching { old.openDatabase() }.exceptionOrNull()
        assertEquals("This install is blocked.", error?.message)
        assertTrue(opened.isEmpty())
        assertFalse(old.isDatabaseOpen())
        assertFalse(old.switchPerson("default"))
    }

    @Test
    fun theLockScreenModelIsBuiltWithTheInstallStateOfTheContainer() {
        literalOldInstall()
        val old = container(Dispatchers.Unconfined)
        val model = androidx.lifecycle.ViewModelProvider(androidx.lifecycle.ViewModelStore(), com.pirlruc.medsilo.ui.lock.LockViewModel.factory(old))[com.pirlruc.medsilo.ui.lock.LockViewModel::class.java]
        assertEquals(InstallState.OLD_INSTALL, model.state.value.blocked)
        resetWorld()
        assertNull(androidx.lifecycle.ViewModelProvider(androidx.lifecycle.ViewModelStore(), com.pirlruc.medsilo.ui.lock.LockViewModel.factory(container()))[com.pirlruc.medsilo.ui.lock.LockViewModel::class.java].state.value.blocked)
    }

    @Test
    fun containersBuiltWithTheDefaultRandomDrawDifferentIds() {
        fun idFrom(name: String): String {
            val shared = application.getSharedPreferences("random-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
            val built = AppContainer(application, KeystoreAesGcmPreferences(shared, aead), { _, _, _ -> error("never opened") }, credentialSync = { true }, storage = storage, remindersFactory = { engine(it::hasPerson) })
            assertTrue(built.keyring.provision("1234", recovery))
            return built.add("Maria").id
        }
        assertNotEquals(idFrom("one"), idFrom("two"))
    }

    @Test
    fun aFailedDatabaseFileDeleteKeepsTheRowAndRepeatingFinishesIt() {
        val container = unlocked()
        val person = container.add("Maria")
        dbFile(person.id).writeText("records")
        directory.setWritable(false)
        try {
            assertFalse(container.deletePerson(person.id))
        } finally {
            directory.setWritable(true)
        }
        assertTrue(person.id in container.people().map { it.id })
        assertTrue(dbFile(person.id).exists())
        assertTrue(container.deletePerson(person.id))
        assertFalse(dbFile(person.id).exists())
        assertEquals(listOf("default"), container.people().map { it.id })
    }

    @Test
    fun anOldInstallBlocksEvenWhenOnlyTheOwnerExists() {
        val container = container()
        assertTrue(container.keyring.provision("1234", recovery))
        assertTrue(PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PEOPLE to null)))
        assertEquals(InstallState.OLD_INSTALL, container().installState())
    }

    @Test
    fun aNewInstallIsFreshThenReady() {
        val container = container()
        assertEquals(InstallState.FRESH, container.installState())
        assertTrue(container.keyring.provision("1234", recovery))
        assertEquals(InstallState.READY, container.installState())
        assertEquals(InstallState.READY, container().installState())
    }

    @Test
    fun onlyLockoutOrBiometricSlotsStillMeanFresh() {
        assertTrue(PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.LOCKOUT to ByteArray(24), Slots.BIOMETRIC to byteArrayOf(1))))
        assertEquals(InstallState.FRESH, container().installState())
        assertTrue(container().keyring.provision("1234", recovery))
    }

    @Test
    fun everyKindOfLeftoverWithoutKeysIsKeysLostAndSetupIsRefused() {
        val leftovers = mapOf<String, () -> Unit>(
            "vault slot" to { PrefsSlotStore(prefs) { true }.commit(mapOf("vault.default" to byteArrayOf(1))) },
            "pin slot" to { PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PIN to byteArrayOf(1))) },
            "recovery slot" to { PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.RECOVERY to byteArrayOf(1))) },
            "people slot" to { PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PEOPLE to byteArrayOf(1))) },
            "owner database" to { dbFile("default").writeText("records") },
            "person database" to { dbFile("0123456789abcdef").writeText("records") },
            "ciphertext" to { attachment("default") },
        )
        leftovers.forEach { (name, make) ->
            resetWorld()
            make()
            val container = container()
            assertEquals(name, InstallState.KEYS_LOST, container.installState())
            val before = filesOf(storage.attachments, directory, credentialFile)
            assertFalse(name, container.keyring.provision("1234", recovery))
            container.startupSweep()
            assertEquals(name, before, filesOf(storage.attachments, directory, credentialFile))
        }
    }

    @Test
    fun aCutOrEmptyCredentialsFileOverRecordsIsKeysLostAndTheFileIsKept() {
        val provisioned = unlocked()
        dbFile("default").writeText("records")
        attachment("default")
        provisioned.keyring.close()
        listOf("cut", "empty").forEach { mode ->
            val name = "damaged-$mode"
            val file = File(File(application.dataDir, "shared_prefs"), "$name.xml")
            file.parentFile!!.mkdirs()
            val text = if (mode == "cut") credentialFile.readText().take(120) else ""
            file.writeText(text)
            val damaged = application.getSharedPreferences(name, Context.MODE_PRIVATE)
            val container = container(over = KeystoreAesGcmPreferences(damaged, aead))
            assertEquals(mode, InstallState.KEYS_LOST, container.installState())
            assertFalse(mode, container.keyring.provision("4321", recovery))
            container.startupSweep()
            assertEquals(mode, text, file.readText())
            assertTrue(mode, dbFile("default").exists())
        }
    }

    @Test
    fun aMissingCredentialsFileOverRecordsIsKeysLost() {
        dbFile("default").writeText("records")
        assertEquals(InstallState.KEYS_LOST, container().installState())
        val before = filesOf(directory)
        assertFalse(container().keyring.provision("1234", recovery))
        assertEquals(before, filesOf(directory))
    }

    // Reminders: publish and drain on open, drain after an append, delete order, prune

    private val medicine = "00000000-0000-4000-8000-000000000001"
    private val scheduleId = "00000000-0000-4000-8000-0000000000a1"

    private fun saveSchedule(container: AppContainer) = runBlocking {
        val repo = checkNotNull(container.openVault()).medications
        repo.saveMedication(com.pirlruc.medsilo.domain.medication.Medication(medicine, "Synthetic tablet", "tablets", archived = false, asNeeded = false))
        repo.saveSchedule(
            com.pirlruc.medsilo.domain.medication.DoseSchedule(
                scheduleId,
                medicine,
                listOf(480),
                com.pirlruc.medsilo.domain.medication.SchedulePattern.Daily,
                19_990,
                null,
                java.math.BigDecimal.ONE,
            ),
        )
    }

    private fun doseLogRows(container: AppContainer): Int = runBlocking {
        checkNotNull(container.openVault()).medications.observeHistory(medicine).first().size
    }

    @Test
    fun aWriteInsideTheOpenVaultPublishesThatPersonsRules() {
        val container = unlocked(Dispatchers.Unconfined)
        container.openDatabase()
        saveSchedule(container)
        val person = reminderState().rules.persons.single()
        assertEquals("default", person.personId)
        assertEquals(listOf(scheduleId), person.schedules.map { it.id })
    }

    @Test
    fun openingTheDatabaseDrainsTheQueuedOutcomesThenPublishes() {
        onDisk = true
        val container = unlocked(Dispatchers.Unconfined)
        container.openDatabase()
        saveSchedule(container)
        val alias = reminderState().rules.persons.single().alias
        val queued = com.pirlruc.medsilo.domain.reminder.PendingDose(
            "00000000-0000-4000-8000-0000000000d1", alias, medicine, scheduleId, 19_999, 480,
            com.pirlruc.medsilo.domain.medication.DoseOutcome.TAKEN, 5, "Z", 19_999L * 86_400_000L + 480 * 60_000L,
        )
        assertTrue(ReminderStore.write(reminderPrefs, queue = com.pirlruc.medsilo.domain.reminder.PendingQueue(listOf(queued))))
        container.closeDatabase()
        container.openDatabase()
        runBlocking { container.joinVault() }
        assertTrue(reminderState().queue.items.isEmpty())
        assertEquals(1, doseLogRows(container))
        assertEquals(alias, reminderState().rules.persons.single().alias)
    }

    @Test
    fun anOutcomeQueuedForTheOpenPersonIsDrainedAtOnce() {
        val container = unlocked(Dispatchers.Unconfined)
        container.openDatabase()
        saveSchedule(container)
        val alias = reminderState().rules.persons.single().alias
        container.reminders.reconcileNow()
        container.reminders.onAction(com.pirlruc.medsilo.domain.reminder.ReminderUri.Action(alias, com.pirlruc.medsilo.domain.medication.DoseSlot(scheduleId, 20_000, 480), com.pirlruc.medsilo.domain.reminder.ActionVerb.TAKEN))
        runBlocking { container.joinVault() }
        assertTrue(reminderState().queue.items.isEmpty())
        assertEquals(1, doseLogRows(container))
    }

    @Test
    fun anOutcomeQueuedForAnotherPersonWaitsForTheirOwnOpen() {
        val container = unlocked(Dispatchers.Unconfined)
        container.openDatabase()
        container.reminders.queueListener("anna")
        container.closeDatabase()
        container.reminders.queueListener("default")
        assertTrue(reminderState().queue.items.isEmpty())
    }

    @Test
    fun deleteCleansReminderStateAfterTheKeyAndBeforeTheRegistryRowAndAFailureKeepsTheRow() {
        val container = unlocked(Dispatchers.Unconfined)
        val anna = container.add("Anna")
        watched = anna.id
        val rules = com.pirlruc.medsilo.domain.reminder.ReminderRules(
            listOf(com.pirlruc.medsilo.domain.reminder.PersonRules("0123456789abcdef0123456789abcdef", anna.id, emptyList(), emptyList(), emptySet())),
        )
        assertTrue(ReminderStore.write(reminderPrefs, rules = rules))
        failReminderCommits = true
        assertFalse(container.deletePerson(anna.id))
        assertEquals(listOf(false), commitSeen.distinct())
        assertEquals(listOf("default", anna.id), container.people().map { it.id })
        assertFalse(container.isAvailable(anna.id))
        failReminderCommits = false
        assertTrue(container.deletePerson(anna.id))
        assertEquals(listOf("default"), container.people().map { it.id })
        assertTrue(reminderState().rules.persons.isEmpty())
        assertEquals(listOf("0123456789abcdef0123456789abcdef"), presenter.cancelledAll)
    }

    @Test
    fun startupSweepPrunesReminderStateOfPeopleWhoAreGoneButNeverOnAnUnreadableRegistry() {
        val container = unlocked(Dispatchers.Unconfined)
        container.add("Anna")
        val rules = com.pirlruc.medsilo.domain.reminder.ReminderRules(
            listOf(
                com.pirlruc.medsilo.domain.reminder.PersonRules("0123456789abcdef0123456789abcdef", "default", emptyList(), emptyList(), emptySet()),
                com.pirlruc.medsilo.domain.reminder.PersonRules("fedcba9876543210fedcba9876543210", "ghost", emptyList(), emptyList(), emptySet()),
            ),
        )
        val slots = PrefsSlotStore(prefs) { true }
        val good = checkNotNull(slots.read(Slots.PEOPLE))
        ReminderStore.write(reminderPrefs, rules = rules)
        slots.commit(mapOf(Slots.PEOPLE to "not a registry".toByteArray()))
        container.startupSweep()
        container.reminders.awaitIdle()
        assertEquals(2, reminderState().rules.persons.size)
        slots.commit(mapOf(Slots.PEOPLE to good))
        container.startupSweep()
        container.reminders.awaitIdle()
        assertEquals(listOf("default"), reminderState().rules.persons.map { it.personId })
    }

    // Review fixes (MS-071): header-only databases, the single registry read, the temp-file sweep while blocked, delete scope,
    // and the fallback over damaged databases

    /** A database that is only a header: Room finds no schema in it, as when its write-ahead log was lost. */
    private fun headerOnlyDatabase(id: String) {
        val file = dbFile(id)
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.enableWriteAheadLogging()
            db.execSQL("PRAGMA user_version = 0")
        }
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
        assertTrue("the file must hold a header", file.length() > 0L)
    }

    @Test
    fun aHeaderOnlyDatabaseWithoutItsLogIsNeverOpenedOverAttachmentsOrSwept() {
        listOf("default", "person").forEach { who ->
            resetWorld()
            onDisk = true
            val container = unlocked(Dispatchers.Unconfined)
            val id = if (who == "default") "default" else container.add("Maria").id
            headerOnlyDatabase(id)
            val bin = attachment(id)
            val before = filesOf(storage.attachments)
            val outcome = runCatching { container.switchPerson(id) }
            assertEquals(who, false, outcome.getOrNull())
            assertFalse(who, container.isDatabaseOpen())
            if (who == "default") assertTrue(runCatching { container.openDatabase() }.isFailure)
            runBlocking { container.joinVault() }
            assertTrue(who, bin.exists())
            assertEquals(who, before, filesOf(storage.attachments))
        }
    }

    @Test
    fun aHeaderOnlyDatabaseWithoutAttachmentsOpensAndItsLeftoverPartFileIsNotSwept() {
        onDisk = true
        val container = unlocked(Dispatchers.Unconfined)
        headerOnlyDatabase("default")
        val part = File(storage.attachments, "default/.123e4567-e89b-42d3-a456-426614174000.part")
        FileFixtures.write(part, "half")
        container.openDatabase()
        runBlocking { container.joinVault() }
        assertTrue(container.isDatabaseOpen())
        assertTrue(part.exists())
    }

    @Test
    fun anEmptyDatabaseFileWithALiveLogIsNeverOpenedEvenWithoutAttachments() {
        val container = unlocked(Dispatchers.Unconfined)
        dbFile("default").writeText("")
        File(dbFile("default").path + "-wal").writeText("pages")
        assertFalse(container.recordsIntact("default"))
        assertTrue(runCatching { container.openDatabase() }.isFailure)
        assertTrue(opened.isEmpty())
        assertEquals("pages", File(dbFile("default").path + "-wal").readText())
        assertEquals(0L, dbFile("default").length())
    }

    @Test
    fun theFirstOpenAfterSetupAndAfterAKillBeforeItBothWork() {
        onDisk = true
        val first = unlocked(Dispatchers.Unconfined)
        // Killed between setup and the first open: nothing on disk but the credentials.
        assertFalse(dbFile("default").exists())
        val again = restarted()
        again.openDatabase()
        assertTrue(again.isDatabaseOpen())
        assertTrue(again.createPerson("Maria") is PersonCreation.Created)
        again.closeDatabase()
        val person = again.people().last()
        // Killed between creating a person and opening them.
        assertFalse(dbFile(person.id).exists())
        val third = restarted()
        assertTrue(third.switchPerson(person.id))
        assertTrue(third.isDatabaseOpen())
        assertNotNull(first)
    }

    /** A preferences view whose [armed] registry read fails on its [failingRead]th call after arming: one read, not all. */
    private class FlakyRegistry(private val real: SharedPreferences) : SharedPreferences by real {
        var failingRead = 0
        var reads = 0

        override fun getString(key: String?, defValue: String?): String? {
            if (key == Slots.PEOPLE && failingRead > 0 && ++reads == failingRead) throw IllegalStateException("read failed once")
            return real.getString(key, defValue)
        }
    }

    @Test
    fun aMadeUpPersonNLabelIsNeverStoredWhenOnlyOneRegistryReadFails() {
        val flaky = FlakyRegistry(prefs)
        val container = container(Dispatchers.Unconfined, over = flaky)
        assertTrue(container.keyring.provision("1234", recovery))
        val maria = container.add("Maria")
        container.closeDatabase()
        // The 2nd read is the one that opens Maria's records: the contains check is the 1st.
        flaky.failingRead = 2
        assertTrue(container.switchPerson(maria.id))
        assertEquals(2, flaky.reads)
        assertEquals(0, runBlocking { databases.last().personProfileDao().count() })
        container.switchPerson("default")
        assertEquals(1, runBlocking { databases.last().personProfileDao().count() })
    }

    @Test
    fun whileBlockedOnlyTemporaryFilesAreSweptAndNoAttachmentIsTouched() {
        val old = System.currentTimeMillis() - 16 * 60 * 1000L
        val blocked = mapOf<String, () -> Unit>(
            "old install" to {
                literalOldInstall()
            },
            "keys lost with a readable registry" to {
                dbFile("default").writeText("records")
                val registry = checkNotNull(com.pirlruc.medsilo.domain.person.PeopleCodec.encode(emptyList()))
                assertTrue(PrefsSlotStore(prefs) { true }.commit(mapOf(Slots.PEOPLE to registry.toByteArray())))
            },
        )
        blocked.forEach { (name, make) ->
            resetWorld()
            make()
            val stranger = File(storage.attachments, "stranger/$binName").also { FileFixtures.write(it, "x") }
            val owner = attachment("default")
            val oldPhoto = File(storage.capture, "old.jpg").also {
                FileFixtures.write(it, "photo")
                it.setLastModified(old)
            }
            val newPhoto = File(storage.capture, "new.jpg").also { FileFixtures.write(it, "photo") }
            val decrypted = File(storage.view, "doc.pdf").also { FileFixtures.write(it, "plain") }
            val container = container()
            assertTrue(name, container.installState().blocked)
            val before = filesOf(storage.attachments, directory, credentialFile)
            container.startupSweep()
            runBlocking { container.joinVault() }
            assertFalse(name, oldPhoto.exists())
            assertFalse(name, decrypted.exists())
            assertTrue(name, newPhoto.exists())
            assertTrue(name, stranger.exists())
            assertTrue(name, owner.exists())
            assertEquals(name, before, filesOf(storage.attachments, directory, credentialFile))
        }
    }

    @Test
    fun deletingAnotherPersonLeavesTheOpenPersonsSessionAlive() {
        val container = unlocked(Dispatchers.Unconfined)
        container.openDatabase()
        val anna = container.add("Anna")
        val before = checkNotNull(container.openVault())
        assertTrue(container.deletePerson(anna.id))
        val after = checkNotNull(container.openVault())
        assertSame(before, after)
        assertTrue(after.scope.coroutineContext[kotlinx.coroutines.Job]!!.isActive)
        // Records, attachments and reminders still work for the person who stayed open.
        val record = (runBlocking { container.records.save(null, RecordDraft("R", 20_000)) } as com.pirlruc.medsilo.data.SaveResult.Saved).id
        val source = ImportSource(null, null) { FileFixtures.pdf(500).inputStream() }
        assertTrue(runBlocking { container.records.attach(record, source) } is com.pirlruc.medsilo.data.AttachResult.Added)
        saveSchedule(container)
        assertEquals(listOf("default"), reminderState().rules.persons.map { it.personId })
    }

    @Test
    fun deleteStillWaitsForWorkOfADeletedPersonWhoseSessionEndedEarlier() {
        val container = unlocked()
        val anna = container.add("Anna")
        container.switchPerson(anna.id)
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val running = CountDownLatch(1)
        // Her work: when cancelled it still needs a moment to wind down, as a blocked file read does.
        CoroutineScope(container.vaultJob + Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                running.countDown()
                awaitCancellation()
            } finally {
                val end = System.nanoTime() + 300_000_000L
                while (System.nanoTime() < end) Thread.onSpinWait()
                finished.set(true)
            }
        }
        running.await()
        // Her session ends first, because the owner is chosen; the job is retired, not finished.
        assertTrue(container.switchPerson("default"))
        assertFalse(finished.get())
        assertTrue(container.deletePerson(anna.id))
        assertTrue("delete returned before her work ended", finished.get())
        assertFalse(File(storage.attachments, anna.id).exists())
        assertTrue(container.isDatabaseOpen())
    }

    @Test
    fun aPersonReopenedBetweenLeavingAndTheKeyRemovalIsNotDeleted() {
        var anna: PersonRecord? = null
        var container: AppContainer? = null
        stopAt = null
        val racing = container(afterStepHook = { step ->
            if (step == PersonStep.LEFT) checkNotNull(container).switchPerson(checkNotNull(anna).id)
        })
        container = racing
        assertTrue(racing.keyring.provision("1234", recovery))
        anna = racing.add("Anna")
        racing.openDatabase()
        assertFalse(racing.deletePerson(anna.id))
        assertTrue(racing.keyring.hasPerson(anna.id))
        assertTrue(racing.isDatabaseOpen())
        assertEquals(listOf("default", anna.id), racing.people().map { it.id })
    }

    @Test
    fun aTapOnAPersonWhoseRecordsAreMissingChangesNothing() {
        val container = unlocked(Dispatchers.Unconfined)
        val maria = container.add("Maria")
        container.openDatabase()
        attachment(maria.id)
        val open = checkNotNull(container.openVault())
        assertFalse(container.switchPerson(maria.id))
        assertSame(open, container.openVault())
        assertEquals("default", container.personSelection.id)
        assertEquals("default", prefs.getString("active_person", "default"))
    }

    @Test
    fun oneDamagedDatabaseDoesNotLockTheOthersOutAndNothingIsWrittenForIt() {
        val container = unlocked(Dispatchers.Unconfined)
        val a = container.add("A")
        val b = container.add("B")
        container.switchPerson(a.id)
        // A's first session publishes her rules in the background; let it finish so what is compared is only what the later open does.
        runBlocking { container.joinVault() }
        container.reminders.awaitIdle()
        val rulesOfA = reminderState().rules.persons.filter { it.personId == a.id }
        container.closeDatabase()
        container.keyring.close()
        assertEquals(Unlock.Ok, container.keyring.unlockWithPin("1234"))
        failFiles += a.fileName
        failFiles += "medsilo.db"
        val before = filesOf(storage.attachments, directory)
        opened.clear()
        container.openDatabase()
        assertEquals(b.id, container.personSelection.id)
        assertEquals(listOf(a.fileName, "medsilo.db", b.fileName), opened.map { it.first })
        assertTrue(container.isDatabaseOpen())
        // The stored choice is still the damaged person; the fallback is in memory only.
        assertEquals(a.id, prefs.getString("active_person", null))
        assertEquals(before, filesOf(storage.attachments, directory))
        container.reminders.awaitIdle()
        assertEquals(rulesOfA, reminderState().rules.persons.filter { it.personId == a.id })
        // Every failed attempt zeroed its own key.
        assertTrue(opened.take(2).all { (_, key) -> key.all { it == 0.toByte() } })
    }

    @Test
    fun whenEveryDatabaseIsDamagedTheUnlockFailsWithTheLastErrorAndTheSelectionIsKept() {
        val container = unlocked(Dispatchers.Unconfined)
        val a = container.add("A")
        container.switchPerson(a.id)
        container.closeDatabase()
        failOpen = true
        val error = runCatching { container.openDatabase() }.exceptionOrNull()
        assertEquals("not a database", error?.message)
        assertFalse(container.isDatabaseOpen())
        assertEquals(a.id, container.personSelection.id)
        failOpen = false
        container.openDatabase()
        assertEquals(a.id, container.personSelection.id)
    }

    @Test
    fun deleteRefusesWhenThePersonWasOpenedAndLeftAgainWhileItWaited() {
        val container = unlocked()
        val anna = container.add("Anna")
        assertTrue(container.switchPerson(anna.id))
        val release1 = CountDownLatch(1)
        CoroutineScope(container.vaultJob + Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                release1.await()
            }
        }
        assertTrue(container.switchPerson("default"))
        var deleted: Boolean? = null
        val thread = Thread { deleted = container.deletePerson(anna.id) }.apply { start() }
        // Wait until delete is parked in the join of her first session, polling the state with a deadline.
        val deadline = System.nanoTime() + 10_000_000_000L
        while (thread.state != Thread.State.WAITING && thread.state != Thread.State.TIMED_WAITING) {
            assertTrue("delete never blocked in the join", System.nanoTime() < deadline && thread.isAlive)
            Thread.yield()
        }
        assertTrue("delete should still wait for her first session", thread.isAlive)
        // Another caller opens her again and leaves her while delete waits: that second session is not joined.
        assertTrue(container.switchPerson(anna.id))
        val release2 = CountDownLatch(1)
        val wrote = CountDownLatch(1)
        val late = File(storage.attachments, "${anna.id}/123e4567-e89b-42d3-a456-426614174001.bin")
        CoroutineScope(container.vaultJob + Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                release2.await()
                FileFixtures.write(late, "ciphertext")
                wrote.countDown()
            }
        }
        assertTrue(container.switchPerson("default"))
        release1.countDown()
        thread.join(10_000)
        assertEquals("delete must refuse while her second session still runs", false, deleted)
        assertTrue(container.keyring.hasPerson(anna.id))
        assertEquals(listOf("default", anna.id), container.people().map { it.id })
        release2.countDown()
        wrote.await()
        // Repeating is safe, and now nothing is left behind.
        assertTrue(container.deletePerson(anna.id))
        assertFalse(late.exists())
        assertFalse(container.keyring.hasPerson(anna.id))
    }

    @Test
    fun aDurableCommitThatFailsGivesStorageFailedAndTheHomeScreenDoesNotSayNameInUse() {
        val container = unlocked(Dispatchers.Unconfined)
        container.openDatabase()
        val home = HomeViewModel(ContainerPeople(container))
        syncOk = false
        home.onEvent(HomeEvent.Add("Maria"))
        syncOk = true
        val state = home.state.value
        // The store puts the old state back itself, so the person is not listed and the screen shows the storage message.
        assertEquals(listOf("Me"), state.people.map { it.label })
        assertTrue(state.addFailed)
        assertFalse(state.nameRejected)
        assertTrue(container.createPerson("maria") is PersonCreation.Created)
    }

    @Test
    fun theHomeScreenSaysNameInUseOnlyForARefusedName() {
        val container = unlocked(Dispatchers.Unconfined)
        container.openDatabase()
        val home = HomeViewModel(ContainerPeople(container))
        home.onEvent(HomeEvent.Add("Me"))
        assertTrue(home.state.value.nameRejected)
        assertFalse(home.state.value.addFailed)
        home.onEvent(HomeEvent.ClearErrors)
        syncOk = false
        home.onEvent(HomeEvent.Add("Bob"))
        syncOk = true
        assertTrue(home.state.value.addFailed)
        assertFalse(home.state.value.nameRejected)
        assertEquals(listOf("Me"), home.state.value.people.map { it.label })
    }

    @Test
    fun theOwnersLabelInEveryLanguageIsRefusedWhateverTheCurrentOne() {
        val container = unlocked()
        listOf("Me", "me", "Eu", " EU ").forEach { assertEquals(it, PersonCreation.NameRefused, container.createPerson(it)) }
        assertEquals(1, container.people().size)
    }

    @Test
    @Config(qualifiers = "pt-rPT")
    fun theOwnersLabelInEveryLanguageIsRefusedInPortugueseToo() {
        val container = unlocked()
        listOf("Me", "Eu").forEach { assertEquals(it, PersonCreation.NameRefused, container.createPerson(it)) }
        assertEquals(1, container.people().size)
    }

    @Test
    fun aTapOnAPersonWhoseFileExistsButWillNotOpenChangesNothing() {
        onDisk = true
        val container = unlocked(Dispatchers.Unconfined)
        val maria = container.add("Maria")
        container.openDatabase()
        // Let the owner's start-up work finish, so closing and reopening her file cannot meet a busy connection.
        runBlocking { container.joinVault() }
        headerOnlyDatabase(maria.id)
        val bin = attachment(maria.id)
        val before = filesOf(storage.attachments)
        val mariaBytes = dbFile(maria.id).readBytes()
        assertEquals(null, prefs.getString("active_person", null))
        assertFalse(container.switchPerson(maria.id))
        runBlocking { container.joinVault() }
        assertTrue("the open person stays open", container.isDatabaseOpen())
        assertEquals("default", container.openVault()?.personId)
        assertEquals("default", container.personSelection.id)
        assertEquals(null, prefs.getString("active_person", null))
        assertTrue(bin.exists())
        assertEquals(before, filesOf(storage.attachments))
        assertArrayEquals(mariaBytes, dbFile(maria.id).readBytes())
    }

    @Test
    fun aFallbackCandidateThatFailsAfterItsHandleIsSetIsClosedAndItsKeyZeroedBeforeTheNextOpens() {
        val container = unlocked(Dispatchers.Unconfined)
        val maria = container.add("Maria")
        container.switchPerson(maria.id)
        container.closeDatabase()
        failAfterOpen += maria.fileName
        opened.clear()
        container.openDatabase()
        // Her file opened, then her profile row could not be written: the handle was already set when it failed.
        assertEquals(listOf(maria.fileName, "medsilo.db"), opened.map { it.first })
        assertEquals("default", container.openVault()?.personId)
        assertEquals("default", container.personSelection.id)
        // Opened in order: her first session (closed), her failed attempt, then the owner.
        assertEquals(3, databases.size)
        assertFalse("her database must be closed", databases[1].isOpen)
        assertTrue("her key must be zeroed", opened.first().second.all { it == 0.toByte() })
        assertEquals(maria.id, prefs.getString("active_person", null))
    }

    @Test
    fun anotherPersonMayNotBeNamedLikeTheOwnerOrWriteTheSameNameInAnotherUnicodeForm() {
        val container = unlocked()
        assertEquals(PersonCreation.NameRefused, container.createPerson("Me"))
        assertEquals(PersonCreation.NameRefused, container.createPerson(" me "))
        val composed = container.add("João")
        assertEquals("João", composed.label)
        assertEquals(PersonCreation.NameRefused, container.createPerson("João"))
        assertEquals(2, container.people().size)
    }
}

/** Drops the profile table right after Room validated the schema, so the first write after the open fails. */
private object DropProfileTable : androidx.room.RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE person_profile")
    }
}

private object WrongKeyFactory : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper = object : SupportSQLiteOpenHelper {
        override val databaseName: String? = configuration.name
        override val writableDatabase: SupportSQLiteDatabase get() = error("file is not a database")
        override val readableDatabase: SupportSQLiteDatabase get() = error("file is not a database")

        override fun setWriteAheadLoggingEnabled(enabled: Boolean) = Unit

        override fun close() = Unit
    }
}
