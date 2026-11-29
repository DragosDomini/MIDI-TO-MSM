package com.cyndyrfyrestudios.msmcmt

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class MonsterDatabaseTest {

    private fun resolveRepoFile(relativeFromModule: String, relativeFromRoot: String): File {
        val fromModule = File(relativeFromModule)
        if (fromModule.isFile) return fromModule
        val fromRoot = File(relativeFromRoot)
        if (fromRoot.isFile) return fromRoot
        throw IllegalStateException(
            "Unable to locate test asset at $relativeFromModule or $relativeFromRoot (cwd=${File(".").absolutePath})"
        )
    }

    @Before
    fun setUp() {
        MonsterMapping.clear()
        val json = resolveRepoFile("src/main/assets/mdata.json", "app/src/main/assets/mdata.json").readText()
        MonsterMapping.loadFromJson(json)
    }

    @Test
    fun allThreeMdataFilesAreSyncedAndHave67Monsters() {
        val assetsFile = resolveRepoFile("src/main/assets/mdata.json", "app/src/main/assets/mdata.json")
        val pythonFile = resolveRepoFile("src/main/python/mdata.json", "app/src/main/python/mdata.json")
        val rootFile = resolveRepoFile("../mdata.json", "mdata.json")

        val assetsText = assetsFile.readText()
        assertEquals(assetsText, pythonFile.readText())
        assertEquals(assetsText, rootFile.readText())

        val rootJson = JSONObject(assetsText)
        assertEquals(67, rootJson.length())
        assertEquals(67, MonsterMapping.getAllMonsters().size)
        assertEquals("Dragong", rootJson.getJSONObject("280").getString("name"))
    }

    @Test
    fun verifiedMelodicMonstersMapCleanlyIntoValidMsmNotes() {
        val validMsmRange = 58..84
        val monsters = MonsterMapping.getAllMonsters()

        val withSegments = monsters.filter { it.pitchSegments.isNotEmpty() }
        assertEquals(39, withSegments.size)

        withSegments.forEach { monster ->
            assertTrue("${monster.name} should be marked pitchVerified", monster.pitchVerified)
            assertTrue("${monster.name} should havePitchData", monster.hasPitchData)
            assertTrue("${monster.name} must not be unpitched PERCUSSION", monster.role != MonsterRole.PERCUSSION)

            monster.pitchSegments.forEach { seg ->
                val storedLow = seg.minPitch - seg.offset
                val storedHigh = seg.maxPitch - seg.offset
                assertTrue("${monster.name} storedLow=$storedLow out of 58..84", storedLow in validMsmRange)
                assertTrue("${monster.name} storedHigh=$storedHigh out of 58..84", storedHigh in validMsmRange)
            }
        }
    }

    @Test
    fun percussionAndUnverifiedMonstersDoNotHaveInventedPitchRanges() {
        val monsters = MonsterMapping.getAllMonsters()

        val percussion = monsters.filter { it.role == MonsterRole.PERCUSSION }
        assertEquals(24, percussion.size)
        percussion.forEach { monster ->
            assertTrue("${monster.name} percussion monster should have empty pitchSegments", monster.pitchSegments.isEmpty())
            assertFalse("${monster.name} should have hasPitchData == false", monster.hasPitchData)
            assertTrue("${monster.name} should have percussion bank MSB 122..127", monster.midiBankSelectMsb in 122..127)
        }

        val unverifiedNames = listOf("Blabbit", "Rare Reedling", "Rare Thumpies", "Whisp")
        unverifiedNames.forEach { name ->
            val m = MonsterMapping.getMonsterByName(name)
            assertNotNull("Expected monster $name to exist", m)
            assertFalse("$name must remain pitchVerified == false (never invented)", m!!.pitchVerified)
            assertFalse("$name must have hasPitchData == false", m.hasPitchData)
            assertTrue("$name must not have invented pitchSegments", m.pitchSegments.isEmpty())
        }
    }
}
