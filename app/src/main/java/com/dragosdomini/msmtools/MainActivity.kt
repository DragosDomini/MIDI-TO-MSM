
package com.cyndyrfyrestudios.msmcmt

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MSMConverter"

        internal fun formatExportStatusMessage(
            minimumNote: Int,
            warnings: List<String>,
            saved: Boolean
        ): String {
            val distinctWarnings = warnings
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            val headline = if (saved) {
                "MSM exported successfully (1/$minimumNote)."
            } else {
                "MSM composition ready (1/$minimumNote). Choose where to save it."
            }

            if (distinctWarnings.isEmpty()) {
                return headline
            }

            return buildString {
                append(headline).append("\n")
                append("Warnings:\n")
                distinctWarnings.forEach { warning ->
                    append("• ").append(warning).append("\n")
                }
            }.trimEnd()
        }
    }

    // APPLICATION STATE

    private var parsedMidi: ParsedMidi? = null
    private var midiUri: Uri? = null
    private var pendingMidiFile: File? = null
    private var pendingMsmBytes: ByteArray? = null
    private val trackMapper = ManualTrackMapper()
    private var activePickerDialog: AlertDialog? = null

    private var expandedTrackCards = mutableSetOf<Int>()
    private val selectedResults = mutableMapOf<Int, MonsterCompatibility>()
    private var selectedMinimumNote = 8
    private var pendingConversionWarnings: List<String> = emptyList()

    // UI REFERENCES

    private lateinit var statusText: TextView
    private lateinit var songInfoText: TextView
    private lateinit var trackContainer: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var msmStatusText: TextView
    private lateinit var conversionProgress: ProgressBar
    private lateinit var exportMsmButton: Button
    private lateinit var ensemblePlayButton: Button
    private lateinit var loopToggleButton: Button
    private lateinit var metronomeToggleButton: Button
    private val resolutionButtons = mutableMapOf<Int, Button>()

    // ORIGINAL STUDIO THEME

    private val headingTypeface by lazy {
        loadTypeface("fonts/Caprasimo-Regular.ttf", Typeface.DEFAULT_BOLD)
    }

    private val bodyTypeface by lazy {
        loadTypeface("fonts/Fredoka-VariableFont_wdth,wght.ttf", Typeface.SANS_SERIF)
    }

    private val backgroundColor = Color.rgb(13, 17, 23)
    private val backgroundBottomColor = Color.rgb(9, 13, 18)
    private val cardColor = Color.rgb(22, 27, 34)
    private val cardTopColor = Color.rgb(28, 35, 45)
    private val cardStrokeColor = Color.rgb(48, 54, 61)
    private val surfaceElevatedColor = Color.rgb(33, 40, 50)
    private val accentColor = Color.rgb(16, 185, 129)
    private val accentDarkColor = Color.rgb(5, 150, 105)
    private val cyanAccentColor = Color.rgb(6, 182, 212)
    private val dangerColor = Color.rgb(225, 29, 72)
    private val textColor = Color.rgb(240, 246, 252)
    private val mutedColor = Color.rgb(165, 177, 190)
    private val shadowColor = Color.argb(140, 0, 0, 0)

    // FILE PICKERS

    private val midiPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                midiUri = uri
                importMidi(uri)
            }
        }

    private val msmPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                convertSelectedMsm(uri)
            }
        }

    private val msmSavePicker =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null) {
                saveConvertedMsm(uri)
            } else {
                statusText.text = "MSM export cancelled."
                conversionProgress.visibility = View.GONE
            }
        }

    private val midiSavePicker =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("audio/midi")
        ) { uri ->
            if (uri != null) {
                saveConvertedMidi(uri)
            } else {
                msmStatusText.text = "MIDI export cancelled."
            }
        }

    // ACTIVITY

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        MonsterAudioEngine.setAuditionStateListener(object : MonsterAudioEngine.AuditionStateListener {
            override fun onAuditionStarted(trackIndex: Int, monsterId: String) {
                runOnUiThread {
                    refreshTransportButtons()
                    if (activePickerDialog?.isShowing != true) {
                        analyzeAllTracks()
                    }
                }
            }
            override fun onAuditionStopped() {
                runOnUiThread {
                    refreshTransportButtons()
                    if (activePickerDialog?.isShowing != true) {
                        analyzeAllTracks()
                    }
                }
            }
        })
        buildInterface()
        loadDatabase()
    }

    override fun onPause() {
        super.onPause()
        MonsterAudioEngine.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        MonsterAudioEngine.release()
    }

    // MAIN INTERFACE

    private fun buildInterface() {

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(backgroundColor, backgroundBottomColor)
            )
        }

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val basePadH = dp(18)
            val basePadTop = dp(20)
            val basePadBottom = dp(32)
            setPadding(basePadH, basePadTop, basePadH, basePadBottom)

            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val bottomInset = insets.systemWindowInsetBottom
                v.setPadding(basePadH, basePadTop + topInset, basePadH, basePadBottom + bottomInset)
                insets
            }
        }

        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(20, 34, 42), Color.rgb(17, 24, 33))
            ).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.rgb(36, 75, 78))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(18)
            }
        }

        val accentBar = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(accentColor, cyanAccentColor)
            ).apply {
                cornerRadius = dp(4).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        }
        heroCard.addView(accentBar)

        val header = TextView(this).apply {
            text = "MSM STUDIO CONVERTER"
            textSize = 26f
            typeface = headingTypeface
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 2f, shadowColor)
            setPadding(0, 0, 0, dp(6))
        }

        val subtitle = TextView(this).apply {
            text = "Composer ↔ Multi-Track MIDI Toolkit"
            textSize = 15f
            typeface = bodyTypeface
            setTextColor(accentColor)
            gravity = Gravity.CENTER
            setPadding(4, 0, 4, dp(10))
        }

        val specPill = TextView(this).apply {
            text = "67 Instruments  •  1/8 • 1/16 • 1/32 Quantization"
            textSize = 12f
            typeface = bodyTypeface
            setTextColor(mutedColor)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.argb(140, 13, 17, 23))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), cardStrokeColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }

        heroCard.addView(header)
        heroCard.addView(subtitle)
        heroCard.addView(specPill)
        val catalogBtn = Button(this).apply {
            text = "📚 Open Monster Catalog (Bestiary)"
            isAllCaps = false
            typeface = headingTypeface
            textSize = 15f
            setTextColor(Color.rgb(11, 17, 23))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(245, 158, 11), Color.rgb(251, 191, 36))
            ).apply {
                cornerRadius = dp(12).toFloat()
            }
            minHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiTap(this@MainActivity)
                MonsterCatalogActivity.show(this@MainActivity) { true }
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
            }
        }
        heroCard.addView(catalogBtn)
        content.addView(heroCard)

        // MSM → MIDI

        content.addView(section("MSM → MIDI"))

        content.addView(
            createButton("Export MSM → MIDI") {
                msmPicker.launch(arrayOf("*/*"))
            }
        )

        msmStatusText = createCardText(
            "Choose an MSM composition to convert it into a MIDI file."
        )
        content.addView(msmStatusText)

        conversionProgress = createAssetProgressBar()
        content.addView(conversionProgress)

        // MIDI → MSM

        content.addView(section("MIDI → MSM"))

        content.addView(
            createButton("Import MIDI composition") {
                midiPicker.launch(
                    arrayOf(
                        "audio/midi",
                        "audio/x-midi",
                        "application/octet-stream"
                    )
                )
            }
        )

        statusText = createCardText("Waiting for a MIDI composition.")
        content.addView(statusText)

        songInfoText = createCardText("Song information will appear here.")
        content.addView(songInfoText)

        // MONSTER ASSIGNMENTS

        content.addView(section("MONSTER ASSIGNMENTS"))

        val explanation = TextView(this).apply {
            text =
                "Each MIDI part is analyzed independently. " +
                "If its assigned monster cannot play the entire " +
                "part, alternative monsters are recommended."

            textSize = 15f
            typeface = bodyTypeface
            setTextColor(Color.WHITE)
            setShadowLayer(1.5f, 0f, 1f, shadowColor)
            setLineSpacing(3f, 1.05f)
            setPadding(8, 8, 8, 18)
        }

        content.addView(explanation)
        content.addView(createEnsembleTransportCard())

        trackContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        content.addView(trackContainer)

        // CONVERSION

        content.addView(section("CONVERSION"))

        content.addView(createResolutionSelector())

        content.addView(
            createButton("Validate all assignments") {
                validateAllAssignments()
            }
        )

        exportMsmButton = createButton("Export MIDI → MSM") {
            exportMidiToMsm()
        }.apply {
            isEnabled = false
            alpha = 0.55f
        }

        content.addView(exportMsmButton)

        content.addView(
            createButton("Refresh recommendations") {
                analyzeAllTracks()
            }
        )

        scroll.addView(content)
        val rootFrame = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(backgroundColor, backgroundBottomColor)
            )
        }
        val drawer = StudioOptionsDrawer(
            activity = this,
            getSelectedMinimumNote = { selectedMinimumNote },
            onSelectMinimumNote = { division ->
                selectedMinimumNote = division
                refreshResolutionButtons()
            },
            isHapticsEnabled = { true },
            onToggleHaptics = { _ -> },
            onRefreshMainUi = { analyzeAllTracks() }
        )
        drawer.attachToRoot(rootFrame, scroll)
        setContentView(rootFrame)
    }

    // DATABASE

    private fun loadDatabase() {
        try {
            val monsters = MonsterMapping.load(this)

            if (monsters.isEmpty()) {
                throw IllegalStateException(
                    "No monsters were found in mdata.json."
                )
            }

            statusText.text =
                "Monster database ready: ${monsters.size} monsters."

        } catch (e: Exception) {
            Log.e(TAG, "Database loading failed", e)

            statusText.text = "Database error: ${e.message}"

            showMessage(
                "Database error",
                e.message ?: "Unable to load monster database."
            )
        }
    }

    // MSM → MIDI CONVERSION

    private fun convertSelectedMsm(uri: Uri) {
        msmStatusText.text = "Reading MSM composition..."

        conversionProgress.visibility = View.VISIBLE
        conversionProgress.progress = 8

        Thread {
            try {
                val inputFile = File(cacheDir, "msmcmt_input.msm")
                val outputFile = File(cacheDir, "msmcmt_converted.mid")

                contentResolver.openInputStream(uri)?.use { input ->
                    inputFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException(
                    "Unable to open the selected MSM file."
                )

                if (inputFile.length() == 0L) {
                    throw IllegalArgumentException(
                        "The selected MSM file is empty."
                    )
                }

                runOnUiThread {
                    conversionProgress.progress = 35
                    msmStatusText.text = "Converting MSM composition..."
                }

                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(this))
                }

                val converter = Python.getInstance()
                    .getModule("msmconverter")

                converter.callAttr(
                    "convert_msm_to_midi",
                    inputFile.absolutePath,
                    outputFile.absolutePath,
                    8,
                    null,
                    false,
                    null
                )

                if (!outputFile.exists() || outputFile.length() == 0L) {
                    throw IllegalStateException(
                        "The converter did not create a MIDI file."
                    )
                }

                runOnUiThread {
                    conversionProgress.progress = 100
                    pendingMidiFile = outputFile

                    msmStatusText.text =
                        "Conversion complete. Choose where to save your MIDI."

                    conversionProgress.visibility = View.GONE

                    midiSavePicker.launch(
                        inputFile.nameWithoutExtension + ".mid"
                    )
                }

            } catch (e: Exception) {
                Log.e(TAG, "MSM to MIDI conversion failed", e)

                runOnUiThread {
                    conversionProgress.visibility = View.GONE
                    msmStatusText.text =
                        "MSM conversion failed: ${e.message}"

                    showMessage(
                        "MSM conversion error",
                        e.message ?: "Unable to convert this MSM file."
                    )
                }
            }
        }.start()
    }

    // MIDI SAVE

    private fun saveConvertedMidi(uri: Uri) {
        val source = pendingMidiFile

        if (source == null || !source.exists()) {
            msmStatusText.text =
                "No converted MIDI file is waiting to be saved."
            return
        }

        try {
            contentResolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException(
                "Unable to create the destination MIDI file."
            )

            msmStatusText.text =
                "MIDI exported successfully: ${source.name}"

            Toast.makeText(
                this,
                "MIDI file saved.",
                Toast.LENGTH_SHORT
            ).show()

        } catch (e: Exception) {
            Log.e(TAG, "MIDI export failed", e)

            msmStatusText.text = "MIDI export failed: ${e.message}"

            showMessage(
                "MIDI export error",
                e.message ?: "Unable to save the MIDI file."
            )
        }
    }

    // MIDI → MSM EXPORT

    private fun exportMidiToMsm() {
        val midi = parsedMidi

        if (midi == null) {
            showMessage("No composition", "Import a MIDI file first.")
            return
        }

        if (!trackMapper.isValidated) {
            showMessage(
                "Validation required",
                "Validate all monster assignments before exporting."
            )
            return
        }

        val assignmentIds = trackMapper.toConverterAssignmentMap()
        val exportMidi = trackMapper.applyMixerOverrides(
            midi = midi,
            trackVolumeProvider = { idx -> MonsterAudioEngine.getTrackVolume(idx) },
            trackMutedProvider = { idx -> MonsterAudioEngine.isTrackMuted(idx) }
        )

        pendingConversionWarnings = emptyList()
        statusText.text = "Preparing MSM composition (1/$selectedMinimumNote grid)..."
        conversionProgress.visibility = View.VISIBLE
        conversionProgress.progress = 15
        exportMsmButton.isEnabled = false

        Thread {
            try {
                val conversion = MsmConverter.convertWithReport(
                    this,
                    exportMidi,
                    selectedMinimumNote,
                    assignmentIds
                )

                val distinctWarnings = conversion.warnings
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()

                runOnUiThread {
                    pendingMsmBytes = conversion.msmBytes
                    pendingConversionWarnings = distinctWarnings

                    conversionProgress.progress = 100
                    conversionProgress.visibility = View.GONE

                    statusText.text = formatExportStatusMessage(
                        minimumNote = selectedMinimumNote,
                        warnings = distinctWarnings,
                        saved = false
                    )

                    exportMsmButton.isEnabled = trackMapper.isValidated
                    exportMsmButton.alpha =
                        if (exportMsmButton.isEnabled) 1f else 0.55f

                    val safeName = midi.songName
                        .ifBlank { "MSM_Composition" }
                        .replace(
                            Regex("[^A-Za-z0-9 _-]"),
                            "_"
                        )
                        .trim()
                        .ifBlank { "MSM_Composition" }

                    msmSavePicker.launch("$safeName.msm")
                }

            } catch (e: Exception) {
                Log.e(TAG, "MIDI to MSM export failed", e)

                runOnUiThread {
                    conversionProgress.visibility = View.GONE

                    exportMsmButton.isEnabled = trackMapper.isValidated
                    exportMsmButton.alpha =
                        if (exportMsmButton.isEnabled) 1f else 0.55f

                    statusText.text = "MSM export failed: ${e.message}"

                    showMessage(
                        "MSM export error",
                        e.message ?: "Unable to export this MIDI composition."
                    )
                }
            }
        }.start()
    }

    // MSM SAVE

    private fun saveConvertedMsm(uri: Uri) {
        val bytes = pendingMsmBytes

        if (bytes == null || bytes.isEmpty()) {
            statusText.text =
                "No converted MSM file is waiting to be saved."
            return
        }

        try {
            contentResolver.openOutputStream(uri)?.use { output ->
                output.write(bytes)
                output.flush()
            } ?: throw IllegalStateException(
                "Unable to create the destination MSM file."
            )

            statusText.text = formatExportStatusMessage(
                minimumNote = selectedMinimumNote,
                warnings = pendingConversionWarnings,
                saved = true
            )

            Toast.makeText(
                this,
                "MSM composition saved.",
                Toast.LENGTH_SHORT
            ).show()

        } catch (e: Exception) {
            Log.e(TAG, "MSM save failed", e)

            statusText.text = "MSM save failed: ${e.message}"

            showMessage(
                "MSM save error",
                e.message ?: "Unable to save the MSM file."
            )
        }
    }

    // MIDI IMPORT

    private fun importMidi(uri: Uri) {
        try {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Temporary access is sufficient for this import.
            }

            val bytes = contentResolver
                .openInputStream(uri)
                ?.use { it.readBytes() }
                ?: throw IllegalStateException("Unable to open MIDI file.")

            val result = MidiReader.read(bytes)

            if (result.tracks.isEmpty()) {
                throw IllegalArgumentException(
                    "No playable MIDI parts were found."
                )
            }

            parsedMidi = result

            trackMapper.clear()
            MonsterAudioEngine.stop()
            MonsterAudioEngine.resetMixerState()
            selectedResults.clear()
            expandedTrackCards.clear()
            pendingMsmBytes = null
            pendingConversionWarnings = emptyList()

            exportMsmButton.isEnabled = false
            exportMsmButton.alpha = 0.55f

            statusText.text = "MIDI imported successfully."

            songInfoText.text = buildString {
                append("Song: ${result.songName}\n")
                if (result.hasTempoChanges) {
                    val bpms = result.tempoChanges.map { it.bpm }
                    append(
                        "Tempo: ${result.tempo} BPM target " +
                        "(changes: ${bpms.minOrNull()}–${bpms.maxOrNull()} BPM, " +
                        "initial ${result.initialTempo} BPM)\n"
                    )
                } else {
                    append("Tempo: ${result.tempo} BPM\n")
                }
                append(
                    "Time signature: " +
                    "${result.timeNumerator}/" +
                    "${result.timeDenominator}\n"
                )
                append("MIDI parts: ${result.tracks.size}\n")
                append("Notes: ${result.tracks.sumOf { it.notes.size }}")
                MidiQuantizer.formatTempoWarning(result)?.let { warning ->
                    append("\nNote: $warning")
                }
            }

            analyzeAllTracks()

        } catch (e: Exception) {
            Log.e(TAG, "MIDI import failed", e)

            parsedMidi = null

            trackMapper.clear()
            selectedResults.clear()
            expandedTrackCards.clear()

            exportMsmButton.isEnabled = false
            exportMsmButton.alpha = 0.55f

            statusText.text = "MIDI import failed: ${e.message}"
            trackContainer.removeAllViews()

            showMessage(
                "MIDI import error",
                e.message ?: "Unable to read MIDI file."
            )
        }
    }

    // TRACK ANALYSIS

    private fun analyzeAllTracks() {
        val midi = parsedMidi ?: return

        trackContainer.removeAllViews()
        selectedResults.clear()

        val assignedIdsSnapshot = trackMapper.getAllAssignedMonsterIds()

        midi.tracks.forEachIndexed { index, track ->
            if (track.notes.isEmpty()) return@forEachIndexed

            val assignedId = trackMapper.getAssignedMonsterId(index)
            val otherAssignedIds = trackMapper.getOtherAssignedMonsterIds(index)

            if (assignedId != null) {
                val monster = MonsterMapping.getMonster(assignedId)

                if (monster != null) {
                    val result = MonsterMapping.analyzeForTrack(
                        monster,
                        track
                    )

                    selectedResults[index] = result

                    if (!result.accommodatesEntireTrack) {
                        val alternatives =
                            MonsterMapping.rankForTrack(
                                track = track,
                                excludeMonsterId = assignedId,
                                alreadyAssignedMonsterIds = otherAssignedIds + assignedIdsSnapshot
                            )

                        if (alternatives.isNotEmpty()) {
                            addTrackCard(
                                index,
                                track,
                                result,
                                alternatives
                            )
                            return@forEachIndexed
                        }
                    }

                    addTrackCard(index, track, result, emptyList())
                    return@forEachIndexed
                }
            }

            val alternatives = MonsterMapping.rankForTrack(
                track = track,
                alreadyAssignedMonsterIds = assignedIdsSnapshot
            )

            if (alternatives.isEmpty()) {
                addNoMatchCard(index, track.name)
            } else {
                val best = alternatives.first()
                selectedResults[index] = best
                assignedIdsSnapshot.add(best.monster.id)

                addTrackCard(
                    index,
                    track,
                    best,
                    alternatives.drop(1),
                    awaitingInitialApproval = true
                )
            }
        }

        if (trackContainer.childCount == 0) {
            trackContainer.addView(
                createCardText(
                    "No pitched notes were found in the MIDI parts."
                )
            )
        }
        refreshTransportButtons()
    }

    // COLLAPSIBLE TRACK CARDS

    private fun statusHeadline(result: MonsterCompatibility): String {
        return when (result.status) {
            CompatibilityStatus.FULL_MATCH -> "Full match (0 st)"
            CompatibilityStatus.OCTAVE_ADJUSTABLE -> "Full fit (${result.octaveShift} st)"
            CompatibilityStatus.PERCUSSION_MATCH -> "Percussion match"
            CompatibilityStatus.PARTIAL_MATCH -> "Partial (${result.compatibleNotes}/${result.totalNotes} notes)"
            CompatibilityStatus.UNKNOWN -> "Unverified range"
            CompatibilityStatus.INCOMPATIBLE -> "Incompatible"
        }
    }

    private fun addTrackCard(
        index: Int,
        track: MidiTrackData,
        result: MonsterCompatibility,
        alternatives: List<MonsterCompatibility>,
        awaitingInitialApproval: Boolean = false
    ) {
        val card = createCard()
        val roleLabel = if (MonsterMapping.isPercussionTrack(track)) "Percussion" else "Melodic"

        val isCollapsed =
            trackMapper.hasAssignment(index) &&
            index !in expandedTrackCards

        if (isCollapsed) {
            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val portrait = MonsterAudioEngine.loadPortraitBitmap(this, result.monster.id)
            if (portrait != null) {
                val iv = ImageView(this).apply {
                    setImageBitmap(portrait)
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                        marginEnd = dp(12)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                headerRow.addView(iv)
            } else {
                val avatar = MonsterVisuals.createAvatarView(this, result.monster, 48).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                        marginEnd = dp(12)
                    }
                }
                headerRow.addView(avatar)
            }

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(cardHeading("PART ${index + 1}: ${track.name}"))
            textCol.addView(
                detailText(
                    "Instrument: ${result.monster.name} ($roleLabel)  •  " +
                    "${statusHeadline(result)}  •  " +
                    "${track.notes.size} notes"
                )
            )
            headerRow.addView(textCol)
            card.addView(headerRow)

            card.addView(createTrackMixerRow(index))

            val isAuditioning = MonsterAudioEngine.isAuditioning(index, result.monster.id)
            val auditionBtn = createButton(
                if (isAuditioning) "⏹ Stop audition" else "▶ Audition ${result.monster.name}"
            ) {
                if (MonsterAudioEngine.isAuditioning(index, result.monster.id)) {
                    MonsterAudioEngine.stop()
                } else {
                    window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    MonsterAudioEngine.playUiTap(this)
                    parsedMidi?.let { midi ->
                        MonsterAudioEngine.auditionTrack(
                            context = this,
                            trackIndex = index,
                            track = track,
                            monster = result.monster,
                            ticksPerBeat = midi.ticksPerBeat,
                            tempoBpm = midi.tempo
                        )
                    }
                }
                analyzeAllTracks()
            }
            if (isAuditioning) {
                auditionBtn.background = rounded(dangerColor, dp(12).toFloat())
            }
            card.addView(auditionBtn)

            card.addView(
                createButton("Expand part details") {
                    expandedTrackCards.add(index)
                    analyzeAllTracks()
                }
            )

            trackContainer.addView(card)
            return
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val portrait = MonsterAudioEngine.loadPortraitBitmap(this, result.monster.id)
        if (portrait != null) {
            val iv = ImageView(this).apply {
                setImageBitmap(portrait)
                layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                    marginEnd = dp(14)
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            headerRow.addView(iv)
        } else {
            val avatar = MonsterVisuals.createAvatarView(this, result.monster, 56).apply {
                layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                    marginEnd = dp(14)
                }
            }
            headerRow.addView(avatar)
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(cardHeading("PART ${index + 1}: ${track.name}"))

        val matchLine = if (result.instrumentMatchReason.isNotBlank()) {
            "\nMatch: ${result.instrumentMatchReason}"
        } else {
            ""
        }

        textCol.addView(
            detailText(
                "Role: $roleLabel  •  Notes: ${track.notes.size}\n" +
                "Instrument program: ${track.program}\n" +
                "Monster: ${result.monster.name}$matchLine\n" +
                MonsterMapping.describePlayableRange(result.monster)
            )
        )
        headerRow.addView(textCol)
        card.addView(headerRow)

        card.addView(compatibilityIndicator(result))
        card.addView(createTrackMixerRow(index))

        // Audition selected monster button
        val isAuditioning = MonsterAudioEngine.isAuditioning(index, result.monster.id)
        val auditionBtn = createButton(
            if (isAuditioning) "⏹ Stop audition" else "▶ Audition ${result.monster.name}"
        ) {
            if (MonsterAudioEngine.isAuditioning(index, result.monster.id)) {
                MonsterAudioEngine.stop()
            } else {
                window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiTap(this)
                parsedMidi?.let { midi ->
                    MonsterAudioEngine.auditionTrack(
                        context = this,
                        trackIndex = index,
                        track = track,
                        monster = result.monster,
                        ticksPerBeat = midi.ticksPerBeat,
                        tempoBpm = midi.tempo
                    )
                }
            }
            analyzeAllTracks()
        }
        if (isAuditioning) {
            auditionBtn.background = rounded(dangerColor, dp(12).toFloat())
        }
        card.addView(auditionBtn)

        if (trackMapper.hasAssignment(index)) {
            card.addView(
                createButton("Collapse part details") {
                    expandedTrackCards.remove(index)
                    analyzeAllTracks()
                }
            )
        }

        if (awaitingInitialApproval) {
            card.addView(
                detailText(
                    "Recommended monster ready. Preview or switch monsters below before approving your final pick."
                )
            )

            card.addView(
                createButton("Approve recommended monster") {
                    requestAssignmentApproval(
                        index,
                        result,
                        initialAssignment = true
                    )
                }
            )

            card.addView(
                createButton("Choose monster manually (all 67)") {
                    showMonsterPicker(index, track)
                }
            )
        } else {
            card.addView(
                createButton("Change / audition all 67 monsters") {
                    showMonsterPicker(index, track)
                }
            )
        }

        if (alternatives.isNotEmpty()) {
            card.addView(section("ALTERNATIVE MONSTERS"))

            alternatives.take(5).forEachIndexed { rank, alternative ->
                val alternativeCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = borderedCardDrawable(surfaceElevatedColor, cardStrokeColor, dp(12).toFloat())
                }

                val altHeaderRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }

                val altPortrait = MonsterAudioEngine.loadPortraitBitmap(this, alternative.monster.id)
                if (altPortrait != null) {
                    val iv = ImageView(this).apply {
                        setImageBitmap(altPortrait)
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                            marginEnd = dp(10)
                        }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                    altHeaderRow.addView(iv)
                } else {
                    val avatar = MonsterVisuals.createAvatarView(this, alternative.monster, 44).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                            marginEnd = dp(10)
                        }
                    }
                    altHeaderRow.addView(avatar)
                }

                val altTitleCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                altTitleCol.addView(cardHeading("#${rank + 1} ${alternative.monster.name}"))
                altHeaderRow.addView(altTitleCol)
                alternativeCard.addView(altHeaderRow)

                val altReason = if (alternative.instrumentMatchReason.isNotBlank()) {
                    "${alternative.instrumentMatchReason}\n"
                } else {
                    ""
                }

                alternativeCard.addView(
                    detailText(
                        "${statusHeadline(alternative)}\n" +
                        "${MonsterMapping.describePlayableRange(alternative.monster)}\n" +
                        "${alternative.compatibleNotes}/" +
                        "${alternative.totalNotes} notes accommodated\n" +
                        altReason +
                        "Octave adjustment: " +
                        "${alternative.octaveShift} semitones"
                    )
                )

                val altButtonsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val isAltAuditioning = MonsterAudioEngine.isAuditioning(index, alternative.monster.id)
                val altAuditionBtn = Button(this).apply {
                    text = if (isAltAuditioning) "⏹ Stop" else "▶ Audition"
                    isAllCaps = false
                    textSize = 14f
                    typeface = bodyTypeface
                    setTextColor(Color.WHITE)
                    background = rounded(
                        if (isAltAuditioning) dangerColor else Color.rgb(30, 64, 58),
                        dp(10).toFloat()
                    )
                    minHeight = dp(48)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener {
                        if (MonsterAudioEngine.isAuditioning(index, alternative.monster.id)) {
                            MonsterAudioEngine.stop()
                        } else {
                            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            parsedMidi?.let { midi ->
                                MonsterAudioEngine.auditionTrack(
                                    context = this@MainActivity,
                                    trackIndex = index,
                                    track = track,
                                    monster = alternative.monster,
                                    ticksPerBeat = midi.ticksPerBeat,
                                    tempoBpm = midi.tempo
                                )
                            }
                        }
                        analyzeAllTracks()
                    }
                }
                altButtonsRow.addView(altAuditionBtn)

                val reviewBtn = Button(this).apply {
                    text = "Review monster"
                    isAllCaps = false
                    textSize = 14f
                    typeface = bodyTypeface
                    setTextColor(Color.rgb(11, 17, 23))
                    background = rounded(accentColor, dp(10).toFloat())
                    minHeight = dp(48)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        requestAssignmentApproval(index, alternative)
                    }
                }
                altButtonsRow.addView(reviewBtn)

                alternativeCard.addView(altButtonsRow)

                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                params.bottomMargin = dp(12)
                card.addView(alternativeCard, params)
            }
        }

        trackContainer.addView(card)
    }

    // NO MATCH CARD

    private fun addNoMatchCard(index: Int, name: String) {
        val card = createCard()

        card.addView(cardHeading("PART ${index + 1}: $name"))

        card.addView(
            detailText(
                "No monsters with usable pitch data " +
                "were found for this part."
            )
        )

        card.addView(
            createButton("Choose monster manually") {
                parsedMidi?.tracks?.getOrNull(index)?.let {
                    showMonsterPicker(index, it)
                }
            }
        )

        trackContainer.addView(card)
    }

    // COMPATIBILITY DISPLAY

    private fun compatibilityIndicator(
        result: MonsterCompatibility
    ): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))

            val (fill, stroke) = when {
                result.accommodatesEntireTrack ->
                    Color.rgb(15, 52, 42) to accentColor

                result.status == CompatibilityStatus.PARTIAL_MATCH ||
                    result.status == CompatibilityStatus.UNKNOWN ->
                    Color.rgb(58, 42, 16) to Color.rgb(245, 158, 11)

                else ->
                    Color.rgb(60, 22, 30) to dangerColor
            }
            background = borderedCardDrawable(fill, stroke, dp(12).toFloat())
        }

        val heading = TextView(this).apply {
            text = when (result.status) {
                CompatibilityStatus.FULL_MATCH,
                CompatibilityStatus.OCTAVE_ADJUSTABLE ->
                    "FULL TRACK COMPATIBILITY"

                CompatibilityStatus.PERCUSSION_MATCH ->
                    "PERCUSSION COMPATIBLE"

                CompatibilityStatus.PARTIAL_MATCH ->
                    "PARTIAL COMPATIBILITY"

                CompatibilityStatus.UNKNOWN ->
                    "UNVERIFIED PITCH RANGE"

                CompatibilityStatus.INCOMPATIBLE ->
                    "INCOMPATIBLE"
            }

            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setShadowLayer(1.5f, 0f, 1f, shadowColor)
        }

        val score = TextView(this).apply {
            text = statusHeadline(result)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setShadowLayer(2f, 0f, 1f, shadowColor)
        }

        val details = TextView(this).apply {
            text =
                "${result.compatibleNotes}/${result.totalNotes} " +
                "notes accommodated\n" +
                "${result.incompatibleNotes} notes outside range\n" +
                "Octave adjustment: ${result.octaveShift} semitones\n\n" +
                result.explanation

            textSize = 14f
            typeface = bodyTypeface
            setTextColor(Color.WHITE)
            setLineSpacing(3f, 1.05f)
            setShadowLayer(1f, 0f, 1f, shadowColor)
        }

        container.addView(heading)
        container.addView(score)
        container.addView(details)

        return container
    }

    // MANUAL MONSTER SELECTION

    private fun showMonsterPicker(
        trackIndex: Int,
        track: MidiTrackData
    ) {
        val otherAssignedIds = trackMapper.getOtherAssignedMonsterIds(trackIndex)

        val ranked = MonsterMapping.rankForTrack(
            track = track,
            alreadyAssignedMonsterIds = otherAssignedIds,
            includeUnverifiedAndIncompatible = true
        )

        if (ranked.isEmpty()) {
            showMessage(
                "No monsters",
                "The monster database is unavailable."
            )
            return
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(backgroundColor)
            setPadding(dp(12), dp(12), dp(12), dp(16))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(container)

        val headerView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
        }

        val title = TextView(this).apply {
            text = "CHOOSE & PREVIEW MONSTER (${ranked.size})"
            textSize = 20f
            typeface = headingTypeface
            setTextColor(accentColor)
            setShadowLayer(2f, 0f, 2f, shadowColor)
        }

        val currentAssignedId = trackMapper.getAssignedMonsterId(trackIndex)
        val currentAssignedName = currentAssignedId?.let { MonsterMapping.getMonster(it)?.name } ?: "Pending selection"

        val subtitle = TextView(this).apply {
            text = "Part ${trackIndex + 1}: ${track.name} (${track.notes.size} notes)\n" +
                   "Current pick: $currentAssignedName\n" +
                   "Audition any monster performing this track and switch freely before tapping Choose."
            textSize = 14f
            typeface = bodyTypeface
            setTextColor(mutedColor)
            setLineSpacing(2f, 1.05f)
            setPadding(0, dp(4), 0, dp(8))
        }

        val previewStatusBar = TextView(this).apply {
            text = "Preview idle — tap ▶ Audition on any monster to hear Part ${trackIndex + 1}"
            textSize = 13f
            typeface = bodyTypeface
            setTextColor(cyanAccentColor)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = borderedCardDrawable(surfaceElevatedColor, cardStrokeColor, dp(10).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        headerView.addView(title)
        headerView.addView(subtitle)
        headerView.addView(previewStatusBar)
        container.addView(headerView)

        var dialogRef: AlertDialog? = null
        val auditionButtons = mutableMapOf<String, Button>()

        fun refreshPickerAuditionUi() {
            val activeInfo = MonsterAudioEngine.getCurrentAuditionInfo()
            if (activeInfo != null && activeInfo.first == trackIndex) {
                val activeName = MonsterMapping.getMonster(activeInfo.second)?.name ?: activeInfo.second
                previewStatusBar.text = "Now playing Part ${trackIndex + 1} with $activeName — tap another monster to switch"
                previewStatusBar.setTextColor(accentColor)
            } else {
                previewStatusBar.text = "Preview idle — tap ▶ Audition on any monster to hear Part ${trackIndex + 1}"
                previewStatusBar.setTextColor(cyanAccentColor)
            }
            auditionButtons.forEach { (id, btn) ->
                val active = MonsterAudioEngine.isAuditioning(trackIndex, id)
                btn.text = if (active) "⏹ Stop" else "▶ Audition"
                btn.background = rounded(
                    if (active) dangerColor else Color.rgb(30, 64, 58),
                    dp(8).toFloat()
                )
            }
        }

        ranked.forEach { candidate ->
            val m = candidate.monster
            val isCurrentlySelected = currentAssignedId == m.id
            val monsterCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = borderedCardDrawable(
                    cardColor,
                    if (isCurrentlySelected) accentColor else cardStrokeColor,
                    dp(12).toFloat()
                )
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = dp(10)
                layoutParams = lp
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val portrait = MonsterAudioEngine.loadPortraitBitmap(this, m.id)
            if (portrait != null) {
                val iv = ImageView(this).apply {
                    setImageBitmap(portrait)
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                        marginEnd = dp(12)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                row.addView(iv)
            } else {
                val avatar = MonsterVisuals.createAvatarView(this, m, 48).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                        marginEnd = dp(12)
                    }
                }
                row.addView(avatar)
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val nameView = TextView(this).apply {
                text = if (isCurrentlySelected) "${m.name} (Current)" else m.name
                textSize = 17f
                typeface = headingTypeface
                setTextColor(textColor)
            }

            val statusView = TextView(this).apply {
                text = statusHeadline(candidate)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(
                    if (candidate.accommodatesEntireTrack) accentColor
                    else Color.rgb(245, 158, 11)
                )
            }

            val partSummaryView = TextView(this).apply {
                text = MonsterMapping.describePlayableRange(m)
                textSize = 12.5f
                typeface = bodyTypeface
                setTextColor(cyanAccentColor)
            }

            val descView = TextView(this).apply {
                val reason = if (candidate.instrumentMatchReason.isNotBlank()) " • ${candidate.instrumentMatchReason}" else ""
                text = "${candidate.compatibleNotes}/${candidate.totalNotes} notes • ${candidate.octaveShift} st$reason"
                textSize = 13f
                typeface = bodyTypeface
                setTextColor(mutedColor)
            }

            infoCol.addView(nameView)
            infoCol.addView(statusView)
            infoCol.addView(partSummaryView)
            infoCol.addView(descView)
            row.addView(infoCol)
            monsterCard.addView(row)

            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            val isAuditioning = MonsterAudioEngine.isAuditioning(trackIndex, m.id)
            val auditionBtn = Button(this).apply {
                text = if (isAuditioning) "⏹ Stop" else "▶ Audition"
                isAllCaps = false
                textSize = 14f
                typeface = bodyTypeface
                setTextColor(Color.WHITE)
                background = rounded(
                    if (isAuditioning) dangerColor else Color.rgb(30, 64, 58),
                    dp(8).toFloat()
                )
                minHeight = dp(48)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (MonsterAudioEngine.isAuditioning(trackIndex, m.id)) {
                        MonsterAudioEngine.stop()
                        refreshPickerAuditionUi()
                    } else {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        parsedMidi?.let { midi ->
                            MonsterAudioEngine.auditionTrack(
                                context = this@MainActivity,
                                trackIndex = trackIndex,
                                track = track,
                                monster = m,
                                ticksPerBeat = midi.ticksPerBeat,
                                tempoBpm = midi.tempo,
                                onFinished = {
                                    runOnUiThread { refreshPickerAuditionUi() }
                                }
                            )
                            refreshPickerAuditionUi()
                        }
                    }
                }
            }
            auditionButtons[m.id] = auditionBtn
            actionsRow.addView(auditionBtn)

            val chooseBtn = Button(this).apply {
                text = "Choose"
                isAllCaps = false
                textSize = 14f
                typeface = bodyTypeface
                setTextColor(Color.rgb(11, 17, 23))
                background = rounded(accentColor, dp(8).toFloat())
                minHeight = dp(48)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    MonsterAudioEngine.stop()
                    dialogRef?.dismiss()
                    requestAssignmentApproval(trackIndex, candidate)
                }
            }
            actionsRow.addView(chooseBtn)

            monsterCard.addView(actionsRow)
            container.addView(monsterCard)
        }

        val dialog = AlertDialog.Builder(this)
            .setView(scroll)
            .setNegativeButton("Cancel") { _, _ ->
                MonsterAudioEngine.stop()
            }
            .create()

        dialog.setOnDismissListener {
            if (activePickerDialog == dialog) {
                activePickerDialog = null
            }
            MonsterAudioEngine.stop()
            analyzeAllTracks()
        }

        refreshPickerAuditionUi()
        dialogRef = dialog
        activePickerDialog = dialog
        dialog.show()
    }

    // APPROVAL SYSTEM

    private fun requestAssignmentApproval(
        trackIndex: Int,
        result: MonsterCompatibility,
        initialAssignment: Boolean = false
    ) {
        val monsterId = result.monster.id
        val currentId = trackMapper.getAssignedMonsterId(trackIndex)

        val currentName = currentId?.let {
            MonsterMapping.getMonster(it)?.name
        } ?: "Unassigned"

        val warning = when {
            result.accommodatesEntireTrack ->
                "All notes are accommodated cleanly."

            result.status == CompatibilityStatus.UNKNOWN ->
                "This monster lacks verified MSM Composer pitch bounds and cannot be exported reliably."

            result.compatibleNotes > 0 ->
                "${result.incompatibleNotes} notes fall outside a consistent playable octave shift."

            else ->
                "This monster is incompatible with this track (${result.explanation})."
        }

        val message = buildString {
            append("Current assignment: $currentName\n\n")
            append("Proposed monster: ${result.monster.name}\n")
            append("Instrument: ${MonsterMapping.describePlayableRange(result.monster)}\n")
            append("Compatibility: ${statusHeadline(result)}\n")

            if (result.instrumentMatchReason.isNotBlank()) {
                append("Instrument fit: ${result.instrumentMatchReason}\n")
            }

            append(
                "Notes accommodated: " +
                "${result.compatibleNotes}/${result.totalNotes}\n"
            )

            append(
                "Octave adjustment: " +
                "${result.octaveShift} semitones\n\n"
            )

            append(warning)
            append("\n\nYour assignment will only change after approval.")
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(
                if (initialAssignment) {
                    "Approve initial monster?"
                } else {
                    "Approve monster change?"
                }
            )
            .setMessage(message)
            .setNeutralButton("▶ Audition") { _, _ -> }
            .setNegativeButton(
                if (initialAssignment) "Leave unassigned"
                else "Keep current"
            ) { _, _ ->
                MonsterAudioEngine.stop()
            }
            .setPositiveButton("Approve") { _, _ ->
                MonsterAudioEngine.stop()
                trackMapper.assign(parsedMidi, trackIndex, monsterId)

                expandedTrackCards.remove(trackIndex)

                exportMsmButton.isEnabled = false
                exportMsmButton.alpha = 0.55f

                Toast.makeText(
                    this,
                    "${result.monster.name} assigned.",
                    Toast.LENGTH_SHORT
                ).show()

                analyzeAllTracks()
            }
            .create()

        dialog.setOnShowListener {
            val neutralBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            neutralBtn?.setTextColor(accentColor)
            neutralBtn?.setOnClickListener {
                if (MonsterAudioEngine.isAuditioning(trackIndex, result.monster.id)) {
                    MonsterAudioEngine.stop()
                    neutralBtn.text = "▶ Audition"
                } else {
                    neutralBtn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    parsedMidi?.let { midi ->
                        parsedMidi?.tracks?.getOrNull(trackIndex)?.let { track ->
                            neutralBtn.text = "⏹ Stop"
                            MonsterAudioEngine.auditionTrack(
                                context = this@MainActivity,
                                trackIndex = trackIndex,
                                track = track,
                                monster = result.monster,
                                ticksPerBeat = midi.ticksPerBeat,
                                tempoBpm = midi.tempo,
                                onFinished = {
                                    runOnUiThread { neutralBtn.text = "▶ Audition" }
                                }
                            )
                        }
                    }
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.rgb(75, 190, 150))
        }

        dialog.setOnDismissListener {
            MonsterAudioEngine.stop()
        }

        dialog.show()
    }

    // CONVERSION VALIDATION

    private fun validateAllAssignments() {
        val midi = parsedMidi

        if (midi == null) {
            showMessage("No composition", "Import a MIDI file first.")
            return
        }

        val report = trackMapper.validateAll(midi)
        val allPartsPassed = report.allPartsPassed

        val message = buildString {
            append(
                "Requirement: Every track must have a role-compatible monster " +
                "accommodating 100% of its notes under a consistent octave shift " +
                "(or percussion matching for drum parts).\n\n"
            )
            append("Parts passing: ${report.passed.size}\n\n")

            if (report.missing.isNotEmpty()) {
                append("Unassigned parts:\n")
                report.missing.forEach { append("- $it\n") }
                append("\n")
            }

            if (report.incompatible.isNotEmpty()) {
                append("Incompatible or partial parts:\n")
                report.incompatible.forEach { append("- $it\n") }
                append("\n")
            }

            if (allPartsPassed) {
                append("All parts meet the requirement.\n")
                append(
                    "The composition is approved to proceed to conversion."
                )
            } else {
                append(
                    "Conversion remains locked until every part passes."
                )
            }
        }

        exportMsmButton.isEnabled = allPartsPassed

        exportMsmButton.alpha =
            if (allPartsPassed) 1f else 0.55f

        showMessage(
            if (allPartsPassed) "Composition approved"
            else "Composition not ready",
            message
        )
    }

    // ASSET & PROCEDURAL DRAWABLE HELPERS

    private fun loadTypeface(
        path: String,
        fallback: Typeface
    ): Typeface {
        return try {
            Typeface.createFromAsset(assets, path)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load font: $path", e)
            fallback
        }
    }

    private fun borderedCardDrawable(
        fillColor: Int = cardColor,
        strokeColor: Int = cardStrokeColor,
        radius: Float = dp(16).toFloat()
    ): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(cardTopColor, fillColor)
    ).apply {
        cornerRadius = radius
        setStroke(dp(1), strokeColor)
    }

    private fun createStudioButtonDrawable(): RippleDrawable {
        val base = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accentColor, cyanAccentColor)
        ).apply {
            cornerRadius = dp(14).toFloat()
        }
        return RippleDrawable(
            ColorStateList.valueOf(Color.argb(70, 255, 255, 255)),
            base,
            null
        )
    }

    // CUSTOM STUDIO PROGRESS BAR

    private fun createAssetProgressBar(): ProgressBar {
        val trackBg = GradientDrawable().apply {
            setColor(cardColor)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), cardStrokeColor)
        }
        val fillDrawable = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accentColor, cyanAccentColor)
        ).apply {
            cornerRadius = dp(12).toFloat()
        }

        val bar = ProgressBar(
            this,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            visibility = View.GONE

            progressDrawable = LayerDrawable(
                arrayOf(
                    trackBg,
                    ClipDrawable(
                        fillDrawable,
                        Gravity.START,
                        ClipDrawable.HORIZONTAL
                    )
                )
            ).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
        }

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(14)
        )

        params.topMargin = dp(8)
        params.bottomMargin = dp(12)
        bar.layoutParams = params

        return bar
    }

    // CARD HELPERS

    private fun createCard(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))

            background = borderedCardDrawable()

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            params.bottomMargin = dp(14)
            layoutParams = params
        }

    // SECTION HEADINGS

    private fun section(title: String): TextView =
        TextView(this).apply {
            text = title
            textSize = 15f
            letterSpacing = 0.08f
            typeface = headingTypeface
            setTextColor(accentColor)
            setShadowLayer(2f, 0f, 1f, shadowColor)
            setPadding(dp(2), dp(18), 0, dp(10))
        }

    // CARD HEADINGS

    private fun cardHeading(title: String): TextView =
        TextView(this).apply {
            text = title
            textSize = 18f
            typeface = headingTypeface
            setTextColor(textColor)
            setShadowLayer(2f, 0f, 1f, shadowColor)
            setPadding(0, dp(2), 0, dp(6))
        }

    // DESCRIPTION TEXT

    private fun detailText(value: String): TextView =
        TextView(this).apply {
            text = value
            textSize = 14.5f
            typeface = bodyTypeface
            setTextColor(mutedColor)
            setLineSpacing(3f, 1.08f)
            setPadding(0, dp(4), 0, dp(10))
        }

    // STATUS / INFORMATION PANELS

    private fun createCardText(value: String): TextView =
        TextView(this).apply {
            text = value
            textSize = 15f
            typeface = bodyTypeface
            setTextColor(textColor)
            setLineSpacing(3f, 1.08f)
            setPadding(dp(16), dp(14), dp(16), dp(14))

            background = borderedCardDrawable(cardColor, cardStrokeColor, dp(14).toFloat())

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

    // BUTTONS

    private fun createButton(
        title: String,
        action: () -> Unit
    ): Button =
        Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 16f
            typeface = bodyTypeface
            setTextColor(Color.rgb(11, 17, 23))

            background = createStudioButtonDrawable()

            setPadding(dp(16), dp(12), dp(16), dp(12))
            minHeight = dp(52)

            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                action()
            }

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            params.bottomMargin = dp(12)
            layoutParams = params
        }

    // STUDIO MIXER & ENSEMBLE TRANSPORT

    private fun createEnsembleTransportCard(): View {
        val card = createCard().apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        card.addView(
            TextView(this).apply {
                text = "STUDIO MIXER & PLAYBACK"
                textSize = 13f
                letterSpacing = 0.08f
                typeface = headingTypeface
                setTextColor(cyanAccentColor)
                setPadding(0, 0, 0, dp(10))
            }
        )

        ensemblePlayButton = createButton("▶ Play All Parts (Ensemble)") {
            val midi = parsedMidi
            if (midi == null) {
                showMessage("No composition", "Import a MIDI file first.")
                return@createButton
            }
            if (MonsterAudioEngine.isPlayingEnsemble()) {
                MonsterAudioEngine.stop()
            } else {
                val activeMap = mutableMapOf<Int, String>()
                midi.tracks.forEachIndexed { idx, track ->
                    if (track.notes.isEmpty()) return@forEachIndexed
                    val id = trackMapper.getAssignedMonsterId(idx) ?: selectedResults[idx]?.monster?.id
                    if (id != null) activeMap[idx] = id
                }
                if (activeMap.isEmpty()) {
                    showMessage("No playable parts", "No tracks with notes are ready for preview.")
                    return@createButton
                }
                MonsterAudioEngine.playUiConfirm(this)
                MonsterAudioEngine.startEnsemblePlayback(
                    context = this,
                    tracks = midi.tracks,
                    assignments = activeMap,
                    ticksPerBeat = midi.ticksPerBeat,
                    tempoBpm = midi.tempo
                )
            }
            refreshTransportButtons()
        }
        card.addView(ensemblePlayButton)

        val togglesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        loopToggleButton = Button(this).apply {
            isAllCaps = false
            textSize = 14f
            typeface = bodyTypeface
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiToggle(this@MainActivity)
                MonsterAudioEngine.setLoopEnabled(!MonsterAudioEngine.isLoopEnabled())
                refreshTransportButtons()
            }
        }
        togglesRow.addView(loopToggleButton)

        metronomeToggleButton = Button(this).apply {
            isAllCaps = false
            textSize = 14f
            typeface = bodyTypeface
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiToggle(this@MainActivity)
                MonsterAudioEngine.setMetronomeEnabled(!MonsterAudioEngine.isMetronomeEnabled())
                refreshTransportButtons()
            }
        }
        togglesRow.addView(metronomeToggleButton)
        card.addView(togglesRow)

        refreshTransportButtons()
        return card
    }

    private fun refreshTransportButtons() {
        if (!::ensemblePlayButton.isInitialized) return
        val ensemblePlaying = MonsterAudioEngine.isPlayingEnsemble()
        ensemblePlayButton.text = if (ensemblePlaying) "⏹ Stop Ensemble Playback" else "▶ Play All Parts (Ensemble)"
        ensemblePlayButton.background = if (ensemblePlaying) {
            rounded(dangerColor, dp(14).toFloat())
        } else {
            createStudioButtonDrawable()
        }
        ensemblePlayButton.setTextColor(if (ensemblePlaying) Color.WHITE else Color.rgb(11, 17, 23))

        val loopOn = MonsterAudioEngine.isLoopEnabled()
        loopToggleButton.text = if (loopOn) "🔁 Loop: ON" else "🔁 Loop: OFF"
        loopToggleButton.background = if (loopOn) {
            rounded(accentColor, dp(10).toFloat())
        } else {
            borderedCardDrawable(surfaceElevatedColor, cardStrokeColor, dp(10).toFloat())
        }
        loopToggleButton.setTextColor(if (loopOn) Color.rgb(11, 17, 23) else textColor)

        val metroOn = MonsterAudioEngine.isMetronomeEnabled()
        metronomeToggleButton.text = if (metroOn) "⏱ Click: ON" else "⏱ Click: OFF"
        metronomeToggleButton.background = if (metroOn) {
            rounded(cyanAccentColor, dp(10).toFloat())
        } else {
            borderedCardDrawable(surfaceElevatedColor, cardStrokeColor, dp(10).toFloat())
        }
        metronomeToggleButton.setTextColor(if (metroOn) Color.rgb(11, 17, 23) else textColor)
    }

    private fun createTrackMixerRow(trackIndex: Int): View {
        val mixerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = borderedCardDrawable(Color.rgb(16, 21, 28), cardStrokeColor, dp(10).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        }

        val isMuted = MonsterAudioEngine.isTrackMuted(trackIndex)
        val muteBtn = Button(this).apply {
            text = "M"
            contentDescription = "Mute part ${trackIndex + 1}"
            isAllCaps = false
            textSize = 13f
            typeface = headingTypeface
            minWidth = dp(48)
            minHeight = dp(48)
            setPadding(0, 0, 0, 0)
            background = rounded(
                if (isMuted) dangerColor else surfaceElevatedColor,
                dp(8).toFloat()
            )
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiToggle(this@MainActivity)
                MonsterAudioEngine.toggleMute(trackIndex)
                analyzeAllTracks()
            }
        }
        mixerRow.addView(muteBtn)

        val isSolo = MonsterAudioEngine.isTrackSolo(trackIndex)
        val soloBtn = Button(this).apply {
            text = "S"
            contentDescription = "Solo part ${trackIndex + 1}"
            isAllCaps = false
            textSize = 13f
            typeface = headingTypeface
            minWidth = dp(48)
            minHeight = dp(48)
            setPadding(0, 0, 0, 0)
            background = rounded(
                if (isSolo) Color.rgb(245, 158, 11) else surfaceElevatedColor,
                dp(8).toFloat()
            )
            setTextColor(if (isSolo) Color.rgb(11, 17, 23) else Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginEnd = dp(10)
            }
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiToggle(this@MainActivity)
                MonsterAudioEngine.toggleSolo(trackIndex)
                analyzeAllTracks()
            }
        }
        mixerRow.addView(soloBtn)

        val volLabel = TextView(this).apply {
            val pct = (MonsterAudioEngine.getTrackVolume(trackIndex) * 100).toInt()
            text = "${pct}%"
            textSize = 12f
            typeface = bodyTypeface
            setTextColor(mutedColor)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val volumeSeek = SeekBar(this).apply {
            max = 100
            progress = (MonsterAudioEngine.getTrackVolume(trackIndex) * 100).toInt().coerceIn(0, 100)
            contentDescription = "Volume for part ${trackIndex + 1}"
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(cyanAccentColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        MonsterAudioEngine.setTrackVolume(trackIndex, progress / 100f)
                        volLabel.text = "$progress%"
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        mixerRow.addView(volumeSeek)
        mixerRow.addView(volLabel)
        return mixerRow
    }

    // RESOLUTION SELECTOR

    private fun createResolutionSelector(): View {
        val container = createCard().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        val label = TextView(this).apply {
            text = "Quantization note resolution"
            textSize = 15f
            typeface = bodyTypeface
            setTextColor(textColor)
            setPadding(0, 0, 0, dp(10))
        }
        container.addView(label)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        resolutionButtons.clear()
        listOf(8 to "1/8", 16 to "1/16", 32 to "1/32").forEachIndexed { idx, (division, title) ->
            val btn = Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 16f
                typeface = bodyTypeface
                minHeight = dp(48)
                tag = "resolution_${division}_button"
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    MonsterAudioEngine.playUiTap(this@MainActivity)
                    selectedMinimumNote = division
                    refreshResolutionButtons()
                }
            }
            val params = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                if (idx > 0) leftMargin = dp(8)
            }
            row.addView(btn, params)
            resolutionButtons[division] = btn
        }

        refreshResolutionButtons()
        container.addView(row)
        return container
    }

    private fun refreshResolutionButtons() {
        resolutionButtons.forEach { (division, btn) ->
            val selected = division == selectedMinimumNote
            btn.background = if (selected) {
                GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(accentColor, cyanAccentColor)
                ).apply {
                    cornerRadius = dp(10).toFloat()
                }
            } else {
                GradientDrawable().apply {
                    setColor(surfaceElevatedColor)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), cardStrokeColor)
                }
            }
            btn.setTextColor(if (selected) Color.rgb(11, 17, 23) else textColor)
        }
    }

    // GENERAL UI HELPERS

    private fun rounded(
        color: Int,
        radius: Float
    ) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    // DIALOGS

    private fun showMessage(
        title: String,
        message: String
    ) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                ?.setTextColor(Color.rgb(75, 190, 150))
        }

        dialog.show()
    }
}
