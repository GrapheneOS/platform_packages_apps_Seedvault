/*
 * SPDX-FileCopyrightText: 2026 The Calyx Institute
 * SPDX-License-Identifier: Apache-2.0
 */

package com.stevesoltys.seedvault.worker

import android.app.backup.BackupManager
import android.app.backup.IBackupManager
import android.app.backup.IBackupObserver
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.stevesoltys.seedvault.ERROR_BACKUP_CANCELLED
import com.stevesoltys.seedvault.TestApp
import com.stevesoltys.seedvault.backend.BackendManager
import com.stevesoltys.seedvault.metadata.MetadataManager
import com.stevesoltys.seedvault.repo.AppBackupManager
import com.stevesoltys.seedvault.settings.SettingsManager
import com.stevesoltys.seedvault.transport.backup.BackupTransportMonitor
import com.stevesoltys.seedvault.transport.backup.PackageService
import com.stevesoltys.seedvault.ui.notification.BackupNotificationManager
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApp::class)
internal class BackupRequesterTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val backupManager: IBackupManager = mockk(relaxed = true)
    private val settingsManager: SettingsManager = mockk(relaxed = true)
    private val monitor: BackupTransportMonitor = mockk(relaxed = true)
    private val packageService: PackageService = mockk(relaxed = true)
    private val nm: BackupNotificationManager = mockk(relaxed = true)
    private val appBackupManager: AppBackupManager = mockk(relaxed = true)

    private val requester = BackupRequester(
        context, backupManager, settingsManager, monitor, packageService,
    )

    @Before
    fun setUp() {
        loadKoinModules(module {
            single { nm }
            single { packageService }
            single { settingsManager }
            single { mockk<MetadataManager>(relaxed = true) }
            single { appBackupManager }
            single { mockk<BackendManager>(relaxed = true) }
        })
    }

    @After
    fun tearDown() = stopKoin()

    @Test
    fun `user cancel stops remaining chunks and does not disable current app`() {
        val packages = (1..(NUM_PACKAGES_PER_TRANSACTION + 5)).map { "org.example.$it" }
        val observerSlot = slot<IBackupObserver>()
        every { packageService.eligiblePackages } returns packages
        every {
            backupManager.requestBackup(any(), capture(observerSlot), monitor, 0)
        } returns BackupManager.SUCCESS

        assertTrue(requester.requestBackup())
        requester.cancel()
        observerSlot.captured.onResult("org.example.1", ERROR_BACKUP_CANCELLED)
        observerSlot.captured.backupFinished(ERROR_BACKUP_CANCELLED)

        verify(exactly = 1) { backupManager.requestBackup(any(), any(), monitor, 0) }
        verify(exactly = 1) { backupManager.cancelBackups() }
        verify(exactly = 0) { settingsManager.disableBackup(any()) }
        coVerify(exactly = 1) { appBackupManager.afterBackupFinished(false) }
        verify(exactly = 1) { nm.cancelBackupNotification() }
        verify(exactly = 0) { nm.onBackupError(any(), any()) }
        verify(exactly = 0) { nm.onBackupUpdate(any(), any(), any()) }
    }

    @Test
    fun `non-user cancel still disables misbehaving app`() {
        val observerSlot = slot<IBackupObserver>()
        every { packageService.eligiblePackages } returns listOf("org.example.1")
        every {
            backupManager.requestBackup(any(), capture(observerSlot), monitor, 0)
        } returns BackupManager.SUCCESS

        assertTrue(requester.requestBackup())
        observerSlot.captured.onResult("org.example.1", ERROR_BACKUP_CANCELLED)
        observerSlot.captured.backupFinished(ERROR_BACKUP_CANCELLED)

        verify(exactly = 1) { settingsManager.disableBackup("org.example.1") }
        coVerify(exactly = 1) { appBackupManager.afterBackupFinished(false) }
        verify(exactly = 1) { nm.onBackupError() }
    }
}
