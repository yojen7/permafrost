package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.util.BuildVerification
import io.github.yojen7.permafrost.feature.auth.screenScope
import io.github.yojen7.permafrost.feature.wallet.details.add
import io.github.yojen7.permafrost.feature.wallet.details.addFact
import io.github.yojen7.permafrost.feature.wallet.details.addLongFact
import io.github.yojen7.permafrost.feature.wallet.details.column
import io.github.yojen7.permafrost.feature.wallet.details.page
import io.github.yojen7.permafrost.feature.wallet.details.scrolling
import io.github.yojen7.permafrost.feature.wallet.details.text
import io.github.yojen7.permafrost.feature.wallet.details.topBar
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * Name, what the app is, what is needed to verify the installed build ([BuildVerification]), and
 * its origin and licence (GPL-3.0-or-later, section 5(a)).
 *
 * A hash is under its label in a fixed-width font, so that it can be compared character by
 * character. Nothing here can be selected or copied: the values are read and compared.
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

        val build = Card(context)
        column.add(build, above = R.dimen.space_2)
        // A hash is as long as a commit's at the least
        verification.buildFacts().forEach { if (it.value.length < 40) build.addFact(it.label, it.value) else build.addLongFact(it.label, it.value) }
        val certificates = runCatching { verification.signingCertificateSha256() }.getOrNull()
        build.addLongFact(
            context.getString(R.string.build_cert),
            certificates?.takeIf { it.isNotEmpty() }?.joinToString("\n") ?: context.getString(R.string.build_cert_unreadable)
        )
        // Reading the whole APK takes a moment, so it is hashed off the main thread
        val apk = build.addLongFact(context.getString(R.string.build_apk), context.getString(R.string.working))
        scope.launch {
            apk.text = withContext(Dispatch.background) { runCatching { verification.apkSha256() }.getOrNull() }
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
