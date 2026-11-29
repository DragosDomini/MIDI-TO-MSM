package com.cyndyrfyrestudios.msmcmt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

class MonsterAssignmentTest {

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
    fun channel10PercussionIsSeparatedFromMelodicTracksAndMatchedToDrums() {
        val midiBytes = buildFormat1Midi(
            ticksPerBeat = 480,
            tracks = listOf(
                MidiSpecTrack("Piano Part", channel = 0, program = 0, pitches = listOf(48, 52, 55, 60)),
                MidiSpecTrack("Bass Part", channel = 1, program = 33, pitches = listOf(36, 40, 43, 48)),
                MidiSpecTrack("Strings Part", channel = 2, program = 42, pitches = listOf(48, 55, 60, 67)),
                MidiSpecTrack("Drum Kit", channel = 9, program = 0, pitches = listOf(36, 38, 42, 49))
            )
        )

        val parsed = MidiReader.read(midiBytes)
        assertEquals(4, parsed.tracks.size)

        val pianoTrack = parsed.tracks[0]
        val bassTrack = parsed.tracks[1]
        val stringsTrack = parsed.tracks[2]
        val drumTrack = parsed.tracks[3]

        assertFalse(MonsterMapping.isPercussionTrack(pianoTrack))
        assertFalse(MonsterMapping.isPercussionTrack(bassTrack))
        assertFalse(MonsterMapping.isPercussionTrack(stringsTrack))
        assertTrue(MonsterMapping.isPercussionTrack(drumTrack))

        val used = mutableSetOf<String>()
        val pianoTop = MonsterMapping.rankForTrack(pianoTrack, alreadyAssignedMonsterIds = used).first()
        used.add(pianoTop.monster.id)

        val bassTop = MonsterMapping.rankForTrack(bassTrack, alreadyAssignedMonsterIds = used).first()
        used.add(bassTop.monster.id)

        val stringsTop = MonsterMapping.rankForTrack(stringsTrack, alreadyAssignedMonsterIds = used).first()
        used.add(stringsTop.monster.id)

        val drumTop = MonsterMapping.rankForTrack(drumTrack, alreadyAssignedMonsterIds = used).first()

        assertEquals("piano", pianoTop.monster.instrumentFamily)
        assertTrue(bassTop.monster.instrumentFamily in setOf("bass", "brass"))
        assertEquals("strings", stringsTop.monster.instrumentFamily)
        assertEquals(MonsterRole.PERCUSSION, drumTop.monster.role)
        assertEquals(CompatibilityStatus.PERCUSSION_MATCH, drumTop.status)

        // Check Thumpies (pitched percussion) is NOT marked compatible for unpitched Ch10 drum kits
        val thumpies = MonsterMapping.getMonsterByName("Thumpies")!!
        val thumpiesOnDrums = MonsterMapping.analyzeForTrack(thumpies, drumTrack)
        assertEquals(CompatibilityStatus.INCOMPATIBLE, thumpiesOnDrums.status)
        assertFalse(thumpiesOnDrums.accommodatesEntireTrack)

        // Cross-role rejections
        val melodicOnDrums = MonsterMapping.analyzeForTrack(pianoTop.monster, drumTrack)
        assertEquals(CompatibilityStatus.INCOMPATIBLE, melodicOnDrums.status)
        assertFalse(melodicOnDrums.accommodatesEntireTrack)

        val drumOnMelodic = MonsterMapping.analyzeForTrack(drumTop.monster, pianoTrack)
        assertEquals(CompatibilityStatus.INCOMPATIBLE, drumOnMelodic.status)
        assertFalse(drumOnMelodic.accommodatesEntireTrack)
    }

    @Test
    fun bankMsbAndLsbAreNotConfusedAndTrackNameIsStrictlySupplementary() {
        // Bank MSB = 0, Bank LSB = 7, program = 1 (Bright Acoustic Piano) must NOT mimic Bank MSB 7 (Punkleton)
        // and Bank LSB = 120 must NOT trigger percussion bank 120.
        val trackLsb7 = MidiTrackData(
            name = "Mammott", // deliberately misleading monster name!
            program = 42,     // Cello (strings)
            bank = (0 shl 7) or 7,
            volume = 1f,
            posX = null,
            posY = null,
            flip = null,
            muted = 0,
            notes = listOf(48, 52, 55, 60).mapIndexed { i, p -> MidiNote(p, i * 480L, (i + 1) * 480L) },
            channel = 0,
            isPercussion = false
        )
        assertEquals(0, trackLsb7.bankMsb)
        assertEquals(7, trackLsb7.bankLsb)
        assertFalse(MonsterMapping.isPercussionTrack(trackLsb7))

        val topForMisnamedCello = MonsterMapping.rankForTrack(trackLsb7).first()
        assertEquals(
            "Actual GM Cello (prog 42) must beat misleading track name 'Mammott'",
            "strings",
            topForMisnamedCello.monster.instrumentFamily
        )

        val trackLsb120 = trackLsb7.copy(
            name = "Grand Piano",
            program = 0,
            bank = (0 shl 7) or 120
        )
        assertFalse("Bank LSB 120 with MSB 0 is not GM percussion bank MSB 120", MonsterMapping.isPercussionTrack(trackLsb120))
        assertEquals("piano", MonsterMapping.rankForTrack(trackLsb120).first().monster.instrumentFamily)
    }

    @Test
    fun diversityDoesNotForceUnsuitableMonstersAndEveryRecommendationIsExportable() {
        // Two identical Brass (Tuba, program 58) tracks in range 34..60 where Mammott is the only brass monster.
        // Diversity must allow repeating Mammott rather than picking an unrelated Synth/Vocal monster.
        val brassTrack1 = MidiTrackData(
            name = "Tuba 1",
            program = 58,
            bank = 0,
            volume = 1f,
            posX = null,
            posY = null,
            flip = null,
            muted = 0,
            notes = listOf(36, 40, 43, 48).mapIndexed { i, p -> MidiNote(p, i * 480L, (i + 1) * 480L) }
        )
        val brassTrack2 = brassTrack1.copy(name = "Tuba 2")

        val firstPick = MonsterMapping.rankForTrack(brassTrack1).first()
        assertEquals("Mammott", firstPick.monster.name)

        val secondPick = MonsterMapping.rankForTrack(
            brassTrack2,
            alreadyAssignedMonsterIds = setOf(firstPick.monster.id)
        ).first()
        assertEquals(
            "Mammott must repeat when it is the only suitable brass instrument",
            "Mammott",
            secondPick.monster.name
        )

        // Meanwhile, when a second suitable monster in the SAME family exists (e.g. Quibble + Rare Quibble for GM Prog 0 Piano),
        // diversity gently picks Rare Quibble for track 2 without leaving the piano family.
        val piano1 = brassTrack1.copy(name = "Piano RH", program = 0, notes = listOf(48, 52, 55, 60).mapIndexed { i, p -> MidiNote(p, i * 480L, (i + 1) * 480L) })
        val piano2 = piano1.copy(name = "Piano LH")
        val p1 = MonsterMapping.rankForTrack(piano1).first()
        val p2 = MonsterMapping.rankForTrack(piano2, alreadyAssignedMonsterIds = setOf(p1.monster.id)).first()
        assertEquals("piano", p1.monster.instrumentFamily)
        assertEquals("piano", p2.monster.instrumentFamily)
        assertNotEquals(p1.monster.id, p2.monster.id)

        // An unplayable 5-octave track (24..84) must return ZERO recommendations (never recommend non-exportable partial fits)
        val unplayableTrack = piano1.copy(
            name = "Impossible Span",
            notes = listOf(24, 48, 72, 84).mapIndexed { i, p -> MidiNote(p, i * 480L, (i + 1) * 480L) }
        )
        val recs = MonsterMapping.rankForTrack(unplayableTrack)
        assertTrue("No unexportable partial monster may be recommended", recs.isEmpty())
    }

    @Test
    fun partialMelodicMatchIsNeverApprovedEvenWhenOver70PercentFits() {
        val dandidoo = MonsterMapping.getMonsterByName("Dandidoo")!!
        val track = MidiTrackData(
            name = "Lead Flute",
            program = 73,
            bank = 0,
            volume = 1f,
            posX = null,
            posY = null,
            flip = null,
            muted = 0,
            notes = listOf(60, 62, 64, 65, 67, 69, 71, 72, 60, 84).mapIndexed { i, pitch ->
                MidiNote(pitch, i * 480L, (i + 1) * 480L)
            }
        )

        val result = MonsterMapping.analyzeForTrack(dandidoo, track)
        assertEquals(CompatibilityStatus.PARTIAL_MATCH, result.status)
        assertEquals(9, result.compatibleNotes)
        assertEquals(1, result.incompatibleNotes)
        assertFalse(
            "90% partial compatibility must not be approved under consistent octave-shift rule",
            result.accommodatesEntireTrack
        )
        assertNotEquals(CompatibilityStatus.FULL_MATCH, result.status)
    }

    // --- Test MIDI binary builder ---

    private data class MidiSpecTrack(
        val name: String,
        val channel: Int,
        val program: Int,
        val pitches: List<Int>
    )

    private fun buildFormat1Midi(ticksPerBeat: Int, tracks: List<MidiSpecTrack>): ByteArray {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)

        out.writeBytes("MThd")
        out.writeInt(6)
        out.writeShort(1)
        out.writeShort(tracks.size)
        out.writeShort(ticksPerBeat)

        tracks.forEach { spec ->
            val trackBuf = ByteArrayOutputStream()
            val nameBytes = spec.name.toByteArray(Charsets.UTF_8)
            trackBuf.write(0x00)
            trackBuf.write(0xFF)
            trackBuf.write(0x03)
            writeVarLen(trackBuf, nameBytes.size)
            trackBuf.write(nameBytes)

            trackBuf.write(0x00)
            trackBuf.write(0xC0 or (spec.channel and 0x0F))
            trackBuf.write(spec.program and 0x7F)

            spec.pitches.forEach { pitch ->
                trackBuf.write(0x00)
                trackBuf.write(0x90 or (spec.channel and 0x0F))
                trackBuf.write(pitch and 0x7F)
                trackBuf.write(100)

                writeVarLen(trackBuf, ticksPerBeat)
                trackBuf.write(0x80 or (spec.channel and 0x0F))
                trackBuf.write(pitch and 0x7F)
                trackBuf.write(0)
            }

            trackBuf.write(0x00)
            trackBuf.write(0xFF)
            trackBuf.write(0x2F)
            trackBuf.write(0x00)

            val trackBytes = trackBuf.toByteArray()
            out.writeBytes("MTrk")
            out.writeInt(trackBytes.size)
            out.write(trackBytes)
        }

        out.flush()
        return baos.toByteArray()
    }

    private fun writeVarLen(out: ByteArrayOutputStream, value: Int) {
        var buffer = value and 0x7F
        var v = value shr 7
        while (v > 0) {
            buffer = (buffer shl 8) or ((v and 0x7F) or 0x80)
            v = v shr 7
        }
        while (true) {
            out.write(buffer and 0xFF)
            if ((buffer and 0x80) != 0) {
                buffer = buffer shr 8
            } else {
                break
            }
        }
    }
}
