package io.github.yojen7.permafrost.feature.wallet.create

import android.app.Application
import org.junit.Assert.assertTrue
import org.junit.Test

/** The import wizard drops typed words when going back to step 1. */
class SeedHandoffTest {

    private val words12 = List(11) { "abandon" } + "about"

    @Test
    fun importStillClearsTypedWordsWhenGoingBackToStepOne() {
        val viewModel = ImportWalletViewModel(Application())
        viewModel.goToNextStep()
        words12.forEach { viewModel.seed.add(it) }

        viewModel.goToPreviousStep()

        assertTrue(viewModel.uiState.value.mnemonicWords.isEmpty())
    }
}
