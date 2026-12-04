package io.github.eslamasabry.opencode_mobile

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import android.widget.TextView

/**
 * Whether the text a person answers is on screen whole in the final RemoteViews: an estimate can
 * be wrong, and even two complete lines can be clipped by a short host. Allow and Deny are offered
 * only when this holds.
 */
internal object WidgetReadable {
    fun whole(context: Context, views: RemoteViews, frame: SessionWidgetFrame, textId: Int): Boolean {
        val density = context.resources.displayMetrics.density
        val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
        val width = (frame.widthDp * density).toInt()
        val height = (frame.effectiveHeightDp * scale * density).toInt()
        return width > 0 && height > 0 && drawnWhole(laidOut(context, views, width, height).findViewById(textId))
    }

    private fun laidOut(context: Context, views: RemoteViews, width: Int, height: Int): View {
        val root = views.apply(context, null)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
        return root
    }

    private fun drawnWhole(text: TextView): Boolean {
        val layout = text.layout ?: return false
        val visible = android.graphics.Rect()
        return text.visibility == View.VISIBLE &&
            text.getGlobalVisibleRect(visible) &&
            visible.width() >= text.width &&
            visible.height() >= text.height &&
            text.height - text.compoundPaddingTop - text.compoundPaddingBottom >= layout.height &&
            layout.lineCount > 0 &&
            layout.getLineEnd(layout.lineCount - 1) == text.text.length &&
            (0 until layout.lineCount).none { layout.getEllipsisCount(it) > 0 }
    }
}
