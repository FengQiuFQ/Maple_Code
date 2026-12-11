package io.github.mangi.eta.ui.screens.mcp

import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.ui.state.DependencyInstallStage
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyTarget
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinReaEntryTest {
    private val targets = reaInstallTargets(LinuxDistribution.DEBIAN)
    private val base = targets.first()
    private val rea = targets.last()

    @Test
    fun dependencyOrderIncludesRuntimeAndNode() {
        assertEquals(
            listOf(DependencyTarget.BASE, DependencyTarget.BASE_TOOLS, DependencyTarget.NODE, DependencyTarget.REA),
            targets.map { it.target },
        )
        assertEquals(setOf(LinuxDistribution.DEBIAN), targets.map { it.distribution }.toSet())
    }

    @Test
    fun initialStateOffersReaPreparation() {
        assertEquals(rea to DependencyInstallState.NotInstalled, reaPreparationState(targets, emptyMap()))
    }

    @Test
    fun activeDependencyProgressIsShownWhileReaWaits() {
        val installing = DependencyInstallState.Installing(DependencyInstallStage.DOWNLOADING, 128, 1024)
        assertEquals(
            base to installing,
            reaPreparationState(targets, mapOf(base.value to installing, rea.value to DependencyInstallState.Queued)),
        )
    }

    @Test
    fun prerequisiteFailureIsNotHiddenByQueuedRea() {
        val failed = DependencyInstallState.Failed(DependencyInstallStage.DOWNLOADING, "HTTP 403")
        assertEquals(
            base to failed,
            reaPreparationState(targets, mapOf(base.value to failed, rea.value to DependencyInstallState.Queued)),
        )
    }

    @Test
    fun completedPreparationUsesReaReadyState() {
        val states = targets.associate { it.value to DependencyInstallState.Installed("ready") }
        assertEquals(rea to DependencyInstallState.Installed("ready"), reaPreparationState(targets, states))
    }

    @Test
    fun manualPreparationRemainsVisibleWithAVirtualOrInstalledRecord() {
        val source = sourceFile("McpServersScreen.kt").readText()
        val start = source.indexOf("settingsGroup(key = \"builtin-rea\"")
        assertTrue(start > 0)
        assertFalse(source.substring((start - 180).coerceAtLeast(0), start).contains("servers.none"))
        assertTrue(source.substring(start, start + 340).contains("BuiltinReaSetupRow"))
    }

    @Test
    fun enteringTheSetupRowDoesNotProbeOrReadEnvironmentSettings() {
        val source = sourceFile("BuiltinReaEntry.kt").readText()
        assertFalse(source.contains("LaunchedEffect"))
        val action = source.substring(source.indexOf("fun prepare("), source.indexOf("MapleCrossfade(state = preparation != null)"))
        assertTrue(action.contains("store.refreshNow(required)"))
        assertTrue(action.contains("LinuxEnvironmentSettingsRepository.selectedFlow"))
        assertEquals(1, Regex("store\\.refreshNow").findAll(source).count())
        assertEquals(1, Regex("LinuxEnvironmentSettingsRepository\\.selectedFlow").findAll(source).count())
    }

    private fun sourceFile(name: String): File = listOf(
        File("src/main/kotlin/io/github/mangi/eta/ui/screens/mcp/$name"),
        File("app/src/main/kotlin/io/github/mangi/eta/ui/screens/mcp/$name"),
    ).first(File::isFile)
}
