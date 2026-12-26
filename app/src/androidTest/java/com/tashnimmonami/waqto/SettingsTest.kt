package com.tashnimmonami.waqto

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    @Test
    fun observersThatStartDuringASaveSeeTheNewValue() = runBlocking {
        val settings = ApplicationProvider.getApplicationContext<Context>().waqto.settings
        val original = settings.current()
        try {
            var missed = 0
            repeat(200) { round ->
                val expected = round % 2 == 0
                settings.update { it.copy(snap = !expected) }
                val save = launch(Dispatchers.Default) { settings.update { it.copy(snap = expected) } }
                val seen = async(start = CoroutineStart.UNDISPATCHED) { settings.changes.first { it.snap == expected } }
                save.join()
                if (withTimeoutOrNull(1_000) { seen.await() } == null) {
                    missed++
                    seen.cancel()
                }
            }
            assertEquals(0, missed)
        } finally {
            settings.update { original }
        }
    }
}
