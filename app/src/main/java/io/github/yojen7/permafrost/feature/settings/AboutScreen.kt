package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.AddressPlace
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
import kotlin.math.roundToInt

/**
 * Name and version, what the app is, what is needed to verify the installed build
 * ([BuildVerification]), what it was built from, and its origin and licence (GPL-3.0-or-later,
 * section 5(a)). It opens without a session too, so it must never show anything of a vault.
 *
 * The hashes are in groups of four, to be compared character by character. Nothing here can be
 * selected or copied: the values are read and compared.
 */
class AboutScreen(private val onBack: () -> Unit) : Screen(Route.ABOUT) {

    private val scope = screenScope()

    override fun createView(context: Context): View {
        val verification = BuildVerification(context.applicationContext)
        val facts = verification.buildFacts()
        val (version, type) = facts
        val column = column(context)
        column.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val size = (56 * resources.displayMetrics.density).roundToInt()
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_logo)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(size, size).apply { marginEnd = resources.getDimensionPixelSize(R.dimen.space_4) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(context, R.style.TextAppearance_Permafrost_Display, context.getString(R.string.app_name)))
                addView(text(context, R.style.TextAppearance_Permafrost_Small, "${version.value}, ${type.value}"))
            })
        })
        column.add(text(context, R.style.TextAppearance_Permafrost_Body, context.getString(R.string.about_line)))

        column.add(text(context, R.style.TextAppearance_Permafrost_Heading, context.getString(R.string.about_check)), above = R.dimen.space_5)
        val check = Card(context)
        column.add(check, above = R.dimen.space_2)
        fun hash(label: Int, value: String) =
            check.addLongFact(context.getString(label)).apply { showAddress(value, AddressPlace.HASH) }
        // Reading the whole APK takes a moment, so it is hashed off the main thread
        val apk = hash(R.string.build_apk, context.getString(R.string.working))
        scope.launch {
            val sha256 = withContext(Dispatch.background) { runCatching { verification.apkSha256() }.getOrNull() }
            apk.showAddress(sha256 ?: context.getString(R.string.build_apk_unreadable), AddressPlace.HASH)
        }
        val certificates = runCatching { verification.signingCertificateSha256() }.getOrDefault(emptyList())
        for (certificate in certificates.ifEmpty { listOf(context.getString(R.string.build_cert_unreadable)) }) {
            hash(R.string.build_cert, certificate)
        }

        column.add(text(context, R.style.TextAppearance_Permafrost_Heading, context.getString(R.string.about_built_from)), above = R.dimen.space_5)
        val built = Card(context)
        column.add(built, above = R.dimen.space_2)
        for ((label, value) in facts.drop(2)) {
            // A hash is as long as a commit's at the least
            if (value.length < 40) built.addFact(label, value)
            else built.addLongFact(label).showAddress(value, AddressPlace.HASH)
        }

        column.add(text(context, R.style.TextAppearance_Permafrost_Body, context.getString(R.string.about_origin)), above = R.dimen.space_5)
        column.add(text(context, R.style.TextAppearance_Permafrost_Small, context.getString(R.string.about_licence)))
        return page(context, topBar(context, context.getString(R.string.about_title), onBack), scrolling(column))
    }

    override fun onRemoved() {
        scope.cancel()
    }
}
