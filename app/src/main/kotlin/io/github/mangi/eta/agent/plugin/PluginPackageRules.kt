package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

internal fun packageText(id: Int, fallback: String, vararg args: Any): String =
    AppStrings.get(id, fallback, *args)

internal fun packageFailure(id: Int, fallback: String, vararg args: Any): Nothing =
    throw IOException(packageText(id, fallback, *args))

/** Metadata is checked without importing any package code. */
internal object PluginPackageRules {
    const val ENGINE_VERSION = "0.3.0-rc.2"
    const val APP_PROTOCOL_VERSION = "2.3.3"
    private val namePattern = Regex("(?:@[a-zA-Z0-9._-]+/)?[a-zA-Z0-9._-]+")
    private val nodePlatforms = setOf("aix", "android", "darwin", "freebsd", "haiku", "linux", "openbsd", "sunos", "win32", "cygwin", "netbsd", "wsl")

    fun validName(name: String): Boolean = name.length in 1..214 &&
        namePattern.matches(name) && name.split('/').none { it == "." || it == ".." || it.startsWith('.') }

    fun validate(manifest: JSONObject) {
        val name = manifest.optString("name")
        val version = manifest.optString("version")
        if (!validName(name) || !PluginSemver.valid(version)) {
            packageFailure(R.string.maple_plugin_packages_identity, "package.json must contain a valid package name and exact semantic version.")
        }
        checkNpmPlatform(manifest, "os", "linux")
        checkNpmPlatform(manifest, "cpu", "arm64")
        val dsh = objectField(manifest, "dsh")
        val bundle = dsh?.let { objectField(it, "bundle") }
        if (bundle?.has("platforms") == true) {
            val platforms = strings(bundle, "platforms")
            if (platforms.isEmpty() || platforms.any { it !in nodePlatforms }) malformed("dsh.bundle.platforms")
            if ("linux" !in platforms) {
                packageFailure(R.string.maple_plugin_packages_platform, "This package requires %1\$s; the plugin host uses %2\$s.", platforms.joinToString(", "), "linux")
            }
        }
        // Malformed requirement objects are errors even when the package has no matching peer.
        requirements(manifest)
    }

    fun compatibilityIssues(manifest: JSONObject): List<String> = requirements(manifest).mapNotNull { (field, range) ->
        val workspacePeer = field != "engines.dsh" && range in setOf("workspace:*", "workspace:^", "workspace:~")
        if (workspacePeer || PluginSemver.satisfies(ENGINE_VERSION, range)) null
        else packageText(
            R.string.maple_plugin_packages_engine,
            "%1\$s requires %2\$s; the plugin bridge targets engine %3\$s.",
            field, range, ENGINE_VERSION,
        )
    }

    private fun requirements(manifest: JSONObject): Map<String, String> {
        val engines = objectField(manifest, "engines")
        if (engines?.has("dsh") == true) {
            val range = engines.opt("dsh") as? String ?: malformed("engines.dsh")
            return mapOf("engines.dsh" to range)
        }
        val peers = objectField(manifest, "peerDependencies") ?: return emptyMap()
        return buildMap {
            peers.keys().forEach { name ->
                val range = peers.opt(name) as? String ?: malformed("peerDependencies.$name")
                if (name == "@deepseek-ai/dsh" || name.startsWith("@deepseek-ai/dsh-")) put(name, range)
            }
        }
    }

    private fun checkNpmPlatform(manifest: JSONObject, field: String, host: String) {
        if (!manifest.has(field)) return
        val declared = strings(manifest, field)
        if (declared.any { it.isEmpty() || it == "!" }) malformed(field)
        val allowed = declared.filterNot { it.startsWith('!') }
        if ("!$host" in declared || (allowed.isNotEmpty() && host !in allowed && "any" !in allowed)) {
            packageFailure(R.string.maple_plugin_packages_platform, "This package requires %1\$s; the plugin host uses %2\$s.", "$field: ${declared.joinToString(", ")}", host)
        }
    }

    internal fun objectField(obj: JSONObject, field: String): JSONObject? {
        if (!obj.has(field)) return null
        return obj.opt(field) as? JSONObject ?: malformed(field)
    }

    internal fun strings(obj: JSONObject, field: String): List<String> {
        val array = obj.opt(field) as? JSONArray ?: malformed(field)
        return (0 until array.length()).map { array.opt(it) as? String ?: malformed(field) }
    }

    private fun malformed(field: String): Nothing =
        packageFailure(R.string.maple_plugin_packages_field, "package.json contains an invalid %1\$s field.", field)
}

/** npm range grammar, evaluated with includePrerelease=true as in the pinned host. */
internal object PluginSemver {
    private const val MAX_NUMBER = 9_007_199_254_740_991L
    private val versionPattern = Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?")
    private val partialPattern = Regex("[v=]?([0-9]+|[xX*])(?:\\.([0-9]+|[xX*]))?(?:\\.([0-9]+|[xX*]))?(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?")

    private data class Version(val major: Long, val minor: Long, val patch: Long, val pre: List<String> = emptyList()) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            compareValues(major, other.major).takeIf { it != 0 }?.let { return it }
            compareValues(minor, other.minor).takeIf { it != 0 }?.let { return it }
            compareValues(patch, other.patch).takeIf { it != 0 }?.let { return it }
            if (pre.isEmpty() || other.pre.isEmpty()) return compareValues(pre.isEmpty(), other.pre.isEmpty())
            for (i in 0 until minOf(pre.size, other.pre.size)) {
                val a = pre[i]
                val b = other.pre[i]
                val an = a.all(Char::isDigit)
                val bn = b.all(Char::isDigit)
                val compared = when {
                    an && bn -> compareValues(a.length, b.length).takeIf { it != 0 } ?: a.compareTo(b)
                    an != bn -> if (an) -1 else 1
                    else -> a.compareTo(b)
                }
                if (compared != 0) return compared
            }
            return compareValues(pre.size, other.pre.size)
        }
    }

    private data class Partial(val major: Long?, val minor: Long?, val patch: Long?, val pre: List<String>) {
        fun floor(prerelease: Boolean = true) = Version(major ?: 0, minor ?: 0, patch ?: 0, pre.ifEmpty { if (prerelease) listOf("0") else emptyList() })
    }

    private data class Comparator(val op: String, val version: Version) {
        fun matches(actual: Version): Boolean = when (op) {
            ">" -> actual > version
            ">=" -> actual >= version
            "<" -> actual < version
            "<=" -> actual <= version
            else -> actual == version
        }
    }

    fun valid(value: String): Boolean = parse(value) != null

    fun compare(left: String, right: String): Int? {
        val a = parse(left) ?: return null
        val b = parse(right) ?: return null
        return a.compareTo(b)
    }

    fun satisfies(value: String, range: String): Boolean {
        val version = parse(value) ?: return false
        if (range.isBlank() || range.length > 4096) return false
        val alternatives = range.split("||")
        if (alternatives.size > 64) return false
        val sets = alternatives.map { comparatorSet(it.trim()) ?: return false }
        return sets.any { set -> set.all { it.matches(version) } }
    }

    private fun parse(value: String): Version? {
        if (value.length > 256) return null
        val match = versionPattern.matchEntire(value) ?: return null
        val numbers = (1..3).map { number(match.groupValues[it]) ?: return null }
        val pre = prerelease(match.groupValues[4]) ?: return null
        return Version(numbers[0], numbers[1], numbers[2], pre)
    }

    private fun number(value: String): Long? = value.toLongOrNull()?.takeIf {
        it <= MAX_NUMBER && (value.length == 1 || !value.startsWith('0'))
    }

    private fun prerelease(value: String): List<String>? {
        if (value.isEmpty()) return emptyList()
        val parts = value.split('.')
        if (parts.any { it.all(Char::isDigit) && it.length > 1 && it.startsWith('0') }) return null
        return parts
    }

    private fun partial(value: String): Partial? {
        val match = partialPattern.matchEntire(value) ?: return null
        val parts = (1..3).map { match.groupValues[it] }
        var wildcard = false
        val numbers = parts.map { part ->
            if (part.isEmpty() || part in setOf("x", "X", "*")) {
                wildcard = true
                null
            } else {
                if (wildcard) return null
                number(part) ?: return null
            }
        }
        val pre = prerelease(match.groupValues[4]) ?: return null
        if (pre.isNotEmpty() && parts[2].isEmpty()) return null
        return Partial(numbers[0], numbers[1], numbers[2], if (wildcard) emptyList() else pre)
    }

    private fun comparatorSet(value: String): List<Comparator>? {
        if (value.isEmpty()) return emptyList()
        val hyphen = Regex("(\\S+)\\s+-\\s+(\\S+)").matchEntire(value)
        if (hyphen != null) {
            val from = partial(hyphen.groupValues[1]) ?: return null
            val to = partial(hyphen.groupValues[2]) ?: return null
            return buildList {
                if (from.major != null) add(Comparator(">=", from.floor()))
                if (to.major != null) add(when {
                    to.minor == null -> Comparator("<", Version(to.major + 1, 0, 0, listOf("0")))
                    to.patch == null -> Comparator("<", Version(to.major, to.minor + 1, 0, listOf("0")))
                    to.pre.isEmpty() -> Comparator("<", Version(to.major, to.minor, to.patch + 1, listOf("0")))
                    else -> Comparator("<=", to.floor(false))
                })
            }
        }
        val normalized = value.replace(Regex("(>=|<=|>|<|=|\\^|~>?)\\s+"), "$1")
        val tokens = normalized.split(Regex("\\s+"))
        if (tokens.size > 64) return null
        return tokens.flatMap { token -> expand(token) ?: return null }
    }

    private fun expand(token: String): List<Comparator>? {
        val matched = Regex("(>=|<=|>|<|=|\\^|~>?)?(.*)").matchEntire(token) ?: return null
        val op = matched.groupValues[1]
        val part = partial(matched.groupValues[2]) ?: return null
        val major = part.major ?: return if (op == ">" || op == "<") listOf(Comparator("<", Version(0, 0, 0, listOf("0")))) else emptyList()
        val minor = part.minor
        val patch = part.patch
        if (op == "^" || op.startsWith('~')) {
            val upper = when {
                minor == null -> Version(major + 1, 0, 0, listOf("0"))
                op.startsWith('~') -> Version(major, minor + 1, 0, listOf("0"))
                major > 0 -> Version(major + 1, 0, 0, listOf("0"))
                patch == null || minor > 0 -> Version(major, minor + 1, 0, listOf("0"))
                else -> Version(major, minor, patch + 1, listOf("0"))
            }
            return listOf(Comparator(">=", part.floor(patch == null)), Comparator("<", upper))
        }
        if (patch != null) return listOf(Comparator(op, part.floor(false)))
        val next = if (minor == null) Version(major + 1, 0, 0, listOf("0")) else Version(major, minor + 1, 0, listOf("0"))
        return when (op) {
            ">" -> listOf(Comparator(">=", next))
            "<=" -> listOf(Comparator("<", next))
            ">=", "<" -> listOf(Comparator(op, part.floor()))
            else -> listOf(Comparator(">=", part.floor()), Comparator("<", next))
        }
    }
}
