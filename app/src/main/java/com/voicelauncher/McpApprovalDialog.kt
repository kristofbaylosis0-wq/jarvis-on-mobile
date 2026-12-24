package com.voicelauncher

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Stark-HUD MCP PERMISSION dialog matching the cyan + amber mockup:
 * - Mini reactor 'J' + "J.A.R.V.I.S. / MCP PERMISSION" header
 * - Inner framed card with glowing cyan puzzle piece + "Approve use of <tool> in <MCP>?"
 * - 3 chamfered action rows:
 *   1. Yes (AllowOnce)
 *   2. Yes and always (low) (AllowAlways)
 *   3. No and tell me what to do (DenyWithInstruction with inline guidance input)
 * - Footer note pointing to Setup permissions management
 */
object McpApprovalDialog {

    fun install(activity: Activity, onOpenSetup: (() -> Unit)? = null) {
        McpApprovalManager.handler = { req, onDecision ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) {
                    onDecision(McpApprovalDecision.DenyWithInstruction())
                } else {
                    show(activity, req, onOpenSetup, onDecision)
                }
            }
        }
    }

    fun show(
        ctx: Context,
        req: McpApprovalRequest,
        onOpenSetup: (() -> Unit)? = null,
        onDecision: (McpApprovalDecision) -> Unit
    ) {
        var settled = false
        fun finish(decision: McpApprovalDecision, dialog: Dialog) {
            if (!settled) {
                settled = true
                onDecision(decision)
            }
            if (dialog.isShowing) dialog.dismiss()
        }

        val dialog = Dialog(ctx).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCanceledOnTouchOutside(true)
        }

        val dp = { v: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                v.toFloat(),
                ctx.resources.displayMetrics
            ).toInt()
        }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = McpDialogFrameDrawable()
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }

        // --- Header: mini 'J' reactor + title + slanted bars ---
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(14))
        }

        val miniReactor = MiniJReactorView(ctx)
        header.addView(miniReactor, LinearLayout.LayoutParams(dp(46), dp(46)))

        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        titleCol.addView(
            TextView(ctx).apply {
                text = "J.A.R.V.I.S."
                setTextColor(Color.parseColor("#B5F8FF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                letterSpacing = 0.08f
            }
        )
        titleCol.addView(
            TextView(ctx).apply {
                text = "MCP PERMISSION"
                setTextColor(Color.parseColor("#4CEBFF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                letterSpacing = 0.12f
            }
        )
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        header.addView(
            TextView(ctx).apply {
                text = "/////"
                setTextColor(Color.parseColor("#4CEBFF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.MONOSPACE
            }
        )
        card.addView(header)

        // --- Inner prompt box: puzzle icon + "Approve use of <tool> in <MCP>?" ---
        val promptBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = HudPanelDrawable(
                cornerCutPx = dp(12).toFloat(),
                fillColor = Color.parseColor("#CC061626"),
                borderColor = Color.parseColor("#AA00D8FF"),
                accentColor = Color.parseColor("#FF5CEEFF"),
                strokePx = 2.5f
            )
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        val puzzle = PuzzleBadgeView(ctx)
        promptBox.addView(puzzle, LinearLayout.LayoutParams(dp(54), dp(54)))

        val divider = View(ctx).apply {
            setBackgroundColor(Color.parseColor("#6600D8FF"))
        }
        promptBox.addView(
            divider,
            LinearLayout.LayoutParams(dp(1), dp(46)).apply {
                leftMargin = dp(12)
                rightMargin = dp(12)
            }
        )

        val promptSpan = SpannableStringBuilder("Approve use of ").apply {
            val tStart = length
            append(req.toolName)
            setSpan(
                ForegroundColorSpan(Color.parseColor("#4CEBFF")),
                tStart,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            append(" in ")
            val sStart = length
            append(req.serverName)
            setSpan(
                ForegroundColorSpan(Color.parseColor("#4CEBFF")),
                sStart,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            append("?")
        }
        val promptText = TextView(ctx).apply {
            text = promptSpan
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        promptBox.addView(
            promptText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        card.addView(
            promptBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        )

        // --- Inline guidance input (hidden until user taps option 3) ---
        val guidanceWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(10))
        }
        val guidanceInput = EditText(ctx).apply {
            hint = "Tell Jarvis what to do instead..."
            setTextColor(Color.parseColor("#E8F6FF"))
            setHintTextColor(Color.parseColor("#6A8EA6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#E60A1826"))
                setStroke(dp(1), Color.parseColor("#AAFFB74D"))
            }
        }
        guidanceWrap.addView(guidanceInput)

        val sendGuidanceBtn = TextView(ctx).apply {
            text = "Send guidance & deny tool"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FFF8E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = HudPillOptionDrawable(amber = true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                finish(
                    McpApprovalDecision.DenyWithInstruction(guidanceInput.text.toString().trim()),
                    dialog
                )
            }
        }
        guidanceWrap.addView(
            sendGuidanceBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // --- 3 Option rows ---
        card.addView(
            buildOptionRow(ctx, dp, "1", "Yes", "›", amber = false) {
                finish(McpApprovalDecision.AllowOnce, dialog)
            }
        )
        card.addView(
            buildOptionRow(ctx, dp, "2", "Yes and always (low)", "∞", amber = false) {
                finish(McpApprovalDecision.AllowAlways, dialog)
            }
        )
        card.addView(
            buildOptionRow(ctx, dp, "3", "No and tell me what to do", "✎", amber = true) {
                if (guidanceWrap.visibility == View.GONE) {
                    guidanceWrap.visibility = View.VISIBLE
                    guidanceInput.requestFocus()
                } else {
                    finish(
                        McpApprovalDecision.DenyWithInstruction(guidanceInput.text.toString().trim()),
                        dialog
                    )
                }
            }
        )
        card.addView(guidanceWrap)

        // --- Footer note ---
        val footer = TextView(ctx).apply {
            val s = SpannableStringBuilder("ⓘ  This request is from an MCP server.\n     You can manage permissions in ")
            val linkStart = s.length
            s.append("Setup.")
            s.setSpan(
                ForegroundColorSpan(Color.parseColor("#4CEBFF")),
                linkStart,
                s.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            text = s
            setTextColor(Color.parseColor("#88A9BF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(6), dp(8), dp(6), dp(2))
            if (onOpenSetup != null) {
                setOnClickListener {
                    finish(McpApprovalDecision.DenyWithInstruction(), dialog)
                    onOpenSetup()
                }
            }
        }
        card.addView(footer)

        val outer = FrameLayout(ctx).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(
                card,
                FrameLayout.LayoutParams(
                    (ctx.resources.displayMetrics.widthPixels * 0.92f).toInt(),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
        }

        dialog.setContentView(outer)
        dialog.setOnCancelListener {
            if (!settled) {
                settled = true
                onDecision(McpApprovalDecision.DenyWithInstruction())
            }
        }
        dialog.show()
    }

    private fun buildOptionRow(
        ctx: Context,
        dp: (Int) -> Int,
        number: String,
        label: String,
        trailing: String,
        amber: Boolean,
        onClick: () -> Unit
    ): LinearLayout {
        val accent = if (amber) Color.parseColor("#FFFFB74D") else Color.parseColor("#FF4CEBFF")
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = HudPillOptionDrawable(amber = amber)
            setPadding(dp(14), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { onClick() }

            addView(
                TextView(ctx).apply {
                    text = number
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setStroke(dp(1), accent)
                        setColor(Color.parseColor("#55061828"))
                    }
                },
                LinearLayout.LayoutParams(dp(28), dp(28))
            )

            addView(
                TextView(ctx).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(dp(14), 0, dp(8), 0)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )

            addView(
                TextView(ctx).apply {
                    text = trailing
                    setTextColor(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }
            )
        }
    }

    /** Outer cyan + amber HUD frame for the MCP Permission dialog. */
    private class McpDialogFrameDrawable : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.parseColor("#EE3DE6FF")
        }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 12f
            color = Color.parseColor("#3300D8FF")
        }
        private val amber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor("#EEFFB74D")
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = 8f
            val l = b.left + inset
            val t = b.top + inset
            val r = b.right - inset
            val bt = b.bottom - inset
            val c = 34f
            fill.shader = LinearGradient(
                l, t, r, bt,
                intArrayOf(Color.parseColor("#F5051220"), Color.parseColor("#F7091D30")),
                null,
                Shader.TileMode.CLAMP
            )
            val p = Path().apply {
                moveTo(l + c, t); lineTo(r - c, t); lineTo(r, t + c)
                lineTo(r, bt - c); lineTo(r - c, bt); lineTo(l + c, bt)
                lineTo(l, bt - c); lineTo(l, t + c); close()
            }
            canvas.drawPath(p, glow)
            canvas.drawPath(p, fill)
            canvas.drawPath(p, border)

            // Amber accent notches
            val midX = (l + r) / 2f
            canvas.drawLine(l, t + 95f, l, t + 140f, amber)
            canvas.drawLine(r, t + 95f, r, t + 140f, amber)
            canvas.drawLine(midX - 42f, bt, midX + 42f, bt, amber)
        }

        override fun setAlpha(alpha: Int) { fill.alpha = alpha; border.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fill.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Chamfered hexagonal pill button (cyan for allow, amber for deny+instruct). */
    private class HudPillOptionDrawable(private val amber: Boolean) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = if (amber) Color.parseColor("#FFFFB74D") else Color.parseColor("#FF2CE2FF")
        }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 9f
            color = if (amber) Color.parseColor("#38FFA726") else Color.parseColor("#3300D8FF")
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = 5f
            val l = b.left + inset
            val t = b.top + inset
            val r = b.right - inset
            val bt = b.bottom - inset
            val c = (bt - t) * 0.34f
            fill.shader = LinearGradient(
                l, t, r, bt,
                if (amber) intArrayOf(Color.parseColor("#E62A1B08"), Color.parseColor("#E61A1208"))
                else intArrayOf(Color.parseColor("#E6061F33"), Color.parseColor("#E60B2A42")),
                null,
                Shader.TileMode.CLAMP
            )
            val p = Path().apply {
                moveTo(l + c, t); lineTo(r - c, t); lineTo(r, (t + bt) / 2f)
                lineTo(r - c, bt); lineTo(l + c, bt); lineTo(l, (t + bt) / 2f); close()
            }
            canvas.drawPath(p, glow)
            canvas.drawPath(p, fill)
            canvas.drawPath(p, stroke)
        }

        override fun setAlpha(alpha: Int) { fill.alpha = alpha; stroke.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fill.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Mini reactor 'J' emblem for the dialog header. */
    private class MiniJReactorView(ctx: Context) : View(ctx) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.parseColor("#FF2CE2FF")
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFE8FCFF")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(cx, cy) * 0.82f
            canvas.drawCircle(cx, cy, r, ring)
            ring.strokeWidth = 2f
            canvas.drawCircle(cx, cy, r * 0.72f, ring)
            textPaint.textSize = r * 1.1f
            canvas.drawText("J", cx, cy + textPaint.textSize * 0.36f, textPaint)
        }
    }

    /** Glowing cyan puzzle icon inside corner brackets. */
    private class PuzzleBadgeView(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF3BE6FF")
            style = Paint.Style.FILL
        }
        private val bracket = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AA3BE6FF")
            style = Paint.Style.STROKE
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
        }
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val s = minOf(w, h) * 0.25f

            // Square + top knob + right knob
            val rect = RectF(cx - s, cy - s * 0.75f, cx + s * 0.85f, cy + s * 1.05f)
            canvas.drawRoundRect(rect, 8f, 8f, fill)
            canvas.drawCircle(cx - s * 0.08f, cy - s * 0.85f, s * 0.34f, fill)
            canvas.drawCircle(cx + s * 0.92f, cy + s * 0.14f, s * 0.34f, fill)

            // Corner brackets
            val pad = 4f
            val arm = 16f
            canvas.drawLine(pad, pad, pad + arm, pad, bracket)
            canvas.drawLine(pad, pad, pad, pad + arm, bracket)
            canvas.drawLine(w - pad, pad, w - pad - arm, pad, bracket)
            canvas.drawLine(w - pad, pad, w - pad, pad + arm, bracket)
            canvas.drawLine(pad, h - pad, pad + arm, h - pad, bracket)
            canvas.drawLine(pad, h - pad, pad, h - pad - arm, bracket)
            canvas.drawLine(w - pad, h - pad, w - pad - arm, h - pad, bracket)
            canvas.drawLine(w - pad, h - pad, w - pad, h - pad - arm, bracket)
        }
    }
}
