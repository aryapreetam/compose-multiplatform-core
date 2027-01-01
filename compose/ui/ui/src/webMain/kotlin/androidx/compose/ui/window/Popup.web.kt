/*
 * Copyright 2026 Project Luta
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

package androidx.compose.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LocalHostDefaultProvider
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.DefaultUiApplier
import androidx.compose.ui.platform.DomComposeOwner
import androidx.compose.ui.platform.DomUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInternalNavigationEventDispatcherOwner
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ProvideCommonCompositionLocals
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import org.w3c.dom.Node

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent

private var nextPopupZIndex = 10000

@Immutable
actual class PopupProperties @ExperimentalComposeUiApi constructor(
    actual val focusable: Boolean = false,
    actual val dismissOnBackPress: Boolean = true,
    actual val dismissOnClickOutside: Boolean = true,
    actual val clippingEnabled: Boolean = true,
    actual val usePlatformDefaultWidth: Boolean = false,
    val usePlatformInsets: Boolean = true,
    @property:ExperimentalComposeUiApi
    val consumePointerInputOutside: Boolean = focusable,
) {
    internal var hasScrim: Boolean = false
        private set
    internal var scrimColor: Color? = null
        private set
    internal var isDialog: Boolean = false
        private set
    internal var useSoftwareKeyboardInset: Boolean = true
        private set

    @OptIn(ExperimentalComposeUiApi::class)
    constructor(
        focusable: Boolean = false,
        dismissOnBackPress: Boolean = true,
        dismissOnClickOutside: Boolean = true,
        clippingEnabled: Boolean = true,
        usePlatformDefaultWidth: Boolean = false,
        usePlatformInsets: Boolean = true,
    ) : this(
        focusable = focusable,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        clippingEnabled = clippingEnabled,
        usePlatformDefaultWidth = usePlatformDefaultWidth,
        usePlatformInsets = usePlatformInsets,
        consumePointerInputOutside = focusable,
    )

    @OptIn(ExperimentalComposeUiApi::class)
    actual constructor(
        focusable: Boolean,
        dismissOnBackPress: Boolean,
        dismissOnClickOutside: Boolean,
        clippingEnabled: Boolean,
        usePlatformDefaultWidth: Boolean,
    ) : this(
        focusable = focusable,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        clippingEnabled = clippingEnabled,
        usePlatformDefaultWidth = usePlatformDefaultWidth,
        usePlatformInsets = true,
        consumePointerInputOutside = focusable,
    )

    @OptIn(ExperimentalComposeUiApi::class)
    @Deprecated("Maintained for binary compatibility", level = DeprecationLevel.HIDDEN)
    actual constructor(
        focusable: Boolean,
        dismissOnBackPress: Boolean,
        dismissOnClickOutside: Boolean,
        clippingEnabled: Boolean,
    ) : this(
        focusable = focusable,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        clippingEnabled = clippingEnabled,
        usePlatformDefaultWidth = false,
        usePlatformInsets = true,
        consumePointerInputOutside = focusable,
    )

    @OptIn(ExperimentalComposeUiApi::class)
    internal constructor(
        focusable: Boolean,
        dismissOnBackPress: Boolean,
        dismissOnClickOutside: Boolean,
        clippingEnabled: Boolean,
        hasScrim: Boolean,
        scrimColor: Color?,
        isDialog: Boolean = false,
        usePlatformInsets: Boolean = true,
        useSoftwareKeyboardInset: Boolean = true,
    ) : this(
        focusable = focusable,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        clippingEnabled = clippingEnabled,
        usePlatformDefaultWidth = false,
        usePlatformInsets = usePlatformInsets,
        consumePointerInputOutside = focusable,
    ) {
        this.hasScrim = hasScrim
        this.scrimColor = scrimColor
        this.isDialog = isDialog
        this.useSoftwareKeyboardInset = useSoftwareKeyboardInset
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PopupProperties) return false
        return focusable == other.focusable &&
            dismissOnBackPress == other.dismissOnBackPress &&
            dismissOnClickOutside == other.dismissOnClickOutside &&
            clippingEnabled == other.clippingEnabled &&
            usePlatformDefaultWidth == other.usePlatformDefaultWidth &&
            usePlatformInsets == other.usePlatformInsets &&
            consumePointerInputOutside == other.consumePointerInputOutside &&
            hasScrim == other.hasScrim &&
            scrimColor == other.scrimColor &&
            isDialog == other.isDialog
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun hashCode(): Int {
        var result = focusable.hashCode()
        result = 31 * result + dismissOnBackPress.hashCode()
        result = 31 * result + dismissOnClickOutside.hashCode()
        result = 31 * result + clippingEnabled.hashCode()
        result = 31 * result + usePlatformDefaultWidth.hashCode()
        result = 31 * result + usePlatformInsets.hashCode()
        result = 31 * result + consumePointerInputOutside.hashCode()
        result = 31 * result + hasScrim.hashCode()
        result = 31 * result + (scrimColor?.hashCode() ?: 0)
        result = 31 * result + isDialog.hashCode()
        return result
    }
}

@Composable
fun Popup(
    alignment: Alignment = Alignment.TopStart,
    offset: IntOffset = IntOffset(0, 0),
    onDismissRequest: (() -> Unit)? = null,
    properties: PopupProperties = PopupProperties(),
    onPreviewKeyEvent: ((KeyEvent) -> Boolean)? = null,
    onKeyEvent: ((KeyEvent) -> Boolean)? = null,
    content: @Composable () -> Unit
) {
    val popupPositionProvider = remember(alignment, offset) {
        AlignmentOffsetPositionProvider(alignment, offset)
    }
    Popup(
        popupPositionProvider = popupPositionProvider,
        onDismissRequest = onDismissRequest,
        properties = properties,
        onPreviewKeyEvent = onPreviewKeyEvent,
        onKeyEvent = onKeyEvent,
        content = content
    )
}

@Composable
fun Popup(
    popupPositionProvider: PopupPositionProvider,
    onDismissRequest: (() -> Unit)? = null,
    properties: PopupProperties = PopupProperties(),
    onPreviewKeyEvent: ((KeyEvent) -> Boolean)? = null,
    onKeyEvent: ((KeyEvent) -> Boolean)? = null,
    content: @Composable () -> Unit
) {
    Popup(
        popupPositionProvider = popupPositionProvider,
        onDismissRequest = onDismissRequest,
        properties = properties,
        content = content
    )
}

@Composable
actual fun Popup(
    alignment: Alignment,
    offset: IntOffset,
    onDismissRequest: (() -> Unit)?,
    properties: PopupProperties,
    content: @Composable () -> Unit,
) {
    val popupPositionProvider = remember(alignment, offset) {
        AlignmentOffsetPositionProvider(alignment, offset)
    }
    Popup(
        popupPositionProvider = popupPositionProvider,
        onDismissRequest = onDismissRequest,
        properties = properties,
        content = content
    )
}

@OptIn(InternalComposeUiApi::class)
@Composable
actual fun Popup(
    popupPositionProvider: PopupPositionProvider,
    onDismissRequest: (() -> Unit)?,
    properties: PopupProperties,
    content: @Composable () -> Unit,
) {
    val rootContainer = LocalDomRootContainer.current ?: document.body as HTMLElement
    val currentContent by rememberUpdatedState(content)
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowInfo = LocalWindowInfo.current
    val parentWindowInsets = androidx.compose.ui.platform.LocalPlatformWindowInsets.current
    val currentSystemTheme by rememberUpdatedState(LocalSystemTheme.current)
    val parentComposition = rememberCompositionContext()
    val parentNavOwner = LocalNavigationEventDispatcherOwner.current
    val parentInternalNavOwner = LocalInternalNavigationEventDispatcherOwner.current
    val parentNavDispatcher = parentNavOwner?.navigationEventDispatcher
        ?: parentInternalNavOwner?.navigationEventDispatcher
    val parentHostDefaultProvider = LocalHostDefaultProvider.current
    val compositeKey = currentCompositeKeyHashCode

    val anchorBoundsState = remember { mutableStateOf<IntRect?>(null) }
    val onAnchorChanged = remember { mutableStateOf<(() -> Unit)?>(null) }

    fun updateAnchor(coordinates: androidx.compose.ui.layout.LayoutCoordinates) {
        val parentCoords = coordinates.parentCoordinates ?: coordinates
        val pos = parentCoords.positionInWindow().round()
        val size = parentCoords.size
        val next = IntRect(pos, size)
        if (anchorBoundsState.value != next) {
            anchorBoundsState.value = next
            onAnchorChanged.value?.invoke()
        }
    }

    // In-tree anchor layout to accurately calculate parent anchor window coordinates
    Layout(
        content = {},
        modifier = Modifier
            .onPlaced { coordinates -> updateAnchor(coordinates) }
            .onGloballyPositioned { coordinates -> updateAnchor(coordinates) }
    ) { _, _ ->
        layout(0, 0) {}
    }

    DisposableEffect(properties, density, layoutDirection, parentComposition, parentNavDispatcher) {
        val backdropZ = nextPopupZIndex
        val overlayZ = nextPopupZIndex + 1
        nextPopupZIndex += 2

        val needsAnchorBeforeShow = popupPositionProvider !is DialogPositionProvider

        // Absolute overlay container mounted at rootContainer level with monotonically increasing z-index
        val overlayDiv = (document.createElement("div") as HTMLElement).apply {
            setAttribute("data-luta-popup-overlay", "true")
            setAttribute("data-luta-overlay", if (properties.isDialog) "dialog" else "popup")
            if (properties.isDialog) {
                setAttribute("role", "dialog")
                setAttribute("aria-modal", "true")
            }
            style.position = "absolute"
            style.left = "0px"
            style.top = "0px"
            style.zIndex = overlayZ.toString()
            style.setProperty("pointer-events", "auto")
            style.setProperty("-webkit-tap-highlight-color", "transparent")
            style.setProperty("-webkit-touch-callout", "none")
            if (properties.hasScrim || properties.focusable) {
                style.setProperty("touch-action", "none")
                style.setProperty("overscroll-behavior", "none")
            }
            if (needsAnchorBeforeShow && anchorBoundsState.value == null) {
                style.visibility = "hidden"
            }
            addEventListener("pointerdown", { it.stopPropagation() })
            addEventListener("wheel", { it.stopPropagation() })
        }

        // Backdrop listener: only block underlying clicks/scrolls when focusable or scrim is requested.
        // Dismiss on click-up (matching pointerdown + pointerup on backdrop) so mobile touches never
        // ghost-tap through to controls underneath the dismissed dialog.
        var backdropDiv: HTMLElement? = null
        var passiveOutsideClickListener: ((org.w3c.dom.events.Event) -> Unit)? = null
        if (properties.hasScrim || (properties.dismissOnClickOutside && properties.focusable)) {
            var backdropDownPointerId: Int? = null
            var dismissedOnBackdropUp = false
            backdropDiv = (document.createElement("div") as HTMLElement).apply {
                setAttribute("data-luta-popup-backdrop", "true")
                style.position = "fixed"
                style.top = "0px"
                style.right = "0px"
                style.bottom = "0px"
                style.left = "0px"
                style.width = "100%"
                style.height = "100%"
                style.zIndex = backdropZ.toString()
                style.setProperty("touch-action", "none")
                style.setProperty("overscroll-behavior", "none")
                style.setProperty("-webkit-tap-highlight-color", "transparent")
                val resolvedScrim = properties.scrimColor
                style.background = when {
                    !properties.hasScrim -> "transparent"
                    resolvedScrim != null -> {
                        val r = (resolvedScrim.red * 255f).toInt().coerceIn(0, 255)
                        val g = (resolvedScrim.green * 255f).toInt().coerceIn(0, 255)
                        val b = (resolvedScrim.blue * 255f).toInt().coerceIn(0, 255)
                        if (resolvedScrim.alpha <= 0f) "transparent" else "rgba($r, $g, $b, ${resolvedScrim.alpha})"
                    }
                    else -> "rgba(0, 0, 0, 0.6)"
                }
                style.setProperty("pointer-events", "auto")
                addEventListener("pointerdown", { e ->
                    e.stopPropagation()
                    backdropDownPointerId = readPopupPointerId(e)
                    dismissedOnBackdropUp = false
                })
                addEventListener("pointerup", { e ->
                    e.stopPropagation()
                    val pid = readPopupPointerId(e)
                    if (backdropDownPointerId == pid && properties.dismissOnClickOutside) {
                        dismissedOnBackdropUp = true
                        currentOnDismiss?.invoke()
                    }
                    backdropDownPointerId = null
                })
                addEventListener("pointercancel", {
                    backdropDownPointerId = null
                    dismissedOnBackdropUp = false
                })
                addNonPassivePopupListener(this, "touchend") { e ->
                    e.stopPropagation()
                    if (dismissedOnBackdropUp && isPopupEventCancelable(e)) {
                        e.preventDefault()
                    }
                    dismissedOnBackdropUp = false
                }
                addNonPassivePopupListener(this, "touchmove") { e ->
                    e.stopPropagation()
                    if (isPopupEventCancelable(e)) {
                        e.preventDefault()
                    }
                }
                addNonPassivePopupListener(this, "wheel") { e ->
                    e.stopPropagation()
                    if (isPopupEventCancelable(e)) {
                        e.preventDefault()
                    }
                }
            }
            rootContainer.appendChild(backdropDiv)
        } else if (properties.dismissOnClickOutside) {
            val outsideListener: (org.w3c.dom.events.Event) -> Unit = { e ->
                val targetNode = e.target as? Node
                if (targetNode == null || !overlayDiv.contains(targetNode)) {
                    currentOnDismiss?.invoke()
                }
            }
            passiveOutsideClickListener = outsideListener
            kotlinx.browser.window.addEventListener("pointerdown", outsideListener)
        }

        val popupBackHandler: DomBackClickEventHandler? =
            if (properties.focusable && parentNavDispatcher != null) {
                DomBackClickEventHandler(compositeKey, isEnabled = properties.dismissOnBackPress) {
                    currentOnDismiss?.invoke()
                }.also { handler ->
                    parentNavDispatcher.addHandler(handler)
                }
            } else {
                null
            }

        val keyListener: ((org.w3c.dom.events.Event) -> Unit)? =
            if (popupBackHandler == null) {
                val listener: (org.w3c.dom.events.Event) -> Unit = { e ->
                    val ke = e as? org.w3c.dom.events.KeyboardEvent
                    if (ke?.key == "Escape" && properties.dismissOnBackPress) {
                        currentOnDismiss?.invoke()
                    }
                }
                kotlinx.browser.window.addEventListener("keydown", listener)
                listener
            } else {
                null
            }

        rootContainer.appendChild(overlayDiv)

        val popupOwner = DomComposeOwner(
            rootContainer = overlayDiv,
            density = density,
            isPopup = true,
            isModalOverlay = properties.hasScrim || properties.focusable,
            initialLayoutDirection = layoutDirection,
            onEscapeBackFallback = if (properties.dismissOnBackPress) {
                {
                    currentOnDismiss?.invoke()
                    currentOnDismiss != null
                }
            } else {
                null
            },
        )

        fun updatePosition(width: Int, height: Int) {
            val anchor = anchorBoundsState.value
            if (needsAnchorBeforeShow && anchor == null) {
                return
            }
            val windowSize = windowInfo.containerSize
            val pos = popupPositionProvider.calculatePosition(
                anchorBounds = anchor ?: IntRect.Zero,
                windowSize = windowSize,
                layoutDirection = layoutDirection,
                popupContentSize = IntSize(width, height)
            )
            popupOwner.windowOffset = pos
            overlayDiv.style.transform = "translate3d(${pos.x}px, ${pos.y}px, 0px)"
            overlayDiv.style.width = "${width}px"
            overlayDiv.style.height = "${height}px"
            if (overlayDiv.style.visibility == "hidden") {
                overlayDiv.style.visibility = ""
            }
        }

        popupOwner.onPopupLayoutChange = { w, h ->
            updatePosition(w, h)
        }

        onAnchorChanged.value = {
            if (popupOwner.root.width > 0 && popupOwner.root.height > 0) {
                updatePosition(popupOwner.root.width, popupOwner.root.height)
            }
        }

        val popupComposition = Composition(
            DefaultUiApplier(popupOwner.root),
            parentComposition
        )

        popupComposition.setContent {
            ProvideCommonCompositionLocals(
                owner = popupOwner,
                content = {
                    val popupWindowInsets = parentWindowInsets.excluding(
                        safeInsets = !properties.usePlatformInsets,
                        ime = !properties.useSoftwareKeyboardInset,
                    )
                    val baseProviders = buildList {
                        add(LocalActiveClipEventsTarget provides { overlayDiv })
                        add(LocalDomRootContainer provides rootContainer)
                        add(androidx.compose.ui.platform.LocalPlatformWindowInsets provides popupWindowInsets)
                        add(LocalSystemTheme provides currentSystemTheme)
                        add(LocalLayoutDirection provides layoutDirection)
                        if (parentInternalNavOwner != null) {
                            add(LocalInternalNavigationEventDispatcherOwner provides parentInternalNavOwner)
                        }
                        if (parentHostDefaultProvider != null) {
                            add(LocalHostDefaultProvider provides parentHostDefaultProvider)
                        }
                    }
                    CompositionLocalProvider(
                        values = baseProviders.toTypedArray(),
                        content = {
                            currentContent()
                        }
                    )
                }
            )
        }

        popupOwner.requestLayoutPass()

        onDispose {
            popupBackHandler?.remove()
            keyListener?.let {
                kotlinx.browser.window.removeEventListener("keydown", it)
            }
            passiveOutsideClickListener?.let {
                kotlinx.browser.window.removeEventListener("pointerdown", it)
            }
            onAnchorChanged.value = null
            popupComposition.dispose()
            popupOwner.dispose()
            overlayDiv.remove()
            backdropDiv?.remove()
        }
    }

    LaunchedEffect(anchorBoundsState.value, windowInfo.containerSize) {
        onAnchorChanged.value?.invoke()
    }
}

@Suppress("OPT_IN_USAGE")
private fun readPopupPointerId(event: org.w3c.dom.events.Event): Int =
    kotlin.js.js("(typeof event.pointerId === 'number' ? event.pointerId : 0) | 0")

@Suppress("OPT_IN_USAGE")
private fun isPopupEventCancelable(event: org.w3c.dom.events.Event): Boolean =
    kotlin.js.js("Boolean(event && event.cancelable)")

@Suppress("OPT_IN_USAGE")
private fun addNonPassivePopupListener(
    target: HTMLElement,
    type: String,
    handler: (org.w3c.dom.events.Event) -> Unit,
): Unit = kotlin.js.js("target.addEventListener(type, handler, { passive: false })")

private class DomBackClickEventHandler(
    compositeKey: androidx.compose.runtime.CompositeKeyHashCode,
    isEnabled: Boolean,
    private val onBack: () -> Unit,
) : NavigationEventHandler<NavigationEventInfo>(
    initialInfo = DomBackClickHandlerInfo(compositeKey),
    isBackEnabled = isEnabled,
) {
    private var isProgressEvent = false

    override fun onBackProgressed(event: NavigationEvent) {
        isProgressEvent = true
    }

    override fun onBackCompleted() {
        if (!isProgressEvent && isBackEnabled) {
            onBack()
        }
        isProgressEvent = false
    }

    override fun onBackCancelled() {
        isProgressEvent = false
    }
}

private data class DomBackClickHandlerInfo(
    val compositeKey: androidx.compose.runtime.CompositeKeyHashCode,
) : NavigationEventInfo()
