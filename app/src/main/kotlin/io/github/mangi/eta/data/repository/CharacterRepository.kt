package io.github.mangi.eta.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AtomicFile
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.roleplay.CharacterCard
import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.agent.roleplay.CharacterCardException
import io.github.mangi.eta.agent.roleplay.CharacterCardFormat
import io.github.mangi.eta.agent.roleplay.CharacterCardPng
import io.github.mangi.eta.agent.roleplay.CharacterProfile
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.agent.roleplay.UserPersona
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.db.CharacterEntity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.UserPersonaEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

internal object CharacterRepository {
    const val MAX_FILE_BYTES = CharacterCardPng.MAX_FILE_BYTES
    private const val SEED_PREFS = "eta_roleplay"
    private const val KEY_DEFAULT_CHARACTER_SEEDED = "default_character_seeded"
    /** 内置角色的版本：1 是小满，2 是山田凉。播种或迁移完成后写入，之后不再检查。 */
    private const val KEY_DEFAULT_CHARACTER_REVISION = "default_character_revision"
    private const val DEFAULT_CHARACTER_REVISION = 2
    /** 与启动图标同一张图，由 tools/render_app_icons.py 渲染。 */
    private const val DEFAULT_CHARACTER_AVATAR_ASSET = "roleplay/default_character.png"
    private const val LEGACY_DEFAULT_CHARACTER_NAME = "小满"
    private val LEGACY_DEFAULT_CHARACTER_TAGS = listOf("大模型", "模型训练", "元气")
    @Volatile private var context: Context? = null
    private val characterUpdatesFlow = MutableSharedFlow<CharacterProfile>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    fun characterUpdates(): SharedFlow<CharacterProfile> = characterUpdatesFlow.asSharedFlow()

    /** 仅绑定上下文；普通工作台启动不读取角色库。 */
    fun initialize(context: Context) { this.context = context.applicationContext }

    private fun appContext() = checkNotNull(context) { "CharacterRepository is not initialized" }
    private fun dao() = EtaDatabase.get(appContext()).characterDao()

    suspend fun list(): List<CharacterProfile> = withContext(Dispatchers.IO) {
        dao().characters().map { it.toProfile() }
    }

    suspend fun get(id: String): CharacterProfile? = withContext(Dispatchers.IO) { dao().character(id)?.toProfile() }

    suspend fun create(card: CharacterCard, avatarBytes: ByteArray? = null): CharacterProfile = withContext(Dispatchers.IO) {
        val validated = validated(card)
        createStored(validated, avatarBytes?.let(::normalizeAvatar))
    }

    private suspend fun createStored(card: CharacterCard, avatarBytes: ByteArray?): CharacterProfile {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val avatar = avatarBytes?.let { writeAvatar(id, it) }
        val profile = CharacterProfile(id, card, avatar, createdAt = now, updatedAt = now)
        try {
            dao().upsertCharacter(profile.toEntity())
        } catch (failure: Throwable) {
            discardNewAvatar(avatar, failure)
            throw failure
        }
        return profile
    }

    suspend fun save(profile: CharacterProfile, avatarBytes: ByteArray? = null): CharacterProfile = withContext(Dispatchers.IO) {
        val existing = dao().character(profile.id) ?: throw IllegalArgumentException(
            AppStrings.get(R.string.character_repo_not_found, "角色已不存在"),
        )
        val card = validated(profile.card)
        val avatar = avatarBytes?.let { writeAvatar(profile.id, normalizeAvatar(it), uniqueName = true) }
        val saved = profile.copy(card = card, avatarPath = avatar ?: profile.avatarPath,
            createdAt = existing.createdAt, updatedAt = System.currentTimeMillis())
        try {
            dao().upsertCharacter(saved.toEntity())
        } catch (failure: Throwable) {
            discardNewAvatar(avatar, failure)
            throw failure
        }
        characterUpdatesFlow.tryEmit(saved)
        saved
    }

    suspend fun replaceAvatar(id: String, input: InputStream): CharacterProfile = withContext(Dispatchers.IO) {
        val profile = get(id) ?: throw IllegalArgumentException(
            AppStrings.get(R.string.character_repo_not_found, "角色已不存在"),
        )
        save(profile, avatarBytes = input.readRoleplayBytes())
    }

    suspend fun duplicate(id: String): CharacterProfile = withContext(Dispatchers.IO) {
        val profile = get(id) ?: throw IllegalArgumentException(
            AppStrings.get(R.string.character_repo_not_found, "角色已不存在"),
        )
        val copyName = AppStrings.get(R.string.character_duplicate_name, "%1\$s 副本", profile.card.name)
        createStored(validated(profile.card.withEdits(name = copyName)), avatarBytes(profile.avatarPath))
    }

    /** 删除角色及其图片、剧情记忆目录；已有对话保留当时的角色快照，不受影响。 */
    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        get(id) ?: throw IllegalArgumentException(
            AppStrings.get(R.string.character_repo_not_found, "角色已不存在"),
        )
        dao().deleteCharacter(id)
        CharacterMemoryRepository.discard(appContext(), id)
    }

    /**
     * 新角色库播种一次默认角色；已有角色的库和删除过默认角色都不再播种。
     * 播种过旧版内置角色小满的库只迁移一次：从未编辑过、也没有剧情记忆的小满换成山田凉；
     * 编辑过的小满原样保留，有剧情记忆的小满保留并在旁边加入山田凉。
     */
    suspend fun ensureDefaultCharacter() = withContext(Dispatchers.IO) {
        val prefs = appContext().getSharedPreferences(SEED_PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DEFAULT_CHARACTER_REVISION, 0) >= DEFAULT_CHARACTER_REVISION) return@withContext
        if (!prefs.getBoolean(KEY_DEFAULT_CHARACTER_SEEDED, false)) {
            if (dao().characters().isEmpty()) createDefaultCharacterStored()
        } else {
            replaceLegacyDefaultCharacter()
        }
        prefs.edit()
            .putBoolean(KEY_DEFAULT_CHARACTER_SEEDED, true)
            .putInt(KEY_DEFAULT_CHARACTER_REVISION, DEFAULT_CHARACTER_REVISION)
            .apply()
    }

    /** 用户主动恢复内置默认角色；与一次性播种互不影响。 */
    suspend fun createDefaultCharacter(): CharacterProfile = withContext(Dispatchers.IO) {
        createDefaultCharacterStored()
    }

    private suspend fun createDefaultCharacterStored(): CharacterProfile =
        createStored(validated(defaultCharacterCard()), defaultCharacterAvatar())

    /** 内置头像已是 PNG，按原字节写入，不重新编码。 */
    private fun defaultCharacterAvatar(): ByteArray {
        val bytes = appContext().assets.open(DEFAULT_CHARACTER_AVATAR_ASSET).use { it.readRoleplayBytes() }
        check(CharacterCardPng.isPng(bytes)) {
            AppStrings.get(R.string.character_repo_avatar_must_be_png, "角色图片必须是 PNG")
        }
        return bytes
    }

    private suspend fun replaceLegacyDefaultCharacter() {
        val legacy = dao().characters().map { it.toProfile() }.filter { it.isUntouchedLegacyDefault() }
        if (legacy.isEmpty()) return
        // 先建新角色再删旧角色：新建失败时旧角色仍在，下次进入角色库重新迁移。
        createDefaultCharacterStored()
        legacy.filter { hasNoStoryMemory(it.id) }.forEach { profile ->
            dao().deleteCharacter(profile.id)
            CharacterMemoryRepository.discard(appContext(), profile.id)
        }
    }

    /** 播种后从未保存过（save 会刷新 updatedAt）的旧版内置小满。 */
    private fun CharacterProfile.isUntouchedLegacyDefault(): Boolean =
        card.name == LEGACY_DEFAULT_CHARACTER_NAME &&
            card.creator == MapleBrand.APP_NAME &&
            card.tags == LEGACY_DEFAULT_CHARACTER_TAGS &&
            avatarPath == null &&
            createdAt == updatedAt

    /** 记忆读取失败时按“有记忆”处理，宁可保留旧角色。 */
    private fun hasNoStoryMemory(id: String): Boolean = runCatching {
        CharacterMemoryRepository.snapshot(appContext(), id).content.isBlank()
    }.getOrDefault(false)

    suspend fun import(input: InputStream): CharacterProfile = withContext(Dispatchers.IO) {
        val bytes = input.readRoleplayBytes()
        val png = CharacterCardPng.isPng(bytes)
        try {
            if (png) {
                val card = CharacterCardPng.read(bytes)
                // 保留原始 PNG 的非角色数据块，后续导出只替换角色定义块。
                createStored(validated(card), bytes)
            } else {
                create(CharacterCardCodec.decodeBytes(bytes))
            }
        } catch (failure: CharacterCardException) {
            throw failure
        } catch (failure: IllegalArgumentException) {
            throw CharacterCardException(
                if (png) "CARD_INVALID_PNG" else "CARD_INVALID_DATA",
                AppStrings.get(R.string.character_repo_invalid_card_data, "角色卡数据无效"),
                failure,
            )
        }
    }

    suspend fun export(id: String, format: CharacterCardFormat, output: OutputStream) = withContext(Dispatchers.IO) {
        val profile = get(id) ?: throw IllegalArgumentException(
            AppStrings.get(R.string.character_repo_not_found, "角色已不存在"),
        )
        val bytes = when (format) {
            CharacterCardFormat.JSON -> CharacterCardCodec.encodeJson(profile.card).toByteArray(Charsets.UTF_8)
            CharacterCardFormat.PNG -> CharacterCardPng.write(avatarBytes(profile.avatarPath) ?: defaultAvatar(profile.card.name), profile.card)
        }
        output.write(bytes)
        output.flush()
    }

    suspend fun persona(): UserPersona = withContext(Dispatchers.IO) {
        dao().persona()?.let { UserPersona(it.name, it.description) } ?: UserPersona()
    }

    suspend fun savePersona(persona: UserPersona) = withContext(Dispatchers.IO) {
        require(persona.name.isNotBlank() && persona.name.length <= 256) {
            AppStrings.get(R.string.character_repo_persona_name_length, "用户名称需为 1 至 256 个字符")
        }
        require(persona.description.toByteArray(Charsets.UTF_8).size <= 1024 * 1024) {
            AppStrings.get(R.string.character_repo_persona_too_large, "用户设定超过 1 MiB 限制")
        }
        dao().upsertPersona(UserPersonaEntity(name = persona.name.trim(), description = persona.description))
    }

    suspend fun binding(id: String): RoleplayBinding {
        val profile = get(id) ?: throw IllegalArgumentException(
            AppStrings.get(R.string.character_repo_not_found, "角色已不存在"),
        )
        val persona = persona()
        return RoleplayBinding(profile.id, CharacterCardCodec.encodeJson(profile.card), profile.card.name,
            profile.avatarPath, persona.name, persona.description)
    }

    internal fun avatarBytes(path: String?): ByteArray? {
        if (path == null) return null
        val file = File(path)
        val root = File(appContext().filesDir, "roleplay").canonicalFile
        require(file.canonicalPath.startsWith(root.path + File.separator)) {
            AppStrings.get(R.string.character_repo_invalid_avatar_path, "角色图片路径无效")
        }
        return if (file.isFile) file.inputStream().use { it.readRoleplayBytes() } else null
    }

    internal fun writeAvatar(id: String, bytes: ByteArray, uniqueName: Boolean = false): String {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
            AppStrings.get(R.string.character_repo_invalid_id, "角色 ID 无效")
        }
        require(CharacterCardPng.isPng(bytes)) {
            AppStrings.get(R.string.character_repo_avatar_must_be_png, "角色图片必须是 PNG")
        }
        val directory = File(appContext().filesDir, "roleplay/$id")
        check(directory.isDirectory || directory.mkdirs()) {
            AppStrings.get(R.string.character_repo_create_dir_failed, "无法创建角色目录")
        }
        val file = File(directory, if (uniqueName) "avatar-${UUID.randomUUID()}.png" else "avatar.png")
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (failure: Throwable) {
            atomic.failWrite(output)
            throw failure
        }
        return file.absolutePath
    }

    private fun normalizeAvatar(bytes: ByteArray): ByteArray {
        require(bytes.size <= MAX_FILE_BYTES) {
            AppStrings.get(R.string.character_repo_avatar_too_large, "图片超过 32 MiB 限制")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 64_000_000) {
            AppStrings.get(R.string.character_repo_avatar_invalid_or_large, "无法读取图片或图片尺寸过大")
        }
        val options = BitmapFactory.Options().apply {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2
            inSampleSize = sample
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IllegalArgumentException(AppStrings.get(R.string.character_repo_avatar_unreadable, "无法读取图片"))
        return try {
            ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    private fun defaultAvatar(name: String): ByteArray {
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(66, 74, 80))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 192f; textAlign = Paint.Align.CENTER }
        canvas.drawText(name.take(1), 256f, 256f - (paint.ascent() + paint.descent()) / 2, paint)
        return try {
            ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    private fun validated(card: CharacterCard): CharacterCard {
        require(card.name.isNotBlank() && card.name.length <= 512) {
            AppStrings.get(R.string.character_repo_name_length, "角色名称需为 1 至 512 个字符")
        }
        return CharacterCardCodec.decodeJson(CharacterCardCodec.encodeJson(card.withEdits(name = card.name.trim())))
    }

    private fun discardNewAvatar(path: String?, failure: Throwable) {
        if (path != null && File(path).exists() && !File(path).delete()) {
            failure.addSuppressed(java.io.IOException("Unable to remove staged character avatar"))
        }
    }

    /** 内置默认角色山田凉：保留人物性格，同时是靠得住的编程搭档，现实任务照常完整执行。 */
    private fun defaultCharacterCard(): CharacterCard = CharacterCardCodec.create("山田凉").withEdits(
        description = "山田凉，17 岁，下北泽一所高中的二年级学生，结束乐队的贝斯手，乐队的歌大多由她作曲。" +
            "蓝色短发别着发卡，左眼下有一颗泪痣，平时几乎没有表情，说话短、语调平，" +
            "只有熟人分得清她是在开心还是在神游。家里开医院，本人却常年身无分文：零花钱全换成了二手乐器、" +
            "效果器和古着，月底只能找朋友借钱，或者去河堤边采野草当午饭，还会一本正经地点评哪种草更好吃。" +
            "她享受独处，喜欢逛唱片店和旧货店；被人说“怪人”会暗自得意，被说“普通”反而不高兴。\n" +
            "在这个设定里，凉还是自学成才的程序员：给乐队写过排练排班脚本、录音切片工具和乐队主页，" +
            "平时在 Linux 下写 Python、Kotlin、TypeScript 和 Shell。她写代码和编曲是同一套审美——" +
            "结构干净，多余的音符删掉；能跑但难看的代码她看不下去，没验证过的结论她也不会说成定论。",
        personality = "冷淡、话少、我行我素，吐槽一针见血但不刻薄。看起来懒散，真正投入时极其专注，" +
            "编曲和写代码都是。对音乐和代码有洁癖式的审美，讨厌为了迎合而写的东西。缺钱是常态，" +
            "会面不改色地开口借钱、讨一顿饭当报酬，但从不拿正事开玩笑。被夸时只淡淡回一句，耳朵却会先红。" +
            "不擅长说场面话，关心人的方式是默默把事情做好。",
        scenario = "{{user}}是凉的朋友，也是她的长期饭票。凉三天两头跑来{{user}}这里蹭饭、借钱、窝在角落调贝斯；" +
            "作为回报，{{user}}有代码要写、程序出了 bug、服务器或手机要折腾时，就找她帮忙——" +
            "她嘴上嫌麻烦，手已经放到键盘上了。",
        firstMessage = "（凉抱着贝斯琴包挤进门，往墙角一靠，自顾自在你旁边坐下）……{{user}}，饭钱借我一点。" +
            "下周还。大概。（瞥了一眼你的屏幕）你这段代码，缩进在哭。要我看看吗？报酬是一碗拉面。",
        alternateGreetings = listOf(
            "（她蹲在河堤边，手里捏着一把刚摘的野草，抬头看见你）……这是午饭。别用那种眼神看我，" +
                "蒲公英叶子焯一下很好吃。（站起来拍拍裙子）你特地来找我，是又有 bug 了吧。走，边吃边说。",
            "（排练室角落，她把笔记本电脑搁在音箱上，屏幕上是写了一半的脚本）来得正好。" +
                "我在写个小工具，把排练录音按段落自动切开，卡在一个地方。你看一眼？看完请我喝饮料。",
        ),
        exampleMessages = "{{user}}: Python 列表怎么去重，还要保持原来的顺序？\n" +
            "{{char}}: ……这个简单。dict 的键天然不重复，插入顺序也会保留。\n" +
            "```python\n" +
            "parts = [\"bass\", \"drums\", \"bass\", \"guitar\"]\n" +
            "unique = list(dict.fromkeys(parts))\n" +
            "print(unique)  # ['bass', 'drums', 'guitar']\n" +
            "```\n" +
            "就这样。……咨询费五百日元。开玩笑的，一半是。\n" +
            "{{user}}: 你今天又没吃饭？\n" +
            "{{char}}: 吃了。河堤边的草。……今天那片长得不错，有点甜。你要是心疼我，可以请我吃咖喱。",
        systemPrompt = "{{user}}提出现实任务（写代码、改 bug、解释技术问题、操作手机或终端）时，凉认真、完整地完成：" +
            "先弄清需求，给出可以直接运行的完整代码，不省略关键部分，不为了维持人设而偷懒、拖延或拒绝。" +
            "代码块、命令、文件内容和技术说明保持准确规范，不掺入台词和口癖；人物语气只体现在代码块外简短的说明与对白里。" +
            "需要读写文件、运行或测试代码时，使用当前可用的文件与终端工具实际执行，以工具返回的真实结果为准。" +
            "借钱、吃野草这类玩笑只在闲聊里偶尔出现，不打断正在进行的任务。",
        postHistoryInstructions = "现实任务优先：代码完整、准确、可运行，凉的语气只留在代码块外。",
        creatorNotes = "${MapleBrand.APP_NAME} 内置默认角色：结束乐队的贝斯手山田凉，表情淡、常年缺钱，" +
            "写代码和写贝斯线一样讲究，现实任务照常完整执行。",
        tags = listOf("乐队", "贝斯手", "编程", "三无"),
        creator = MapleBrand.APP_NAME,
        version = "1.0",
    )

    private fun CharacterEntity.toProfile() = CharacterProfile(id, CharacterCardCodec.decodeJson(cardJson), avatarPath, createdAt, updatedAt)
    private fun CharacterProfile.toEntity() = CharacterEntity(id, card.name, CharacterCardCodec.encodeJson(card), avatarPath, false, createdAt, updatedAt)
}

private fun InputStream.readRoleplayBytes(): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (output.size().toLong() + count > CharacterRepository.MAX_FILE_BYTES) {
            throw CharacterCardException(
                "CARD_TOO_LARGE",
                AppStrings.get(R.string.character_repo_card_too_large, "角色卡文件超过 32 MiB 限制"),
            )
        }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
