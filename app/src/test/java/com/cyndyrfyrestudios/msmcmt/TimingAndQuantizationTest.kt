package com.cyndyrfyrestudios.msmcmt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class TimingAndQuantizationTest {

    // --------------------------------------------------
    // MINIMAL BINARY MIDI BUILDER FOR TESTS
    // --------------------------------------------------

    private fun buildMidiBytes(
        format: Int,
        ticksPerBeat: Int,
        tracks: List<List<Pair<Long, ByteArray>>>
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)

        // Header MThd
        data.writeBytes("MThd")
        data.writeInt(6)
        data.writeShort(format)
        data.writeShort(tracks.size)
        data.writeShort(ticksPerBeat)

        for (events in tracks) {
            val trackBuf = ByteArrayOutputStream()
            var prevTick = 0L
            for ((absTick, payload) in events.sortedBy { it.first }) {
                val delta = (absTick - prevTick).coerceAtLeast(0L)
                prevTick = absTick
                writeVarLen(trackBuf, delta)
                trackBuf.write(payload)
            }
            // End of Track meta event
            writeVarLen(trackBuf, 0L)
            trackBuf.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))

            val trackBytes = trackBuf.toByteArray()
            data.writeBytes("MTrk")
            data.writeInt(trackBytes.size)
            data.write(trackBytes)
        }

        return out.toByteArray()
    }

    private fun writeVarLen(out: ByteArrayOutputStream, value: Long) {
        var buffer = value and 0x7FL
        var v = value ushr 7
        while (v > 0L) {
            buffer = buffer shl 8
            buffer = buffer or ((v and 0x7FL) or 0x80L)
            v = v ushr 7
        }
        while (true) {
            out.write((buffer and 0xFFL).toInt())
            if ((buffer and 0x80L) != 0L) {
                buffer = buffer ushr 8
            } else {
                break
            }
        }
    }

    private fun setTempoEvent(micros: Int): ByteArray = byteArrayOf(
        0xFF.toByte(),
        0x51,
        0x03,
        ((micros ushr 16) and 0xFF).toByte(),
        ((micros ushr 8) and 0xFF).toByte(),
        (micros and 0xFF).toByte()
    )

    private fun timeSigEvent(num: Int, denomPower: Int): ByteArray = byteArrayOf(
        0xFF.toByte(),
        0x58,
        0x04,
        num.toByte(),
        denomPower.toByte(),
        24,
        8
    )

    private fun noteOn(channel: Int, pitch: Int, vel: Int = 100): ByteArray = byteArrayOf(
        (0x90 or (channel and 0x0F)).toByte(),
        pitch.toByte(),
        vel.toByte()
    )

    private fun noteOff(channel: Int, pitch: Int): ByteArray = byteArrayOf(
        (0x80 or (channel and 0x0F)).toByte(),
        pitch.toByte(),
        0x00
    )

    private fun cc(channel: Int, controller: Int, value: Int): ByteArray = byteArrayOf(
        (0xB0 or (channel and 0x0F)).toByte(),
        controller.toByte(),
        value.toByte()
    )

    private fun programChange(channel: Int, program: Int): ByteArray = byteArrayOf(
        (0xC0 or (channel and 0x0F)).toByte(),
        program.toByte()
    )

    // --------------------------------------------------
    // 1. RESOLUTIONS & ZERO CUMULATIVE DRIFT
    // --------------------------------------------------

    @Test
    fun noteResolutionsProduceAccurateGridPositionsAcross8_16_32() {
        val ppq = 480
        // Beat 1.0 (480 ticks) + Beat 1.125 (540 ticks)
        assertEquals(2L, MidiQuantizer.quantizeTick(480L, ppq, 8, 120))
        assertEquals(4L, MidiQuantizer.quantizeTick(480L, ppq, 16, 120))
        assertEquals(8L, MidiQuantizer.quantizeTick(480L, ppq, 32, 120))

        // 1/32 grid step at PPQ=480 is 60 ticks; 540 ticks = step 9
        assertEquals(9L, MidiQuantizer.quantizeTick(540L, ppq, 32, 120))
    }

    @Test
    fun nonDivisiblePpqLongSongHasZeroCumulativeDrift() {
        // PPQ=100 at 1/32 -> exact step is 12.5 ticks. Old int(12.5)->12 or round(12.5)->13 drifted 38+ steps by beat 125!
        val ppq100 = 100
        // 1000 beats at PPQ=100 = 100,000 ticks = 8,000 exact 1/32 steps
        assertEquals(8_000L, MidiQuantizer.quantizeTick(100_000L, ppq100, 32, 120))

        // PPQ=250 at 1/32 -> exact step is 31.25 ticks; 1000 bars (4000 beats = 1,000,000 ticks) = 32,000 exact 1/32 steps
        val ppq250 = 250
        assertEquals(32_000L, MidiQuantizer.quantizeTick(1_000_000L, ppq250, 32, 120))

        // Odd PPQ=441 (non-power-of-two): 4000 beats = 1,764,000 ticks -> exact 16,000 1/16 steps
        assertEquals(16_000L, MidiQuantizer.quantizeTick(1_764_000L, 441, 16, 120))
    }

    // --------------------------------------------------
    // 2. BOUNDARY CROSSINGS, ULTRA-SHORT NOTES, OVERLAP RESOLUTION
    // --------------------------------------------------

    @Test
    fun legatoBoundaryNotesHaveZeroGapAndZeroOverlap() {
        val ppq = 480
        // 1/8 step = 240 ticks.
        // Note A: 130 -> 580 (old independent dur=450 -> round(1.875)=2 -> [1..3), overlapping B!)
        // Note B: 580 -> 830
        val notes = listOf(
            MidiNote(60, 130L, 580L),
            MidiNote(60, 580L, 830L)
        )
        val result = MidiQuantizer.quantizeTrackNotes(
            notes = notes,
            msmNotes = listOf(32, 32),
            writtenPitches = listOf(60, 60),
            ticksPerBeat = ppq,
            minimumNote = 8,
            targetTempoBpm = 120
        )

        assertEquals(2, result.notes.size)
        val first = result.notes[0]
        val second = result.notes[1]
        assertEquals(1L, first.time)
        assertEquals(1L, first.length) // ends at step 2 = q(580)
        assertEquals(2L, second.time)
        assertEquals(1L, second.length) // q(830)=3 -> ends at 3
        assertEquals(0, result.truncatedOverlaps)
    }

    @Test
    fun ultraShortNotesNeverDropAndSamePitchCollisionsResolveCleanly() {
        val ppq = 480
        // 1/8 step = 240 ticks
        val notes = listOf(
            // Held long note on pitch 60 spanning [0..960] -> [0..4)
            MidiNote(60, 0L, 960L),
            // Retriggered note on same pitch 60 at 480..720 -> [2..3), must truncate first note to [0..2)!
            MidiNote(60, 480L, 720L),
            // Two ultra-short notes at ticks 960..975 and 990..1010 (both snap to qStart=4, clamped -> merged unison [4..5))
            MidiNote(60, 960L, 975L),
            MidiNote(60, 990L, 1010L),
            // Simultaneous polyphonic note on different pitch 64 spanning [0..960] -> stays full length 4!
            MidiNote(64, 0L, 960L)
        )
        val result = MidiQuantizer.quantizeTrackNotes(
            notes = notes,
            msmNotes = listOf(32, 32, 32, 32, 40),
            writtenPitches = listOf(60, 60, 60, 60, 64),
            ticksPerBeat = ppq,
            minimumNote = 8,
            targetTempoBpm = 120
        )

        val pitch60 = result.notes.filter { it.msmNote == 32 }
        val pitch64 = result.notes.filter { it.msmNote == 40 }

        assertEquals(3, pitch60.size)
        assertEquals(0L to 2L, pitch60[0].time to pitch60[0].length) // truncated from 4 -> 2 cleanly
        assertEquals(2L to 1L, pitch60[1].time to pitch60[1].length) // retrigger preserved
        assertEquals(4L to 1L, pitch60[2].time to pitch60[2].length) // merged ultra-short unison, length >= 1

        assertEquals(1, pitch64.size)
        assertEquals(0L to 4L, pitch64[0].time to pitch64[0].length) // polyphony unaffected

        assertEquals(1, result.truncatedOverlaps)
        assertEquals(1, result.dedupedUnisons)
        assertTrue(result.clampedShortNotes >= 2)
    }

    // --------------------------------------------------
    // 3. GLOBAL MULTI-TRACK TEMPO MAP & REAL-TIME PROJECTION
    // --------------------------------------------------

    @Test
    fun midiReaderCollectsMultiTrackTempoMapWeightDominantAndIgnoresTrailingMarker() {
        // Track 0: tempo 60 BPM (1_000_000 us) at tick 0 -> beats 0..4 take 4.0 seconds
        //          trailing tempo 200 BPM (300_000 us) at tick 4000 AFTER all notes end -> ignored!
        // Track 1: tempo 120 BPM (500_000 us) at tick 1920 -> beats 4..8 take 2.0 seconds + note events
        val ppq = 480
        val midiBytes = buildMidiBytes(
            format = 1,
            ticksPerBeat = ppq,
            tracks = listOf(
                listOf(
                    0L to timeSigEvent(4, 2),
                    0L to setTempoEvent(1_000_000), // 60 BPM
                    4000L to setTempoEvent(300_000) // trailing marker after last note (3840)
                ),
                listOf(
                    0L to programChange(0, 0),
                    0L to noteOn(0, 60),
                    1920L to noteOff(0, 60),
                    1920L to setTempoEvent(500_000), // 120 BPM from beat 4 onward (put on track 1 deliberately!)
                    1920L to noteOn(0, 62),
                    3840L to noteOff(0, 62)
                )
            )
        )

        val parsed = MidiReader.read(midiBytes)
        assertEquals(60, parsed.initialTempo)
        // 4s at 60 BPM vs 2s at 120 BPM -> dominant duration is 60 BPM!
        assertEquals(60, parsed.tempo)
        assertTrue(parsed.hasTempoChanges)
        assertEquals(listOf(60, 120), parsed.tempoChanges.map { it.bpm })

        // Verify quantization maps tick 3840 (4.0s + 2.0s = 6.0s real time) onto target 60 BPM 1/8 grid:
        // At 60 BPM, 1 beat = 1.0s, 1/8 note = 0.5s -> 6.0s = step 12 (instead of unweighted beat 8 = step 16!)
        val note1 = parsed.tracks[0].notes[0]
        val note2 = parsed.tracks[0].notes[1]
        val q = MidiQuantizer.quantizeTrackNotes(
            notes = listOf(note1, note2),
            msmNotes = listOf(32, 36),
            writtenPitches = listOf(60, 62),
            ticksPerBeat = ppq,
            minimumNote = 8,
            targetTempoBpm = parsed.tempo,
            tempoChanges = parsed.tempoChanges,
            hasTempoChanges = parsed.hasTempoChanges
        )
        assertEquals(0L to 8L, q.notes[0].time to q.notes[0].length) // 4.0s = 8 eighth-steps at 60 BPM
        assertEquals(8L to 4L, q.notes[1].time to q.notes[1].length) // 2.0s = 4 eighth-steps at 60 BPM
    }

    // --------------------------------------------------
    // 4. SUSTAIN PEDAL (CC 64) PER-CHANNEL HANDLING
    // --------------------------------------------------

    @Test
    fun sustainPedalHoldsReleasedNotesPerChannelReattacksCleanlyAndFlushesAtEndOfTrack() {
        val ppq = 480
        // Track 0 has Channel 0 and Channel 1 testing full CC64 matrix:
        // - tick 0: CC64=127 (pedal down ch0), NoteOn ch0 C4(60) & E4(64)
        // - tick 240: NoteOff ch0 C4 & E4 (both released while pedal down -> must keep sounding!)
        // - tick 240: NoteOn ch1 G4(67) + NoteOff ch1 G4 at 480 (ch1 has pedal UP -> must NOT be sustained by ch0!)
        // - tick 480: NoteOn ch0 C4 (re-attack while still sustained! -> damps first C4 at 480, opens new C4 at 480)
        //             NoteOn ch0 F4(65) (finger still held past pedal up!)
        // - tick 720: NoteOff ch0 C4 (second C4 now moves to sustained)
        // - tick 960: CC64=0 (pedal up ch0! Releases E4 & second C4 at 960; F4 stays held until its NoteOff!)
        // - tick 1200: NoteOff ch0 F4 -> F4 closes at 1200
        // - tick 1440: CC64=100 (pedal down ch0), NoteOn ch0 A4(69), NoteOff A4 at 1600, EOT event at 1920 -> A4 extends to 1920!
        val events = listOf(
            0L to programChange(0, 0),
            0L to programChange(1, 40),
            0L to cc(0, 64, 127),
            0L to noteOn(0, 60),
            0L to noteOn(0, 64),
            240L to noteOff(0, 60),
            240L to noteOff(0, 64),
            240L to noteOn(1, 67),
            480L to noteOff(1, 67),
            480L to noteOn(0, 60),
            480L to noteOn(0, 65),
            720L to noteOff(0, 60),
            960L to cc(0, 64, 0),
            1200L to noteOff(0, 65),
            1440L to cc(0, 64, 100),
            1440L to noteOn(0, 69),
            1600L to noteOff(0, 69),
            1920L to cc(0, 7, 100) // advances lastTick to 1920 while sustain is still down
        )

        val midiBytes = buildMidiBytes(
            format = 1,
            ticksPerBeat = ppq,
            tracks = listOf(events)
        )

        val parsed = MidiReader.read(midiBytes)
        val ch0Track = parsed.tracks.first { it.channel == 0 }
        val ch1Track = parsed.tracks.first { it.channel == 1 }

        // Channel 1 must be totally unaffected by Channel 0 pedal
        assertEquals(listOf(MidiNote(67, 240L, 480L)), ch1Track.notes)

        // Channel 0 expected exact notes:
        val c4Notes = ch0Track.notes.filter { it.pitch == 60 }
        val e4Notes = ch0Track.notes.filter { it.pitch == 64 }
        val f4Notes = ch0Track.notes.filter { it.pitch == 65 }
        val a4Notes = ch0Track.notes.filter { it.pitch == 69 }

        // First C4 damped by re-attack at 480; second C4 held by pedal until 960
        assertEquals(
            listOf(MidiNote(60, 0L, 480L), MidiNote(60, 480L, 960L)),
            c4Notes
        )
        // E4 released at 240, held by pedal until 960
        assertEquals(listOf(MidiNote(64, 0L, 960L)), e4Notes)
        // F4 finger still down across pedal-up at 960, ends at its own NoteOff 1200
        assertEquals(listOf(MidiNote(65, 480L, 1200L)), f4Notes)
        // A4 sustained until End of Track (lastTick = 1920)
        assertEquals(listOf(MidiNote(69, 1440L, 1920L)), a4Notes)
        assertFalse(parsed.hasTempoChanges)
    }

    @Test
    fun crossTrackSustainPedalAppliesPerChannelWithoutAffectingOtherChannels() {
        val ppq = 480
        // Track A (index 0): sends CC64 pedal control events (and extends song end via tick 2400).
        // Track B (index 1): plays Program/Bank-configured notes across channels 0, 1, and 2.
        val trackA = listOf(
            0L to cc(0, 64, 127),       // Ch 0 pedal DOWN at 0
            960L to cc(0, 64, 0),       // Ch 0 pedal UP at 960
            1080L to cc(1, 64, 127),    // Ch 1 pedal DOWN at 1080 (while Ch 0 pedal stays UP)
            1680L to cc(1, 64, 0),      // Ch 1 pedal UP at 1680
            1800L to cc(2, 64, 127),    // Ch 2 pedal DOWN at 1800 and stays down until EOT (2400)
            2400L to cc(2, 7, 100)      // Advances global songLastTick to 2400 on Track A
        )

        val expectedBankCh0 = (2 shl 7) or 5
        val trackB = listOf(
            // Ch 0: Violin (program 40), bank MSB=2 / LSB=5, simultaneous C4(60) & E4(64)
            0L to cc(0, 0, 2),
            0L to cc(0, 32, 5),
            0L to programChange(0, 40),
            120L to noteOn(0, 60),
            120L to noteOn(0, 64),
            480L to noteOff(0, 60),
            480L to noteOff(0, 64),
            // Switch Ch 0 program mid-sustain: already-sounding sustained notes must keep program 40 & bank!
            600L to programChange(0, 50),

            // Ch 1: unrelated channel while Ch 0 pedal is DOWN and Ch 1 pedal is UP
            240L to programChange(1, 0),
            240L to noteOn(1, 67),
            480L to noteOff(1, 67),

            // Ch 1 sustained from Track A while Ch 0 pedal is UP
            1200L to noteOn(1, 69),
            1440L to noteOff(1, 69),
            1200L to noteOn(0, 72),     // Ch 0 has pedal UP & program 50 -> must end at 1440
            1440L to noteOff(0, 72),

            // Ch 2: cross-track re-attack + EOT flush on Track A's tick 2400
            1800L to programChange(2, 24),
            1820L to noteOn(2, 62),
            1920L to noteOff(2, 62),    // released under Track A pedal down -> sustained
            2040L to noteOn(2, 62),     // re-attack damps first note at 2040
            2160L to noteOff(2, 62)     // released under Track A pedal still down -> flushes at global EOT 2400
        )

        val midiBytes = buildMidiBytes(
            format = 1,
            ticksPerBeat = ppq,
            tracks = listOf(trackA, trackB)
        )

        val parsed = MidiReader.read(midiBytes)

        // Track B Ch 0 original program 40 & bank preserved; simultaneous C4 & E4 end strictly at Track A pedal-up (960)
        val ch0Prog40 = parsed.tracks.first { it.channel == 0 && it.program == 40 }
        assertEquals(expectedBankCh0, ch0Prog40.bank)
        assertEquals(
            listOf(
                MidiNote(60, 120L, 960L),
                MidiNote(64, 120L, 960L)
            ),
            ch0Prog40.notes
        )

        // Track B Ch 0 later note (after Ch 0 pedal up) ends at its own NoteOff 1440 under program 50
        val ch0Prog50 = parsed.tracks.first { it.channel == 0 && it.program == 50 }
        assertEquals(listOf(MidiNote(72, 1200L, 1440L)), ch0Prog50.notes)

        // Channel 1 remains independent of Channel 0: G4(67) ends at 480; A4(69) ends at Track A Ch 1 pedal-up 1680
        val ch1Track = parsed.tracks.first { it.channel == 1 }
        assertEquals(
            listOf(
                MidiNote(67, 240L, 480L),
                MidiNote(69, 1200L, 1680L)
            ),
            ch1Track.notes
        )

        // Channel 2 cross-track re-attack damps first D4 at 2040 and flushes sustained re-attack at global EOT 2400
        val ch2Track = parsed.tracks.first { it.channel == 2 }
        assertEquals(
            listOf(
                MidiNote(62, 1820L, 2040L),
                MidiNote(62, 2040L, 2400L)
            ),
            ch2Track.notes
        )
    }

    // --------------------------------------------------
    // 5. EXPORT STATUS & WARNING PRESERVATION
    // --------------------------------------------------

    @Test
    fun exportStatusFormatterPreservesAndDeduplicatesWarningsAfterSave() {
        val cleanSaved = MainActivity.formatExportStatusMessage(
            minimumNote = 16,
            warnings = emptyList(),
            saved = true
        )
        assertEquals("MSM exported successfully (1/16).", cleanSaved)
        assertFalse(cleanSaved.contains("Warnings:"))

        val warnings = listOf(
            "Part 1 clipped 2 notes into range.",
            " Part 1 clipped 2 notes into range. ",
            "",
            "Song has tempo changes (normalized to 120 BPM)."
        )

        val readyStatus = MainActivity.formatExportStatusMessage(
            minimumNote = 16,
            warnings = warnings,
            saved = false
        )
        assertTrue(readyStatus.startsWith("MSM composition ready (1/16)."))

        val savedStatus = MainActivity.formatExportStatusMessage(
            minimumNote = 16,
            warnings = warnings,
            saved = true
        )
        assertTrue(savedStatus.startsWith("MSM exported successfully (1/16)."))
        assertTrue(savedStatus.contains("Warnings:"))
        assertEquals(
            1,
            Regex("Part 1 clipped 2 notes into range\\.").findAll(savedStatus).count()
        )
        assertEquals(
            1,
            Regex("Song has tempo changes \\(normalized to 120 BPM\\)\\.").findAll(savedStatus).count()
        )
        assertFalse(savedStatus.lowercase().contains("failed"))
        assertFalse(savedStatus.lowercase().contains("error"))
    }
}
