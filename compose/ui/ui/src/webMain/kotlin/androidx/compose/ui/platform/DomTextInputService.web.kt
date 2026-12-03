/*
 * Copyright 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package androidx.compose.ui.platform

import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.ImeOptions
import androidx.compose.ui.text.input.PlatformTextInputService
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.events.Event

internal class DomTextInputService(
    private val rootContainer: HTMLElement,
    private val onStateCommitted: () -> Unit = {},
) : PlatformTextInputService {
    var onEditCommandCallback: ((List<EditCommand>) -> Unit)? = null
    var onExternalEditCommand: ((List<EditCommand>) -> Unit)? = null
    var currentSessionValue: TextFieldValue? = null
    var isComposing: Boolean = false
        private set

    private var imeElement: HTMLTextAreaElement? = null

    fun isImeElement(element: org.w3c.dom.Element?): Boolean =
        element != null && element === imeElement

    private fun ensureImeElement(): HTMLTextAreaElement {
        imeElement?.let { existing ->
            if (existing.parentElement == null) {
                rootContainer.appendChild(existing)
            }
            return existing
        }
        val ta = (document.createElement("textarea") as HTMLTextAreaElement).apply {
            setAttribute("data-luta-ime", "true")
            setAttribute("aria-hidden", "true")
            setAttribute("autocomplete", "off")
            setAttribute("autocorrect", "off")
            setAttribute("autocapitalize", "off")
            setAttribute("spellcheck", "false")
            tabIndex = -1
            style.position = "fixed"
            style.left = "-9999px"
            style.top = "0px"
            style.width = "1px"
            style.height = "1px"
            style.opacity = "0"
            style.setProperty("pointer-events", "none")
            style.border = "none"
            style.outline = "none"
            style.padding = "0px"
            style.margin = "0px"
            style.resize = "none"

            addEventListener("compositionstart", {
                isComposing = true
            })
            addEventListener("compositionend", { e ->
                isComposing = false
                val committed = readCompositionData(e)
                if (committed.isNotEmpty()) {
                    dispatchCommands(listOf(CommitTextCommand(committed, 1)))
                }
                syncFromSession()
            })
            addEventListener("input", { e ->
                if (!isComposing) {
                    val inputType = readInputType(e)
                    val data = readCompositionData(e)
                    if (inputType == "insertText" && data.isNotEmpty()) {
                        dispatchCommands(listOf(CommitTextCommand(data, 1)))
                        syncFromSession()
                    }
                }
            })
            addEventListener("paste", { e ->
                val pasted = readPasteText(e)
                if (pasted.isNotEmpty()) {
                    e.preventDefault()
                    dispatchCommands(listOf(CommitTextCommand(pasted, 1)))
                }
            })
        }
        rootContainer.appendChild(ta)
        imeElement = ta
        return ta
    }

    private fun dispatchCommands(commands: List<EditCommand>) {
        onEditCommandCallback?.invoke(commands)
        onExternalEditCommand?.invoke(commands)
        onStateCommitted()
    }

    private fun syncFromSession() {
        val ta = imeElement ?: return
        val v = currentSessionValue ?: return
        if (!isComposing) {
            if (ta.value != v.text) {
                ta.value = v.text
            }
            try {
                ta.setSelectionRange(v.selection.min, v.selection.max)
            } catch (_: Throwable) {
            }
        }
    }

    fun focusIme() {
        val ta = ensureImeElement()
        syncFromSession()
        focusWithoutScroll(ta)
    }

    fun blurIme() {
        imeElement?.blur()
    }

    override fun startInput(
        value: TextFieldValue,
        imeOptions: ImeOptions,
        onEditCommand: (List<EditCommand>) -> Unit,
        onImeActionPerformed: (ImeAction) -> Unit
    ) {
        currentSessionValue = value
        onEditCommandCallback = onEditCommand
        focusIme()
    }

    override fun stopInput() {
        onEditCommandCallback = null
        currentSessionValue = null
        isComposing = false
        blurIme()
    }

    override fun showSoftwareKeyboard() {
        focusIme()
    }

    override fun hideSoftwareKeyboard() {
        blurIme()
    }

    override fun updateState(oldValue: TextFieldValue?, newValue: TextFieldValue) {
        currentSessionValue = newValue
        syncFromSession()
    }

    fun dispose() {
        imeElement?.remove()
        imeElement = null
        onEditCommandCallback = null
        onExternalEditCommand = null
        currentSessionValue = null
    }
}

@Suppress("OPT_IN_USAGE")
private fun focusWithoutScroll(el: HTMLTextAreaElement): Unit =
    js("el.focus({ preventScroll: true })")

@Suppress("OPT_IN_USAGE")
private fun readCompositionData(event: Event): String =
    js("String(event.data || '')")

@Suppress("OPT_IN_USAGE")
private fun readInputType(event: Event): String =
    js("String(event.inputType || '')")

@Suppress("OPT_IN_USAGE")
private fun readPasteText(event: Event): String =
    js("(event.clipboardData && event.clipboardData.getData) ? String(event.clipboardData.getData('text/plain') || '') : ''")
