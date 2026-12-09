package com.pirlruc.medsilo

import android.app.Application
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.room.Room
import com.pirlruc.medsilo.data.PersonDirectory
import com.pirlruc.medsilo.data.PersonProfileRepository
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.security.AppLockStore
import com.pirlruc.medsilo.data.security.CredentialKeys
import com.pirlruc.medsilo.data.security.DatabaseKeyStore
import com.pirlruc.medsilo.data.security.LockoutSample
import com.pirlruc.medsilo.data.security.SecurePreferences
import com.pirlruc.medsilo.data.security.commitObserved
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.domain.person.PersonSelection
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
) {
    val personSelection = PersonSelection()
    val keys: DatabaseKeyStore = DatabaseKeyStore(credentials, personSelection)
    val lockStore = AppLockStore(credentials, personSelection) {
        LockoutSample(
            wallMs = System.currentTimeMillis(),
            elapsedMs = SystemClock.elapsedRealtime(),
            bootCount = Settings.Global.getInt(application.contentResolver, Settings.Global.BOOT_COUNT, 0),
        )
    }

    @Volatile
    private var database: MedsiloDatabase? = null

    @Volatile
    private var profileRepository: PersonProfileRepository? = null

    val profiles: PersonProfileRepository
        get() = profileRepository ?: error("Records are locked until PIN or recovery unwraps the database key.")

    init {
        val saved = credentials.getString(ACTIVE_PERSON, null)
        if (!saved.isNullOrBlank() && saved != PersonRegistry.DEFAULT_ID && PersonRegistry.contains(people(), saved)) {
            personSelection.id = saved
        }
    }

    /** Production wiring: Keystore prefs and SQLCipher-backed Room. */
    constructor(application: Application) : this(
        application,
        SecurePreferences.open(application, CredentialKeys.FILE),
        { fileName, passphrase ->
            // SQLCipher keeps this array for later connections. Do not zero it.
            Room.databaseBuilder(application, MedsiloDatabase::class.java, fileName)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .build()
        },
    )

    fun isDatabaseOpen(): Boolean = database != null

    fun databaseFileName(): String = PersonRegistry.fileName(personSelection.id)

    fun people(): List<PersonRecord> = PersonDirectory(databaseDirectory()).read()

    fun createPerson(name: String): PersonRecord? = PersonDirectory(databaseDirectory()).create(name)

    /** Makes [id] the active person: closes the open database and evicts the key. */
    @Synchronized
    fun switchPerson(id: String): Boolean {
        if (!PersonRegistry.contains(people(), id)) return false
        if (id == personSelection.id) return true
        closeDatabase()
        personSelection.id = id
        return credentials.edit().putString(ACTIVE_PERSON, id).commitObserved()
    }

    @Synchronized
    fun openDatabase() {
        if (database != null) return
        val db = opener(databaseFileName(), keys.sessionPassphrase())
        try {
            db.openHelper.writableDatabase
        } catch (error: Exception) {
            db.close()
            throw error
        }
        database = db
        val repository = PersonProfileRepository(db.personProfileDao())
        profileRepository = repository
        val active = people().first { it.id == personSelection.id }
        runBlocking { repository.ensure(active.id, active.label) }
    }

    @Synchronized
    fun closeDatabase() {
        val db = database
        database = null
        profileRepository = null
        db?.close()
        keys.evictSession()
    }

    private fun databaseDirectory(): File {
        val path = application.getDatabasePath(PersonRegistry.DEFAULT_FILE)
        return path.parentFile ?: application.filesDir
    }

    private companion object {
        const val ACTIVE_PERSON = "active_person"
    }
}
