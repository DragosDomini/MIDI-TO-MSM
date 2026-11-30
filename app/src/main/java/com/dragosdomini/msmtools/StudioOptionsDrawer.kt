package com.cyndyrfyrestudios.msmcmt

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback

/**
 * Top Sanctum bar + slide-out Hamburger Menu Drawer for Volume Controls,
 * Studio Audio toggles, Ensemble Playback controls, and Quantization options.
 */
class StudioOptionsDrawer(
    private val activity: ComponentActivity,
    private val getSelectedMinimumNote: () -> Int,
    private val onSelectMinimumNote: (Int) -> Unit,
    private val isHapticsEnabled: () -> Boolean,
    private val onToggleHaptics: (Boolean) -> Unit,
    private val onRefreshMainUi: () -> Unit
) {

    var isOpen: Boolean = false
        private set

    private lateinit var scrimView: View
    private lateinit var drawerPanel: LinearLayout
    private lateinit var topVolumeBadge: TextView

    private lateinit var masterVolumeSeek: SeekBar
    private lateinit var masterVolumeValue: TextView
    private lateinit var metronomeVolumeSeek: SeekBar
    private lateinit var metronomeVolumeValue: TextView

    private lateinit var uiSfxToggleButton: Button
    private lateinit var drawerLoopToggleButton: Button
    private lateinit var drawerMetronomeToggleButton: Button
    private lateinit var hapticsToggleButton: Button
    private val drawerResolutionButtons = mutableMapOf<Int, Button>()

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            close()
        }
    }

    fun attachToRoot(rootFrame: FrameLayout, mainScroll: ScrollView): LinearLayout {
        activity.onBackPressedDispatcher.addCallback(activity, backPressedCallback)

        val topBar = createTopStudioBar()
        val mainColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(topBar)
            addView(
                mainScroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            )
        }
        rootFrame.addView(mainColumn)

        scrimView = View(activity).apply {
            setBackgroundColor(Color.argb(175, 4, 8, 7))
            visibility = View.GONE
            alpha = 0f
            isClickable = true
            contentDescription = "Close options menu"
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { close() }
        }
        rootFrame.addView(scrimView)

        drawerPanel = buildDrawerPanel()
        rootFrame.addView(drawerPanel)

        syncState()
        return mainColumn
    }

    private fun createTopStudioBar(): LinearLayout {
        val ctx = activity
        val padH = StudioTheme.dp(ctx, 12)
        val padV = StudioTheme.dp(ctx, 8)

        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(StudioTheme.stoneTop, StudioTheme.stoneDeep)
            ).apply {
                setStroke(StudioTheme.dp(ctx, 1), StudioTheme.runeStroke)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val topInset = insets.systemWindowInsetTop
                v.setPadding(padH, padV + topInset, padH, padV)
                insets
            }

            val menuButton = ImageButton(ctx).apply {
                setImageResource(R.drawable.ic_menu_hamburger)
                setColorFilter(StudioTheme.lanternGold)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = "Open options and volume controls"
                tag = "hamburger_menu_button"
                background = StudioTheme.flatPillDrawable(
                    ctx,
                    StudioTheme.stoneElevated,
                    StudioTheme.goldStroke,
                    radiusDp = 12
                )
                val sizePx = StudioTheme.dp(ctx, 48)
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = StudioTheme.dp(ctx, 12)
                }
                setOnClickListener { v ->
                    performHaptic(v)
                    MonsterAudioEngine.playUiTap(ctx)
                    toggle()
                }
            }
            addView(menuButton)

            val titleCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleCol.addView(
                TextView(ctx).apply {
                    text = "SANCTUM STUDIO"
                    textSize = 17f
                    typeface = StudioTheme.headingFont(ctx)
                    setTextColor(StudioTheme.parchmentText)
                    setShadowLayer(2f, 0f, 1f, StudioTheme.shadowColor)
                }
            )
            titleCol.addView(
                TextView(ctx).apply {
                    text = "Options & Volume Mixer"
                    textSize = 12f
                    typeface = StudioTheme.bodyFont(ctx)
                    setTextColor(StudioTheme.mossMuted)
                }
            )
            addView(titleCol)

            topVolumeBadge = TextView(ctx).apply {
                textSize = 13f
                typeface = StudioTheme.monoFont(ctx)
                setTextColor(StudioTheme.lanternGold)
                gravity = Gravity.CENTER
                tag = "top_master_volume_badge"
                contentDescription = "Master volume indicator, tap to adjust volume controls"
                minHeight = StudioTheme.dp(ctx, 48)
                minWidth = StudioTheme.dp(ctx, 78)
                setPadding(StudioTheme.dp(ctx, 12), 0, StudioTheme.dp(ctx, 12), 0)
                background = StudioTheme.flatPillDrawable(
                    ctx,
                    StudioTheme.stoneElevated,
                    StudioTheme.goldStroke,
                    radiusDp = 12
                )
                setOnClickListener { v ->
                    performHaptic(v)
                    MonsterAudioEngine.playUiTap(ctx)
                    open()
                }
            }
            addView(topVolumeBadge)
        }
    }

    private fun buildDrawerPanel(): LinearLayout {
        val ctx = activity
        val drawerWidth = StudioTheme.dp(ctx, 316)

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            translationX = -drawerWidth.toFloat()
            elevation = StudioTheme.dp(ctx, 16).toFloat()
            isClickable = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(StudioTheme.stoneTop, StudioTheme.bgBottom)
            ).apply {
                setStroke(StudioTheme.dp(ctx, 1), StudioTheme.goldStroke)
            }
            layoutParams = FrameLayout.LayoutParams(
                drawerWidth,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.START
            )
        }

        val drawerScroll = ScrollView(ctx).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val padH = StudioTheme.dp(ctx, 16)
        val padTop = StudioTheme.dp(ctx, 16)
        val padBottom = StudioTheme.dp(ctx, 28)

        val drawerContent = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padTop, padH, padBottom)
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val bottomInset = insets.systemWindowInsetBottom
                v.setPadding(padH, padTop + topInset, padH, padBottom + bottomInset)
                insets
            }
        }

        // Drawer header
        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = StudioTheme.dp(ctx, 14) }
        }
        headerRow.addView(
            TextView(ctx).apply {
                text = "✦ STUDIO OPTIONS"
                textSize = 19f
                typeface = StudioTheme.headingFont(ctx)
                setTextColor(StudioTheme.lanternGold)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        headerRow.addView(
            ImageButton(ctx).apply {
                setImageResource(R.drawable.ic_close)
                setColorFilter(StudioTheme.parchmentText)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = "Close options menu"
                tag = "close_menu_button"
                background = StudioTheme.flatPillDrawable(ctx, StudioTheme.stoneElevated, StudioTheme.runeStroke, 12)
                val sizePx = StudioTheme.dp(ctx, 48)
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
                setOnClickListener { v ->
                    performHaptic(v)
                    MonsterAudioEngine.playUiTap(ctx)
                    close()
                }
            }
        )
        drawerContent.addView(headerRow)

        // Volume Controls section
        drawerContent.addView(drawerSectionTitle("VOLUME CONTROLS"))

        val volumeCard = StudioTheme.createCard(ctx, bottomMarginDp = 14)

        val (masterRow, masterSeek, masterVal) = createVolumeSliderRow(
            label = "Master Volume",
            tagName = "master_volume_seekbar",
            accent = StudioTheme.runeEmerald,
            initialPct = (MonsterAudioEngine.getMasterVolume() * 100).toInt()
        ) { pct ->
            MonsterAudioEngine.setMasterVolume(pct / 100f)
            syncVolumeLabelsOnly()
        }
        masterVolumeSeek = masterSeek
        masterVolumeValue = masterVal
        volumeCard.addView(masterRow)

        val (metroRow, metroSeek, metroVal) = createVolumeSliderRow(
            label = "Metronome Click Volume",
            tagName = "metronome_volume_seekbar",
            accent = StudioTheme.lanternAmber,
            initialPct = (MonsterAudioEngine.getMetronomeVolume() * 100).toInt()
        ) { pct ->
            MonsterAudioEngine.setMetronomeVolume(pct / 100f)
            syncVolumeLabelsOnly()
        }
        metronomeVolumeSeek = metroSeek
        metronomeVolumeValue = metroVal
        volumeCard.addView(metroRow)

        uiSfxToggleButton = StudioTheme.createSecondaryButton(
            ctx,
            title = "",
            tagName = "ui_sfx_toggle_button",
            hapticsCheck = isHapticsEnabled
        ) {
            MonsterAudioEngine.setUiSfxEnabled(!MonsterAudioEngine.isUiSfxEnabled())
            if (MonsterAudioEngine.isUiSfxEnabled()) {
                MonsterAudioEngine.playUiToggle(ctx)
            }
            syncState()
        }
        volumeCard.addView(uiSfxToggleButton)

        volumeCard.addView(
            StudioTheme.createSecondaryButton(
                ctx,
                title = "Unmute All & Clear Solo",
                tagName = "clear_mute_solo_button",
                hapticsCheck = isHapticsEnabled
            ) {
                MonsterAudioEngine.clearMuteAndSolo()
                onRefreshMainUi()
                syncState()
            }
        )

        volumeCard.addView(
            StudioTheme.createSecondaryButton(
                ctx,
                title = "Reset Mixer & Volumes",
                tagName = "reset_mixer_button",
                hapticsCheck = isHapticsEnabled
            ) {
                MonsterAudioEngine.resetMixerState()
                onRefreshMainUi()
                syncState()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
            }
        )

        drawerContent.addView(volumeCard)

        // Playback Options section
        drawerContent.addView(drawerSectionTitle("PLAYBACK OPTIONS"))

        val playbackCard = StudioTheme.createCard(ctx, bottomMarginDp = 14)

        drawerLoopToggleButton = StudioTheme.createSecondaryButton(
            ctx,
            title = "",
            tagName = "drawer_loop_toggle_button",
            hapticsCheck = isHapticsEnabled
        ) {
            MonsterAudioEngine.playUiToggle(ctx)
            MonsterAudioEngine.setLoopEnabled(!MonsterAudioEngine.isLoopEnabled())
            onRefreshMainUi()
            syncState()
        }
        playbackCard.addView(drawerLoopToggleButton)

        drawerMetronomeToggleButton = StudioTheme.createSecondaryButton(
            ctx,
            title = "",
            tagName = "drawer_metronome_toggle_button",
            hapticsCheck = isHapticsEnabled
        ) {
            MonsterAudioEngine.playUiToggle(ctx)
            MonsterAudioEngine.setMetronomeEnabled(!MonsterAudioEngine.isMetronomeEnabled())
            onRefreshMainUi()
            syncState()
        }
        playbackCard.addView(drawerMetronomeToggleButton)

        playbackCard.addView(
            Button(ctx).apply {
                text = "⏹ Stop Playback"
                isAllCaps = false
                textSize = 14.5f
                typeface = StudioTheme.bodyFont(ctx)
                setTextColor(Color.WHITE)
                tag = "drawer_stop_playback_button"
                minHeight = StudioTheme.dp(ctx, 48)
                background = StudioTheme.flatPillDrawable(ctx, StudioTheme.crimsonRuby, StudioTheme.lanternGold, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener { v ->
                    performHaptic(v)
                    MonsterAudioEngine.stop()
                    onRefreshMainUi()
                    syncState()
                }
            }
        )

        drawerContent.addView(playbackCard)

        // Conversion & Studio Options section
        drawerContent.addView(drawerSectionTitle("CONVERSION & STUDIO"))

        val studioCard = StudioTheme.createCard(ctx, bottomMarginDp = 8)
        studioCard.addView(
            TextView(ctx).apply {
                text = "Quantization Grid"
                textSize = 14f
                typeface = StudioTheme.bodyFont(ctx)
                setTextColor(StudioTheme.parchmentText)
                setPadding(0, 0, 0, StudioTheme.dp(ctx, 8))
            }
        )

        val resRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = StudioTheme.dp(ctx, 12) }
        }
        drawerResolutionButtons.clear()
        listOf(8 to "1/8", 16 to "1/16", 32 to "1/32").forEachIndexed { idx, (division, label) ->
            val btn = Button(ctx).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                typeface = StudioTheme.monoFont(ctx)
                minHeight = StudioTheme.dp(ctx, 48)
                tag = "drawer_resolution_$division"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = StudioTheme.dp(ctx, 8)
                }
                setOnClickListener { v ->
                    performHaptic(v)
                    MonsterAudioEngine.playUiTap(ctx)
                    onSelectMinimumNote(division)
                    onRefreshMainUi()
                    syncState()
                }
            }
            drawerResolutionButtons[division] = btn
            resRow.addView(btn)
        }
        studioCard.addView(resRow)

        hapticsToggleButton = StudioTheme.createSecondaryButton(
            ctx,
            title = "",
            tagName = "haptics_toggle_button",
            hapticsCheck = isHapticsEnabled
        ) {
            onToggleHaptics(!isHapticsEnabled())
            syncState()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        }
        studioCard.addView(hapticsToggleButton)

        drawerContent.addView(studioCard)
        drawerScroll.addView(drawerContent)
        panel.addView(drawerScroll)
        return panel
    }

    private fun drawerSectionTitle(title: String): TextView =
        TextView(activity).apply {
            text = "✦ $title"
            textSize = 12.5f
            letterSpacing = 0.08f
            typeface = StudioTheme.headingFont(activity)
            setTextColor(StudioTheme.runeEmerald)
            setPadding(StudioTheme.dp(activity, 2), StudioTheme.dp(activity, 4), 0, StudioTheme.dp(activity, 8))
        }

    private fun createVolumeSliderRow(
        label: String,
        tagName: String,
        accent: Int,
        initialPct: Int,
        onProgressChanged: (Int) -> Unit
    ): Triple<LinearLayout, SeekBar, TextView> {
        val ctx = activity
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = StudioTheme.dp(ctx, 12) }
        }

        val labelRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = StudioTheme.dp(ctx, 4) }
        }

        labelRow.addView(
            TextView(ctx).apply {
                text = label
                textSize = 14f
                typeface = StudioTheme.bodyFont(ctx)
                setTextColor(StudioTheme.parchmentText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )

        val valueView = TextView(ctx).apply {
            text = "${initialPct.coerceIn(0, 100)}%"
            textSize = 13f
            typeface = StudioTheme.monoFont(ctx)
            setTextColor(accent)
        }
        labelRow.addView(valueView)
        container.addView(labelRow)

        val seek = SeekBar(ctx).apply {
            max = 100
            progress = initialPct.coerceIn(0, 100)
            tag = tagName
            contentDescription = label
            minHeight = StudioTheme.dp(ctx, 48)
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(StudioTheme.lanternGold)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        onProgressChanged(progress)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(seek)

        return Triple(container, seek, valueView)
    }

    fun toggle() {
        if (isOpen) close() else open()
    }

    fun open() {
        if (isOpen) return
        isOpen = true
        backPressedCallback.isEnabled = true
        syncState()

        scrimView.visibility = View.VISIBLE
        scrimView.animate().alpha(1f).setDuration(220).start()

        drawerPanel.visibility = View.VISIBLE
        drawerPanel.animate().translationX(0f).setDuration(240).start()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        backPressedCallback.isEnabled = false

        val drawerWidth = StudioTheme.dp(activity, 316).toFloat()
        scrimView.animate()
            .alpha(0f)
            .setDuration(200)
            .withEndAction {
                if (!isOpen) scrimView.visibility = View.GONE
            }
            .start()

        drawerPanel.animate()
            .translationX(-drawerWidth)
            .setDuration(220)
            .withEndAction {
                if (!isOpen) drawerPanel.visibility = View.GONE
            }
            .start()
    }

    fun syncVolumeLabelsOnly() {
        val masterPct = (MonsterAudioEngine.getMasterVolume() * 100).toInt().coerceIn(0, 100)
        val metroPct = (MonsterAudioEngine.getMetronomeVolume() * 100).toInt().coerceIn(0, 100)
        if (::topVolumeBadge.isInitialized) {
            topVolumeBadge.text = "Vol $masterPct%"
        }
        if (::masterVolumeValue.isInitialized) {
            masterVolumeValue.text = "$masterPct%"
        }
        if (::metronomeVolumeValue.isInitialized) {
            metronomeVolumeValue.text = "$metroPct%"
        }
    }

    fun syncState() {
        val masterPct = (MonsterAudioEngine.getMasterVolume() * 100).toInt().coerceIn(0, 100)
        val metroPct = (MonsterAudioEngine.getMetronomeVolume() * 100).toInt().coerceIn(0, 100)

        if (::masterVolumeSeek.isInitialized && masterVolumeSeek.progress != masterPct) {
            masterVolumeSeek.progress = masterPct
        }
        if (::metronomeVolumeSeek.isInitialized && metronomeVolumeSeek.progress != metroPct) {
            metronomeVolumeSeek.progress = metroPct
        }
        syncVolumeLabelsOnly()

        if (::uiSfxToggleButton.isInitialized) {
            val sfxOn = MonsterAudioEngine.isUiSfxEnabled()
            uiSfxToggleButton.text = if (sfxOn) "UI Sound Effects: ON" else "UI Sound Effects: OFF"
            styleToggleButton(uiSfxToggleButton, sfxOn, StudioTheme.runeEmerald)
        }

        if (::drawerLoopToggleButton.isInitialized) {
            val loopOn = MonsterAudioEngine.isLoopEnabled()
            drawerLoopToggleButton.text = if (loopOn) "🔁 Loop Playback: ON" else "🔁 Loop Playback: OFF"
            styleToggleButton(drawerLoopToggleButton, loopOn, StudioTheme.runeEmerald)
        }

        if (::drawerMetronomeToggleButton.isInitialized) {
            val metroOn = MonsterAudioEngine.isMetronomeEnabled()
            drawerMetronomeToggleButton.text = if (metroOn) "⏱ Metronome Click: ON" else "⏱ Metronome Click: OFF"
            styleToggleButton(drawerMetronomeToggleButton, metroOn, StudioTheme.lanternAmber)
        }

        if (::hapticsToggleButton.isInitialized) {
            val hapticsOn = isHapticsEnabled()
            hapticsToggleButton.text = if (hapticsOn) "Haptic Feedback: ON" else "Haptic Feedback: OFF"
            styleToggleButton(hapticsToggleButton, hapticsOn, StudioTheme.amethystGlow)
        }

        val currentMinNote = getSelectedMinimumNote()
        drawerResolutionButtons.forEach { (division, btn) ->
            val selected = division == currentMinNote
            btn.background = if (selected) {
                StudioTheme.crystalButtonDrawable(activity, radiusDp = 10)
            } else {
                StudioTheme.flatPillDrawable(activity, StudioTheme.stoneElevated, StudioTheme.runeStroke, 10)
            }
            btn.setTextColor(if (selected) StudioTheme.inkDark else StudioTheme.parchmentText)
        }
    }

    private fun styleToggleButton(btn: Button, active: Boolean, activeColor: Int) {
        if (active) {
            btn.background = StudioTheme.crystalButtonDrawable(
                activity,
                startColor = activeColor,
                endColor = StudioTheme.runeTeal,
                radiusDp = 10
            )
            btn.setTextColor(StudioTheme.inkDark)
        } else {
            btn.background = StudioTheme.flatPillDrawable(
                activity,
                StudioTheme.stoneElevated,
                StudioTheme.runeStroke,
                10
            )
            btn.setTextColor(StudioTheme.parchmentText)
        }
    }

    private fun performHaptic(view: View) {
        if (isHapticsEnabled()) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }
}
