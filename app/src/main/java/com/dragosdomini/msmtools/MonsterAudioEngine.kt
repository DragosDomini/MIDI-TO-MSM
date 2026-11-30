package com.cyndyrfyrestudios.msmcmt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import kotlin.math.abs
import kotlin.math.pow

/**
 * Original studio sample-based audio engine supporting:
 * - Individual part & voice previews
 * - Synchronized multi-part ensemble playback
 * - Seamless loop cycling
 * - Independent per-part volume controls, muting, and soloing
 * - Built-in metronome and original UI interaction sounds
 *
 * Uses the project's original synthesized sound libraries in assets/audio/sfx/
 * and original instrument portraits in assets/images/portraits/.
 */
object MonsterAudioEngine {

    private const val TAG = "MonsterAudioEngine"
    private const val VOICE_LIBRARY_DIR = "audio/sfx/Monsters/Singing"
    private const val VOICE_LIBRARY_FALLBACK_DIR = "audio/sfx/Monsters"
    private const val STUDIO_SFX_DIR = "audio/sfx/Studio"
    private const val PORTRAITS_DIR = "images/portraits"

    // Canonical 1:1 mapping of all 67 composer slots in mdata.json to their asset code
    val monsterCodeMap = mapOf(
        "32" to "s01",       // Punkleton
        "33" to "s02",       // Yool
        "34" to "s03",       // Schmoochle
        "49" to "s04",       // Blabbit
        "52" to "s05",       // Hoola
        "200" to "a",        // Tweedle
        "201" to "b",        // Potbelly
        "202" to "c",        // Noggin
        "203" to "d",        // Toe Jammer
        "204" to "e",        // Mammott
        "205" to "ab",       // Dandidoo
        "206" to "ac",       // Cybop
        "207" to "ad",       // Quibble
        "208" to "ae",       // Pango
        "209" to "bc",       // Shrubb
        "210" to "bd",       // Oaktopus
        "211" to "be",       // Furcorn
        "212" to "cd",       // Fwog
        "213" to "ce",       // Drumpler
        "214" to "de",       // Maw
        "215" to "abc",      // Reedling
        "216" to "abd",      // Spunge
        "217" to "abe",      // Thumpies
        "218" to "acd",      // Scups
        "219" to "ace",      // PomPom
        "220" to "ade",      // Congle
        "221" to "bcd",      // Pummel
        "222" to "bce",      // Clamble
        "223" to "bde",      // Bowgart
        "224" to "cde",      // T-Rox
        "225" to "abcd",     // Shellbeat
        "226" to "abce",     // Quarrister
        "227" to "abde",     // Deedge
        "228" to "acde",     // Riff
        "229" to "bcde",     // Entbrat
        "250" to "q",        // Dipsters
        "251" to "abc_rare", // Rare Reedling
        "252" to "abcd_rare",// Rare Shellbeat
        "253" to "abde_rare",// Rare Deedge
        "254" to "abe_rare", // Rare Thumpies
        "255" to "acd_rare", // Rare Scups
        "256" to "acde_rare",// Rare Riff
        "257" to "ad_rare",  // Rare Quibble
        "258" to "ade_rare", // Rare Congle
        "259" to "ae_rare",  // Rare Pango
        "260" to "bc_rare",  // Rare Shrubb
        "261" to "bcd_rare", // Rare Pummel
        "262" to "bce_rare", // Rare Clamble
        "263" to "bde_rare", // Rare Bowgart
        "264" to "c_rare",   // Rare Noggin
        "265" to "cde_rare", // Rare T-Rox
        "266" to "ce_rare",  // Rare Drumpler
        "267" to "g",        // Ghazt
        "268" to "j",        // Grumpyre
        "269" to "k",        // Reebro
        "270" to "l",        // Jeeode
        "271" to "m",        // Humbug
        "272" to "gj",       // Whisp
        "273" to "gk",       // Nebulob
        "274" to "gl",       // Sox
        "275" to "gm",       // Jellbilly
        "276" to "jk",       // Arackulele
        "277" to "jl",       // Boodoo
        "278" to "jm",       // Kazilleon
        "279" to "kl",       // Bellowfish
        "280" to "km",       // Dragong
        "281" to "lm"        // Fung Pray
    )

    // The 16 diatonic white keys on the Composer staff (written pitches 58..84)
    val staffWhiteKeys = listOf(
        59, 60, 62, 64, 65, 67, 69, 71,
        72, 74, 76, 77, 79, 81, 83, 84
    )

    data class SampleEntry(
        val assetFilename: String,
        val basePitch: Int,
        var soundId: Int = 0
    )

    data class MonsterAudioSet(
        val code: String,
        val isPercussion: Boolean,
        val samples: List<SampleEntry>
    )

    interface AuditionStateListener {
        fun onAuditionStarted(trackIndex: Int, monsterId: String)
        fun onAuditionStopped()
    }

    private var soundPool: SoundPool? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val activeStreams = mutableSetOf<Int>()
    private val activeStreamTrackIndex = mutableMapOf<Int, Int>()
    private val scheduledRunnables = mutableListOf<Runnable>()

    // Cache of loaded synthesized instrument sound sets & studio SFX
    private val loadedSoundSets = mutableMapOf<String, MonsterAudioSet>()
    private val soundIdToPath = mutableMapOf<Int, String>()
    private val pathPendingSound = mutableMapOf<String, Int>()

    // Mixer & transport state
    private val trackVolumes = mutableMapOf<Int, Float>()
    private val mutedTracks = mutableSetOf<Int>()
    private val soloTracks = mutableSetOf<Int>()
    private var masterVolume: Float = 1.0f
    private var metronomeVolume: Float = 0.6f
    private var loopEnabled: Boolean = false
    private var metronomeEnabled: Boolean = false
    private var uiSfxEnabled: Boolean = true

    private var currentTrackIndex: Int? = null
    private var currentMonsterId: String? = null
    private var isPlaying = false
    private var isEnsembleMode = false
    private var playbackSessionId = 0L
    private var stateListener: AuditionStateListener? = null

    fun setAuditionStateListener(listener: AuditionStateListener?) {
        stateListener = listener
    }

    fun isAuditioning(trackIndex: Int, monsterId: String): Boolean {
        return isPlaying && !isEnsembleMode && currentTrackIndex == trackIndex && currentMonsterId == monsterId
    }

    fun isAuditioningAny(): Boolean = isPlaying

    fun isPlayingEnsemble(): Boolean = isPlaying && isEnsembleMode

    fun getCurrentAuditionInfo(): Pair<Int, String>? {
        val t = currentTrackIndex
        val m = currentMonsterId
        return if (isPlaying && !isEnsembleMode && t != null && m != null) Pair(t, m) else null
    }

    // -----------------------------------------------------------------
    // MIXER & TRANSPORT CONTROLS (VOLUME, MUTE, SOLO, LOOP, METRONOME)
    // -----------------------------------------------------------------

    fun setMasterVolume(volume: Float) {
        masterVolume = volume.coerceIn(0f, 1f)
        refreshActiveStreamVolumes()
    }

    fun getMasterVolume(): Float = masterVolume

    fun setMetronomeVolume(volume: Float) {
        metronomeVolume = volume.coerceIn(0f, 1f)
    }

    fun getMetronomeVolume(): Float = metronomeVolume

    fun setTrackVolume(trackIndex: Int, volume: Float) {
        trackVolumes[trackIndex] = volume.coerceIn(0f, 1f)
        refreshActiveStreamVolumes()
    }

    fun getTrackVolume(trackIndex: Int): Float =
        trackVolumes[trackIndex] ?: 1.0f

    fun setTrackMuted(trackIndex: Int, muted: Boolean) {
        if (muted) mutedTracks.add(trackIndex) else mutedTracks.remove(trackIndex)
        refreshActiveStreamVolumes()
    }

    fun isTrackMuted(trackIndex: Int): Boolean = trackIndex in mutedTracks

    fun toggleMute(trackIndex: Int): Boolean {
        val next = trackIndex !in mutedTracks
        setTrackMuted(trackIndex, next)
        return next
    }

    fun setTrackSolo(trackIndex: Int, solo: Boolean) {
        if (solo) soloTracks.add(trackIndex) else soloTracks.remove(trackIndex)
        refreshActiveStreamVolumes()
    }

    fun isTrackSolo(trackIndex: Int): Boolean = trackIndex in soloTracks

    fun toggleSolo(trackIndex: Int): Boolean {
        val next = trackIndex !in soloTracks
        setTrackSolo(trackIndex, next)
        return next
    }

    fun isTrackAudible(trackIndex: Int): Boolean {
        if (trackIndex in mutedTracks) return false
        if (soloTracks.isNotEmpty() && trackIndex !in soloTracks) return false
        return true
    }

    fun getEffectiveTrackVolume(trackIndex: Int): Float {
        if (!isTrackAudible(trackIndex)) return 0f
        return (getTrackVolume(trackIndex) * masterVolume).coerceIn(0f, 1f)
    }

    fun setLoopEnabled(enabled: Boolean) {
        loopEnabled = enabled
    }

    fun isLoopEnabled(): Boolean = loopEnabled

    fun setMetronomeEnabled(enabled: Boolean) {
        metronomeEnabled = enabled
    }

    fun isMetronomeEnabled(): Boolean = metronomeEnabled

    fun setUiSfxEnabled(enabled: Boolean) {
        uiSfxEnabled = enabled
    }

    fun isUiSfxEnabled(): Boolean = uiSfxEnabled

    fun clearMuteAndSolo() {
        mutedTracks.clear()
        soloTracks.clear()
        refreshActiveStreamVolumes()
    }

    fun resetMixerState() {
        trackVolumes.clear()
        mutedTracks.clear()
        soloTracks.clear()
        masterVolume = 1.0f
        metronomeVolume = 0.6f
        loopEnabled = false
        metronomeEnabled = false
        uiSfxEnabled = true
        refreshActiveStreamVolumes()
    }

    private fun refreshActiveStreamVolumes() {
        val pool = soundPool ?: return
        activeStreamTrackIndex.forEach { (streamId, tIdx) ->
            val vol = if (isEnsembleMode) {
                getEffectiveTrackVolume(tIdx)
            } else {
                (getTrackVolume(tIdx) * masterVolume).coerceIn(0f, 1f)
            }
            try {
                pool.setVolume(streamId, vol, vol)
            } catch (_: Exception) {}
        }
    }

    // -----------------------------------------------------------------
    // ASSET RESOLUTION & PORTRAITS
    // -----------------------------------------------------------------

    fun getMonsterCode(monsterId: String): String? = monsterCodeMap[monsterId]

    fun getPortraitAssetPath(monsterId: String): String? {
        val code = getMonsterCode(monsterId) ?: return null
        return "$PORTRAITS_DIR/monster_portrait_square_${code.uppercase()}.png"
    }

    fun loadPortraitBitmap(context: Context, monsterId: String): Bitmap? {
        val path = getPortraitAssetPath(monsterId) ?: return null
        return try {
            context.assets.open(path).use { input ->
                BitmapFactory.decodeStream(input)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load portrait for monster $monsterId at $path: ${e.message}")
            null
        }
    }

    private fun ensureSoundPool(context: Context): SoundPool {
        if (soundPool == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            soundPool = SoundPool.Builder()
                .setMaxStreams(32)
                .setAudioAttributes(attrs)
                .build()
                .apply {
                    setOnLoadCompleteListener { _, sampleId, status ->
                        if (status == 0) {
                            Log.d(TAG, "SoundPool loaded sampleId $sampleId successfully")
                        } else {
                            Log.w(TAG, "SoundPool failed loading sampleId $sampleId, status=$status")
                        }
                    }
                }
        }
        return soundPool!!
    }

    private fun loadStudioSample(context: Context, filename: String): Int {
        val pool = ensureSoundPool(context)
        val assetPath = "$STUDIO_SFX_DIR/$filename"
        val existing = pathPendingSound[assetPath] ?: 0
        if (existing != 0) return existing

        return try {
            val cacheFile = File(context.cacheDir, "studio_$filename")
            if (!cacheFile.exists() || cacheFile.length() == 0L) {
                context.assets.open(assetPath).use { inStream ->
                    cacheFile.outputStream().use { outStream ->
                        inStream.copyTo(outStream)
                    }
                }
            }
            val sId = pool.load(cacheFile.absolutePath, 1)
            pathPendingSound[assetPath] = sId
            soundIdToPath[sId] = assetPath
            sId
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load studio SFX $assetPath: ${e.message}")
            0
        }
    }

    fun playUiTap(context: Context) {
        if (!uiSfxEnabled) return
        val sId = loadStudioSample(context, "ui_tap.ogg")
        if (sId != 0) {
            ensureSoundPool(context).play(sId, 0.55f * masterVolume, 0.55f * masterVolume, 0, 0, 1.0f)
        }
    }

    fun playUiConfirm(context: Context) {
        if (!uiSfxEnabled) return
        val sId = loadStudioSample(context, "ui_confirm.ogg")
        if (sId != 0) {
            ensureSoundPool(context).play(sId, 0.65f * masterVolume, 0.65f * masterVolume, 0, 0, 1.0f)
        }
    }

    fun playUiToggle(context: Context) {
        if (!uiSfxEnabled) return
        val sId = loadStudioSample(context, "ui_toggle.ogg")
        if (sId != 0) {
            ensureSoundPool(context).play(sId, 0.5f * masterVolume, 0.5f * masterVolume, 0, 0, 1.0f)
        }
    }

    /**
     * Indexes and preloads the original synthesized instrument samples for a monster slot.
     */
    private fun getOrIndexMonsterAudioSet(context: Context, monster: Monster): MonsterAudioSet? {
        val code = getMonsterCode(monster.id) ?: return null
        val existing = loadedSoundSets[code]
        if (existing != null) return existing

        val isPercussion = monster.isPercussion
        val pool = ensureSoundPool(context)

        val prefix = "11-${code}_monster_".lowercase()
        val candidateDirs = listOf(VOICE_LIBRARY_DIR, VOICE_LIBRARY_FALLBACK_DIR)
        var resolvedDir = VOICE_LIBRARY_DIR
        var matchingFiles = emptyList<String>()

        for (dir in candidateDirs) {
            val allAssets = try {
                context.assets.list(dir) ?: emptyArray()
            } catch (e: Exception) {
                Log.e(TAG, "Failed listing assets in $dir", e)
                emptyArray()
            }
            val matches = allAssets
                .filter { it.lowercase().startsWith(prefix) && !it.lowercase().contains("loop") && it.lowercase().endsWith(".ogg") }
                .sorted()
            if (matches.isNotEmpty()) {
                resolvedDir = dir
                matchingFiles = matches
                break
            }
        }

        if (matchingFiles.isEmpty()) {
            Log.w(TAG, "No synthesized instrument assets found for ${monster.name} (code=$code)")
            return null
        }

        val n = matchingFiles.size
        val sampleEntries = mutableListOf<SampleEntry>()

        matchingFiles.forEachIndexed { index, filename ->
            val basePitch = if (isPercussion) {
                58 + ((index * 27) / maxOf(1, n - 1))
            } else if (code == "q") {
                58 + index
            } else if (n == 16) {
                staffWhiteKeys[index]
            } else if (code == "b" && n == 14) {
                staffWhiteKeys[minOf(index + 2, staffWhiteKeys.size - 1)]
            } else {
                val wkIndex = (index * (staffWhiteKeys.size - 1)) / maxOf(1, n - 1)
                staffWhiteKeys[wkIndex]
            }

            val assetPath = "$resolvedDir/$filename"
            var sId = pathPendingSound[assetPath] ?: 0
            if (sId == 0) {
                try {
                    val cacheFile = File(context.cacheDir, "inst_${code}_$filename")
                    if (!cacheFile.exists() || cacheFile.length() == 0L) {
                        context.assets.open(assetPath).use { inStream ->
                            cacheFile.outputStream().use { outStream ->
                                inStream.copyTo(outStream)
                            }
                        }
                    }
                    sId = pool.load(cacheFile.absolutePath, 1)
                    pathPendingSound[assetPath] = sId
                    soundIdToPath[sId] = assetPath
                } catch (e: Exception) {
                    Log.e(TAG, "Failed loading sample $assetPath into SoundPool", e)
                }
            }

            sampleEntries.add(SampleEntry(filename, basePitch, sId))
        }

        val audioSet = MonsterAudioSet(code, isPercussion, sampleEntries)
        loadedSoundSets[code] = audioSet
        return audioSet
    }

    // -----------------------------------------------------------------
    // SINGLE-TRACK AUDITION & ENSEMBLE SYNCHRONIZED PLAYBACK
    // -----------------------------------------------------------------

    fun auditionTrack(
        context: Context,
        trackIndex: Int,
        track: MidiTrackData,
        monster: Monster,
        ticksPerBeat: Int,
        tempoBpm: Int,
        onFinished: (() -> Unit)? = null
    ) {
        if (isAuditioning(trackIndex, monster.id)) {
            stop()
            return
        }

        stop()

        val validNotes = track.notes.filter { it.endTick > it.startTick }
        if (validNotes.isEmpty()) {
            Log.w(TAG, "Cannot audition track $trackIndex: No notes with positive duration")
            return
        }

        val audioSet = getOrIndexMonsterAudioSet(context, monster)
        if (audioSet == null || audioSet.samples.isEmpty()) {
            Log.w(TAG, "No audio samples available for ${monster.name}")
            return
        }

        currentTrackIndex = trackIndex
        currentMonsterId = monster.id
        isEnsembleMode = false
        isPlaying = true
        val sessionId = ++playbackSessionId
        stateListener?.onAuditionStarted(trackIndex, monster.id)

        val firstTick = validNotes.minOf { it.startTick }
        val bpm = tempoBpm.coerceAtLeast(20)
        val ppq = ticksPerBeat.coerceAtLeast(1)

        scheduleSingleCycle(
            context = context,
            sessionId = sessionId,
            entries = listOf(Triple(trackIndex, track, monster to audioSet)),
            anchorTick = firstTick,
            bpm = bpm,
            ppq = ppq,
            maxNotesPerTrack = 120,
            onFinished = onFinished
        )
    }

    fun startEnsemblePlayback(
        context: Context,
        tracks: List<MidiTrackData>,
        assignments: Map<Int, String>,
        ticksPerBeat: Int,
        tempoBpm: Int,
        onFinished: (() -> Unit)? = null
    ): Boolean {
        if (isPlayingEnsemble()) {
            stop()
            return false
        }

        stop()

        val playableEntries = mutableListOf<Triple<Int, MidiTrackData, Pair<Monster, MonsterAudioSet>>>()
        tracks.forEachIndexed { index, track ->
            if (track.notes.isEmpty()) return@forEachIndexed
            val assignedId = assignments[index] ?: return@forEachIndexed
            val monster = MonsterMapping.getMonster(assignedId) ?: return@forEachIndexed
            val audioSet = getOrIndexMonsterAudioSet(context, monster) ?: return@forEachIndexed
            if (audioSet.samples.isNotEmpty()) {
                playableEntries.add(Triple(index, track, monster to audioSet))
            }
        }

        if (playableEntries.isEmpty()) {
            return false
        }

        val allFirstTicks = playableEntries.mapNotNull { (_, track, _) ->
            track.notes.filter { it.endTick > it.startTick }.minOfOrNull { it.startTick }
        }
        val anchorTick = allFirstTicks.minOrNull() ?: 0L

        currentTrackIndex = -1
        currentMonsterId = "ENSEMBLE"
        isEnsembleMode = true
        isPlaying = true
        val sessionId = ++playbackSessionId
        stateListener?.onAuditionStarted(-1, "ENSEMBLE")

        val bpm = tempoBpm.coerceAtLeast(20)
        val ppq = ticksPerBeat.coerceAtLeast(1)

        scheduleSingleCycle(
            context = context,
            sessionId = sessionId,
            entries = playableEntries,
            anchorTick = anchorTick,
            bpm = bpm,
            ppq = ppq,
            maxNotesPerTrack = 160,
            onFinished = onFinished
        )
        return true
    }

    private fun scheduleSingleCycle(
        context: Context,
        sessionId: Long,
        entries: List<Triple<Int, MidiTrackData, Pair<Monster, MonsterAudioSet>>>,
        anchorTick: Long,
        bpm: Int,
        ppq: Int,
        maxNotesPerTrack: Int,
        onFinished: (() -> Unit)?
    ) {
        if (!isPlaying || playbackSessionId != sessionId) return

        val pool = ensureSoundPool(context)
        val accentSoundId = if (metronomeEnabled) loadStudioSample(context, "metronome_accent.ogg") else 0
        val tickSoundId = if (metronomeEnabled) loadStudioSample(context, "metronome_tick.ogg") else 0

        var maxEndMs = 0L

        for ((trackIndex, track, monsterPair) in entries) {
            val (monster, audioSet) = monsterPair
            val validNotes = track.notes.filter { it.endTick > it.startTick }.take(maxNotesPerTrack)
            if (validNotes.isEmpty()) continue

            val analysis = if (!monster.isPercussion) {
                MonsterMapping.analyzeForTrack(monster, track)
            } else {
                null
            }
            val octaveShift = analysis?.octaveShift ?: 0

            for (note in validNotes) {
                val startMs = (((note.startTick - anchorTick).coerceAtLeast(0L)) * 60_000.0 / (bpm * ppq)).toLong()
                val durationMs = ((note.endTick - note.startTick) * 60_000.0 / (bpm * ppq)).toLong().coerceAtLeast(150L)
                val noteEndMs = startMs + durationMs
                if (noteEndMs > maxEndMs) maxEndMs = noteEndMs

                val sample: SampleEntry
                val rate: Float

                if (monster.isPercussion) {
                    val writtenPitch = MonsterMapping.mapPercussionPitch(note.pitch) ?: 60
                    val idx = (((writtenPitch - 58) * audioSet.samples.size) / 27)
                        .coerceIn(0, audioSet.samples.size - 1)
                    sample = audioSet.samples[idx]
                    rate = 1.0f
                } else {
                    val adjustedPitch = note.pitch + octaveShift
                    val storedPitch = MonsterMapping.soundingToStoredPitch(monster, adjustedPitch)
                        ?: adjustedPitch.coerceIn(58, 84)

                    sample = audioSet.samples.minByOrNull { abs(it.basePitch - storedPitch) }
                        ?: audioSet.samples.first()

                    val semitoneDiff = storedPitch - sample.basePitch
                    rate = (2.0.pow(semitoneDiff / 12.0)).toFloat().coerceIn(0.5f, 2.0f)
                }

                val onRunnable = Runnable {
                    if (!isPlaying || playbackSessionId != sessionId) return@Runnable
                    if (sample.soundId == 0) return@Runnable

                    val vol = if (isEnsembleMode) {
                        getEffectiveTrackVolume(trackIndex)
                    } else {
                        (getTrackVolume(trackIndex) * masterVolume).coerceIn(0f, 1f)
                    }
                    if (vol <= 0f) return@Runnable

                    val streamId = pool.play(sample.soundId, vol, vol, 1, 0, rate)
                    if (streamId != 0) {
                        activeStreams.add(streamId)
                        activeStreamTrackIndex[streamId] = trackIndex

                        if (!monster.isPercussion && durationMs in 300L..8000L) {
                            val offRunnable = Runnable {
                                activeStreams.remove(streamId)
                                activeStreamTrackIndex.remove(streamId)
                                pool.stop(streamId)
                            }
                            scheduledRunnables.add(offRunnable)
                            mainHandler.postDelayed(offRunnable, durationMs)
                        }
                    }
                }

                scheduledRunnables.add(onRunnable)
                mainHandler.postDelayed(onRunnable, startMs)
            }
        }

        // Schedule synchronized metronome beats if enabled
        val beatMs = (60_000.0 / bpm).toLong().coerceAtLeast(150L)
        if (metronomeEnabled && (accentSoundId != 0 || tickSoundId != 0) && maxEndMs > 0L) {
            var beatIdx = 0
            var ms = 0L
            while (ms < maxEndMs) {
                val isDownbeat = (beatIdx % 4 == 0)
                val sId = if (isDownbeat) accentSoundId else tickSoundId
                val metroRunnable = Runnable {
                    if (!isPlaying || playbackSessionId != sessionId || !metronomeEnabled) return@Runnable
                    if (sId != 0) {
                        val mVol = (metronomeVolume * masterVolume).coerceIn(0f, 1f)
                        if (mVol > 0f) {
                            pool.play(sId, mVol, mVol, 0, 0, 1.0f)
                        }
                    }
                }
                scheduledRunnables.add(metroRunnable)
                mainHandler.postDelayed(metroRunnable, ms)
                beatIdx++
                ms += beatMs
            }
        }

        // Align loop end to nearest measure or beat boundary when looping
        val cycleDurationMs = if (loopEnabled) {
            val measureMs = beatMs * 4L
            val bars = ((maxEndMs + measureMs - 1L) / measureMs).coerceAtLeast(1L)
            bars * measureMs
        } else {
            maxEndMs + 300L
        }

        val endRunnable = Runnable {
            if (!isPlaying || playbackSessionId != sessionId) return@Runnable
            if (loopEnabled) {
                scheduledRunnables.clear()
                scheduleSingleCycle(
                    context = context,
                    sessionId = sessionId,
                    entries = entries,
                    anchorTick = anchorTick,
                    bpm = bpm,
                    ppq = ppq,
                    maxNotesPerTrack = maxNotesPerTrack,
                    onFinished = onFinished
                )
            } else {
                stop()
                onFinished?.invoke()
            }
        }
        scheduledRunnables.add(endRunnable)
        mainHandler.postDelayed(endRunnable, cycleDurationMs)
    }

    /**
     * Stops all active audition/ensemble playback and cancels scheduled notes immediately.
     */
    fun stop() {
        playbackSessionId++
        scheduledRunnables.forEach { mainHandler.removeCallbacks(it) }
        scheduledRunnables.clear()

        soundPool?.let { pool ->
            activeStreams.forEach { streamId ->
                try {
                    pool.stop(streamId)
                } catch (_: Exception) {}
            }
        }
        activeStreams.clear()
        activeStreamTrackIndex.clear()

        val wasPlaying = isPlaying
        isPlaying = false
        isEnsembleMode = false
        currentTrackIndex = null
        currentMonsterId = null

        if (wasPlaying) {
            stateListener?.onAuditionStopped()
        }
    }

    /**
     * Releases all SoundPool and audio resources.
     */
    fun release() {
        stop()
        stateListener = null
        soundPool?.release()
        soundPool = null
        loadedSoundSets.clear()
        soundIdToPath.clear()
        pathPendingSound.clear()
    }
}
