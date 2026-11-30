package com.cyndyrfyrestudios.msmcmt

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Centralized Fantasy Monster Sanctum visual theme, typography,
 * carved-stone / glowing-rune drawables, and reusable UI factories.
 *
 * Original visual identity inspired by whimsical enchanted soundstages
 * without reusing proprietary game artwork or fonts.
 */
object StudioTheme {

    private const val TAG = "StudioTheme"

    // Vibrant celestial island twilight backdrop
    val bgTop = Color.rgb(15, 34, 45)
    val bgBottom = Color.rgb(8, 18, 26)

    // Carved ancient mossy bark & celestial crystal surfaces
    val stoneTop = Color.rgb(28, 62, 54)
    val stoneBottom = Color.rgb(18, 40, 35)
    val stoneElevated = Color.rgb(38, 82, 68)
    val stoneDeep = Color.rgb(12, 26, 22)

    // Magical glowing runes & celestial gold accents
    val runeStroke = Color.rgb(74, 138, 114)
    val goldStroke = Color.rgb(245, 182, 66)
    val runeEmerald = Color.rgb(52, 235, 159)
    val runeTeal = Color.rgb(56, 189, 248)
    val lanternAmber = Color.rgb(251, 191, 36)
    val lanternGold = Color.rgb(253, 224, 71)
    val amethystGlow = Color.rgb(192, 132, 252)
    val crimsonRuby = Color.rgb(244, 63, 94)

    // Parchment & magical star-glow typography colors
    val parchmentText = Color.rgb(254, 249, 235)
    val mossMuted = Color.rgb(182, 212, 198)
    val inkDark = Color.rgb(10, 18, 24)
    val shadowColor = Color.argb(190, 0, 0, 0)

    private var cachedHeading: Typeface? = null
    private var cachedBody: Typeface? = null
    private var cachedMono: Typeface? = null

    fun headingFont(context: Context): Typeface {
        return cachedHeading ?: loadFont(context, "fonts/Caprasimo-Regular.ttf", Typeface.DEFAULT_BOLD)
            .also { cachedHeading = it }
    }

    fun bodyFont(context: Context): Typeface {
        return cachedBody ?: loadFont(context, "fonts/Fredoka-VariableFont_wdth,wght.ttf", Typeface.SANS_SERIF)
            .also { cachedBody = it }
    }

    fun monoFont(context: Context): Typeface {
        return cachedMono ?: loadFont(context, "fonts/SourceCodePro-Black.ttf", Typeface.MONOSPACE)
            .also { cachedMono = it }
    }

    private fun loadFont(context: Context, path: String, fallback: Typeface): Typeface {
        return try {
            Typeface.createFromAsset(context.assets, path)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load font $path", e)
            fallback
        }
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun carvedCardDrawable(
        context: Context,
        topColor: Int = stoneTop,
        bottomColor: Int = stoneBottom,
        strokeColor: Int = runeStroke,
        radiusDp: Int = 18,
        strokeWidthDp: Int = 1
    ): LayerDrawable {
        val radiusPx = dp(context, radiusDp).toFloat()
        val strokePx = dp(context, strokeWidthDp).coerceAtLeast(1)

        val body = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(topColor, bottomColor)
        ).apply {
            cornerRadius = radiusPx
            setStroke(strokePx, strokeColor)
        }

        val innerRim = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = (radiusPx - strokePx).coerceAtLeast(4f)
            setStroke(1, Color.argb(42, 252, 211, 77))
        }

        return LayerDrawable(arrayOf(body, innerRim)).apply {
            setLayerInset(1, strokePx, strokePx, strokePx, strokePx)
        }
    }

    fun crystalButtonDrawable(
        context: Context,
        startColor: Int = runeEmerald,
        endColor: Int = runeTeal,
        rimColor: Int = Color.argb(140, 252, 211, 77),
        radiusDp: Int = 14
    ): RippleDrawable {
        val base = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(startColor, endColor)
        ).apply {
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1).coerceAtLeast(1), rimColor)
        }
        return RippleDrawable(
            ColorStateList.valueOf(Color.argb(85, 255, 255, 255)),
            base,
            null
        )
    }

    fun flatPillDrawable(
        context: Context,
        fillColor: Int,
        strokeColor: Int = runeStroke,
        radiusDp: Int = 12
    ): RippleDrawable {
        val base = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1).coerceAtLeast(1), strokeColor)
        }
        return RippleDrawable(
            ColorStateList.valueOf(Color.argb(60, 255, 255, 255)),
            base,
            null
        )
    }

    fun solidRounded(color: Int, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx
        }

    fun statusHeadline(result: MonsterCompatibility): String {
        return when (result.status) {
            CompatibilityStatus.FULL_MATCH -> "Full match (0 st)"
            CompatibilityStatus.OCTAVE_ADJUSTABLE -> "Full fit (${result.octaveShift} st)"
            CompatibilityStatus.PERCUSSION_MATCH -> "Percussion match"
            CompatibilityStatus.PARTIAL_MATCH -> "Partial (${result.compatibleNotes}/${result.totalNotes} notes)"
            CompatibilityStatus.UNKNOWN -> "Unverified range"
            CompatibilityStatus.INCOMPATIBLE -> "Incompatible"
        }
    }

    fun sectionHeader(context: Context, title: String): View {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 2), dp(context, 18), dp(context, 2), dp(context, 10))

            addView(
                TextView(context).apply {
                    text = "✦ $title"
                    textSize = 15f
                    letterSpacing = 0.08f
                    typeface = headingFont(context)
                    setTextColor(lanternGold)
                    setShadowLayer(3f, 0f, 1.5f, shadowColor)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(context, 10) }
                }
            )

            addView(
                View(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(goldStroke, runeStroke, Color.TRANSPARENT)
                    ).apply { cornerRadius = dp(context, 2).toFloat() }
                    layoutParams = LinearLayout.LayoutParams(0, dp(context, 2), 1f)
                }
            )
        }
    }

    fun createCard(context: Context, bottomMarginDp: Int = 14): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16))
            background = carvedCardDrawable(context)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, bottomMarginDp)
            }
        }

    fun cardHeading(context: Context, title: String): TextView =
        TextView(context).apply {
            text = title
            textSize = 18f
            typeface = headingFont(context)
            setTextColor(parchmentText)
            setShadowLayer(2f, 0f, 1f, shadowColor)
            setPadding(0, dp(context, 2), 0, dp(context, 6))
        }

    fun detailText(context: Context, value: String): TextView =
        TextView(context).apply {
            text = value
            textSize = 14.5f
            typeface = bodyFont(context)
            setTextColor(mossMuted)
            setLineSpacing(3f, 1.08f)
            setPadding(0, dp(context, 4), 0, dp(context, 10))
        }

    fun createStatusPanel(context: Context, value: String): TextView =
        TextView(context).apply {
            text = value
            textSize = 15f
            typeface = bodyFont(context)
            setTextColor(parchmentText)
            setLineSpacing(3f, 1.08f)
            setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14))
            background = carvedCardDrawable(
                context = context,
                topColor = stoneBottom,
                bottomColor = stoneDeep,
                strokeColor = runeStroke,
                radiusDp = 14
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 12)
            }
        }

    fun createPrimaryButton(
        context: Context,
        title: String,
        tagName: String? = null,
        hapticsCheck: () -> Boolean = { true },
        action: () -> Unit
    ): Button =
        Button(context).apply {
            text = title
            isAllCaps = false
            textSize = 16f
            typeface = headingFont(context)
            setTextColor(inkDark)
            tag = tagName
            background = crystalButtonDrawable(context)
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
            minHeight = dp(context, 52)
            setOnClickListener { v ->
                if (hapticsCheck()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiTap(context)
                action()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 12)
            }
        }

    fun createSecondaryButton(
        context: Context,
        title: String,
        tagName: String? = null,
        hapticsCheck: () -> Boolean = { true },
        action: () -> Unit
    ): Button =
        Button(context).apply {
            text = title
            isAllCaps = false
            textSize = 14.5f
            typeface = bodyFont(context)
            setTextColor(parchmentText)
            tag = tagName
            background = flatPillDrawable(context, stoneElevated, runeStroke, radiusDp = 12)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            minHeight = dp(context, 48)
            setOnClickListener { v ->
                if (hapticsCheck()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                MonsterAudioEngine.playUiTap(context)
                action()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 10)
            }
        }

    fun createPortraitCrest(
        context: Context,
        monster: Monster,
        sizeDp: Int,
        isAuditioning: Boolean = false
    ): View {
        val palette = MonsterVisuals.getPalette(monster)
        val crestStroke = if (isAuditioning) lanternGold else palette.accentColor
        val frameSize = dp(context, sizeDp + 6)

        val frame = FrameLayout(context).apply {
            setPadding(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(stoneElevated, stoneDeep)
            ).apply {
                cornerRadius = dp(context, 14).toFloat()
                setStroke(dp(context, if (isAuditioning) 2 else 1).coerceAtLeast(2), crestStroke)
            }
            layoutParams = LinearLayout.LayoutParams(frameSize, frameSize).apply {
                marginEnd = dp(context, 12)
            }
        }

        val portrait = MonsterAudioEngine.loadPortraitBitmap(context, monster.id)
        if (portrait != null) {
            frame.addView(
                ImageView(context).apply {
                    setImageBitmap(portrait)
                    contentDescription = "${monster.name} instrument crest"
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
            )
        } else {
            frame.addView(
                MonsterVisuals.createAvatarView(context, monster, sizeDp).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
            )
        }

        return frame
    }

    fun createCrystalProgressBar(context: Context): ProgressBar {
        val trackBg = GradientDrawable().apply {
            setColor(stoneDeep)
            cornerRadius = dp(context, 12).toFloat()
            setStroke(dp(context, 1), runeStroke)
        }
        val fillDrawable = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(runeEmerald, lanternAmber)
        ).apply {
            cornerRadius = dp(context, 12).toFloat()
        }

        return ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            progressDrawable = LayerDrawable(
                arrayOf(
                    trackBg,
                    ClipDrawable(fillDrawable, Gravity.START, ClipDrawable.HORIZONTAL)
                )
            ).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 14)
            ).apply {
                topMargin = dp(context, 8)
                bottomMargin = dp(context, 12)
            }
        }
    }
}
