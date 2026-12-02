package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Size
import android.view.View
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi

/**
 * Inline autofill (Android 11+): the phone's autofill service (Google, a password manager) hands the keyboard chips
 * for saved passwords, cards and addresses in login and payment fields. They are shown in a row of their own above
 * the letters; the keyboard never sees what is in them, the service fills the field itself when one is tapped.
 */
object Autofill {
    private fun dp(c: Context, v: Float) = (v * c.resources.displayMetrics.density).toInt()

    fun row(ctx: Context) = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false; visibility = View.GONE
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(ctx)
            setPadding(dp(ctx, 6f), dp(ctx, 4f), dp(ctx, 6f), dp(ctx, 4f))
        })
    }

    // setPadding is declared on the library's internal base builder; the public ViewStyle.Builder inherits it and the
    // library's own documentation uses it, so the restricted-API warning does not apply to this call.
    @SuppressLint("RestrictedApi")
    @RequiresApi(30)
    fun request(ctx: Context, t: KbTheme): InlineSuggestionsRequest {
        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(ViewStyle.Builder().setPadding(dp(ctx, 12f), 0, dp(ctx, 12f), 0).build())
            .setTitleStyle(TextViewStyle.Builder().setTextColor(t.fg).setTextSize(14f).build())
            .setSubtitleStyle(TextViewStyle.Builder().setTextColor(t.hint).setTextSize(12f).build())
            .build()
        val styles = UiVersions.newStylesBuilder().addStyle(style).build()
        val h = dp(ctx, 38f)
        val spec = android.widget.inline.InlinePresentationSpec.Builder(Size(dp(ctx, 60f), h), Size(dp(ctx, 320f), h))
            .setStyle(styles).build()
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(6).build()
    }

    @RequiresApi(30)
    fun show(ctx: Context, row: HorizontalScrollView, list: List<InlineSuggestion>) {
        val box = row.getChildAt(0) as LinearLayout
        box.removeAllViews()
        if (list.isEmpty()) { row.visibility = View.GONE; return }
        val h = dp(ctx, 38f)
        val slots = arrayOfNulls<View>(list.size)
        list.forEachIndexed { i, s ->
            runCatching {
                s.inflate(ctx, Size(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, h), ctx.mainExecutor) { v ->
                    if (v == null) return@inflate
                    slots[i] = v
                    // in the order the service gave them, whichever finished first
                    box.removeAllViews()
                    slots.filterNotNull().forEach { x ->
                        (x.parent as? android.view.ViewGroup)?.removeView(x)
                        box.addView(x, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, h).apply { marginEnd = dp(ctx, 6f) })
                    }
                    row.visibility = View.VISIBLE
                }
            }
        }
    }

    fun clear(row: HorizontalScrollView) {
        if (Build.VERSION.SDK_INT >= 30) (row.getChildAt(0) as LinearLayout).removeAllViews()
        row.visibility = View.GONE
    }
}
