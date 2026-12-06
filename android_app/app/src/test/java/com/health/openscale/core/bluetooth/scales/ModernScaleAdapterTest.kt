/*
 * openScale
 * Copyright (C) 2025 olie.xdev <olie.xdeveloper@googlemail.com>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.core.bluetooth.scales

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.User
import com.health.openscale.testutil.RoomTestSupport
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModernScaleAdapterTest {
    @Test fun `a saved profile can start a connection with one adapter worker`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = RoomTestSupport.inMemory(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val executor = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
        val dispatcher = executor.asCoroutineDispatcher()
        val file = File(app.cacheDir, "profile-${System.nanoTime()}.preferences_pb")
        try {
            val settings = RoomTestSupport.settingsFacadeFor(scope, file)
            val facades = RoomTestSupport.facadesFor(app, RoomTestSupport.repositoryFor(db), settings)
            val id = facades.userFacade.addUser(
                User(name = "Test", birthDate = 946684800000L, gender = GenderType.FEMALE,
                    heightCm = 168f, activityLevel = ActivityLevel.MODERATE, useAssistedWeighing = false)
            ).getOrThrow().toInt()
            facades.userFacade.setSelectedUserId(id).getOrThrow()

            // Both profile collectors and connect use the same worker. A nested runBlocking
            // on that dispatcher prevents the goal/history reads from ever completing.
            val started = CompletableDeferred<ScaleUser>()
            val adapter = object : ModernScaleAdapter(
                app, settings, facades.measurementFacade, facades.userFacade, RenphoHandler(), dispatcher
            ) {
                override fun doConnect(address: String, selectedUser: ScaleUser) { started.complete(selectedUser) }
                override fun doDisconnect() = Unit
            }
            adapter.use {
                it.connect("C0:FF:EE:12:34:56")
                val profile = withTimeout(5_000L) { started.await() }
                assertThat(profile.id).isEqualTo(id)
                assertThat(profile.bodyHeight).isEqualTo(168f)
            }
        } finally {
            scope.cancel()
            executor.shutdownNow()
            dispatcher.close()
            db.close()
            file.delete()
        }
    }
}
