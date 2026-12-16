package com.pirlruc.medsilo.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import com.pirlruc.medsilo.ui.records.launchExternal

/**
 * Hands one exported file to another app through the system chooser. The intent carries the file's content URI as the
 * stream, a [ClipData] and a one-off read grant, and nothing else: no text and no subject, so no content leaves
 * beyond what the person consented to in the file itself. It stays single-URI until MS-060 needs more.
 */
object ShareSheet {
    /** The clip label: fixed and neutral. */
    const val CLIP_LABEL: String = "event"

    /** The chooser intent for [export], titled [title]. The grant and the clip are copied from the inner intent. */
    fun chooser(context: Context, export: ExportFiles.Export, title: CharSequence): Intent {
        val send = Intent(Intent.ACTION_SEND)
            .setType(export.name.mimeType)
            .putExtra(Intent.EXTRA_STREAM, export.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newUri(context.contentResolver, CLIP_LABEL, export.uri)
        return Intent.createChooser(send, title)
    }

    /**
     * Launches the chooser through [launchExternal], so the app does not relock while it is open. [noApp] runs when no
     * activity can handle it (nothing can open the file); the person is then told to use another way.
     */
    fun send(
        context: Context,
        export: ExportFiles.Export,
        title: CharSequence,
        externalUi: (Boolean) -> Unit,
        launch: (Intent) -> Unit,
        noApp: () -> Unit,
    ) {
        launchExternal(externalUi, { launch(chooser(context, export, title)) }, noApp)
    }
}
