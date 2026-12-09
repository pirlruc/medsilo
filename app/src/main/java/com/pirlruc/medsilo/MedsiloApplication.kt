package com.pirlruc.medsilo

import android.app.Application
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.room.Room
import com.pirlruc.medsilo.data.PersonDirectory
import com.pirlruc.medsilo.data.PersonProfileRepository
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
import com.pirlruc.medsilo.ui.lock.BiometricMasterWrap
import java.io.File
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

class MedsiloApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        System.loadLibrary("sqlcipher")
        container = AppContainer(this)
    }
}

/** Opens one person's encrypted database file with the unwrapped SQLCipher key. */
internal typealias DatabaseOpener = (fileName: String, passphrase: ByteArray) -> MedsiloDatabase

/** Hand-written composition root. No DI framework. */
class AppContainer internal constructor(
    val application: Application,
    private val credentials: SharedPreferences,
    private val opener: DatabaseOpener,
    internal val biometrics: BiometricMasterWrap? = null,
) {
    val personSelection = PersonSelection()
    val keyring = Keyring(PrefsSlotStore(credentials), ::lockoutSample)

    @Volatile
    private var database: MedsiloDatabase? = null

    @Volatile
    private var profileRepository: PersonProfileRepository? = null

    /** SQLCipher keeps this array while the database is open. It is zeroed only after close(). */
    private var passphrase: ByteArray? = null

    val profiles: PersonProfileRepository
        get() = profileRepository ?: error("Records are locked until PIN or recovery unwraps the database key.")

    init {
        val saved = credentials.getString(ACTIVE_PERSON, null)
        if (!saved.isNullOrBlank() && PersonRegistry.contains(people(), saved)) {
            personSelection.id = saved
        }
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
        if (!directory().append(record)) {
            keyring.removePerson(record.id)
            return null
        }
        return record
    }

    /**
     * Deletes a non-owner person. Order matters so a crash leaves a visible, finishable row: leave the
     * person, drop the key slot, delete the database files, then the registry row. Safe to repeat.
     */
    @Synchronized
    fun deletePerson(id: String): Boolean {
        if (id == PersonRegistry.DEFAULT_ID || !PersonRegistry.contains(people(), id)) return false
        if (id == personSelection.id && !switchPerson(PersonRegistry.DEFAULT_ID)) return false
        if (!keyring.removePerson(id)) return false
        application.deleteDatabase(PersonRegistry.fileName(id))
        return directory().remove(id)
    }

    /** Makes [id] the active person and opens their database when unlocked. The lock stays as it is. */
    @Synchronized
    fun switchPerson(id: String): Boolean {
        if (!PersonRegistry.contains(people(), id) || !keyring.hasPerson(id)) return false
        if (id == personSelection.id) return true
        val wasOpen = database != null
        closeDatabaseHandle()
        personSelection.id = id
        if (!credentials.edit().putString(ACTIVE_PERSON, id).commitObserved()) return false
        if (wasOpen || keyring.isOpen()) openDatabase()
        return true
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

    private fun closeDatabaseHandle() {
        val db = database
        database = null
        profileRepository = null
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
    }
}
