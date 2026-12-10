package com.pirlruc.medsilo.data.security

import android.content.SharedPreferences

/** commit() so a PIN or key write reports failure to the caller. apply() would hide that failure. */
internal fun SharedPreferences.Editor.commitObserved(): Boolean = commit()
