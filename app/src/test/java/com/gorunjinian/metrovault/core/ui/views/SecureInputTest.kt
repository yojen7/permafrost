package com.gorunjinian.metrovault.core.ui.views

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a secret field tells the keyboard ([SecureInput]), for every kind of field. */
class SecureInputTest {

    private val textKinds = listOf(SecureInputKind.PASSWORD, SecureInputKind.PASSPHRASE)

    private fun has(value: Int, flag: Int) = value and flag == flag

    @Test
    fun `the keyboard is told not to learn, and not to open its own full-screen editor`() {
        for (action in listOf(EditorInfo.IME_ACTION_UNSPECIFIED, EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_NEXT)) {
            val options = SecureInput.imeOptions(action)
            assertTrue(has(options, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
            assertTrue(has(options, EditorInfo.IME_FLAG_NO_EXTRACT_UI))
            assertTrue(has(options, EditorInfo.IME_FLAG_NO_FULLSCREEN))
            assertEquals("the field's action is kept", action, options and EditorInfo.IME_MASK_ACTION)
        }
    }

    @Test
    fun `a masked field is a password field to the keyboard, with no suggestions`() {
        for (kind in textKinds) {
            val type = SecureInput.inputType(kind, revealed = false)
            assertEquals("$kind", InputType.TYPE_CLASS_TEXT, type and InputType.TYPE_MASK_CLASS)
            assertEquals("$kind", InputType.TYPE_TEXT_VARIATION_PASSWORD, type and InputType.TYPE_MASK_VARIATION)
            assertTrue("$kind", has(type, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
            assertTrue("$kind", SecureInput.masked(kind))
        }
    }

    @Test
    fun `a revealed field is still a password field to the keyboard, with no suggestions`() {
        for (kind in textKinds) {
            val type = SecureInput.inputType(kind, revealed = true)
            assertEquals("$kind", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, type and InputType.TYPE_MASK_VARIATION)
            assertTrue("$kind", has(type, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
            assertNotEquals("$kind", SecureInput.inputType(kind, revealed = false), type)
        }
    }

    @Test
    fun `no text field asks for autocorrect, completion or capitals`() {
        val unwanted = InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_CAP_WORDS or
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        for (kind in textKinds) for (revealed in listOf(false, true)) {
            assertEquals("$kind $revealed", 0, SecureInput.inputType(kind, revealed) and unwanted)
        }
    }

    @Test
    fun `a number is digits only, never masked, and the same revealed or not`() {
        assertEquals(InputType.TYPE_CLASS_NUMBER, SecureInput.inputType(SecureInputKind.NUMBER, revealed = false))
        assertEquals(InputType.TYPE_CLASS_NUMBER, SecureInput.inputType(SecureInputKind.NUMBER, revealed = true))
        assertFalse(SecureInput.masked(SecureInputKind.NUMBER))
    }

    @Test
    fun `paste is refused in password and passphrase fields and allowed only in number fields`() {
        val blockedAlways = listOf(
            android.R.id.copy,
            android.R.id.cut,
            android.R.id.selectAll,
            android.R.id.shareText,
            android.R.id.autofill,
            android.R.id.undo,
            android.R.id.redo,
        )
        for (kind in textKinds) {
            assertFalse("$kind refuses paste", SecureInput.allowsPaste(kind))
            assertFalse("$kind refuses paste menu", SecureInput.allowsContextMenuItem(kind, android.R.id.paste))
            assertFalse("$kind refuses pasteAsPlainText", SecureInput.allowsContextMenuItem(kind, android.R.id.pasteAsPlainText))
            for (id in blockedAlways) {
                assertFalse("$kind refuses $id", SecureInput.allowsContextMenuItem(kind, id))
            }
        }
        assertTrue(SecureInput.allowsPaste(SecureInputKind.NUMBER))
        assertTrue(SecureInput.allowsContextMenuItem(SecureInputKind.NUMBER, android.R.id.paste))
        assertTrue(SecureInput.allowsContextMenuItem(SecureInputKind.NUMBER, android.R.id.pasteAsPlainText))
        for (id in blockedAlways) {
            assertFalse("NUMBER refuses $id", SecureInput.allowsContextMenuItem(SecureInputKind.NUMBER, id))
        }
    }
}
