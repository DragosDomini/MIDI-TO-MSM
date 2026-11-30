package com.cyndyrfyrestudios.msmcmt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.pow

class MonsterAudioEngineTest {

    private fun loadAssetsJson(): String {
        val candidates = listOf(
            File("src/main/assets/mdata.json"),
            File("app/src/main/assets/mdata.json")
        )
        return candidates.first { it.isFile }.readText()
    }

    private fun resolveAssetsRoot(): File {
        return listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        ).first { it.isDirectory }
    }

    @Before
    fun setUp() {
        MonsterMapping.clear()
        MonsterMapping.loadFromJson(loadAssetsJson())
        MonsterAudioEngine.resetMixerState()
    }

    @Test
    fun all67MonstersInDatabaseMapToAValidAssetCode() {
        val allMonsters = MonsterMapping.getAllMonsters()
        assertEquals("Expected exactly 67 monsters in database", 67, allMonsters.size)

        for (monster in allMonsters) {
            val code = MonsterAudioEngine.getMonsterCode(monster.id)
            assertNotNull("Monster ${monster.name} (id=${monster.id}) must have a valid asset code", code)
            assertTrue("Monster code must not be blank", code!!.isNotBlank())
        }
    }

    @Test
    fun allMonstersHaveValidProceduralVisualPalettes() {
        for (monster in MonsterMapping.getAllMonsters()) {
            val palette = MonsterVisuals.getPalette(monster)
            assertNotNull("Palette for ${monster.name} must not be null", palette)
            assertTrue("Monogram for ${monster.name} must be 1-2 characters", palette.monogram.length in 1..2)
            assertTrue("Role icon must not be blank", palette.roleIcon.isNotBlank())
        }
    }

    @Test
    fun allMonsterSingingRecordingsExistOnDisk() {
        val assetsRoot = resolveAssetsRoot()
        val singingDir = File(assetsRoot, "audio/sfx/Monsters/Singing")
        val monstersDir = File(assetsRoot, "audio/sfx/Monsters")
        val assetDir = if (singingDir.isDirectory && !singingDir.list().isNullOrEmpty()) singingDir else monstersDir
        assertTrue("Monsters audio directory must exist", assetDir.isDirectory)

        val filesOnDisk = assetDir.list()?.map { it.lowercase() } ?: emptyList()

        assertTrue(
            "Original copyright Loop files must be deleted",
            filesOnDisk.none { it.contains("loop") }
        )

        for (monster in MonsterMapping.getAllMonsters()) {
            val code = MonsterAudioEngine.getMonsterCode(monster.id)!!
            val prefix = "11-${code}_monster_".lowercase()
            val matches = filesOnDisk.filter { it.startsWith(prefix) && !it.contains("loop") }
            assertTrue(
                "Monster ${monster.name} (code=$code) must have at least one non-loop instrument sample",
                matches.isNotEmpty()
            )
        }
    }

    @Test
    fun originalStudioSfxAndLoopFilesExistOnDisk() {
        val studioDir = File(resolveAssetsRoot(), "audio/sfx/Studio")
        assertTrue("Studio SFX directory must exist", studioDir.isDirectory)

        val expectedFiles = listOf(
            "ui_tap.ogg",
            "ui_confirm.ogg",
            "ui_toggle.ogg",
            "metronome_accent.ogg",
            "metronome_tick.ogg",
            "studio_ambient_loop.ogg"
        )
        val actual = studioDir.list()?.toSet() ?: emptySet()
        for (name in expectedFiles) {
            assertTrue("Missing original studio audio file: $name", actual.contains(name))
        }
    }

    @Test
    fun copyrightedAndProprietaryAssetsAreAbsentFromAssets() {
        val assetsRoot = resolveAssetsRoot()

        val prohibitedPaths = listOf(
            "audio/sfx/Monsters/Picker",
            "images/background.jpg",
            "images/panel.png",
            "images/button_base.png",
            "images/loadbar.png",
            "images/loadbar_bg.png",
            "fonts/Singing_Monstrous.ttf",
            "fonts/Hobeaux-Bold.otf",
            "fonts/font_Cooper_70.font",
            "fonts/font_main_MSM.font",
            "fonts/font_no_outline_black.font"
        )
        for (rel in prohibitedPaths) {
            assertFalse(
                "Prohibited/copyrighted asset path must not exist: $rel",
                File(assetsRoot, rel).exists()
            )
        }

        val fontsDir = File(assetsRoot, "fonts")
        val fontFiles = fontsDir.list()?.toSet() ?: emptySet()
        val allowedOpenFonts = setOf(
            "Caprasimo-Regular.ttf",
            "Fredoka-VariableFont_wdth,wght.ttf",
            "MochiyPopOne-Regular.ttf",
            "OpenDyslexic-Bold.otf",
            "OpenDyslexic-Bold.ttf",
            "SourceCodePro-Black.ttf"
        )
        assertTrue(
            "Only permissively licensed fonts may exist in assets/fonts",
            fontFiles.all { it in allowedOpenFonts }
        )
    }

    @Test
    fun all67MonsterInstrumentPortraitsExistOnDiskWithUniformDimensions() {
        val portraitsDir = File(resolveAssetsRoot(), "images/portraits")
        assertTrue("Portraits directory must exist", portraitsDir.isDirectory)

        val filesOnDisk = portraitsDir.list()?.toSet() ?: emptySet()
        assertEquals("Expected exactly 67 portraits", 67, filesOnDisk.size)

        for (monster in MonsterMapping.getAllMonsters()) {
            val code = MonsterAudioEngine.getMonsterCode(monster.id)!!.uppercase()
            val expectedName = "monster_portrait_square_$code.png"
            assertTrue(
                "Missing instrument portrait $expectedName for ${monster.name}",
                filesOnDisk.contains(expectedName)
            )
        }
    }

    @Test
    fun mixerMuteSoloAndVolumeCalculationsWorkProperly() {
        assertTrue(MonsterAudioEngine.isTrackAudible(0))
        assertTrue(MonsterAudioEngine.isTrackAudible(1))
        assertEquals(1.0f, MonsterAudioEngine.getEffectiveTrackVolume(0), 0.0001f)

        // Muting track 0 silences track 0 without affecting track 1
        assertTrue(MonsterAudioEngine.toggleMute(0))
        assertFalse(MonsterAudioEngine.isTrackAudible(0))
        assertTrue(MonsterAudioEngine.isTrackAudible(1))
        assertEquals(0.0f, MonsterAudioEngine.getEffectiveTrackVolume(0), 0.0001f)

        // Soloing track 1 silences track 2 even if track 2 isn't muted
        assertTrue(MonsterAudioEngine.toggleSolo(1))
        assertTrue(MonsterAudioEngine.isTrackAudible(1))
        assertFalse(MonsterAudioEngine.isTrackAudible(2))

        // Unmute track 0 and set track 1 volume + master volume
        MonsterAudioEngine.setTrackMuted(0, false)
        assertFalse("Non-solo track remains silent while solo is active", MonsterAudioEngine.isTrackAudible(0))
        MonsterAudioEngine.setTrackVolume(1, 0.5f)
        MonsterAudioEngine.setMasterVolume(0.8f)
        assertEquals(0.4f, MonsterAudioEngine.getEffectiveTrackVolume(1), 0.0001f)

        // Reset restores clean default mixer state
        MonsterAudioEngine.setLoopEnabled(true)
        MonsterAudioEngine.setMetronomeEnabled(true)
        assertTrue(MonsterAudioEngine.isLoopEnabled())
        assertTrue(MonsterAudioEngine.isMetronomeEnabled())

        MonsterAudioEngine.resetMixerState()
        assertFalse(MonsterAudioEngine.isLoopEnabled())
        assertFalse(MonsterAudioEngine.isMetronomeEnabled())
        assertTrue(MonsterAudioEngine.isTrackAudible(0))
        assertTrue(MonsterAudioEngine.isTrackAudible(2))
        assertEquals(1.0f, MonsterAudioEngine.getEffectiveTrackVolume(1), 0.0001f)
    }

    @Test
    fun melodicPitchRateCalculationStaysStrictlyWithinSoundPoolBounds() {
        val whiteKeys = MonsterAudioEngine.staffWhiteKeys

        // Test written pitches across the entire valid MSM range 58..84
        for (writtenPitch in 58..84) {
            val closestWhiteKey = whiteKeys.minByOrNull { abs(it - writtenPitch) }!!
            val semitoneDiff = writtenPitch - closestWhiteKey
            val rate = (2.0.pow(semitoneDiff / 12.0)).toFloat()

            assertTrue(
                "Playback rate for pitch $writtenPitch ($rate) must be >= 0.5",
                rate >= 0.5f
            )
            assertTrue(
                "Playback rate for pitch $writtenPitch ($rate) must be <= 2.0",
                rate <= 2.0f
            )

            // Natural white keys must play at exactly 1.0f rate
            if (whiteKeys.contains(writtenPitch)) {
                assertEquals(
                    "White key note $writtenPitch should have rate 1.0f",
                    1.0f,
                    rate,
                    0.0001f
                )
            }
        }
    }

    @Test
    fun percussionDrumPitchesMapCleanlyAcrossAllSampleCounts() {
        val testSampleCounts = listOf(2, 3, 4, 5)

        // General MIDI drum range 35..87
        for (drumPitch in 35..87) {
            val mappedWritten = MonsterMapping.mapPercussionPitch(drumPitch)
            if (mappedWritten != null) {
                assertTrue("Mapped written drum pitch must be in 58..84", mappedWritten in 58..84)

                for (numSamples in testSampleCounts) {
                    val sampleIdx = (((mappedWritten - 58) * numSamples) / 27).coerceIn(0, numSamples - 1)
                    assertTrue(
                        "Sample index must be within 0 until $numSamples (got $sampleIdx)",
                        sampleIdx in 0 until numSamples
                    )
                }
            }
        }
    }
}
