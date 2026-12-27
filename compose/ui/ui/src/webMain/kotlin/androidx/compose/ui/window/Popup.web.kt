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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ProvideCommonCompositionLocals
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
    ) : this(
        focusable = focusable,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        clippingEnabled = clippingEnabled,
        usePlatformDefaultWidth = false,
        usePlatformInsets = true,
        consumePointerInputOutside = focusable,
    ) {
        this.hasScrim = hasScrim
        this.scrimColor = scrimColor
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
            scrimColor == other.scrimColor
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
    val currentSystemTheme by rememberUpdatedState(LocalSystemTheme.current)
    val parentComposition = rememberCompositionContext()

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

    DisposableEffect(properties, density, layoutDirection, parentComposition) {
        val backdropZ = nextPopupZIndex
        val overlayZ = nextPopupZIndex + 1
        nextPopupZIndex += 2

        val needsAnchorBeforeShow = popupPositionProvider !is DialogPositionProvider

        // Absolute overlay container mounted at rootContainer level with monotonically increasing z-index
        val overlayDiv = (document.createElement("div") as HTMLElement).apply {
            setAttribute("data-luta-popup-overlay", "true")
            style.position = "absolute"
            style.left = "0px"
            style.top = "0px"
            style.zIndex = overlayZ.toString()
            style.setProperty("pointer-events", "auto")
            if (needsAnchorBeforeShow && anchorBoundsState.value == null) {
                style.visibility = "hidden"
            }
            addEventListener("pointerdown", { it.stopPropagation() })
        }

        // Backdrop listener: only block underlying clicks when focusable or scrim is requested.
        // Non-focusable overlays (e.g. hover tooltips) observe outside clicks passively without
        // intercepting clicks on the underlying anchor button.
        var backdropDiv: HTMLElement? = null
        var passiveOutsideClickListener: ((org.w3c.dom.events.Event) -> Unit)? = null
        if (properties.hasScrim || (properties.dismissOnClickOutside && properties.focusable)) {
            backdropDiv = (document.createElement("div") as HTMLElement).apply {
                setAttribute("data-luta-popup-backdrop", "true")
                style.position = "fixed"
                style.left = "0px"
                style.top = "0px"
                style.width = "100vw"
                style.height = "100vh"
                style.zIndex = backdropZ.toString()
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
                    if (properties.dismissOnClickOutside) {
                        currentOnDismiss?.invoke()
                    }
                })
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

        val keyListener: (org.w3c.dom.events.Event) -> Unit = { e ->
            val ke = e as? org.w3c.dom.events.KeyboardEvent
            if (ke?.key == "Escape" && properties.dismissOnBackPress) {
                currentOnDismiss?.invoke()
            }
        }
        kotlinx.browser.window.addEventListener("keydown", keyListener)

        rootContainer.appendChild(overlayDiv)

        val popupOwner = DomComposeOwner(
            rootContainer = overlayDiv,
            density = density,
            isPopup = true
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
                    CompositionLocalProvider(
                        LocalActiveClipEventsTarget provides { overlayDiv },
                        LocalDomRootContainer provides rootContainer,
                        androidx.compose.ui.platform.LocalPlatformWindowInsets provides androidx.compose.ui.platform.EmptyPlatformWindowInsets,
                        LocalSystemTheme provides currentSystemTheme,
                        content = {
                            currentContent()
                        }
                    )
                }
            )
        }

        popupOwner.requestLayoutPass()

        onDispose {
            kotlinx.browser.window.removeEventListener("keydown", keyListener)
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

    LaunchedEffect(anchorBoundsState.value) {
        onAnchorChanged.value?.invoke()
    }
}
