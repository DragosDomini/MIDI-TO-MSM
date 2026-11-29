package com.cyndyrfyrestudios.msmcmt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class PitchConversionTest {

    private fun loadAssetsJson(): String {
        val candidates = listOf(
            File("src/main/assets/mdata.json"),
            File("app/src/main/assets/mdata.json")
        )
        return candidates.first { it.isFile }.readText()
    }

    @Before
    fun setUp() {
        MonsterMapping.clear()
        MonsterMapping.loadFromJson(loadAssetsJson())
    }

    @Test
    fun soundingToStoredUsesSubtractionParityWithPython() {
        // Quibble: [[34, 60, -24]] -> sounding 34 - (-24) = 58
        val quibble = MonsterMapping.getMonsterByName("Quibble")!!
        assertEquals(58, MonsterMapping.soundingToStoredPitch(quibble, 34))
        assertEquals(84, MonsterMapping.soundingToStoredPitch(quibble, 60))
        assertNull(MonsterMapping.soundingToStoredPitch(quibble, 61))

        // Spunge: [[82, 108, 24]] -> sounding 82 - 24 = 58, sounding 108 - 24 = 84
        val spunge = MonsterMapping.getMonsterByName("Spunge")!!
        assertEquals(58, MonsterMapping.soundingToStoredPitch(spunge, 82))
        assertEquals(84, MonsterMapping.soundingToStoredPitch(spunge, 108))

        // Rare Riff: [[22, 48, -36]] -> sounding 22 - (-36) = 58
        val rareRiff = MonsterMapping.getMonsterByName("Rare Riff")!!
        assertEquals(58, MonsterMapping.soundingToStoredPitch(rareRiff, 22))
        assertEquals(84, MonsterMapping.soundingToStoredPitch(rareRiff, 48))
    }

    @Test
    fun overlappingSplitSegmentsPreserveDatabaseOrderFirstMatchWins() {
        // Hoola: [[58, 70, 0], [60, 72, -12]]
        val hoola = MonsterMapping.getMonsterByName("Hoola")!!
        assertEquals(60, MonsterMapping.soundingToStoredPitch(hoola, 60)) // matches [58,70,0] first
        assertEquals(70, MonsterMapping.soundingToStoredPitch(hoola, 70)) // matches [58,70,0] first
        assertEquals(83, MonsterMapping.soundingToStoredPitch(hoola, 71)) // matches [60,72,-12] -> 83
        assertEquals(84, MonsterMapping.soundingToStoredPitch(hoola, 72)) // matches [60,72,-12] -> 84

        // Kazilleon: [[34, 47, -24], [35, 47, -36]] -> first matching segment wins even at overlapping 47
        val kazilleon = MonsterMapping.getMonsterByName("Kazilleon")!!
        assertEquals(70, MonsterMapping.soundingToStoredPitch(kazilleon, 46))
        assertEquals(71, MonsterMapping.soundingToStoredPitch(kazilleon, 47))
    }

    @Test
    fun consistentWholeTrackShiftSucceedsAndWrittenPitchesStayWithin58To84() {
        // Potbelly: [[34, 60, -24]] (27-semitone span)
        val potbelly = MonsterMapping.getMonsterByName("Potbelly")!!

        // Input C4..C5 (60..72) shifts -12 -> sounding [48, 52, 55, 60].
        // Subtracting offset -24 gives written stored pitches [72, 76, 79, 84] (ALL within 58..84).
        // MIDI_TO_MSM_NOTE encodes written [72, 76, 79, 84] to Composer note codes [60, 68, 76, 85].
        val compatible = MsmPitchConverter.convertTrack(
            monsterId = potbelly.id.toInt(),
            midiPitches = listOf(60, 64, 67, 72)
        )
        assertTrue(compatible.success)
        assertEquals(-12, compatible.octaveShift)
        assertEquals(4, compatible.convertedNotes.size)
        assertEquals(listOf(48, 52, 55, 60), compatible.convertedNotes.map { it.soundingPitch })
        assertEquals(listOf(72, 76, 79, 84), compatible.convertedNotes.map { it.storedPitch })
        assertTrue(compatible.convertedNotes.all { it.storedPitch in 58..84 })
        assertEquals(listOf(60, 68, 76, 85), compatible.convertedNotes.map { it.msmNoteValue })

        // Track spanning 36..72 (37 semitones) cannot fit into Potbelly's 27-semitone span with one octave shift
        val wideTrack = MsmPitchConverter.convertTrack(
            monsterId = potbelly.id.toInt(),
            midiPitches = listOf(36, 48, 60, 72)
        )
        assertFalse("Per-note octave folding must be rejected by default", wideTrack.success)
        assertTrue(wideTrack.failedNotes.isNotEmpty())
    }

    @Test
    fun regressionNoMelodicNoteOutsideWritten58To84ReachesOutput() {
        val verifiedMelodic = MonsterMapping.getAllMonsters().filter {
            it.role != MonsterRole.PERCUSSION && it.hasPitchData
        }
        assertEquals(39, verifiedMelodic.size)

        verifiedMelodic.forEach { monster ->
            val minSeg = monster.pitchSegments.minOf { it.minPitch }
            val maxSeg = monster.pitchSegments.maxOf { it.maxPitch }

            // Playable boundary notes must always yield storedPitch strictly within 58..84
            val validResult = MsmPitchConverter.convertTrack(
                monsterId = monster.id.toInt(),
                midiPitches = listOf(minSeg, maxSeg)
            )
            assertTrue("${monster.name} should convert boundary notes [$minSeg, $maxSeg]", validResult.success)
            assertTrue(
                "${monster.name} emitted storedPitch outside 58..84",
                validResult.convertedNotes.all { it.storedPitch in 58..84 }
            )

            // Adding a chromatic neighbor outside the monster's range that breaks any single octave fit
            val outOfSpan = MsmPitchConverter.convertTrack(
                monsterId = monster.id.toInt(),
                midiPitches = listOf(0, 127)
            )
            assertFalse("${monster.name} must reject unplayable extreme pitches", outOfSpan.success)
        }
    }

    @Test
    fun percussionPreservesDistinctHitIdentityAndRejectsUnrepresentableDrumNotes() {
        val shellbeat = MonsterMapping.getMonsterByName("Shellbeat")!!
        // Kick (36), Acoustic Snare (38), Closed Hi-Hat (42), Crash Cymbal 1 (49)
        val percResult = MsmPitchConverter.convertTrack(
            monsterId = shellbeat.id.toInt(),
            midiPitches = listOf(36, 38, 42, 49)
        )
        assertTrue("Standard GM percussion hits (35..87) must convert cleanly", percResult.success)
        assertEquals(0, percResult.octaveShift)
        assertEquals(listOf(59, 61, 65, 70), percResult.convertedNotes.map { it.storedPitch })
        assertEquals(listOf(28, 33, 44, 53), percResult.convertedNotes.map { it.msmNoteValue })
        assertEquals(4, percResult.convertedNotes.map { it.msmNoteValue }.toSet().size)

        // Non-GM / unrepresentable notes (e.g. 20, 30, 95) cannot be faithfully represented and must be rejected
        val invalidPerc = MsmPitchConverter.convertTrack(
            monsterId = shellbeat.id.toInt(),
            midiPitches = listOf(36, 20, 95)
        )
        assertFalse("Unrepresentable drum notes outside 35..87 must fail rather than flattening to C4", invalidPerc.success)
        assertEquals(listOf(20, 95), invalidPerc.failedNotes)

        val whisp = MonsterMapping.getMonsterByName("Whisp")!!
        val whispResult = MsmPitchConverter.convertTrack(
            monsterId = whisp.id.toInt(),
            midiPitches = listOf(60, 62, 64)
        )
        assertFalse("Unverified monster must not invent a Bb3..C6 fallback range", whispResult.success)
    }
}
