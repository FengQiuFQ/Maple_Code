package io.github.mangi.eta.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackageManagerProgressTrackerTest {
    @Test
    fun apkStepsGiveNameAndCount() {
        val tracker = PackageManagerProgressTracker()
        assertNull(tracker.consume("fetch https://dl-cdn.alpinelinux.org/alpine/v3.24/main/aarch64/APKINDEX.tar.gz"))
        val activity = tracker.consume("(3/12) Installing curl (8.14.1-r0)")
        assertEquals(PackageActivity(name = "curl", index = 3, total = 12, fetchedBytes = 0, plannedBytes = 0), activity)
        assertEquals("git-lfs", tracker.consume("( 9/12) Upgrading git-lfs (3.6.1-r1 -> 3.6.1-r2)")?.name)
        assertNull(tracker.consume("Executing busybox-1.37.0-r12.trigger"))
        assertNull(tracker.consume("   "))
    }

    @Test
    fun aptOutputGivesTotalsBytesAndCurrentPackage() {
        val tracker = PackageManagerProgressTracker()
        assertEquals(3, tracker.consume("0 upgraded, 3 newly installed, 0 to remove and 0 not upgraded.")?.total)
        assertEquals(1_200_000L, tracker.consume("Need to get 1,200 kB of archives.")?.plannedBytes)

        val first = tracker.consume("Get:1 http://deb.debian.org/debian trixie/main arm64 git-man all 1:2.47.2-0.1 [700 kB]")!!
        assertEquals("git-man", first.name)
        assertEquals(700_000L, first.fetchedBytes)
        val second = tracker.consume("Get:2 http://deb.debian.org/debian trixie/main arm64 git arm64 1:2.47.2-0.1 [900 kB]")!!
        // 已下载字节不超过计划下载量。
        assertEquals(1_200_000L, second.fetchedBytes)

        assertEquals("git", tracker.consume("Unpacking git (1:2.47.2-0.1) ...")?.name)
        val configured = tracker.consume("Setting up git-man (1:2.47.2-0.1) ...")!!
        assertEquals("git-man", configured.name)
        assertEquals(1, configured.index)
        assertEquals(2, tracker.consume("Setting up git:arm64 (1:2.47.2-0.1) ...")?.index)
        assertEquals(3, tracker.consume("Setting up liberror-perl (0.17030-1) ...")?.index)
        assertEquals("git", tracker.consume("Unpacking git:arm64 (1:2.47.2-0.1) ...")?.name)
    }

    @Test
    fun setupCountNeverExceedsTheAnnouncedTotal() {
        val tracker = PackageManagerProgressTracker()
        tracker.consume("0 upgraded, 1 newly installed, 0 to remove and 0 not upgraded.")
        tracker.consume("Setting up a (1) ...")
        assertEquals(1, tracker.consume("Setting up b (1) ...")?.index)
    }

    @Test
    fun aptSizesUseSiUnitsAndThousandsSeparators() {
        assertEquals(512L, PackageManagerProgressTracker.parseAptSize("512", "B"))
        assertEquals(1_500L, PackageManagerProgressTracker.parseAptSize("1.5", "kB"))
        assertEquals(12_300_000L, PackageManagerProgressTracker.parseAptSize("12.3", "MB"))
        assertEquals(2_000_000_000L, PackageManagerProgressTracker.parseAptSize("2", "GB"))
        assertEquals(1_234_000L, PackageManagerProgressTracker.parseAptSize("1,234", "kB"))
        assertNull(PackageManagerProgressTracker.parseAptSize("1", "KiB"))
        assertNull(PackageManagerProgressTracker.parseAptSize("x", "kB"))
    }
}
