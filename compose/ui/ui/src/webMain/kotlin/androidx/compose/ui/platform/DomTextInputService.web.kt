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

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.DomTextPaintStyle
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toCssRgba
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DomFontRegistry
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.ImeOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PlatformTextInputService
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.SetSelectionCommand
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.isSpecified
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent

/**
 * Single-owner bridge between Compose text editing sessions and a foreground native `<input>`
 * (single-line / password) or `<textarea>` (multi-line) mounted over the active inner text bounds.
 * While focused, the native control owns live typing, OS IME composition, browser extension
 * transliteration (e.g. Google Input Tools), clipboard shortcuts, selection, and native undo/redo,
 * reconciling every change into Compose state.
 */
internal class DomTextInputService(
    private val rootContainer: HTMLElement,
    private val onStateCommitted: () -> Unit = {},
    private val onForwardKeyEvent: ((KeyboardEvent) -> Boolean)? = null,
    private val onNativeBlur: () -> Unit = {},
) : PlatformTextInputService {

    private class ActiveSession(
        val id: Int,
        val isExternal: Boolean,
        var value: TextFieldValue,
        var imeOptions: ImeOptions,
        var isPassword: Boolean,
        var onEditCommand: (List<EditCommand>) -> Unit,
        var onImeAction: ((ImeAction) -> Unit)?,
        var hostElement: HTMLElement? = null,
        var fieldRect: Rect? = null,
        var textStyle: TextStyle? = null,
        var density: Density? = null,
        var capturedStyle: DomTextPaintStyle? = null,
        var autocompleteToken: String? = null,
        var fieldName: String? = null,
        var layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        var needsInitialFocus: Boolean = true,
        var hasAppliedInitialSelection: Boolean = false,
        val undoStack: MutableList<String> = mutableListOf(value.text),
        val redoStack: MutableList<String> = mutableListOf(),
    )

    private data class CompositionState(
        val prefix: String,
        val suffix: String,
        var activeInCompose: Boolean = false,
        var lastSlice: String? = null,
    )

    private var nextSessionId: Int = 1
    private var session: ActiveSession? = null
    private var imeElement: HTMLElement? = null
    private var imeMountWrapper: HTMLElement? = null
    private var composition: CompositionState? = null
    private var lastSyncedDomText: String = ""
    private var domMutationEpoch: Int = 0

    private var isPointerDownInsideIme: Boolean = false
    private var isComposePointerActive: Boolean = false
    private var isReparentingIme: Boolean = false
    private var isDomSyncing: Boolean = false
    private var pendingBlurSessionId: Int? = null

    private val inFlightEchoes = mutableListOf<String>()
    private val recentPreEditTexts = mutableListOf<String>()
    private var lastDomEditTimeMs: Double = 0.0
    private var settleTimerId: Int? = null

    private var onSelectionChangeListener: ((Event) -> Unit)? = null
    private var onWindowPointerEndListener: ((Event) -> Unit)? = null

    val isComposing: Boolean get() = composition != null

    fun isImeElement(element: Element?): Boolean =
        element != null && element === imeElement

    fun hasActiveElement(): Boolean =
        imeElement != null && (imeMountWrapper ?: imeElement)?.parentElement != null

    fun startExternalSession(
        value: TextFieldValue,
        imeOptions: ImeOptions,
        isPassword: Boolean,
        hostElement: HTMLElement?,
        fieldRect: Rect?,
        textStyle: TextStyle?,
        density: Density?,
        autocompleteToken: String? = null,
        fieldName: String? = null,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        onEditCommand: (List<EditCommand>) -> Unit,
        onImeAction: ((ImeAction) -> Unit)?,
    ) {
        activateSession(
            ActiveSession(
                id = nextSessionId++,
                isExternal = true,
                value = value,
                imeOptions = imeOptions,
                isPassword = isPassword || isPasswordKeyboard(imeOptions.keyboardType),
                onEditCommand = onEditCommand,
                onImeAction = onImeAction,
                hostElement = hostElement,
                fieldRect = fieldRect,
                textStyle = textStyle,
                density = density,
                autocompleteToken = autocompleteToken,
                fieldName = fieldName,
                layoutDirection = layoutDirection,
            )
        )
    }

    fun updateHostAndRect(
        hostElement: HTMLElement?,
        fieldRect: Rect?,
        isPassword: Boolean,
        textStyle: TextStyle?,
        density: Density?,
        capturedStyle: DomTextPaintStyle? = session?.capturedStyle,
        autocompleteToken: String? = session?.autocompleteToken,
        fieldName: String? = session?.fieldName,
        layoutDirection: LayoutDirection = session?.layoutDirection ?: LayoutDirection.Ltr,
    ) {
        val active = session ?: return
        if (hostElement != null) active.hostElement = hostElement
        if (fieldRect != null) active.fieldRect = fieldRect
        if (textStyle != null) active.textStyle = textStyle
        if (density != null) active.density = density
        if (capturedStyle != null) active.capturedStyle = capturedStyle
        active.autocompleteToken = autocompleteToken
        active.fieldName = fieldName
        active.layoutDirection = layoutDirection

        val effectivePassword = isPassword || isPasswordKeyboard(active.imeOptions.keyboardType)
        val wantInput = active.imeOptions.singleLine || effectivePassword
        val kindChanged = effectivePassword != active.isPassword &&
            imeElement != null &&
            ((imeElement is HTMLInputElement) != wantInput)
        active.isPassword = effectivePassword

        if (kindChanged) {
            val wasFocused = document.activeElement === imeElement
            disposeImeElement()
            val next = ensureImeElement(active)
            syncFromCompose(active)
            if (wasFocused) focusWithoutScroll(next)
            return
        }

        imeElement?.let { el ->
            applyInputAttributes(el, active)
            applyHostAndGeometry(el, active)
            applyTextVisualStyles(el, active)
        }
    }

    fun clearExternalSession() {
        clearSession()
    }

    fun focusIme() {
        val active = session ?: return
        val el = ensureImeElement(active)
        syncFromCompose(active)
        focusWithoutScroll(el)
    }

    fun blurIme() {
        session?.needsInitialFocus = false
        imeElement?.blur()
    }

    fun commitActiveForm() {
        val active = session ?: return
        val el = imeElement ?: return
        val form = imeMountWrapper?.takeIf { it !== el }
        if (form != null) {
            dispatchFormSubmit(form)
        } else {
            val action = active.imeOptions.imeAction
            if (action != ImeAction.None && action != ImeAction.Default && action != ImeAction.Unspecified) {
                active.onImeAction?.invoke(action)
            }
        }
    }

    fun setDomSyncing(syncing: Boolean) {
        isDomSyncing = syncing
    }

    fun setComposePointerSequenceActive(active: Boolean) {
        isComposePointerActive = active
        if (!active) {
            val pendingId = pendingBlurSessionId
            pendingBlurSessionId = null
            val currentSession = session
            if (
                pendingId != null &&
                currentSession != null &&
                currentSession.id == pendingId &&
                hasDocumentFocus() &&
                document.activeElement !== imeElement
            ) {
                onNativeBlur()
            }
        }
    }

    fun restoreFocusIfActiveOrPending(wasFocusedBeforeSync: Boolean = false) {
        val active = session ?: return
        val el = imeElement ?: return
        if (pendingBlurSessionId != null) return
        if (wasFocusedBeforeSync || active.needsInitialFocus) {
            if (document.activeElement !== el) {
                focusWithoutScroll(el)
            }
            if (
                !isComposePointerActive &&
                active.hostElement != null &&
                (imeMountWrapper ?: el).parentElement === active.hostElement &&
                document.activeElement === el
            ) {
                active.needsInitialFocus = false
            }
        }
    }

    override fun startInput(
        value: TextFieldValue,
        imeOptions: ImeOptions,
        onEditCommand: (List<EditCommand>) -> Unit,
        onImeActionPerformed: (ImeAction) -> Unit,
    ) {
        activateSession(
            ActiveSession(
                id = nextSessionId++,
                isExternal = false,
                value = value,
                imeOptions = imeOptions,
                isPassword = isPasswordKeyboard(imeOptions.keyboardType),
                onEditCommand = onEditCommand,
                onImeAction = onImeActionPerformed,
            )
        )
    }

    override fun stopInput() {
        if (session?.isExternal == false) {
            clearSession()
        }
    }

    override fun showSoftwareKeyboard() {
        focusIme()
    }

    override fun hideSoftwareKeyboard() {
        blurIme()
    }

    override fun updateState(oldValue: TextFieldValue?, newValue: TextFieldValue) {
        val active = session ?: return
        active.value = newValue
        syncFromCompose(active)
    }

    fun dispose() {
        clearSession()
        onSelectionChangeListener?.let {
            document.removeEventListener("selectionchange", it)
            onSelectionChangeListener = null
        }
        onWindowPointerEndListener?.let {
            window.removeEventListener("pointerup", it)
            window.removeEventListener("pointercancel", it)
            onWindowPointerEndListener = null
        }
    }

    private fun activateSession(next: ActiveSession) {
        resetTransientState()
        session = next
        lastSyncedDomText = next.value.text
        ensureGlobalListeners()
        focusIme()
    }

    private fun clearSession() {
        session = null
        resetTransientState()
        lastSyncedDomText = ""
        disposeImeElement()
    }

    private fun resetTransientState() {
        composition = null
        isPointerDownInsideIme = false
        pendingBlurSessionId = null
        inFlightEchoes.clear()
        recentPreEditTexts.clear()
        lastDomEditTimeMs = 0.0
        cancelSettleCheck()
    }

    private fun isPasswordKeyboard(keyboardType: KeyboardType): Boolean =
        keyboardType == KeyboardType.Password || keyboardType == KeyboardType.NumberPassword

    private fun shouldUseInputElement(active: ActiveSession): Boolean =
        active.imeOptions.singleLine || active.isPassword

    private fun ensureGlobalListeners() {
        if (onSelectionChangeListener == null) {
            val selListener: (Event) -> Unit = {
                val activeEl = imeElement
                if (activeEl != null && document.activeElement === activeEl && !isComposing) {
                    syncDomSelectionToCompose(activeEl)
                }
            }
            onSelectionChangeListener = selListener
            document.addEventListener("selectionchange", selListener)
        }
        if (onWindowPointerEndListener == null) {
            val pointerEndListener: (Event) -> Unit = {
                if (isPointerDownInsideIme) {
                    isPointerDownInsideIme = false
                    val activeEl = imeElement
                    if (activeEl != null && document.activeElement === activeEl && !isComposing) {
                        syncDomSelectionToCompose(activeEl)
                    }
                }
            }
            onWindowPointerEndListener = pointerEndListener
            window.addEventListener("pointerup", pointerEndListener)
            window.addEventListener("pointercancel", pointerEndListener)
        }
    }

    private fun ensureImeElement(active: ActiveSession): HTMLElement {
        val wantInput = shouldUseInputElement(active)
        imeElement?.let { existing ->
            val matchesTag = if (wantInput) existing is HTMLInputElement else existing is HTMLTextAreaElement
            if (matchesTag) {
                applyInputAttributes(existing, active)
                applyHostAndGeometry(existing, active)
                applyTextVisualStyles(existing, active)
                return existing
            }
            disposeImeElement()
        }

        val tagName = if (wantInput) "input" else "textarea"
        val el = (document.createElement(tagName) as HTMLElement).apply {
            setAttribute("data-luta-ime", "true")
            tabIndex = 0
            style.position = "absolute"
            style.boxSizing = "border-box"
            style.setProperty("appearance", "none")
            style.setProperty("-webkit-appearance", "none")
            style.background = "transparent"
            style.setProperty("background-color", "transparent")
            style.border = "none"
            style.outline = "none"
            style.padding = "0px"
            style.margin = "0px"
            style.setProperty("pointer-events", "auto")
            style.setProperty("touch-action", "auto")
            style.setProperty("user-select", "text")
            style.setProperty("-webkit-user-select", "text")
            style.setProperty("-webkit-tap-highlight-color", "transparent")
            style.cursor = "text"
            style.setProperty("z-index", "2")
            style.opacity = "1"
            if (this is HTMLTextAreaElement) {
                style.resize = "none"
                style.setProperty("white-space", "pre-wrap")
                style.setProperty("overflow-wrap", "break-word")
                style.setProperty("overflow-x", "hidden")
                style.setProperty("overflow-y", "auto")
            } else {
                style.setProperty("overflow", "hidden")
            }
            attachElementListeners(this)
        }

        applyInputAttributes(el, active)
        imeElement = el
        imeMountWrapper = if (wantInput) {
            (document.createElement("form") as HTMLElement).apply {
                setAttribute("data-luta-form", "true")
                setAttribute("novalidate", "novalidate")
                style.position = "absolute"
                style.boxSizing = "border-box"
                style.margin = "0px"
                style.padding = "0px"
                style.border = "none"
                style.background = "transparent"
                style.setProperty("pointer-events", "none")
                style.setProperty("z-index", "2")
                addEventListener("submit", { e ->
                    e.preventDefault()
                    val activeSession = session ?: return@addEventListener
                    val action = activeSession.imeOptions.imeAction
                    if (action != ImeAction.None && action != ImeAction.Default && action != ImeAction.Unspecified) {
                        activeSession.onImeAction?.invoke(action)
                    }
                })
                el.style.left = "0px"
                el.style.top = "0px"
                el.style.width = "100%"
                el.style.height = "100%"
                appendChild(el)
            }
        } else {
            el
        }
        applyHostAndGeometry(el, active)
        applyTextVisualStyles(el, active)
        syncFromCompose(active)
        return el
    }

    private fun disposeImeElement() {
        val old = imeElement
        val oldWrapper = imeMountWrapper
        imeElement = null
        imeMountWrapper = null
        oldWrapper?.remove()
        if (old != null && old !== oldWrapper) {
            old.remove()
        }
    }

    private fun attachElementListeners(el: HTMLElement) {
        // Observe external JS .value assignments (e.g. Google Input Tools transliteration)
        // while internal Luta writes bypass this trap via the native prototype setter.
        installValuePropertyObserver(el) {
            if (imeElement !== el) return@installValuePropertyObserver
            if (isComposing) {
                handleComposingDomChange(el, "")
            } else {
                reconcileDomToCompose(el)
            }
        }

        // Prevent bubbling clipboard events from reaching Compose's LocalActiveClipEventsTarget
        // handler (in both main window and Popup/Dialog), leaving native <input>/<textarea> as
        // the sole clipboard owner while focused.
        val stopClipboardBubble: (Event) -> Unit = { e -> e.stopPropagation() }
        el.addEventListener("copy", stopClipboardBubble)
        el.addEventListener("cut", stopClipboardBubble)
        el.addEventListener("paste", stopClipboardBubble)

        el.addEventListener("pointerdown", {
            isPointerDownInsideIme = true
        })

        el.addEventListener("blur", {
            isPointerDownInsideIme = false
            if (isReparentingIme || isDomSyncing || imeElement !== el) return@addEventListener
            // Ignore OS window / browser tab / DevTools blur where document loses focus.
            if (!hasDocumentFocus() || document.activeElement === el) return@addEventListener
            val active = session ?: return@addEventListener
            if (isComposePointerActive) {
                // Defer clearing Compose focus until pointerup so clicking Clear / focus-conditional
                // trailing buttons executes onClick before unmounting, and switching to another
                // text field cancels the pending clear.
                pendingBlurSessionId = active.id
            } else {
                onNativeBlur()
            }
        })

        el.addEventListener("keydown", { e ->
            val ke = e as? KeyboardEvent ?: return@addEventListener
            if (isComposing || readEventIsComposing(e) || ke.defaultPrevented) {
                return@addEventListener
            }
            val active = session ?: return@addEventListener
            if (ke.key == "Enter" && active.imeOptions.singleLine) {
                ke.preventDefault()
                val action = active.imeOptions.imeAction
                if (action != ImeAction.None && action != ImeAction.Default && action != ImeAction.Unspecified) {
                    val form = imeMountWrapper?.takeIf { it !== el }
                    if (form != null) {
                        dispatchFormSubmit(form)
                    } else {
                        active.onImeAction?.invoke(action)
                    }
                } else {
                    onForwardKeyEvent?.invoke(ke)
                }
                return@addEventListener
            }
            if (ke.key == "Tab" || ke.key == "Escape") {
                if (onForwardKeyEvent?.invoke(ke) == true) {
                    ke.preventDefault()
                }
                return@addEventListener
            }
            if (isUndoOrRedoShortcut(ke)) {
                // Let browser native undo/redo run first; if an extension's direct .value write
                // cleared Chromium's native undo stack (DOM unchanged after default action), fall
                // back to session history or Compose's UndoManager.
                val epochBefore = domMutationEpoch
                val valueBefore = readDomValueNative(el)
                val sessionIdBefore = active.id
                val isRedo = isRedoShortcut(ke)
                scheduleTimeoutZero {
                    val liveSession = session
                    if (
                        imeElement === el &&
                        liveSession != null &&
                        liveSession.id == sessionIdBefore &&
                        document.activeElement === el &&
                        !isComposing &&
                        domMutationEpoch == epochBefore &&
                        readDomValueNative(el) == valueBefore
                    ) {
                        if (!applySessionHistoryStep(el, liveSession, isRedo)) {
                            onForwardKeyEvent?.invoke(ke)
                        }
                    }
                }
            }
        })

        el.addEventListener("compositionstart", {
            val baseText = readDomValueNative(el)
            val start = readSelectionStart(el).coerceIn(0, baseText.length)
            val end = readSelectionEnd(el).coerceIn(start, baseText.length)
            composition = CompositionState(
                prefix = baseText.substring(0, start),
                suffix = baseText.substring(end),
            )
            lastSyncedDomText = baseText
        })

        el.addEventListener("compositionupdate", { e ->
            if (composition == null) {
                val baseText = lastSyncedDomText
                val start = readSelectionStart(el).coerceIn(0, baseText.length)
                val end = readSelectionEnd(el).coerceIn(start, baseText.length)
                composition = CompositionState(
                    prefix = baseText.substring(0, start),
                    suffix = baseText.substring(end),
                )
            }
            if (readDomValueNative(el) != lastSyncedDomText) {
                handleComposingDomChange(el, readCompositionData(e))
            }
        })

        el.addEventListener("compositionend", { e ->
            val comp = composition
            composition = null
            val currentDom = readDomValueNative(el)
            val committed = readCompositionData(e)
            if (currentDom != lastSyncedDomText) {
                domMutationEpoch++
                reconcileDiff(
                    oldText = lastSyncedDomText,
                    newText = currentDom,
                    selStart = readSelectionStart(el),
                    selEnd = readSelectionEnd(el),
                    finishCompositionFirst = comp?.activeInCompose == true,
                )
                lastSyncedDomText = currentDom
                recordSessionHistory(currentDom)
            } else if (comp?.activeInCompose == true) {
                dispatchCommands(listOf(FinishComposingTextCommand()))
                recordSessionHistory(currentDom)
            } else if (committed.isNotEmpty() && comp != null && currentDom == comp.prefix + comp.suffix) {
                domMutationEpoch++
                val nextDom = comp.prefix + committed + comp.suffix
                recordInFlightEdit(lastSyncedDomText, nextDom)
                dispatchCommands(listOf(CommitTextCommand(committed, 1)))
                writeDomValueNative(el, nextDom)
                lastSyncedDomText = nextDom
                recordSessionHistory(nextDom)
            }
        })

        el.addEventListener("input", { e ->
            if (isComposing) {
                handleComposingDomChange(el, readCompositionData(e))
            } else {
                reconcileDomToCompose(el, readInputType(e))
            }
        })

        el.addEventListener("beforeinput", { e ->
            // On Android Gboard, backspace or autocorrect replacements occasionally arrive via
            // beforeinput without standard keydown codes. Defer a microtask value check so the
            // native edit lands first and is reconciled even if an Android IME suppresses input.
            val inType = readInputType(e)
            if (inType == "deleteContentBackward" || inType == "deleteWordBackward" || inType == "insertReplacementText") {
                scheduleTimeoutZero {
                    if (imeElement === el && !isComposing) {
                        reconcileDomToCompose(el, inType)
                    }
                }
            }
        })

        // Zero-polling safety net for extensions or browser autofill mutating value without
        // invoking the JS setter or dispatching input.
        val valueAndSelectionCheck: (Event) -> Unit = {
            if (!isComposing) {
                reconcileDomToCompose(el)
                syncDomSelectionToCompose(el)
            }
        }
        el.addEventListener("change", valueAndSelectionCheck)
        el.addEventListener("keyup", valueAndSelectionCheck)

        el.addEventListener("select", {
            if (!isComposing) {
                syncDomSelectionToCompose(el)
            }
        })
    }

    private fun isUndoOrRedoShortcut(ke: KeyboardEvent): Boolean {
        if (ke.altKey) return false
        if (!ke.metaKey && !ke.ctrlKey) return false
        val key = ke.key.lowercase()
        return key == "z" || (key == "y" && !ke.shiftKey)
    }

    private fun isRedoShortcut(ke: KeyboardEvent): Boolean {
        val key = ke.key.lowercase()
        return (key == "z" && ke.shiftKey) || (key == "y" && !ke.shiftKey)
    }

    private fun recordSessionHistory(text: String, inputType: String = "") {
        val active = session ?: return
        if (inputType == "historyUndo" && active.undoStack.size >= 2 && active.undoStack[active.undoStack.lastIndex - 1] == text) {
            val popped = active.undoStack.removeAt(active.undoStack.lastIndex)
            active.redoStack.add(popped)
            return
        }
        if (inputType == "historyRedo" && active.redoStack.lastOrNull() == text) {
            active.undoStack.add(active.redoStack.removeAt(active.redoStack.lastIndex))
            return
        }
        if (active.undoStack.lastOrNull() == text) return
        active.undoStack.add(text)
        if (active.undoStack.size > 64) {
            active.undoStack.removeAt(0)
        }
        active.redoStack.clear()
    }

    private fun applySessionHistoryStep(el: HTMLElement, active: ActiveSession, isRedo: Boolean): Boolean {
        val target = if (isRedo) {
            if (active.redoStack.isEmpty()) return false
            val next = active.redoStack.removeAt(active.redoStack.lastIndex)
            active.undoStack.add(next)
            next
        } else {
            if (active.undoStack.size < 2) return false
            val current = active.undoStack.removeAt(active.undoStack.lastIndex)
            active.redoStack.add(current)
            active.undoStack.last()
        }
        val oldText = lastSyncedDomText
        if (target == oldText) return false
        domMutationEpoch++
        writeDomValueNative(el, target)
        try {
            setDomSelectionRange(el, target.length, target.length, "forward")
        } catch (_: Throwable) {
        }
        reconcileDiff(
            oldText = oldText,
            newText = target,
            selStart = target.length,
            selEnd = target.length,
            finishCompositionFirst = true,
        )
        lastSyncedDomText = target
        return true
    }

    private fun applyInputAttributes(el: HTMLElement, active: ActiveSession) {
        if (el is HTMLInputElement) {
            // Avoid type="email" or "number" because HTMLInputElement.setSelectionRange throws
            // InvalidStateError on those types and breaks Compose selection synchronization.
            val nextType = if (active.isPassword) "password" else "text"
            if (el.type != nextType) el.type = nextType
            if (el.getAttribute("type") != nextType) el.setAttribute("type", nextType)
            val inputMode = when (active.imeOptions.keyboardType) {
                KeyboardType.Email -> "email"
                KeyboardType.Uri -> "url"
                KeyboardType.Phone -> "tel"
                KeyboardType.Number, KeyboardType.NumberPassword -> "numeric"
                KeyboardType.Decimal -> "decimal"
                else -> ""
            }
            if (inputMode.isNotEmpty()) {
                el.setAttribute("inputmode", inputMode)
            } else {
                el.removeAttribute("inputmode")
            }
        }
        val enterHint = when (active.imeOptions.imeAction) {
            ImeAction.Done -> "done"
            ImeAction.Go -> "go"
            ImeAction.Next -> "next"
            ImeAction.Previous -> "previous"
            ImeAction.Search -> "search"
            ImeAction.Send -> "send"
            else -> ""
        }
        if (enterHint.isNotEmpty()) {
            el.setAttribute("enterkeyhint", enterHint)
        } else {
            el.removeAttribute("enterkeyhint")
        }
        val effectiveAutocomplete = active.autocompleteToken?.takeIf { it.isNotBlank() } ?: when {
            active.isPassword -> "current-password"
            active.imeOptions.keyboardType == KeyboardType.Email -> "email"
            active.imeOptions.keyboardType == KeyboardType.Phone -> "tel"
            active.imeOptions.keyboardType == KeyboardType.Uri -> "url"
            else -> ""
        }
        if (effectiveAutocomplete.isNotEmpty()) {
            el.setAttribute("autocomplete", effectiveAutocomplete)
        } else {
            el.removeAttribute("autocomplete")
        }
        val effectiveName = active.fieldName?.takeIf { it.isNotBlank() } ?: effectiveAutocomplete
        if (effectiveName.isNotEmpty()) {
            el.setAttribute("name", effectiveName)
        } else {
            el.removeAttribute("name")
        }
        val autocapitalize = when (active.imeOptions.capitalization) {
            KeyboardCapitalization.Characters -> "characters"
            KeyboardCapitalization.Words -> "words"
            KeyboardCapitalization.Sentences -> "sentences"
            else -> "off"
        }
        el.setAttribute("autocapitalize", autocapitalize)
        el.setAttribute("autocorrect", if (active.imeOptions.autoCorrect) "on" else "off")
        // Match Compose/Skia and prevent false-positive spellcheck underlines on non-English scripts.
        disableSpellcheck(el)
    }

    private fun applyHostAndGeometry(el: HTMLElement, active: ActiveSession) {
        val wrapper = imeMountWrapper ?: el
        val nextHost = active.hostElement ?: rootContainer
        val wasFocused = document.activeElement === el
        if (wrapper.parentElement !== nextHost) {
            val savedStart = readSelectionStart(el)
            val savedEnd = readSelectionEnd(el)
            val savedDir = readSelectionDirection(el)
            isReparentingIme = true
            try {
                nextHost.appendChild(wrapper)
                if ((wasFocused || active.needsInitialFocus) && pendingBlurSessionId == null) {
                    focusWithoutScroll(el)
                    if (wasFocused && active.hasAppliedInitialSelection) {
                        try {
                            setDomSelectionRange(el, savedStart, savedEnd, savedDir)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } finally {
                isReparentingIme = false
            }
        } else if (active.needsInitialFocus && pendingBlurSessionId == null && document.activeElement !== el) {
            focusWithoutScroll(el)
        }
        if (
            !isComposePointerActive &&
            active.hostElement != null &&
            nextHost === active.hostElement &&
            document.activeElement === el
        ) {
            active.needsInitialFocus = false
        }

        val rect = active.fieldRect
        val isRelativeToHost = nextHost !== rootContainer
        if (isRelativeToHost) {
            wrapper.style.left = "0px"
            wrapper.style.top = "0px"
            val hostW = nextHost.style.width.removeSuffix("px").toFloatOrNull()?.takeIf { it > 0f }
            val hostH = nextHost.style.height.removeSuffix("px").toFloatOrNull()?.takeIf { it > 0f }
            val w = (hostW ?: rect?.width?.takeIf { it > 0f })?.coerceAtLeast(24f)
            val h = (hostH ?: rect?.height?.takeIf { it > 0f })?.coerceAtLeast(16f)
            wrapper.style.width = if (w != null) "${w}px" else "100%"
            wrapper.style.height = if (h != null) "${h}px" else "100%"
        } else if (rect != null && rect.width > 0f && rect.height > 0f) {
            wrapper.style.left = "${rect.left}px"
            wrapper.style.top = "${rect.top}px"
            wrapper.style.width = "${rect.width.coerceAtLeast(24f)}px"
            wrapper.style.height = "${rect.height.coerceAtLeast(16f)}px"
        } else {
            wrapper.style.left = "0px"
            wrapper.style.top = "0px"
            wrapper.style.width = "120px"
            wrapper.style.height = "24px"
        }
        if (wrapper !== el) {
            el.style.left = "0px"
            el.style.top = "0px"
            el.style.width = "100%"
            el.style.height = "100%"
        }
    }

    private fun applyTextVisualStyles(el: HTMLElement, active: ActiveSession) {
        val isRtl = active.layoutDirection == LayoutDirection.Rtl
        if (isRtl) {
            el.setAttribute("dir", "rtl")
        } else {
            el.removeAttribute("dir")
        }
        val captured = active.capturedStyle
        if (captured != null) {
            el.style.fontFamily = captured.fontFamily
            applyIosSafeFontSizing(el, captured.fontSizePx, captured.lineHeightPx)
            el.style.fontWeight = captured.fontWeight
            el.style.fontStyle = captured.fontStyle
            el.style.letterSpacing = captured.letterSpacingCss
            el.style.textAlign = captured.textAlignCss
            applyColorCss(el, captured.colorCss)
            return
        }

        val fallback = active.textStyle ?: return
        val fontSizePx = if (fallback.fontSize.isSpecified) fallback.fontSize.value else 16f
        val lineHeightPx = if (fallback.lineHeight.isSpecified && fallback.lineHeight.value > 0f) {
            if (fallback.lineHeight.isEm) fallback.lineHeight.value * fontSizePx else fallback.lineHeight.value
        } else {
            fontSizePx * 1.25f
        }
        val letterSpacingCss = if (fallback.letterSpacing.isSpecified && fallback.letterSpacing.value != 0f) {
            if (fallback.letterSpacing.isEm) "${fallback.letterSpacing.value}em" else "${fallback.letterSpacing.value}px"
        } else {
            "normal"
        }
        el.style.fontFamily = DomFontRegistry.resolveCssFontFamily(
            fontFamily = fallback.fontFamily,
            weight = fallback.fontWeight,
            style = fallback.fontStyle,
            fallbackStack = DomFontRegistry.DEFAULT_FALLBACK_FONT_FAMILY,
        )
        applyIosSafeFontSizing(el, fontSizePx, lineHeightPx)
        el.style.fontWeight = (fallback.fontWeight?.weight ?: 400).toString()
        el.style.fontStyle = if (fallback.fontStyle == FontStyle.Italic) "italic" else "normal"
        el.style.letterSpacing = letterSpacingCss
        el.style.textAlign = when (fallback.textAlign) {
            TextAlign.Center -> "center"
            TextAlign.Right -> "right"
            TextAlign.Left -> "left"
            TextAlign.End -> if (isRtl) "left" else "right"
            TextAlign.Start -> if (isRtl) "right" else "left"
            TextAlign.Justify -> "justify"
            else -> if (isRtl) "right" else "left"
        }
        applyColorCss(el, if (fallback.color.isSpecified) fallback.color.toCssRgba() else null)
    }

    private fun applyIosSafeFontSizing(el: HTMLElement, fontSizePx: Float, lineHeightPx: Float) {
        // iOS Safari permanently auto-zooms the page whenever a focused <input>/<textarea>
        // computes to < 16px. Render at 16px and scale down inversely on iOS touch browsers.
        if (isIosTouchBrowser() && fontSizePx > 0f && fontSizePx < 16f) {
            val scale = fontSizePx / 16f
            val invPct = 100f / scale
            el.style.fontSize = "16px"
            el.style.lineHeight = "${lineHeightPx / scale}px"
            el.style.setProperty("transform-origin", "top left")
            el.style.transform = "scale($scale)"
            el.style.width = "${invPct}%"
            el.style.height = "${invPct}%"
        } else {
            el.style.fontSize = "${fontSizePx}px"
            el.style.lineHeight = "${lineHeightPx}px"
            el.style.transform = ""
            el.style.setProperty("transform-origin", "")
            if (imeMountWrapper != null && imeMountWrapper !== el) {
                el.style.width = "100%"
                el.style.height = "100%"
            }
        }
    }

    private fun applyColorCss(el: HTMLElement, colorCss: String?) {
        if (!colorCss.isNullOrEmpty()) {
            el.style.color = colorCss
            el.style.setProperty("-webkit-text-fill-color", colorCss)
            el.style.setProperty("caret-color", colorCss)
        } else {
            el.style.color = "inherit"
            el.style.removeProperty("-webkit-text-fill-color")
            el.style.setProperty("caret-color", "auto")
        }
    }

    private fun syncDomSelectionToCompose(el: HTMLElement) {
        val active = session ?: return
        val cur = active.value
        val domText = readDomValueNative(el)
        if (domText != cur.text) return
        val len = domText.length
        val min = readSelectionStart(el).coerceIn(0, len)
        val max = readSelectionEnd(el).coerceIn(min, len)
        if (cur.selection.min != min || cur.selection.max != max) {
            val dir = readSelectionDirection(el)
            val start = if (dir == "backward") max else min
            val end = if (dir == "backward") min else max
            dispatchCommands(listOf(SetSelectionCommand(start, end)))
        }
    }

    private fun handleComposingDomChange(el: HTMLElement, eventData: String) {
        val comp = composition ?: return
        val currentDom = readDomValueNative(el)
        val canSlice = currentDom.startsWith(comp.prefix) &&
            currentDom.endsWith(comp.suffix) &&
            currentDom.length >= comp.prefix.length + comp.suffix.length
        val composingSlice = if (canSlice) {
            currentDom.substring(comp.prefix.length, currentDom.length - comp.suffix.length)
        } else {
            eventData
        }
        if (composingSlice == comp.lastSlice && currentDom == lastSyncedDomText) return

        domMutationEpoch++
        if (canSlice) {
            if (!comp.activeInCompose) {
                val baseLen = (session?.value?.text ?: lastSyncedDomText).length
                val selStart = comp.prefix.length.coerceIn(0, baseLen)
                val selEnd = (baseLen - comp.suffix.length).coerceIn(selStart, baseLen)
                recordInFlightEdit(lastSyncedDomText, currentDom)
                dispatchCommands(
                    listOf(
                        FinishComposingTextCommand(),
                        SetSelectionCommand(selStart, selEnd),
                        SetComposingTextCommand(composingSlice, 1),
                    )
                )
            } else {
                recordInFlightEdit(lastSyncedDomText, currentDom)
                dispatchCommands(listOf(SetComposingTextCommand(composingSlice, 1)))
            }
            comp.activeInCompose = true
            comp.lastSlice = composingSlice
            lastSyncedDomText = currentDom
        } else {
            reconcileDiff(
                oldText = lastSyncedDomText,
                newText = currentDom,
                selStart = readSelectionStart(el),
                selEnd = readSelectionEnd(el),
                finishCompositionFirst = true,
            )
            lastSyncedDomText = currentDom
        }
    }

    private fun reconcileDomToCompose(el: HTMLElement, inputType: String = "") {
        val newText = readDomValueNative(el)
        val oldText = lastSyncedDomText
        if (newText == oldText) return
        domMutationEpoch++
        reconcileDiff(
            oldText = oldText,
            newText = newText,
            selStart = readSelectionStart(el),
            selEnd = readSelectionEnd(el),
            finishCompositionFirst = true,
        )
        lastSyncedDomText = newText
        recordSessionHistory(newText, inputType)
    }

    private fun reconcileDiff(
        oldText: String,
        newText: String,
        selStart: Int,
        selEnd: Int,
        finishCompositionFirst: Boolean,
    ) {
        val minLen = minOf(oldText.length, newText.length)
        var prefixLen = 0
        while (prefixLen < minLen && oldText[prefixLen] == newText[prefixLen]) {
            prefixLen++
        }
        while (prefixLen > 0 && (oldText[prefixLen - 1].isHighSurrogate() || newText[prefixLen - 1].isHighSurrogate())) {
            prefixLen--
        }

        var suffixLen = 0
        val maxSuffix = minOf(oldText.length - prefixLen, newText.length - prefixLen)
        while (
            suffixLen < maxSuffix &&
            oldText[oldText.length - 1 - suffixLen] == newText[newText.length - 1 - suffixLen]
        ) {
            suffixLen++
        }
        while (
            suffixLen > 0 &&
            (
                oldText[oldText.length - suffixLen].isLowSurrogate() ||
                    newText[newText.length - suffixLen].isLowSurrogate()
                )
        ) {
            suffixLen--
        }

        val replaceStart = prefixLen
        val replaceEnd = (oldText.length - suffixLen).coerceAtLeast(replaceStart)
        val inserted = newText.substring(prefixLen, (newText.length - suffixLen).coerceAtLeast(prefixLen))

        val commands = mutableListOf<EditCommand>()
        if (finishCompositionFirst) {
            commands.add(FinishComposingTextCommand())
        }
        commands.add(SetSelectionCommand(replaceStart, replaceEnd))
        commands.add(CommitTextCommand(inserted, 1))
        val targetStart = selStart.coerceIn(0, newText.length)
        val targetEnd = selEnd.coerceIn(0, newText.length)
        commands.add(SetSelectionCommand(targetStart, targetEnd))
        recordInFlightEdit(oldText, newText)
        dispatchCommands(commands)
    }

    private fun recordInFlightEdit(oldText: String, newText: String) {
        lastDomEditTimeMs = window.performance.now()
        if (recentPreEditTexts.lastOrNull() != oldText) {
            recentPreEditTexts.add(oldText)
            if (recentPreEditTexts.size > 64) {
                recentPreEditTexts.removeAt(0)
            }
        }
        if (inFlightEchoes.lastOrNull() != newText) {
            inFlightEchoes.add(newText)
            if (inFlightEchoes.size > 64) {
                inFlightEchoes.removeAt(0)
            }
        }
        // Push back any pending settle check so continuous typing never rolls back mid-burst.
        if (settleTimerId != null) {
            scheduleSettleCheck()
        }
    }

    private fun clearInFlightEdits(clearRecent: Boolean = false) {
        inFlightEchoes.clear()
        if (clearRecent) {
            recentPreEditTexts.clear()
        }
        cancelSettleCheck()
    }

    private fun cancelSettleCheck() {
        settleTimerId?.let { clearJsTimeout(it) }
        settleTimerId = null
    }

    private fun scheduleSettleCheck() {
        cancelSettleCheck()
        settleTimerId = scheduleJsTimeout(250) {
            settleTimerId = null
            inFlightEchoes.clear()
            recentPreEditTexts.clear()
            session?.let { syncFromCompose(it, allowRollback = true) }
        }
    }

    private fun dispatchCommands(commands: List<EditCommand>) {
        session?.onEditCommand?.invoke(commands)
        onStateCommitted()
    }

    private fun syncFromCompose(active: ActiveSession, allowRollback: Boolean = false) {
        val el = imeElement ?: return
        if (isComposing) return

        val v = active.value
        val curDom = readDomValueNative(el)
        val textChangedFromCompose = curDom != v.text
        if (textChangedFromCompose) {
            val isFocused = document.activeElement === el
            val withinEditBurst = isFocused && (window.performance.now() - lastDomEditTimeMs) < 300.0
            if (!allowRollback && isFocused) {
                val echoIdx = inFlightEchoes.indexOfLast { it == v.text }
                val isStaleInFlight = echoIdx in 0 until inFlightEchoes.lastIndex
                val isStaleRegression = withinEditBurst && (v.text in recentPreEditTexts || v.text in inFlightEchoes)
                if (isStaleInFlight || isStaleRegression) {
                    if (echoIdx >= 0) {
                        repeat(echoIdx + 1) { inFlightEchoes.removeAt(0) }
                    }
                    scheduleSettleCheck()
                    return
                }
            }
            clearInFlightEdits(clearRecent = true)
            writeDomValueNative(el, v.text)
            lastSyncedDomText = v.text
            recordSessionHistory(v.text)
        } else {
            clearInFlightEdits(clearRecent = false)
            lastSyncedDomText = v.text
        }

        // Apply Compose selection only on initial activation, when unfocused, or when Compose
        // externally changed the text; while focused on matching text, DOM owns live selection.
        val shouldApplySelection = !isPointerDownInsideIme &&
            (!active.hasAppliedInitialSelection || textChangedFromCompose || document.activeElement !== el)
        if (shouldApplySelection) {
            val domStart = readSelectionStart(el)
            val domEnd = readSelectionEnd(el)
            val wantMin = v.selection.min.coerceIn(0, v.text.length)
            val wantMax = v.selection.max.coerceIn(wantMin, v.text.length)
            if (domStart != wantMin || domEnd != wantMax) {
                try {
                    setDomSelectionRange(
                        el = el,
                        start = wantMin,
                        end = wantMax,
                        direction = if (v.selection.reversed) "backward" else "forward",
                    )
                } catch (_: Throwable) {
                }
            }
            active.hasAppliedInitialSelection = true
        }
    }
}

@Suppress("OPT_IN_USAGE")
private fun installValuePropertyObserver(el: HTMLElement, onExternalWrite: () -> Unit): Unit = js(
    """(function() {
        if (el.__lutaValueObserved) return;
        var proto = (typeof HTMLTextAreaElement !== 'undefined' && el instanceof HTMLTextAreaElement)
            ? HTMLTextAreaElement.prototype
            : HTMLInputElement.prototype;
        var desc = Object.getOwnPropertyDescriptor(proto, 'value');
        if (!desc || !desc.get || !desc.set) return;
        el.__lutaValueObserved = true;
        Object.defineProperty(el, 'value', {
            configurable: true,
            get: function() { return desc.get.call(this); },
            set: function(val) {
                var prev = desc.get.call(this);
                desc.set.call(this, val);
                var next = desc.get.call(this);
                if (next !== prev) {
                    onExternalWrite();
                }
            }
        });
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun readDomValueNative(el: HTMLElement): String = js(
    """(function() {
        var proto = (typeof HTMLTextAreaElement !== 'undefined' && el instanceof HTMLTextAreaElement)
            ? HTMLTextAreaElement.prototype
            : HTMLInputElement.prototype;
        var desc = Object.getOwnPropertyDescriptor(proto, 'value');
        return String(desc && desc.get ? desc.get.call(el) : (el.value || ''));
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun writeDomValueNative(el: HTMLElement, text: String): Unit = js(
    """(function() {
        var proto = (typeof HTMLTextAreaElement !== 'undefined' && el instanceof HTMLTextAreaElement)
            ? HTMLTextAreaElement.prototype
            : HTMLInputElement.prototype;
        var desc = Object.getOwnPropertyDescriptor(proto, 'value');
        if (desc && desc.set) {
            desc.set.call(el, text);
        } else {
            el.value = text;
        }
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun disableSpellcheck(el: HTMLElement): Unit = js(
    """(function() {
        el.spellcheck = false;
        el.setAttribute('spellcheck', 'false');
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun hasDocumentFocus(): Boolean = js(
    "(typeof document !== 'undefined' && typeof document.hasFocus === 'function') ? Boolean(document.hasFocus()) : true"
)

@Suppress("OPT_IN_USAGE")
private fun focusWithoutScroll(el: HTMLElement): Unit =
    js("el.focus({ preventScroll: true })")

@Suppress("OPT_IN_USAGE")
private fun readCompositionData(event: Event): String =
    js("String(event.data || '')")

@Suppress("OPT_IN_USAGE")
private fun readInputType(event: Event): String =
    js("String(event.inputType || '')")

@Suppress("OPT_IN_USAGE")
private fun scheduleTimeoutZero(action: () -> Unit): Unit =
    js("window.setTimeout(action, 0)")

@Suppress("OPT_IN_USAGE")
private fun scheduleJsTimeout(delayMs: Int, action: () -> Unit): Int =
    js("window.setTimeout(action, delayMs)")

@Suppress("OPT_IN_USAGE")
private fun clearJsTimeout(id: Int): Unit =
    js("window.clearTimeout(id)")

@Suppress("OPT_IN_USAGE")
private fun readEventIsComposing(event: Event): Boolean =
    js("Boolean(event.isComposing || event.keyCode === 229 || event.key === 'Process')")

@Suppress("OPT_IN_USAGE")
private fun readSelectionStart(el: HTMLElement): Int =
    js("(typeof el.selectionStart === 'number' ? el.selectionStart : (el.value ? el.value.length : 0)) | 0")

@Suppress("OPT_IN_USAGE")
private fun readSelectionEnd(el: HTMLElement): Int =
    js("(typeof el.selectionEnd === 'number' ? el.selectionEnd : (el.value ? el.value.length : 0)) | 0")

@Suppress("OPT_IN_USAGE")
private fun readSelectionDirection(el: HTMLElement): String =
    js("String(el.selectionDirection || 'none')")

@Suppress("OPT_IN_USAGE")
private fun dispatchFormSubmit(form: HTMLElement): Unit = js(
    """(function() {
        if (typeof form.requestSubmit === 'function') {
            form.requestSubmit();
        } else {
            form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        }
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun isIosTouchBrowser(): Boolean = js(
    """(function() {
        try {
            var ua = navigator.userAgent || '';
            var isIos = /iPad|iPhone|iPod/.test(ua) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
            return Boolean(isIos);
        } catch (_) {
            return false;
        }
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun setDomSelectionRange(el: HTMLElement, start: Int, end: Int, direction: String): Unit =
    js("el.setSelectionRange(start, end, direction)")
