package io.github.mangi.eta.ui.screens.terminal

import io.github.mangi.eta.ui.state.DependencyInstallStage
import io.github.mangi.eta.ui.state.DependencyInstallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LinuxEnvironmentOverviewTest {
    @Test
    fun progressUpdatesLeavePageOverviewUnchanged() {
        val original = DependencyInstallState.Installing(
            stage = DependencyInstallStage.DOWNLOADING,
            downloadedBytes = 10,
            totalBytes = 100,
            item = "archive",
            startedAtMillis = 1_000,
        )
        val updated = original.copy(downloadedBytes = 90, item = "next archive", extractedEntries = 50)

        assertEquals(
            dependencyOverviewStates(mapOf("debian-base" to original)),
            dependencyOverviewStates(mapOf("debian-base" to updated)),
        )
    }

    @Test
    fun stageChangesAndFinalResultsRemainVisible() {
        val downloading = mapOf("debian-base" to DependencyInstallState.Installing(DependencyInstallStage.DOWNLOADING))
        val verifying = mapOf("debian-base" to DependencyInstallState.Installing(DependencyInstallStage.VERIFYING))
        val failed = mapOf("debian-base" to DependencyInstallState.Failed(DependencyInstallStage.VERIFYING, "exit 1"))
        val installed = mapOf("debian-base" to DependencyInstallState.Installed("1.0"))

        assertNotEquals(dependencyOverviewStates(downloading), dependencyOverviewStates(verifying))
        assertEquals(failed, dependencyOverviewStates(failed))
        assertEquals(installed, dependencyOverviewStates(installed))
    }
}
