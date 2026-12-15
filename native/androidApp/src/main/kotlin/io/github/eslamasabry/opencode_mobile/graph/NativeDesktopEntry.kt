package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import android.content.Intent
import android.os.Build
import io.github.eslamasabry.oc.feature.linux.presentation.LinuxDesktopEntry
import io.github.eslamasabry.oc.feature.linux.presentation.isDesktopProject
import io.github.eslamasabry.opencode_mobile.R
import io.github.eslamasabry.opencode_mobile.desktop.DesktopActivity

internal class NativeDesktopEntry private constructor(private val app: Application) : LinuxDesktopEntry {
    override val title: String
        get() = app.getString(R.string.desktop_entry_title)

    override val detail: String
        get() = app.getString(R.string.desktop_entry_detail)

    override val folderTitle: String
        get() = app.getString(R.string.desktop_entry_folder)

    override fun open(project: String?) {
        if (project != null && !isDesktopProject(project)) return
        val intent = Intent(app, DesktopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (project != null) intent.putExtra("project", project)
        app.startActivity(intent)
    }

    companion object {
        fun available(app: Application): LinuxDesktopEntry? =
            if (Build.SUPPORTED_ABIS.firstOrNull() in listOf("arm64-v8a", "x86_64")) {
                NativeDesktopEntry(app)
            } else null
    }
}
