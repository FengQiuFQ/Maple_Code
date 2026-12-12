package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.AgentLogger
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.shellQuote

class LinuxApkAnalysisInstallerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun artifactManifestPinsOfficialHttpsDownloadsAndIntegrityMetadata() {
        val artifacts = LinuxApkAnalysisInstaller.ARTIFACTS

        assertEquals(listOf("jadx", "apktool", "apkeditor", "smali", "baksmali"), artifacts.map { it.id })
        assertTrue(artifacts.all { artifact -> artifact.url.startsWith("https://github.com/") })
        assertTrue(
            artifacts.all { artifact ->
                artifact.preferredUrls == GithubReleaseMirrors.candidates(artifact.url)
            },
        )
        assertTrue(
            artifacts.all { artifact ->
                artifact.preferredUrls.first().startsWith("https://gh-proxy.com/")
            },
        )
        assertTrue(
            artifacts.all { artifact ->
                artifact.preferredUrls.all { preferred -> preferred.endsWith(artifact.url) }
            },
        )
        assertTrue(artifacts.all { artifact -> artifact.sha256.matches(Regex("[0-9a-f]{64}")) })
        assertTrue(artifacts.all { artifact -> artifact.sizeBytes > 1_000_000L })
        assertEquals(105_690_357L, artifacts.sumOf { artifact -> artifact.sizeBytes })
        assertTrue(LinuxApkAnalysisInstaller.MIN_AVAILABLE_BYTES > artifacts.sumOf { it.sizeBytes } * 2)
    }

    @Test
    fun cachedArtifactVerificationRejectsWrongSizeAndDigest() {
        val file = temporaryFolder.newFile("artifact.bin")
        val artifact = VerifiedArtifact(
            id = "fixture",
            version = "1",
            fileName = file.name,
            url = "https://example.invalid/artifact.bin",
            sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sizeBytes = 3,
        )
        val downloader = VerifiedArtifactDownloader()

        file.writeText("ab")
        assertFalse(downloader.verify(artifact, file))
        file.writeText("abd")
        assertFalse(downloader.verify(artifact, file))
        file.writeText("abc")
        assertTrue(downloader.verify(artifact, file))
    }

    @Test
    fun apktoolWrapperUsesNativeAapt2ForBuildAndReportsMissingDependency() {
        val wrapper = LinuxApkAnalysisInstaller.APKTOOL_WRAPPER

        assertTrue(wrapper.contains("b|build"))
        assertTrue(wrapper.contains("command -v aapt2"))
        assertTrue(wrapper.contains("APKTOOL_AAPT2_MISSING"))
        assertTrue(wrapper.contains("build --aapt"))
        assertTrue(wrapper.contains("exit 64"))
        assertTrue(wrapper.contains("exec java -jar"))
    }

    @Test
    fun javaWrapperUsesDistributionJavaAlternative() {
        val wrapper = LinuxApkAnalysisInstaller.JAVA_WRAPPER

        assertTrue(wrapper.contains("exec /usr/bin/java"))
    }

    @Test
    fun analysisDependenciesUseSelectedDistributionNativePackages() {
        assertEquals(
            "/usr/local/bin/eta-apk install openjdk25-jdk python3 py3-capstone binutils",
            linuxApkDependenciesInstallCommand(LinuxDistribution.ALPINE),
        )
        assertEquals(
            "/usr/local/bin/eta-apt install openjdk-25-jdk-headless python3 capstone-tool binutils aapt apksigner zipalign dexdump",
            linuxApkDependenciesInstallCommand(LinuxDistribution.DEBIAN),
        )
    }

    @Test
    fun analysisCommandLinksIncludeEditorsAndUseDistributionPythonForCapstone() {
        assertTrue(LinuxApkAnalysisInstaller.COMMANDS.containsAll(listOf("apkeditor", "cstool", "file_editor")))
        assertTrue(LinuxApkAnalysisInstaller.CSTOOL_WRAPPER.contains("exec /usr/bin/cstool"))
        assertTrue(LinuxApkAnalysisInstaller.CSTOOL_WRAPPER.contains("exec /usr/bin/python3"))
        assertTrue(LinuxApkAnalysisInstaller.DEBIAN_VERIFY_SCRIPT.contains("aapt2 version"))
        assertTrue(LinuxApkAnalysisInstaller.DEBIAN_VERIFY_SCRIPT.contains("zipalign -c 4"))
    }

    @Test
    fun apkEditorVersionProbeAcceptsUpstreamInformationalExit() {
        val version = "APKEditor version ${LinuxApkAnalysisInstaller.APKEDITOR_ARTIFACT.version}, ARSCLib version 1.3.9"
        listOf(version to 2, version to 0, "Java warning\n$version" to 2).forEach { (output, exitCode) ->
            val result = runApkEditorVersionProbe(output, exitCode)
            assertEquals(result.second, 0, result.first)
        }
    }

    @Test
    fun apkEditorVersionProbeRejectsMissingWrongAndFailedCommands() {
        val version = "APKEditor version ${LinuxApkAnalysisInstaller.APKEDITOR_ARTIFACT.version}, ARSCLib version 1.3.9"
        listOf(
            "" to 0,
            "" to 2,
            "Usage: APKEditor" to 2,
            "APKEditor version 1.4.8, ARSCLib version 1.3.9" to 2,
            "APKEditor version 1.4.90, ARSCLib version 1.3.9" to 2,
            "error: $version" to 2,
            version to 1,
            version to 127,
            version to 139,
        ).forEach { (output, exitCode) ->
            assertEquals("output=$output, exit=$exitCode", 87, runApkEditorVersionProbe(output, exitCode).first)
        }
    }

    private fun runApkEditorVersionProbe(output: String, exitCode: Int): Pair<Int, String> {
        val script = """
            apkeditor() {
              printf '%s\n' ${shellQuote(output)}
              return $exitCode
            }
            ${LinuxApkAnalysisInstaller.APKEDITOR_VERIFY_SCRIPT}
        """.trimIndent()
        val process = ProcessBuilder("sh").redirectErrorStream(true).start()
        process.outputStream.use { it.write(script.toByteArray()) }
        val result = process.inputStream.bufferedReader().use { it.readText() }
        return process.waitFor() to result
    }

    @Test
    fun completionMarkerHeredocRemainsUnindentedAfterNativeChecks() {
        val script = LinuxApkAnalysisInstaller.DEBIAN_VERIFY_SCRIPT + "\n" + LinuxApkAnalysisInstaller.MARKER_SCRIPT
        assertTrue(script.lines().contains("ETA_APK_ANALYSIS_EOF"))
        assertTrue(script.lines().contains("profile=${AlpineEnvironmentPaths.APK_ANALYSIS_REVISION}"))
        assertTrue(script.lines().contains("apkeditor=${LinuxApkAnalysisInstaller.APKEDITOR_ARTIFACT.version}"))
        val process = ProcessBuilder("sh", "-n").start()
        process.outputStream.use { it.write(script.toByteArray()) }
        assertEquals(0, process.waitFor())
    }

    @Test
    fun downloaderUsesPinnedFallbackAfterOfficialEndpointFails() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requestedHosts += request.url.host
                if (request.url.host == "official.invalid") {
                    response(request, 502, ByteArray(0))
                } else {
                    response(request, 200, "abc".encodeToByteArray())
                }
            }
            .build()
        val artifact = VerifiedArtifact(
            id = "fixture",
            version = "1",
            fileName = "fixture.bin",
            url = "https://official.invalid/fixture.bin",
            sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sizeBytes = 3,
            fallbackUrls = listOf("https://fallback.invalid/fixture.bin"),
        )
        val target = File(temporaryFolder.root, artifact.fileName)

        assertTrue(VerifiedArtifactDownloader(client, NoopLogger).download(artifact, target))
        assertEquals(listOf("official.invalid", "fallback.invalid"), requestedHosts)
        assertEquals("abc", target.readText())
    }

    @Test
    fun downloaderUsesPreferredMirrorBeforeOfficialEndpoint() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requestedHosts += request.url.host
                response(request, 200, "abc".encodeToByteArray())
            }
            .build()
        val artifact = VerifiedArtifact(
            id = "fixture",
            version = "1",
            fileName = "preferred-fixture.bin",
            url = "https://official.invalid/fixture.bin",
            sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sizeBytes = 3,
            preferredUrls = listOf("https://mirror.invalid/fixture.bin"),
        )
        val target = File(temporaryFolder.root, artifact.fileName)

        assertTrue(VerifiedArtifactDownloader(client, NoopLogger).download(artifact, target))
        assertEquals(listOf("mirror.invalid"), requestedHosts)
    }

    private fun response(request: Request, code: Int, body: ByteArray): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Failed")
            .body(body.toResponseBody())
            .build()

    private object NoopLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }
}
