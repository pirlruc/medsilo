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
import com.pirlruc.medsilo.ui.records.recordsSession
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val opened = mutableListOf<Pair<String, ByteArray>>()
    private val databases = mutableListOf<MedsiloDatabase>()
    private var failOpen = false
    private val failFiles = mutableSetOf<String>()
    private var onDisk = false
    private val recovery = "ABCD-1234-EFGH-5678"

    // The reminder engine the container is built with: software-encrypted prefs, recording alarms and notifications.
    private val reminderPrefs: SharedPreferences by lazy { ReminderRig.prefs(application) }
    private val presenter = FakePresenter()
    private var failReminderCommits = false
    private val commitSeen = mutableListOf<Boolean>()
    private var engineNow = 20_000L * 86_400_000L + 8 * 3_600_000L + 60_000L
    private lateinit var keyringOf: (String) -> Boolean

    private val flakyReminderPrefs: SharedPreferences by lazy {
        object : SharedPreferences by reminderPrefs {
            override fun edit(): SharedPreferences.Editor {
                val inner = reminderPrefs.edit()
                return object : SharedPreferences.Editor by inner {
                    override fun commit(): Boolean {
                        commitSeen += keyringOf("anna")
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
        prefs = application.getSharedPreferences("container-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        directory.mkdirs()
        File(directory, PersonRegistry.REGISTRY_FILE).delete()
    }

    @After
    fun tearDown() {
        databases.forEach { runCatching { it.close() } }
    }

    private fun container(dispatcher: CoroutineDispatcher = Dispatchers.IO): AppContainer = AppContainer(application, prefs, { fileName, passphrase ->
        opened += fileName to passphrase
        if (failOpen || fileName in failFiles) error("not a database")
        val builder = if (onDisk) {
            Room.databaseBuilder(application, MedsiloDatabase::class.java, fileName)
        } else {
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java)
        }
        builder.allowMainThreadQueries().build().also { databases += it }
    }, storage = storage, vaultDispatcher = dispatcher, remindersFactory = { keyring -> engine(keyring::hasPerson) })

    private fun unlocked(dispatcher: CoroutineDispatcher = Dispatchers.IO): AppContainer = container(dispatcher).also { assertTrue(it.keyring.provision("1234", recovery)) }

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
        val container = AppContainer(application, prefs, { _, _ ->
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java)
                .openHelperFactory(WrongKeyFactory)
                .build()
        })
        container.keyring.provision("1234", recovery)
        val error = runCatching { container.openDatabase() }.exceptionOrNull()
        assertEquals("file is not a database", error?.message)
        assertFalse(container.isDatabaseOpen())
    }

    @Test
    fun createPersonNeedsAnOpenKeyringAndRollsBackWhenTheRegistryCannotBeWritten() {
        val locked = container()
        assertNull(locked.createPerson("Anna"))
        val container = unlocked()
        assertEquals("anna", container.createPerson("Anna")?.id)
        assertTrue(container.isAvailable("anna"))
        assertNull(container.createPerson("Anna"))
        assertNull(container.createPerson("  "))
        File(directory, PersonRegistry.REGISTRY_FILE).delete()
        File(directory, PersonRegistry.REGISTRY_FILE).mkdir()
        assertNull(container.createPerson("Bob"))
        assertFalse(container.keyring.hasPerson("bob"))
        File(directory, PersonRegistry.REGISTRY_FILE).deleteRecursively()
    }

    @Test
    fun switchingPeopleStaysUnlockedAndUsesSeparateKeysAndFiles() {
        val container = unlocked()
        container.openDatabase()
        container.createPerson("Anna")
        assertFalse(container.switchPerson("ghost"))
        assertTrue(container.switchPerson("default"))
        assertTrue(container.switchPerson("anna"))
        assertEquals("medsilo-anna.db", container.databaseFileName())
        assertTrue(container.keyring.isOpen())
        assertTrue(container.isDatabaseOpen())
        assertEquals(listOf("medsilo.db", "medsilo-anna.db"), opened.map { it.first })
        assertEquals("anna", runBlocking { container.profiles.ensure("anna", "x") }.id)
    }

    @Test
    fun aPersonWhoseFileWillNotOpenEndsClosedAndTheNextSwitchOpens() {
        val container = unlocked()
        container.openDatabase()
        container.createPerson("Anna")
        failFiles += "medsilo-anna.db"
        assertFalse(container.switchPerson("anna"))
        assertFalse(container.isDatabaseOpen())
        assertTrue(container.keyring.isOpen())
        assertTrue(runCatching { container.records }.exceptionOrNull() is IllegalStateException)
        assertNull(container.openVault())
        assertNull(container.recordsSession())
        assertTrue(opened.last().second.all { it == 0.toByte() })
        assertTrue(container.switchPerson("default"))
        assertTrue(container.isDatabaseOpen())
        assertEquals("medsilo.db", opened.last().first)
    }

    @Test
    fun selectingTheSamePersonAgainRetriesAFailedOpen() {
        val container = unlocked()
        container.openDatabase()
        container.createPerson("Anna")
        failFiles += "medsilo-anna.db"
        assertFalse(container.switchPerson("anna"))
        assertFalse(container.switchPerson("anna"))
        failFiles.clear()
        assertTrue(container.switchPerson("anna"))
        assertTrue(container.isDatabaseOpen())
        assertTrue(container.switchPerson("anna"))
        assertEquals(listOf("medsilo.db", "medsilo-anna.db", "medsilo-anna.db", "medsilo-anna.db"), opened.map { it.first })
    }

    @Test
    fun switchWhileLockedOnlyRecordsTheSelection() {
        val container = unlocked()
        container.createPerson("Anna")
        container.keyring.close()
        assertTrue(container.switchPerson("anna"))
        assertFalse(container.isDatabaseOpen())
        assertEquals("anna", container.personSelection.id)
    }

    @Test
    fun theActivePersonSurvivesAProcessRestart() {
        val first = unlocked()
        first.createPerson("Anna")
        first.switchPerson("anna")
        assertEquals("anna", container().personSelection.id)
        prefs.edit().putString("active_person", "ghost").commit()
        assertEquals("default", container().personSelection.id)
        prefs.edit().putString("active_person", " ").commit()
        assertEquals("default", container().personSelection.id)
    }

    @Test
    fun deleteRemovesTheKeyTheDatabaseFilesAndTheRowAndLeavesTheOwnerOpen() {
        onDisk = true
        val container = unlocked()
        container.createPerson("Anna")
        container.switchPerson("anna")
        val files = listOf("medsilo-anna.db", "medsilo-anna.db-wal", "medsilo-anna.db-shm", "medsilo-anna.db-journal")
        files.forEach { File(directory, it).apply { if (!exists()) writeText("x") } }
        assertTrue(container.deletePerson("anna"))
        assertFalse(container.keyring.hasPerson("anna"))
        files.forEach { assertFalse(it, File(directory, it).exists()) }
        assertEquals(listOf("default"), container.people().map { it.id })
        assertEquals("default", container.personSelection.id)
        assertTrue(container.isDatabaseOpen())
        assertTrue(container.keyring.isOpen())
    }

    @Test
    fun deleteRefusesTheOwnerAndUnknownIdsAndSurvivesAMissingKey() {
        val container = unlocked()
        container.createPerson("Anna")
        assertFalse(container.deletePerson("default"))
        assertFalse(container.deletePerson("ghost"))
        container.keyring.removePerson("anna")
        assertFalse(container.isAvailable("anna"))
        assertFalse(container.switchPerson("anna"))
        assertTrue(container.deletePerson("anna"))
        assertEquals(listOf("default"), container.people().map { it.id })
    }

    @Test
    fun deleteFailsWhenTheOwnerCannotBeReopened() {
        val container = unlocked()
        container.createPerson("Anna")
        container.switchPerson("anna")
        prefs.edit().clear().commit()
        assertFalse(container.deletePerson("anna"))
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
        assertEquals(1, session.readings.observeWindow(ReadingKind.WEIGHT, 0, Long.MAX_VALUE).first().readings.size)
        var closed = 0
        session.readings.onVaultClosed { closed++ }
        container.closeDatabase()
        assertNull(container.openVault())
        assertNull(container.recordsSession())
        assertEquals(ReadingSaveResult.Locked, open.readings.saveManual(null, draft))
        assertEquals(ImportResult.Locked, open.readings.saveImport(ReadingImport(ReadingSource.CSV_METER, emptyList())))
        container.openDatabase()
        assertNotSame(open, container.openVault())
        assertNotSame(open.vault, checkNotNull(container.openVault()).vault)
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
        val container = unlocked(Dispatchers.Unconfined)
        val dir = File(storage.attachments, "default").apply { mkdirs() }
        val orphan = File(dir, "123e4567-e89b-42d3-a456-426614174000.bin").apply { writeText("x") }
        container.openDatabase()
        runBlocking { container.joinVault() }
        assertFalse(orphan.exists())
    }

    @Test
    fun startupSweepWipesUnregisteredPeopleWithoutAKeySlotButNeverTheOwnerOrSlottedOnes() {
        val container = unlocked(Dispatchers.Unconfined)
        container.createPerson("Anna")
        com.pirlruc.medsilo.data.PersonDirectory(directory).remove("anna")
        listOf("stranger", "anna", "default").forEach { FileFixtures.write(File(storage.attachments, "$it/a.bin"), "x") }
        FileFixtures.write(File(storage.view, "plain.pdf"), "x")
        container.startupSweep()
        runBlocking { container.joinVault() }
        assertFalse(File(storage.attachments, "stranger").exists())
        assertFalse(File(storage.view, "plain.pdf").exists())
        assertTrue(File(storage.attachments, "anna/a.bin").exists())
        assertTrue(File(storage.attachments, "default/a.bin").exists())
    }

    @Test
    fun aMissingOrCorruptRegistryWipesNoPeopleButStillClearsViewScratch() {
        val container = unlocked(Dispatchers.Unconfined)
        val registry = File(directory, PersonRegistry.REGISTRY_FILE)
        listOf("missing", "blank", "unreadable").forEach { mode ->
            registry.deleteRecursively()
            when (mode) {
                "blank" -> registry.writeText("  \n")
                "unreadable" -> registry.mkdir()
            }
            FileFixtures.write(File(storage.attachments, "stranger/a.bin"), "x")
            FileFixtures.write(File(storage.view, "plain.pdf"), "x")
            container.startupSweep()
            runBlocking { container.joinVault() }
            assertFalse(mode, File(storage.view, "plain.pdf").exists())
            assertTrue(mode, File(storage.attachments, "stranger/a.bin").exists())
        }
        registry.deleteRecursively()
    }

    @Test
    fun aNewPersonStartsWithAnEmptyDirectoryEvenIfAStaleOneExisted() {
        val container = unlocked()
        FileFixtures.write(File(storage.attachments, "anna/stale.bin"), "x")
        container.createPerson("Anna")
        assertFalse(File(storage.attachments, "anna").exists())
    }

    @Test
    fun deletingAPersonStopsTheirImportAndRemovesTheirFiles() {
        val container = unlocked()
        container.createPerson("Anna")
        container.switchPerson("anna")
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
        assertTrue(container.deletePerson("anna"))
        assertTrue(runBlocking { call.await() }.exceptionOrNull() is CancellationException)
        assertFalse(File(storage.attachments, "anna").exists())
        assertEquals(listOf("default"), container.people().map { it.id })
        assertTrue(container.isDatabaseOpen())
    }

    @Test
    fun peopleSourceDelegatesToTheContainer() {
        val container = unlocked()
        val source = com.pirlruc.medsilo.ui.home.ContainerPeople(container)
        assertEquals("default", source.activeId())
        assertEquals("anna", source.create("Anna")?.id)
        assertEquals(listOf("default", "anna"), source.people().map { it.id })
        assertTrue(source.available("anna"))
        assertTrue(source.switchTo("anna"))
        assertEquals("anna", source.activeId())
        assertTrue(source.delete("anna"))
        assertEquals(listOf("default"), source.people().map { it.id })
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
        container.createPerson("Anna")
        val rules = com.pirlruc.medsilo.domain.reminder.ReminderRules(
            listOf(com.pirlruc.medsilo.domain.reminder.PersonRules("0123456789abcdef0123456789abcdef", "anna", emptyList(), emptyList(), emptySet())),
        )
        assertTrue(ReminderStore.write(reminderPrefs, rules = rules))
        failReminderCommits = true
        assertFalse(container.deletePerson("anna"))
        assertEquals(listOf(false), commitSeen.distinct())
        assertEquals(listOf("default", "anna"), container.people().map { it.id })
        assertFalse(container.isAvailable("anna"))
        failReminderCommits = false
        assertTrue(container.deletePerson("anna"))
        assertEquals(listOf("default"), container.people().map { it.id })
        assertTrue(reminderState().rules.persons.isEmpty())
        assertEquals(listOf("0123456789abcdef0123456789abcdef"), presenter.cancelledAll)
    }

    @Test
    fun startupSweepPrunesReminderStateOfPeopleWhoAreGoneButNeverOnAnUnreadableRegistry() {
        val container = unlocked(Dispatchers.Unconfined)
        container.createPerson("Anna")
        val rules = com.pirlruc.medsilo.domain.reminder.ReminderRules(
            listOf(
                com.pirlruc.medsilo.domain.reminder.PersonRules("0123456789abcdef0123456789abcdef", "default", emptyList(), emptyList(), emptySet()),
                com.pirlruc.medsilo.domain.reminder.PersonRules("fedcba9876543210fedcba9876543210", "ghost", emptyList(), emptyList(), emptySet()),
            ),
        )
        val registry = File(directory, PersonRegistry.REGISTRY_FILE)
        ReminderStore.write(reminderPrefs, rules = rules)
        registry.renameTo(File(directory, "saved-registry"))
        registry.mkdir()
        container.startupSweep()
        container.reminders.awaitIdle()
        assertEquals(2, reminderState().rules.persons.size)
        registry.deleteRecursively()
        File(directory, "saved-registry").renameTo(registry)
        container.startupSweep()
        container.reminders.awaitIdle()
        assertEquals(listOf("default"), reminderState().rules.persons.map { it.personId })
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
