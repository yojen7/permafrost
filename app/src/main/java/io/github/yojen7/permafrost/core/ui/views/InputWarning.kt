package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.content.pm.ApplicationInfo
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import android.accessibilityservice.AccessibilityServiceInfo

/**
 * The rule (F-140): warn unless the default keyboard is a system app and every enabled
 * accessibility service is too. A keyboard that could not be read ([keyboardIsSystem] null) warns.
 * Nothing is kept: the warning shows whenever the settings are like this and goes when they are not.
 */
internal fun inputNeedsWarning(keyboardIsSystem: Boolean?, serviceIsSystem: List<Boolean>): Boolean =
    keyboardIsSystem != true || serviceIsSystem.any { !it }

/** Reads the settings as they are now; any failure to read them warns. */
internal fun inputNeedsWarning(context: Context): Boolean = runCatching {
    val default = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
    val keyboard = context.getSystemService(InputMethodManager::class.java).enabledInputMethodList
        .firstOrNull { it.id == default }?.serviceInfo?.applicationInfo?.isSystem()
    val services = context.getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .map { it.resolveInfo.serviceInfo.applicationInfo.isSystem() }
    inputNeedsWarning(keyboard, services)
}.getOrDefault(true)

private fun ApplicationInfo.isSystem() = flags and ApplicationInfo.FLAG_SYSTEM != 0

/** Shows this warning, or hides it, by the settings as they are now. */
internal fun View.showInputWarning() {
    visibility = if (inputNeedsWarning(context)) View.VISIBLE else View.GONE
}
