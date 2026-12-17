package com.pirlruc.medsilo.ui.medication

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.DoseLogResult
import com.pirlruc.medsilo.data.MedicationRepository
import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.runIgnoringFailure
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [RepositoryMedication] forwards every call to a real repository on an in-memory database. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RepositoryMedicationTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
    private val job = SupervisorJob()
    private val data = RepositoryMedication(MedicationRepository(database, Vault(CoroutineScope(job + Dispatchers.IO)), now = { MedSamples.NOW }))

    @After
    fun close() {
        job.cancel()
        runIgnoringFailure { database.close() }
    }

    @Test
    fun everyCallReachesTheRepository() = runBlocking {
        val zone = MedSamples.ZONE
        val today = MedSamples.TODAY
        assertEquals(MedicationSaveResult.Saved, data.saveMedication(MedSamples.tabletA))
        assertEquals(MedicationSaveResult.Saved, data.saveSchedule(MedSamples.daily))
        assertEquals(MedicationSaveResult.Saved, data.saveStockEvent(MedSamples.count("30")))
        assertEquals(listOf(MedSamples.tabletA), data.observeMedications().first())
        assertEquals(listOf(MedSamples.daily), data.observeSchedules(MedSamples.MED_A).first())
        assertEquals(1, data.observeStock(MedSamples.MED_A).first().size)
        assertEquals(listOf(480, 1200), data.observeSlots(today, zone).first().map { it.slot.minute })
        assertTrue(data.observeRefill(MedSamples.MED_A, zone).first() is RefillEstimate.Lasts)
        assertTrue(data.logDose(DoseSlot(MedSamples.SCHED_A, today, 480), DoseOutcome.TAKEN, zone) is DoseLogResult.Logged)
        assertEquals(1, data.observeHistory(MedSamples.MED_A).first().size)
        assertEquals(MedicationSaveResult.Saved, data.endSchedule(MedSamples.SCHED_A, today))
        assertEquals(DeleteResult.Deleted, data.deleteMedication(MedSamples.MED_A))
        val closed = CountDownLatch(1)
        data.onVaultClosed { closed.countDown() }.dispose()
        assertTrue(closed.await(5, TimeUnit.SECONDS))
    }
}
