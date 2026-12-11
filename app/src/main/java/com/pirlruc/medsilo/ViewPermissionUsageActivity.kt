package com.pirlruc.medsilo

import com.pirlruc.medsilo.ui.health.HealthPermissionsRationaleActivity

/**
 * The exported Android 14+ permission-usage entry. It shows the same static rationale as its parent and nothing else.
 * Only holders of START_VIEW_PERMISSION_USAGE (signature, installer, module) can start it, so only system Settings or
 * the permission controller can. It runs alone in its own task (`singleInstance`, empty affinity) so another app cannot
 * hijack the task.
 */
class ViewPermissionUsageActivity : HealthPermissionsRationaleActivity()
