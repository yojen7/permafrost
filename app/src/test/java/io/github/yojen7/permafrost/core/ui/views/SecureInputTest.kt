package io.github.yojen7.permafrost.core.ui.views

import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    @Test
    fun `accessibility ACTION_PASTE and ACTION_SET_TEXT are refused in password and passphrase fields`() {
        val blocked = listOf(
            AccessibilityNodeInfo.ACTION_PASTE,
            AccessibilityNodeInfo.ACTION_SET_TEXT,
        )
        val benign = listOf(
            AccessibilityNodeInfo.ACTION_CLICK,
            AccessibilityNodeInfo.ACTION_FOCUS,
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
        )
        for (kind in textKinds) {
            for (action in blocked) {
                assertFalse("$kind refuses accessibility action $action", SecureInput.allowsAccessibilityAction(kind, action))
            }
            for (action in benign) {
                assertTrue("$kind allows accessibility action $action", SecureInput.allowsAccessibilityAction(kind, action))
            }
        }
        for (action in blocked + benign) {
            assertTrue("NUMBER allows accessibility action $action", SecureInput.allowsAccessibilityAction(SecureInputKind.NUMBER, action))
        }
    }

    /**
     * Source-structure test: without Robolectric, JVM framework stubs return default false/null
     * from EditText super methods regardless of overrides, so this verifies every view entry point
     * in SecureEditText actually consults SecureInput.
     */
    @Test
    fun `SecureEditText view overrides consult SecureInput on every paste and injection path`() {
        val file = File("src/main/java/io/github/yojen7/permafrost/core/ui/views/SecureEditText.kt")
        assertTrue("run from app project dir: ${file.absolutePath}", file.isFile)
        val stripped = stripComments(file.readText())
        val classStart = stripped.indexOf("class SecureEditText")
        assertTrue("class SecureEditText not found", classStart >= 0)
        val classBody = extractBraced(stripped, stripped.indexOf('{', classStart))

        val contextMenu = extractMemberBody(classBody, "override fun onTextContextMenuItem(")
        assertTrue("onTextContextMenuItem must consult SecureInput.allowsContextMenuItem", contextMenu.contains("SecureInput.allowsContextMenuItem(kind,"))
        assertTrue("onTextContextMenuItem must paste as plain text only", contextMenu.contains("super.onTextContextMenuItem(android.R.id.pasteAsPlainText)"))

        val drag = extractMemberBody(classBody, "override fun onDragEvent(")
        assertTrue("onDragEvent must consult SecureInput.allowsPaste", drag.contains("SecureInput.allowsPaste(kind)"))
        assertTrue("onDragEvent must gate super.onDragEvent", drag.indexOf("SecureInput.allowsPaste(kind)") < drag.indexOf("super.onDragEvent("))

        val receiveContent = extractMemberBody(classBody, "override fun onReceiveContent(")
        assertTrue("onReceiveContent must consult SecureInput.allowsPaste", receiveContent.contains("SecureInput.allowsPaste(kind)"))
        assertTrue("onReceiveContent must return null when refused", receiveContent.contains("null"))
        assertTrue("onReceiveContent must gate super.onReceiveContent", receiveContent.indexOf("SecureInput.allowsPaste(kind)") < receiveContent.indexOf("super.onReceiveContent("))

        val accessibility = extractMemberBody(classBody, "override fun performAccessibilityAction(")
        assertTrue("performAccessibilityAction must consult SecureInput.allowsAccessibilityAction", accessibility.contains("SecureInput.allowsAccessibilityAction(kind,"))
        assertTrue("performAccessibilityAction must return false when refused", accessibility.contains("return false"))
        assertTrue(
            "performAccessibilityAction must check policy before super",
            accessibility.indexOf("SecureInput.allowsAccessibilityAction(kind,") < accessibility.indexOf("super.performAccessibilityAction(")
        )

        val refresh = extractMemberBody(classBody, "private fun refresh(")
        val insertionLine = refresh.lines().singleOrNull { it.contains("customInsertionActionModeCallback") }
            ?: error("customInsertionActionModeCallback assignment not found in refresh()")
        assertTrue("insertion action mode must consult SecureInput.allowsPaste", insertionLine.contains("SecureInput.allowsPaste(kind)"))
        assertTrue("insertion action mode must install NoActionMode when refused", insertionLine.contains("NoActionMode"))
    }

    @Test
    fun `editing a passphrase discards the checked copy and fingerprint before scheduling another check`() {
        val dialog = stripComments(File("src/main/java/io/github/yojen7/permafrost/core/ui/dialogs/PassphraseDialog.kt").readText())
        assertTrue(dialog.contains("field.afterTextChanged { if (!field.wiping) recheck() }"))
        val recheck = extractMemberBody(dialog, "fun recheck(")
        val reset = recheck.substringBefore("scope.launch")
        assertTrue(reset.length < recheck.length)
        assertTrue(reset.contains("forget()"))
        assertTrue(reset.contains("positive.isEnabled = false"))
        assertTrue(reset.contains("fingerprintRow.visibility = View.INVISIBLE"))
        assertTrue(reset.contains("fingerprint.text = null"))
        val forget = extractMemberBody(dialog, "fun forget(")
        assertTrue(forget.contains("checked?.fill('\\u0000')"))
        assertTrue(forget.contains("checked = null"))
    }

    private fun stripComments(source: String): String {
        val noBlocks = Regex("""/\*[\s\S]*?\*/""").replace(source, "")
        return noBlocks.lines().joinToString("\n") { it.substringBefore("//") }
    }

    private fun extractBraced(text: String, openIndex: Int): String {
        assertTrue("expected opening brace", openIndex >= 0 && text[openIndex] == '{')
        var depth = 0
        for (i in openIndex until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(openIndex, i + 1)
                }
            }
        }
        error("unbalanced braces starting at $openIndex")
    }

    private fun extractMemberBody(classBody: String, signaturePrefix: String): String {
        val start = classBody.indexOf(signaturePrefix)
        assertTrue("missing member $signaturePrefix", start >= 0)
        val openParen = classBody.indexOf('(', start)
        var parenDepth = 0
        var afterParams = -1
        for (i in openParen until classBody.length) {
            when (classBody[i]) {
                '(' -> parenDepth++
                ')' -> {
                    parenDepth--
                    if (parenDepth == 0) {
                        afterParams = i + 1
                        break
                    }
                }
            }
        }
        assertTrue("unbalanced params in $signaturePrefix", afterParams > 0)
        var bodyStart = afterParams
        while (bodyStart < classBody.length && classBody[bodyStart] != '{' && classBody[bodyStart] != '=') {
            bodyStart++
        }
        assertTrue("missing body for $signaturePrefix", bodyStart < classBody.length)
        if (classBody[bodyStart] == '{') {
            return extractBraced(classBody, bodyStart)
        }
        val memberStart = Regex("""^\s*(?:override\s+|private\s+|internal\s+|protected\s+|public\s+)?(?:fun|var|val|init|companion|class|object)\b|^\s*\}""")
        val tail = classBody.substring(bodyStart + 1)
        val out = StringBuilder()
        for ((idx, line) in tail.lines().withIndex()) {
            if (idx > 0 && memberStart.containsMatchIn(line)) break
            out.appendLine(line)
        }
        return out.toString()
    }
}
