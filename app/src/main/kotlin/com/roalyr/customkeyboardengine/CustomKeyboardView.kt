package com.roalyr.customkeyboardengine

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View

class CustomKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface OnKeyboardActionListener {
        fun onKey(code: Int?, label: CharSequence?)
    }

    private data class ResolvedPalette(
        val keyboardBackgroundColor: Int,
        val keyBackgroundColor: Int,
        val keyModifierBackgroundColor: Int,
        val keyLabelTextColor: Int,
        val keyLabelLongPressTextColor: Int,
        val keyIconColor: Int,
        val keyModifierIconColor: Int,
        val keyModifierLabelTextColor: Int,
        val keyModifierSmallLabelTextColor: Int
    )

    // Keyboard data.
    var keyboard: CustomKeyboard? = null
    private var keys: List<Key>? = null

    // Drawing.
    private val paint: Paint = Paint().apply {
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        alpha = 255
    }
    private val keyBounds = RectF()
    private val iconCache = mutableMapOf<String, Drawable?>()
    private var cachedPalette: ResolvedPalette? = null

    // Scaling factors for rendering.
    private var scaleX = 1f
    private var scaleY = 1f

    // Logical dimensions of the keyboard (unscaled)
    private var logicalWidth = 0f
    private var logicalHeight = 0f

    // Settings from SettingsManager
    private var settings: KeyboardSettings = KeyboardSettings()

    private var keyboardActionListener: OnKeyboardActionListener? = null
    private var hidTouchController: HidTouchController? = null
    private var isShiftOn = false
    private var isCtrlOn = false
    private var isAltOn = false
    private var isCapsLockOn = false

    private val handler = Handler(Looper.getMainLooper())
    private val touchScheduler = object : TouchScheduler {
        override fun nowUptimeMillis(): Long = SystemClock.uptimeMillis()
        override fun postAtUptime(runnable: Runnable, uptimeMillis: Long) {
            handler.postAtTime(runnable, uptimeMillis)
        }
        override fun removeCallbacks(runnable: Runnable) {
            handler.removeCallbacks(runnable)
        }
    }
    private val touchController = KeyTouchController(
        scheduler = touchScheduler,
        onKeyAction = { code, label -> keyboardActionListener?.onKey(code, label) }
    )

    companion object {
        private const val TAG = "CustomKeyboardView"
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun updateKeyboard(keyboard: CustomKeyboard) {
        this.keyboard = keyboard
        keys = keyboard.getAllKeys()
        recalculateScale()
        requestLayout()
        invalidateAllKeys()
    }

    /**
     * Updates the keyboard settings used for rendering.
     * @param settings The [KeyboardSettings] to apply.
     */
    fun updateSettings(settings: KeyboardSettings) {
        if (this.settings == settings) return

        val layoutHeightChanged =
            this.settings.defaultKeyHeight != settings.defaultKeyHeight ||
                this.settings.defaultLogicalRowGap != settings.defaultLogicalRowGap
        this.settings = settings
        cachedPalette = null
        if (layoutHeightChanged) {
            requestLayout()
        }
        invalidate()
    }

    fun cancelAllEvents() {
        touchController.cancelAll()
        hidTouchController?.cancelAll()
        handler.removeCallbacksAndMessages(null)
    }

    internal fun createHidTouchScheduler(): TouchScheduler = touchScheduler

    internal fun setHidTouchController(controller: HidTouchController?) {
        hidTouchController?.cancelAll()
        hidTouchController = controller
    }

    fun getResolvedBackgroundColor(): Int = getOrResolvePalette().keyboardBackgroundColor

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelAllEvents()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            cancelAllEvents()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            cancelAllEvents()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        cachedPalette = null
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
    }

    fun setOnKeyboardActionListener(listener: OnKeyboardActionListener) {
        keyboardActionListener = listener
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val actionMasked = event.actionMasked
        val pointerIndex = event.actionIndex
        val pointerId = event.getPointerId(pointerIndex)

        val hidController = hidTouchController
        if (hidController != null) {
            when (actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val safeScaleX = if (scaleX > 0f) scaleX else 1f
                    val safeScaleY = if (scaleY > 0f) scaleY else 1f
                    val viewX = event.getX(pointerIndex)
                    val viewY = event.getY(pointerIndex)
                    val logicalX = (viewX / safeScaleX) + settings.touchCorrectionX
                    val logicalY = (viewY / safeScaleY) + settings.touchCorrectionY
                    val key = keyboard?.getKeyAt(logicalX, logicalY)
                    val pointerDownUptime = if (actionMasked == MotionEvent.ACTION_DOWN) {
                        event.downTime
                    } else {
                        event.eventTime
                    }
                    hidController.onPointerDown(pointerId, key, viewX, viewY, pointerDownUptime)
                }

                MotionEvent.ACTION_MOVE -> {
                    val historySize = event.historySize
                    val pointerCount = event.pointerCount
                    for (h in 0 until historySize) {
                        for (i in 0 until pointerCount) {
                            hidController.onPointerMove(
                                event.getPointerId(i),
                                event.getHistoricalX(i, h),
                                event.getHistoricalY(i, h)
                            )
                        }
                    }
                    for (i in 0 until pointerCount) {
                        hidController.onPointerMove(event.getPointerId(i), event.getX(i), event.getY(i))
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    hidController.onPointerUp(pointerId)
                    performClick()
                }

                MotionEvent.ACTION_CANCEL -> {
                    cancelAllEvents()
                }
            }
            return true
        }

        when (actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val safeScaleX = if (scaleX > 0f) scaleX else 1f
                val safeScaleY = if (scaleY > 0f) scaleY else 1f
                val logicalX = (event.getX(pointerIndex) / safeScaleX) + settings.touchCorrectionX
                val logicalY = (event.getY(pointerIndex) / safeScaleY) + settings.touchCorrectionY
                val key = keyboard?.getKeyAt(logicalX, logicalY)
                val pointerDownUptime = if (actionMasked == MotionEvent.ACTION_DOWN) {
                    event.downTime
                } else {
                    event.eventTime
                }
                touchController.onPointerDown(pointerId, key, pointerDownUptime)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                touchController.onPointerUp(pointerId)
                performClick()
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelAllEvents()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    /////////////////////////////////////
    // RENDERED VIEW SCALING LOGIC
    private fun calculateKeyboardHeight(context: Context): Float {
        val keyboard = keyboard ?: return 0f
        var totalHeight = 0f

        keyboard.rows.forEach { row ->
            val rowHeight = row.defaultKeyHeight ?: settings.defaultKeyHeight
            val rowGap = row.logicalRowGap ?: settings.defaultLogicalRowGap
            totalHeight += (rowHeight + rowGap).toPx(context)
        }

        return totalHeight
    }

    private fun Float.toPx(context: Context): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, this, context.resources.displayMetrics
        )
    }

    /////////////////////////////////////
    // MEASURE VIEW DIMENSIONS
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = calculateKeyboardHeight(context)

        val measuredWidth = when (MeasureSpec.getMode(widthMeasureSpec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(widthMeasureSpec)
            MeasureSpec.AT_MOST -> MeasureSpec.getSize(widthMeasureSpec)
            else -> maxOf(suggestedMinimumWidth, resources.displayMetrics.widthPixels)
        }

        val measuredHeight = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec).toFloat()
            MeasureSpec.AT_MOST -> minOf(desiredHeight, MeasureSpec.getSize(heightMeasureSpec).toFloat())
            else -> desiredHeight
        }

        setMeasuredDimension(measuredWidth, measuredHeight.toInt())
    }

    /////////////////////////////////////
    // ON SIZE CHANGE: CALCULATE SCALES
    private fun recalculateScale(w: Int = width, h: Int = height) {
        val kb = keyboard ?: return
        logicalWidth = kb.totalLogicalWidth
        logicalHeight = kb.totalLogicalHeight
        scaleX = if (logicalWidth > 0f && w > 0) w / logicalWidth else 1f
        scaleY = if (logicalHeight > 0f && h > 0) h / logicalHeight else 1f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recalculateScale(w, h)
    }

    private fun getOrResolvePalette(): ResolvedPalette {
        cachedPalette?.let { return it }

        val accentColor = ColorUtils.parseHexColor(settings.customAccentColor)
            ?: context.applicationContext?.resolveThemeColor(android.R.attr.colorAccent, 0)?.takeIf { it != 0 }
            ?: context.resolveThemeColor(android.R.attr.colorAccent, Constants.DEFAULT_ACCENT_COLOR)

        val isDarkTheme = when (settings.themeMode) {
            Constants.THEME_MODE_DARK -> true
            Constants.THEME_MODE_LIGHT -> false
            else -> try {
                (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            } catch (e: Exception) {
                Log.w(TAG, "Failed to detect UI mode, falling back to dark theme.")
                true
            }
        }

        val keyboardBg = if (isDarkTheme) {
            ColorUtils.adjustColor(accentColor, 0.2f, 0.6f)
        } else {
            ColorUtils.adjustColor(accentColor, 0.99f, 0.2f)
        }
        val keyBg = if (isDarkTheme) {
            ColorUtils.adjustColor(accentColor, 0.25f, 0.4f)
        } else {
            ColorUtils.adjustColor(accentColor, 1.0f, 0.1f)
        }
        val modifierBg = if (isDarkTheme) {
            ColorUtils.adjustColor(accentColor, 1.2f, 0.7f)
        } else {
            ColorUtils.adjustColor(accentColor, 1.0f, 1.0f)
        }
        val labelTextColor = if (isDarkTheme) Constants.TEXT_COLOR_DARK_THEME else Constants.TEXT_COLOR_LIGHT_THEME
        val longPressTextColor = if (isDarkTheme) {
            ColorUtils.adjustColor(accentColor, 1.4f, 0.9f)
        } else {
            ColorUtils.adjustColor(accentColor, 0.95f, 1.0f)
        }

        return ResolvedPalette(
            keyboardBackgroundColor = keyboardBg,
            keyBackgroundColor = keyBg,
            keyModifierBackgroundColor = modifierBg,
            keyLabelTextColor = labelTextColor,
            keyLabelLongPressTextColor = longPressTextColor,
            keyIconColor = labelTextColor,
            keyModifierIconColor = keyboardBg,
            keyModifierLabelTextColor = keyboardBg,
            keyModifierSmallLabelTextColor = keyboardBg
        ).also { cachedPalette = it }
    }

    ///////////////////////////////////////
    // DRAWING LOGIC
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val keyboard = keyboard ?: return
        if (width <= 0 || height <= 0 || keyboard.totalLogicalWidth <= 0f || keyboard.totalLogicalHeight <= 0f) {
            return
        }

        val palette = getOrResolvePalette()

        // Draw keyboard background
        paint.color = palette.keyboardBackgroundColor
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        val drawScaleX = width.toFloat() / keyboard.totalLogicalWidth
        val drawScaleY = height.toFloat() / keyboard.totalLogicalHeight
        val renderedKeyGap = settings.renderedKeyGap
        val renderedRowGap = settings.renderedRowGap
        val halfKeyGap = renderedKeyGap / 2f
        val halfRowGap = renderedRowGap / 2f

        val allKeys = keys ?: keyboard.getAllKeys()
        for (i in allKeys.indices) {
            val key = allKeys[i]
            val logicalKeyWidth = (key.keyWidth ?: settings.defaultKeyWidth) * drawScaleX
            val logicalKeyHeight = (key.keyHeight ?: settings.defaultKeyHeight) * drawScaleY

            val rectKeyX = (key.x * drawScaleX) + halfKeyGap
            val rectKeyY = (key.y * drawScaleY) + halfRowGap
            val rectKeyWidth = logicalKeyWidth - renderedKeyGap
            val rectKeyHeight = logicalKeyHeight - renderedRowGap

            keyBounds.set(rectKeyX, rectKeyY, rectKeyX + rectKeyWidth, rectKeyY + rectKeyHeight)
            val isTouchpad = key.keyCodeHID == Constants.KEYCODE_HID_TOUCHPAD
            val cornerRadius = if (isTouchpad) {
                (settings.defaultKeyHeight * drawScaleY) * settings.keyCornerRadiusFactor
            } else {
                rectKeyHeight * settings.keyCornerRadiusFactor
            }
            val isModifier = key.isModifier == true

            // Draw key background
            paint.color = if (isModifier) palette.keyModifierBackgroundColor else palette.keyBackgroundColor
            paint.alpha = 255
            canvas.drawRoundRect(keyBounds, cornerRadius, cornerRadius, paint)
            if (isTouchpad) {
                val inset = minOf(rectKeyWidth, rectKeyHeight) * 0.16f
                val innerLeft = keyBounds.left + inset
                val innerTop = keyBounds.top + inset
                val innerRight = keyBounds.right - inset
                val innerBottom = keyBounds.bottom - inset
                if (innerRight > innerLeft && innerBottom > innerTop) {
                    val arm = minOf(innerRight - innerLeft, innerBottom - innerTop) * 0.22f
                    val prevCap = paint.strokeCap
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeWidth = 2f.toPx(context)
                    paint.color = if (isModifier) palette.keyModifierLabelTextColor else palette.keyLabelTextColor
                    paint.alpha = 255
                    // Top-left corner
                    canvas.drawLine(innerLeft, innerTop, innerLeft + arm, innerTop, paint)
                    canvas.drawLine(innerLeft, innerTop, innerLeft, innerTop + arm, paint)
                    // Top-right corner
                    canvas.drawLine(innerRight, innerTop, innerRight - arm, innerTop, paint)
                    canvas.drawLine(innerRight, innerTop, innerRight, innerTop + arm, paint)
                    // Bottom-left corner
                    canvas.drawLine(innerLeft, innerBottom, innerLeft + arm, innerBottom, paint)
                    canvas.drawLine(innerLeft, innerBottom, innerLeft, innerBottom - arm, paint)
                    // Bottom-right corner
                    canvas.drawLine(innerRight, innerBottom, innerRight - arm, innerBottom, paint)
                    canvas.drawLine(innerRight, innerBottom, innerRight, innerBottom - arm, paint)
                    paint.strokeCap = prevCap
                    paint.style = Paint.Style.FILL
                }
            }

            if (!shouldRenderKey(key)) continue

            val iconName = key.icon
            if (iconName != null) {
                val drawable = getIconDrawable(iconName)
                if (drawable != null) {
                    val iconSize = (rectKeyHeight * Constants.TEXT_SIZE_FACTOR_ICON).toInt()
                    val iconLeft = rectKeyX.toInt() + ((rectKeyWidth - iconSize) / 2f).toInt()
                    val iconTop = rectKeyY.toInt() + ((rectKeyHeight - iconSize) / 2f).toInt()
                    drawable.setBounds(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize)
                    drawable.colorFilter = PorterDuffColorFilter(
                        if (isModifier) palette.keyModifierIconColor else palette.keyIconColor,
                        PorterDuff.Mode.SRC_IN
                    )
                    drawable.draw(canvas)
                }
                continue
            }

            if (key.labelLongPress != null) {
                // Draw small label (secondary text)
                val renderedSmallLabel = LabelCaseResolver.resolve(
                    text = key.labelLongPress,
                    keyCode = key.keyCodeLongPress,
                    isModifier = key.isModifier,
                    preserveCase = key.preserveSmallLabelCase,
                    isShiftOn = isShiftOn,
                    isCtrlOn = isCtrlOn,
                    isAltOn = isAltOn,
                    isCapsLockOn = isCapsLockOn
                ).orEmpty()

                if (renderedSmallLabel.isNotEmpty()) {
                    paint.color = if (isModifier) palette.keyModifierSmallLabelTextColor else palette.keyLabelLongPressTextColor
                    paint.textSize = rectKeyHeight * Constants.TEXT_SIZE_FACTOR_SMALL_LABEL
                    paint.textAlign = Paint.Align.CENTER
                    canvas.drawText(
                        renderedSmallLabel,
                        keyBounds.centerX(),
                        keyBounds.top + rectKeyHeight * Constants.SMALL_LABEL_Y_POSITION_FACTOR,
                        paint
                    )
                }

                // Draw primary label
                drawPrimaryLabel(
                    canvas = canvas,
                    key = key,
                    isModifier = isModifier,
                    palette = palette,
                    rectKeyHeight = rectKeyHeight,
                    textSize = rectKeyHeight * Constants.TEXT_SIZE_FACTOR_PRIMARY_LABEL,
                    textY = keyBounds.centerY() + rectKeyHeight * Constants.LABEL_Y_OFFSET_FACTOR
                )
            } else if (key.label != null) {
                val textSize = if (isModifier) {
                    rectKeyHeight * Constants.TEXT_SIZE_FACTOR_MODIFIER_LABEL
                } else {
                    rectKeyHeight * Constants.TEXT_SIZE_FACTOR_CENTERED_LABEL
                }
                drawPrimaryLabel(
                    canvas = canvas,
                    key = key,
                    isModifier = isModifier,
                    palette = palette,
                    rectKeyHeight = rectKeyHeight,
                    textSize = textSize,
                    textY = keyBounds.centerY() + (textSize / 3f)
                )
            }
        }
    }

    private fun drawPrimaryLabel(
        canvas: Canvas,
        key: Key,
        isModifier: Boolean,
        palette: ResolvedPalette,
        rectKeyHeight: Float,
        textSize: Float,
        textY: Float
    ) {
        if (key.label == null) return

        val isClipboardKey =
            key.keyCode == Constants.KEYCODE_CLIPBOARD_ENTRY ||
                key.keyCodeHID == Constants.KEYCODE_HID_CLIPBOARD_ENTRY
        val effectiveTextSize = if (settings.maxKeyLabelSize > 0f) {
            minOf(textSize, settings.maxKeyLabelSize.toPx(context))
        } else {
            textSize
        }
        paint.color = if (isModifier) palette.keyModifierLabelTextColor else palette.keyLabelTextColor
        paint.alpha = 255
        paint.textSize = effectiveTextSize

        val renderedLabel: String
        val textX: Float

        if (isClipboardKey) {
            paint.textAlign = Paint.Align.LEFT
            textX = keyBounds.left + rectKeyHeight * Constants.CLIPBOARD_KEY_PADDING_FACTOR
            renderedLabel = key.label ?: CustomKeyboardClipboard.getClipboardEntry(key.id).orEmpty()
        } else {
            paint.textAlign = Paint.Align.CENTER
            textX = keyBounds.centerX()
            renderedLabel = LabelCaseResolver.resolve(
                text = key.label,
                keyCode = key.keyCode,
                isModifier = key.isModifier,
                preserveCase = key.preserveLabelCase,
                isShiftOn = isShiftOn,
                isCtrlOn = isCtrlOn,
                isAltOn = isAltOn,
                isCapsLockOn = isCapsLockOn
            ).orEmpty()
        }

        if (renderedLabel.isNotEmpty()) {
            if (isClipboardKey) {
                val saveCount = canvas.save()
                canvas.clipRect(keyBounds)
                canvas.drawText(renderedLabel, textX, textY, paint)
                canvas.restoreToCount(saveCount)
            } else {
                val maxLabelWidth = keyBounds.width() * 0.85f
                val measuredWidth = paint.measureText(renderedLabel)
                if (maxLabelWidth > 0f && measuredWidth > maxLabelWidth) {
                    paint.textSize = effectiveTextSize * (maxLabelWidth / measuredWidth)
                }
                canvas.drawText(renderedLabel, textX, textY, paint)
            }
        }
        paint.alpha = 255
    }

    private fun shouldRenderKey(key: Key): Boolean {
        return !key.icon.isNullOrEmpty() || !key.label.isNullOrEmpty() || !key.labelLongPress.isNullOrEmpty()
    }

    // Extension to resolve theme color
    private fun Context.resolveThemeColor(attr: Int, fallbackColor: Int): Int {
        val typedValue = TypedValue()
        val resolved = theme.resolveAttribute(attr, typedValue, true)
        return if (resolved) {
            typedValue.data
        } else {
            Log.w(TAG, "Failed to resolve attribute: $attr. Using fallback color.")
            fallbackColor
        }
    }

    fun updateMetaState(shiftOn: Boolean, ctrlOn: Boolean, altOn: Boolean, capsLockOn: Boolean) {
        if (isShiftOn == shiftOn && isCtrlOn == ctrlOn && isAltOn == altOn && isCapsLockOn == capsLockOn) {
            return
        }
        isShiftOn = shiftOn
        isCtrlOn = ctrlOn
        isAltOn = altOn
        isCapsLockOn = capsLockOn
        invalidateAllKeys()
    }

    // Helper function to fetch drawable icons with normalized resource names and isolated mutation state.
    private fun getIconDrawable(iconName: String): Drawable? {
        val cleanName = iconName.trim().substringAfterLast('/').substringBeforeLast('.')
        if (cleanName.isEmpty()) return null

        return iconCache.getOrPut(cleanName) {
            val resId = context.resources.getIdentifier(cleanName, "drawable", context.packageName)
            if (resId != 0) context.getDrawable(resId)?.mutate() else null
        }
    }

    fun invalidateAllKeys() {
        invalidate()
    }
}
