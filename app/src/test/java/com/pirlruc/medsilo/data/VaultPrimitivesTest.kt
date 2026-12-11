package com.pirlruc.medsilo.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.FileFixtures
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VaultPrimitivesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: MedsiloDatabase
    private lateinit var repo: RecordRepository
    private val job = SupervisorJob()
    private val vault = Vault(CoroutineScope(job + Dispatchers.IO))

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        repo = RecordRepository(
            database,
            AttachmentStore(FileFixtures.dirs(folder.root), { FileFixtures.key }, heifAllowed = true),
            DecryptedPdf(FileFixtures.dirs(folder.root).view),
            "default",
            vault,
        )
    }

    @After
    fun close() {
        job.cancel()
        database.close()
    }

    private fun counting(runs: AtomicInteger, latch: CountDownLatch = CountDownLatch(1)): () -> Unit = {
        runs.incrementAndGet()
        latch.countDown()
    }

    @Test
    fun theWatcherFiresWhenTheVaultIsCancelled() {
        val runs = AtomicInteger()
        val fired = CountDownLatch(1)
        vault.onVaultClosed(counting(runs, fired))
        assertEquals(0, runs.get())
        job.cancel()
        assertTrue(fired.await(5, TimeUnit.SECONDS))
        assertEquals(1, runs.get())
    }

    @Test
    fun theWatcherFiresAtOnceOnAnAlreadyCancelledVault() {
        job.cancel()
        val runs = AtomicInteger()
        vault.onVaultClosed(counting(runs))
        assertEquals(1, runs.get())
    }

    @Test
    fun disposingFiresTheWatcherOnceAndLaterClosesDoNot() {
        val runs = AtomicInteger()
        val fired = CountDownLatch(1)
        val handle = vault.onVaultClosed(counting(runs, fired))
        handle.dispose()
        assertTrue(fired.await(5, TimeUnit.SECONDS))
        handle.dispose()
        job.cancel()
        runBlocking { job.join() }
        assertEquals(1, runs.get())
    }

    @Test
    fun theRecordRepositoryDelegatesToItsVault() {
        val fired = CountDownLatch(1)
        repo.onVaultClosed { fired.countDown() }
        assertEquals(9, runBlocking { repo.inVaultCancellable { 9 } })
        job.cancel()
        assertTrue(fired.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun aCommitFinishesEvenWhenItsCallerIsCancelled() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val caller = CoroutineScope(Dispatchers.Default).async {
            vault.inVault {
                started.countDown()
                release.await()
                finished.countDown()
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        caller.cancel()
        release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun aVaultChildFinishesNormally() {
        assertEquals(7, runBlocking { vault.inVaultCancellable { 7 } })
    }

    @Test
    fun aCancelledCallerCancelsItsVaultChild() {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val caller = CoroutineScope(Dispatchers.Default).async {
            vault.inVaultCancellable {
                try {
                    started.countDown()
                    awaitCancellation()
                } finally {
                    cancelled.countDown()
                }
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        caller.cancel()
        assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        assertThrows(CancellationException::class.java) { runBlocking { caller.await() } }
    }

    @Test
    fun aLockCancelsTheVaultChildAndTheCallerSeesIt() {
        val started = CountDownLatch(1)
        val caller = CoroutineScope(Dispatchers.Default).async {
            vault.inVaultCancellable {
                started.countDown()
                awaitCancellation()
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancel()
        assertThrows(CancellationException::class.java) { runBlocking { caller.await() } }
    }
}
