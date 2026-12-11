package io.github.mangi.eta.data.library

import androidx.annotation.StringRes
import io.github.mangi.eta.R
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Maple Code 社区库：提示词库与 Skill 库各是一个公开 GitHub 仓库，目录结构、索引格式与审核规则相同，
 * 仓库里的 scripts/library.py 负责校验、生成 index.json 与自动审核。
 */
internal enum class LibraryKind(val owner: String, val repo: String, val itemsDir: String) {
    Prompts("FengQiuFQ", "Maple_Prompts", "prompts"),
    Skills("FengQiuFQ", "Maple_Skills", "skills"),
    ;

    val fullName: String get() = "$owner/$repo"
    val webUrl: String get() = "https://github.com/$fullName"

    /** 作者目录下一个条目的路径：提示词是文件，Skill 是目录。 */
    fun itemPath(author: String, slug: String): String = when (this) {
        Prompts -> "$itemsDir/$author/$slug.md"
        Skills -> "$itemsDir/$author/$slug"
    }
}

internal enum class LibraryScenario(val key: String, @param:StringRes val labelRes: Int) {
    General("general", R.string.maple_library_scenario_general),
    Coding("coding", R.string.maple_library_scenario_coding),
    Writing("writing", R.string.maple_library_scenario_writing),
    Translation("translation", R.string.maple_library_scenario_translation),
    Study("study", R.string.maple_library_scenario_study),
    Phone("phone", R.string.maple_library_scenario_phone),
    Productivity("productivity", R.string.maple_library_scenario_productivity),
    Roleplay("roleplay", R.string.maple_library_scenario_roleplay),
    Other("other", R.string.maple_library_scenario_other),
    ;

    companion object {
        fun fromKey(key: String?): LibraryScenario = entries.firstOrNull { it.key == key } ?: Other
    }
}

@Serializable
internal data class LibraryIndex(
    val schema: Int = 0,
    val kind: String = "",
    @SerialName("generated_at") val generatedAt: String = "",
    val commit: String = "",
    val repository: String = "",
    val count: Int = 0,
    val items: List<LibraryItem> = emptyList(),
)

@Serializable
internal data class LibraryItem(
    val id: String,
    val author: String,
    val slug: String,
    val name: String,
    val scenario: String = LibraryScenario.Other.key,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val language: String = DEFAULT_LIBRARY_LANGUAGE,
    val path: String,
    /** 提示词正文字数与 SHA-256（正文 UTF-8 字节）。 */
    val chars: Int? = null,
    val sha256: String? = null,
    /** Skill 的 name（与目录名一致）、总字节数与文件清单。 */
    val skill: String? = null,
    val size: Long? = null,
    val files: List<LibraryFile> = emptyList(),
    @SerialName("updated_at") val updatedAt: String = "",
) {
    val scenarioKind: LibraryScenario get() = LibraryScenario.fromKey(scenario)
    val isOfficial: Boolean get() = author == OFFICIAL_LIBRARY_AUTHOR

    fun matches(query: String): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        return name.contains(needle, ignoreCase = true) ||
            description.contains(needle, ignoreCase = true) ||
            author.contains(needle, ignoreCase = true) ||
            slug.contains(needle, ignoreCase = true) ||
            tags.any { it.contains(needle, ignoreCase = true) }
    }
}

@Serializable
internal data class LibraryFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

/** 本地保存的提示词：从库里下载的，或用户自己写的。 */
@Serializable
internal data class SavedPrompt(
    val id: String,
    val name: String,
    val scenario: String = LibraryScenario.General.key,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val language: String = DEFAULT_LIBRARY_LANGUAGE,
    val body: String,
    /** 从库里下载时的条目 id（作者/slug）与正文 SHA-256，用来提示库里有更新。 */
    val sourceId: String? = null,
    val sourceSha: String? = null,
    val updatedAt: Long = 0L,
) {
    val draft: PromptDraft
        get() = PromptDraft(
            name = name,
            scenario = LibraryScenario.fromKey(scenario),
            description = description,
            tags = tags,
            language = language,
            body = body,
        )
}

/** 投稿合并请求的状态，从标签与合并结果推出来。 */
internal enum class SubmissionStatus {
    /** 刚提交，自动审核还没给结果。 */
    Checking,

    /** 校验通过，等维护者审核。 */
    PendingReview,

    /** 校验未通过或被维护者退回。 */
    NeedsChanges,

    /** 作者维护自己的条目，校验通过，正在自动合并。 */
    Merging,
    Merged,
    Closed,
}

internal data class LibrarySubmission(
    val number: Int,
    val title: String,
    val url: String,
    val status: SubmissionStatus,
    val updatedAt: String,
)

/** 投稿详情：未通过的原因、维护者的回复，以及重新提交需要的分支信息。 */
internal data class LibrarySubmissionDetail(
    val number: Int,
    val reasons: List<String>,
    val reviewerNote: String?,
    val headRepository: String?,
    val headBranch: String?,
    val open: Boolean,
    /** 合并请求改动的文件（仓库内完整路径）。 */
    val paths: List<String> = emptyList(),
)

/** 待审核队列里的一项：合并请求，或（提示词库）Issue 表单投稿。 */
internal data class LibraryReviewItem(
    val number: Int,
    val title: String,
    val url: String,
    val author: String,
    val isIssue: Boolean,
    val updatedAt: String,
)

internal data class LibraryReviewFile(
    val path: String,
    val status: String,
    val additions: Int,
    val deletions: Int,
    /** 文本内容；二进制或过大时为 null。 */
    val text: String?,
)

internal data class LibraryReviewDetail(
    val item: LibraryReviewItem,
    val body: String,
    val files: List<LibraryReviewFile>,
    val headSha: String?,
    val botSummary: String?,
)

internal const val OFFICIAL_LIBRARY_AUTHOR = "official"
internal const val DEFAULT_LIBRARY_LANGUAGE = "zh-CN"

internal val LibraryJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}
