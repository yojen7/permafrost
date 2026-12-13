package com.gorunjinian.metrovault.feature.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.util.BuildVerification
import com.gorunjinian.metrovault.feature.auth.screenScope
import com.gorunjinian.metrovault.feature.wallet.details.add
import com.gorunjinian.metrovault.feature.wallet.details.column
import com.gorunjinian.metrovault.feature.wallet.details.page
import com.gorunjinian.metrovault.feature.wallet.details.scrolling
import com.gorunjinian.metrovault.feature.wallet.details.text
import com.gorunjinian.metrovault.feature.wallet.details.topBar
import com.gorunjinian.metrovault.navigation.Route
import com.gorunjinian.metrovault.navigation.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Name, what the app is, what is needed to verify the installed build ([BuildVerification]), and
 * its origin and licence (GPL-3.0-or-later, section 5(a)).
 *
 * Each fact is a label over its value in a fixed-width font, so hashes can be compared character
 * by character. Nothing here can be selected or copied: the values are read and compared.
 */
class AboutScreen(private val onBack: () -> Unit) : Screen(Route.ABOUT) {

    private val scope = screenScope()

    override fun createView(context: Context): View {
        val verification = BuildVerification(context.applicationContext)
        val column = column(context)
        val logo = context.resources.getDimensionPixelSize(R.dimen.touch_min)
        column.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_logo)
            imageTintList = context.getColorStateList(R.color.text_primary)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(logo, logo).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = context.resources.getDimensionPixelSize(R.dimen.space_4)
        })
        column.add(
            text(context, R.style.TextAppearance_Permafrost_Display, context.getString(R.string.app_name)),
            width = LinearLayout.LayoutParams.WRAP_CONTENT
        )
        column.add(text(context, R.style.TextAppearance_Permafrost_Body, context.getString(R.string.about_line)), above = R.dimen.space_6)
        column.add(text(context, R.style.TextAppearance_Permafrost_Heading, context.getString(R.string.this_build)), above = R.dimen.space_6)

        fun fact(label: CharSequence, value: CharSequence): TextView {
            column.add(text(context, R.style.TextAppearance_Permafrost_Caption, label))
            return text(context, R.style.TextAppearance_Permafrost_Mono, value).also { column.add(it, above = R.dimen.space_1) }
        }
        verification.buildFacts().forEach { fact(it.label, it.value) }
        val certificates = runCatching { verification.signingCertificateSha256() }.getOrNull()
        fact(
            context.getString(R.string.build_cert),
            certificates?.takeIf { it.isNotEmpty() }?.joinToString("\n") ?: context.getString(R.string.build_cert_unreadable)
        )
        // Reading the whole APK takes a moment, so it is hashed off the main thread
        val apk = fact(context.getString(R.string.build_apk), context.getString(R.string.working))
        scope.launch {
            apk.text = withContext(Dispatchers.IO) { runCatching { verification.apkSha256() }.getOrNull() }
                ?: context.getString(R.string.build_apk_unreadable)
        }

        column.add(text(context, R.style.TextAppearance_Permafrost_Body, context.getString(R.string.about_origin)), above = R.dimen.space_6)
        column.add(text(context, R.style.TextAppearance_Permafrost_Small, context.getString(R.string.about_licence)), above = R.dimen.space_4)
        return page(context, topBar(context, context.getString(R.string.about_title), onBack), scrolling(column))
    }

    override fun onRemoved() {
        scope.cancel()
    }
}
