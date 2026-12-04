package io.github.eslamasabry.opencode_mobile

import android.app.PendingIntent
import android.content.res.Resources
import android.view.View
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf

/** What a widget button does when tapped, read from the applied RemoteViews. */
internal object WidgetTaps {
    /** RemoteViews keeps each click's PendingIntent on the view under the framework's own tag. */
    private val pendingIntentTag: Int =
        Resources.getSystem().getIdentifier("pending_intent_tag", "id", "android")

    /**
     * Where the render tests write their PNGs: `WIDGET_RENDER_OUT` when set, else the module's `build/renders`, the
     * folder the factory's render pull copies back (the check cannot set the variable).
     */
    fun renderOut(): String = System.getenv("WIDGET_RENDER_OUT")?.takeIf { it.isNotBlank() } ?: "build/renders"

    fun intent(root: View, id: Int): PendingIntent? =
        root.findViewById<View>(id)?.getTag(pendingIntentTag) as? PendingIntent

    /** The action payload a tap on [id] sends to the widget action service. */
    fun payload(root: View, id: Int): JSONObject {
        val intent = intent(root, id)
        assertNotNull("${root.resources.getResourceEntryName(id)} has a tap", intent)
        val raw = shadowOf(intent).savedIntent.getStringExtra(WidgetV2Bridge.EXTRA_PAYLOAD)
        assertNotNull("${root.resources.getResourceEntryName(id)} carries an action payload", raw)
        return JSONObject(raw!!)
    }

    /** The label is drawn whole: one line, nothing cut or ellipsized. */
    fun assertWhole(root: View, id: Int, tag: String) {
        val view = root.findViewById<TextView>(id)
        val layout = view.layout
        val name = root.resources.getResourceEntryName(id)
        assertNotNull("$tag $name is laid out", layout)
        assertTrue(
            "$tag $name '${view.text}' is cut",
            layout.lineCount == 1 &&
                layout.getEllipsisCount(0) == 0 &&
                layout.getLineWidth(0) <= view.width - view.totalPaddingLeft - view.totalPaddingRight + 1,
        )
    }
}
