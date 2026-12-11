package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.agent.roleplay.UserPersona
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.EtaDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CharacterRepositoryTest {
    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        context.getSharedPreferences("eta_roleplay", 0).edit().clear().commit()
        CharacterRepository.initialize(context)
    }

    @Test
    fun largeCardsPersonaAndConversationBindingsUseChunkedStorage() = runBlocking {
        val description = "山与海😀".repeat(30_000)
        val profile = CharacterRepository.create(CharacterCardCodec.create("角色").withEdits(description = description))
        CharacterRepository.savePersona(UserPersona("旅人", description))
        assertEquals(description, CharacterRepository.get(profile.id)?.card?.description)
        assertEquals(description, CharacterRepository.binding(profile.id).userDescription)
        val dao = EtaDatabase.get(context).conversationDao()
        val row = ConversationEntity("session", "角色会话", false, roleplayJson = description,
            revisionsJson = description, createdAt = 1, updatedAt = 2)
        dao.insertConversations(listOf(row))
        assertEquals(description, dao.roleplayJson(row.id))
        assertEquals(description, dao.conversationEntities().single().revisionsJson)
        EtaDatabase.get(context).openHelper.readableDatabase.query(
            "SELECT card_json FROM roleplay_characters WHERE id = ?", arrayOf(profile.id),
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.getString(0).startsWith("@eta:chunks:v1:"))
        }
        val copy = CharacterRepository.duplicate(profile.id)
        assertEquals(description, copy.card.description)
        CharacterRepository.delete(profile.id)
        assertEquals(null, CharacterRepository.get(profile.id))
        assertEquals(listOf(copy.id), CharacterRepository.list().map { it.id })
        // 删除角色后已有会话及其角色快照仍然保留。
        assertEquals(description, dao.roleplayJson(row.id))
    }

    @Test
    fun defaultCharacterSeedsOnlyIntoEmptyLibraryAndNeverResurrects() = runBlocking {
        CharacterRepository.ensureDefaultCharacter()
        assertEquals(listOf("山田凉"), CharacterRepository.list().map { it.card.name })
        assertBundledAvatar(CharacterRepository.list().single().avatarPath)
        CharacterRepository.ensureDefaultCharacter()
        assertEquals(1, CharacterRepository.list().size)
        CharacterRepository.delete(CharacterRepository.list().single().id)
        CharacterRepository.ensureDefaultCharacter()
        assertEquals(emptyList<String>(), CharacterRepository.list().map { it.id })
        // 用户主动恢复时不受播种标记限制。
        CharacterRepository.createDefaultCharacter()
        assertEquals(listOf("山田凉"), CharacterRepository.list().map { it.card.name })
        assertBundledAvatar(CharacterRepository.list().single().avatarPath)
    }

    @Test
    fun legacyDefaultCharacterIsReplacedOnlyWhenUntouchedAndWithoutStoryMemory() = runBlocking {
        context.getSharedPreferences("eta_roleplay", 0).edit().putBoolean("default_character_seeded", true).commit()
        val legacyCard = CharacterCardCodec.create("小满")
            .withEdits(tags = listOf("大模型", "模型训练", "元气"), creator = MapleBrand.APP_NAME)
        val untouched = CharacterRepository.create(legacyCard)
        val remembered = CharacterRepository.create(legacyCard)
        CharacterMemoryRepository.replaceAll(context, remembered.id, "在排练室请{{user}}喝过一次咖啡。")
        val custom = CharacterRepository.create(CharacterCardCodec.create("小满"))

        CharacterRepository.ensureDefaultCharacter()
        val ids = CharacterRepository.list().map { it.id }.toSet()
        assertFalse(untouched.id in ids)
        assertTrue(remembered.id in ids)
        assertTrue(custom.id in ids)
        val replacement = CharacterRepository.list().single { it.card.name == "山田凉" }
        assertBundledAvatar(replacement.avatarPath)

        // 迁移只做一次：删掉山田凉后不再补回，也不再动剩下的小满。
        CharacterRepository.delete(replacement.id)
        CharacterRepository.ensureDefaultCharacter()
        assertEquals(setOf(remembered.id, custom.id), CharacterRepository.list().map { it.id }.toSet())
    }

    @Test
    fun seededLibraryWithoutLegacyDefaultGetsNoExtraCharacter() = runBlocking {
        context.getSharedPreferences("eta_roleplay", 0).edit().putBoolean("default_character_seeded", true).commit()
        val own = CharacterRepository.create(CharacterCardCodec.create("自建角色"))
        CharacterRepository.ensureDefaultCharacter()
        assertEquals(listOf(own.id), CharacterRepository.list().map { it.id })
    }

    private fun assertBundledAvatar(path: String?) {
        val bytes = File(checkNotNull(path)).readBytes()
        val bundled = context.assets.open("roleplay/default_character.png").use { it.readBytes() }
        assertTrue(bytes.contentEquals(bundled))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun invalidAvatarDoesNotPartiallySaveEditedCard() = runBlocking {
        val profile = CharacterRepository.create(CharacterCardCodec.create("原角色"))
        var failed = false
        try {
            CharacterRepository.save(profile.copy(card = profile.card.withEdits(name = "修改后")), "不是图片".toByteArray())
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
        assertEquals("原角色", CharacterRepository.get(profile.id)?.card?.name)
    }
}
